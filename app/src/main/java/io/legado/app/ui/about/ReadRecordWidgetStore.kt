package io.legado.app.ui.about

import io.legado.app.constant.PreferKey
import io.legado.app.constant.BookMediaType
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ReadRecordShow
import io.legado.app.utils.GSON
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.receiver.ReadGoalWidgetProvider
import io.legado.app.receiver.ReadRankWidgetProvider
import splitties.init.appCtx

data class ReadRecentVisualSnapshot(
    val bookUrl: String,
    val name: String,
    val author: String = "",
    @BookMediaType.Type
    val mediaType: Int = BookMediaType.text,
    val coverUrl: String? = null,
    val customCoverUrl: String? = null,
    val lastRead: Long = System.currentTimeMillis()
) {
    fun displayCover(): String? = if (customCoverUrl.isNullOrBlank()) coverUrl else customCoverUrl
}

data class ReadRecentVisualItem(
    val snapshot: ReadRecentVisualSnapshot,
    val book: Book?
)

data class ReadRecordGoalConfig(
    val userName: String? = null,
    val avatar: String? = null,
    val dailyGoalMinutes: Int = 120
)

data class ReadRecordRankItem(
    val book: Book?,
    val snapshot: ReadRecentVisualSnapshot?,
    val displayName: String,
    val displayAuthor: String,
    val readTime: Long
)

object ReadRecordWidgetStore {

    private const val MAX_SNAPSHOTS = 24

    fun updateRecentSnapshot(book: Book, lastRead: Long) {
        val current = loadRecentSnapshots().toMutableList()
        current.removeAll {
            it.sameBook(book.name, book.author, book.mediaType) || it.bookUrl == book.bookUrl
        }
        current.add(
            0,
            ReadRecentVisualSnapshot(
                bookUrl = book.bookUrl,
                name = book.name,
                author = book.author,
                mediaType = book.mediaType,
                coverUrl = book.coverUrl,
                customCoverUrl = book.customCoverUrl,
                lastRead = lastRead
            )
        )
        saveRecentSnapshots(current.take(MAX_SNAPSHOTS))
        updateAllWidgets()
    }

    fun removeNonTextSnapshots() {
        val current = loadRecentSnapshots().filter { it.mediaType == BookMediaType.text }
        saveRecentSnapshots(current)
        updateAllWidgets()
    }

    fun loadRecentSnapshots(): List<ReadRecentVisualSnapshot> {
        val raw = appCtx.getPrefString(PreferKey.readRecordRecentSnapshots).orEmpty()
        if (raw.isBlank()) return emptyList()
        return GSON.fromJsonArray<ReadRecentVisualSnapshot>(raw).getOrDefault(emptyList())
    }

    private fun saveRecentSnapshots(items: List<ReadRecentVisualSnapshot>) {
        appCtx.putPrefString(PreferKey.readRecordRecentSnapshots, GSON.toJson(items))
    }

    fun removeRecentSnapshot(bookUrl: String) {
        val current = loadRecentSnapshots()
            .filterNot { it.bookUrl == bookUrl }
        saveRecentSnapshots(current)
        updateAllWidgets()
    }

    fun removeRecentSnapshot(book: Book) {
        val current = loadRecentSnapshots()
            .filterNot {
                it.sameBook(book.name, book.author, book.mediaType) || it.bookUrl == book.bookUrl
            }
        saveRecentSnapshots(current)
        updateAllWidgets()
    }

    fun clearRecentSnapshots() {
        saveRecentSnapshots(emptyList())
        updateAllWidgets()
    }

    fun loadRecentVisualItems(limit: Int): List<ReadRecentVisualItem> {
        val booksByUrl = appDb.bookDao.allReadRecordInfo.associateBy { it.bookUrl }
        return loadRecentSnapshots()
            .filter { it.mediaType == BookMediaType.text }
            .sortedByDescending { it.lastRead }
            .distinctBy { it.identityKey() }
            .take(limit)
            .map { ReadRecentVisualItem(it, booksByUrl[it.bookUrl]?.toBook()) }
    }

    fun loadGoalConfig(): ReadRecordGoalConfig {
        val raw = appCtx.getPrefString(PreferKey.readRecordGoalConfig).orEmpty()
        if (raw.isBlank()) return ReadRecordGoalConfig()
        return GSON.fromJsonObject<ReadRecordGoalConfig>(raw).getOrDefault(ReadRecordGoalConfig())
    }

    fun saveGoalConfig(config: ReadRecordGoalConfig) {
        appCtx.putPrefString(PreferKey.readRecordGoalConfig, GSON.toJson(config))
        updateAllWidgets()
    }

    fun buildRankItems(limit: Int? = null): List<ReadRecordRankItem> {
        val readRecords = appDb.readRecordDao.allShow.sortedByDescending { it.readTime }
        val booksByName = appDb.bookDao.allReadRecordInfo.groupBy { it.name }.mapValues { entry ->
            entry.value.maxByOrNull { it.durChapterTime }?.toBook()
        }
        val snapshotsByName = loadRecentSnapshots()
            .sortedByDescending { it.lastRead }
            .associateBy { it.name }
        val result = readRecords.map { record: ReadRecordShow ->
            val book = booksByName[record.bookName]
            val snapshot = snapshotsByName[record.bookName]
            ReadRecordRankItem(
                book = book,
                snapshot = snapshot,
                displayName = record.bookName,
                displayAuthor = book?.author ?: snapshot?.author.orEmpty(),
                readTime = record.readTime
            )
        }
        return if (limit != null) result.take(limit) else result
    }

    private fun ReadRecentVisualSnapshot.identityKey(): String {
        val normalizedName = name.trim()
        val normalizedAuthor = author.trim()
        return if (normalizedName.isNotEmpty()) {
            "$normalizedName\n$normalizedAuthor\n$mediaType"
        } else {
            bookUrl
        }
    }

    private fun ReadRecentVisualSnapshot.sameBook(
        name: String,
        author: String?,
        @BookMediaType.Type mediaType: Int
    ): Boolean {
        val normalizedName = name.trim()
        if (normalizedName.isEmpty()) return false
        return this.name.trim() == normalizedName &&
            this.author.trim() == author.orEmpty().trim() &&
            this.mediaType == mediaType
    }

    private fun updateAllWidgets() {
        ReadGoalWidgetProvider.updateAll(appCtx, force = true)
        ReadRankWidgetProvider.updateAll(appCtx, force = true)
    }
}
