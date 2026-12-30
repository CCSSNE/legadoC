package io.legado.app.help.book

import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import androidx.documentfile.provider.DocumentFile
import com.script.rhino.runScriptWithContext
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.config.AppConfig
import io.legado.app.help.illustration.IllustrationHelp
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.localBook.EpubFile
import io.legado.app.model.localBook.LocalBook
import io.legado.app.utils.ArchiveUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.ImageUtils
import io.legado.app.utils.ImageSource
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.StringUtils
import io.legado.app.utils.SvgUtils
import io.legado.app.utils.UrlUtil
import io.legado.app.utils.createFileIfNotExist
import io.legado.app.utils.exists
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.onEachParallel
import io.legado.app.utils.postEvent
import io.legado.app.utils.putPrefBoolean
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.apache.commons.text.similarity.JaccardSimilarity
import splitties.init.appCtx
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Suppress("unused", "ConstPropertyName")
object BookHelp {
    const val PURIFIED_SUFFIX = "pf"

    private val downloadDir: File = appCtx.externalFiles
    private const val cacheFolderName = "book_cache"
    private const val cacheImageFolderName = "images"
    private const val cacheEpubFolderName = "epub"
    private const val audioBodyCacheMigrationKey = "audioBodyCachePurgedV1"
    private val downloadImages = ConcurrentHashMap<String, Mutex>()

    val cachePath = FileUtils.getPath(downloadDir, cacheFolderName)

    fun clearCache() {
        migrateLegacyAudioArchives()
        FileUtils.delete(
            FileUtils.getPath(downloadDir, cacheFolderName)
        )
    }

    /** Protect pre-fix imported audio before any whole-cache deletion enumerates book_cache. */
    fun migrateLegacyAudioArchives() {
        appDb.bookDao.all.forEach(AudioBookArchive::migrateLegacyMedia)
    }

    fun clearCache(book: Book) {
        AudioBookArchive.migrateLegacyMedia(book)
        deleteCache(book)
    }

    /** Cache-only removal used by book-entity deletion after persistent assets are owned separately. */
    fun deleteCache(book: Book) {
        val filePath = FileUtils.getPath(downloadDir, cacheFolderName, book.getFolderName())
        FileUtils.delete(filePath)
    }

    fun getCacheDir(book: Book): File {
        return downloadDir.getFile(cacheFolderName, book.getFolderName())
    }

    fun updateCacheFolder(oldBook: Book, newBook: Book) {
        val oldFolderName = oldBook.getFolderNameNoCache()
        val newFolderName = newBook.getFolderNameNoCache()
        if (oldFolderName == newFolderName) return
        val oldFolderPath = FileUtils.getPath(
            downloadDir,
            cacheFolderName,
            oldFolderName
        )
        val newFolderPath = FileUtils.getPath(
            downloadDir,
            cacheFolderName,
            newFolderName
        )
        FileUtils.move(oldFolderPath, newFolderPath)
    }

    /**
     * 清除已删除书的缓存 解压缓存
     */
    suspend fun clearInvalidCache() {
        withContext(IO) {
            val books = appDb.bookDao.all
            if (!appCtx.getPrefBoolean(audioBodyCacheMigrationKey, false)) {
                books.filter { it.isAudio }.forEach(::clearAudioBodyCache)
                appCtx.putPrefBoolean(audioBodyCacheMigrationKey, true)
            }
            val bookFolderNames = hashSetOf<String>()
            val originNames = hashSetOf<String>()
            books.forEach {
                clearComicCache(it)
                bookFolderNames.add(it.getFolderName())
                if (it.isEpub) originNames.add(it.originName)
            }
            downloadDir.getFile(cacheFolderName)
                .listFiles()?.forEach { bookFile ->
                    if (!bookFolderNames.contains(bookFile.name)
                        && !CacheManifestHelper.hasManifest(bookFile)
                    ) {
                        FileUtils.delete(bookFile.absolutePath)
                    }
                }
            downloadDir.getFile(cacheEpubFolderName)
                .listFiles()?.forEach { epubFile ->
                    if (!originNames.contains(epubFile.name)) {
                        FileUtils.delete(epubFile.absolutePath)
                    }
                }
            FileUtils.delete(ArchiveUtils.TEMP_PATH)
            val filesDir = appCtx.filesDir
            FileUtils.delete("$filesDir/shareBookSource.json")
            FileUtils.delete("$filesDir/shareRssSource.json")
            FileUtils.delete("$filesDir/books.json")
        }
    }

    /** One-time migration: audio subtitles are stored in BookChapter.variable, never book_cache. */
    private fun clearAudioBodyCache(book: Book) {
        require(book.isAudio) { "audio body-cache migration received ${book.bookUrl}" }
        appDb.bookChapterDao.getChapterList(book.bookUrl).forEach { chapter ->
            delContent(book, chapter)
        }
    }

    //清除已经看过的漫画数据
    private fun clearComicCache(book: Book) {
        //只处理漫画
        //为0的时候，不清除已缓存数据
        if (!book.isImage || AppConfig.imageRetainNum == 0) {
            return
        }
        //向前保留设定数量，向后保留预下载数量
        val startIndex = book.durChapterIndex - AppConfig.imageRetainNum
        val endIndex = book.durChapterIndex + AppConfig.preDownloadNum
        val chapterList = appDb.bookChapterDao.getChapterList(book.bookUrl, startIndex, endIndex)
        val imgNames = hashSetOf<String>()
        //获取需要保留章节的图片信息
        chapterList.forEach {
            val content = getContent(book, it)
            if (content != null) {
                val matcher = AppPattern.imgPattern.matcher(content)
                while (matcher.find()) {
                    val src = matcher.group(1) ?: continue
                    val mSrc = NetworkUtils.getAbsoluteURL(it.url, src)
                    imgNames.add("${MD5Utils.md5Encode16(mSrc)}.${getImageSuffix(mSrc)}")
                }
            }
        }
        downloadDir.getFile(
            cacheFolderName,
            book.getFolderName(),
            cacheImageFolderName
        ).listFiles()?.forEach { imgFile ->
            if (!imgNames.contains(imgFile.name)) {
                imgFile.delete()
            }
        }
    }

    fun saveContent(book: Book, bookChapter: BookChapter, content: String) {
        saveText(book, bookChapter, content)
        CacheManifestHelper.refresh(book)
        postEvent(EventBus.SAVE_CONTENT, Pair(book, bookChapter))
    }

    fun saveText(
        book: Book,
        bookChapter: BookChapter,
        content: String
    ) {
        if (content.isEmpty()) return
        //保存文本
        getPrimaryContentFile(book, bookChapter).createFileIfNotExist().writeText(content)
        // 原始正文变化后，旧净化层和对应处理记录都必须失效
        delPurifiedContent(book, bookChapter)
        appDb.aiChapterPurifyRecordDao.delete(book.bookUrl, bookChapter.index)
        // 清理旧的 index 型文件，避免重复占用和命中过期缓存
        getLegacyContentFile(book, bookChapter)
            ?.takeIf { it.absolutePath != getPrimaryContentFile(book, bookChapter).absolutePath }
            ?.delete()
        if (book.isOnLineTxt && AppConfig.tocCountWords) {
            val wordCount = StringUtils.wordCountFormat(content.length)
            bookChapter.wordCount = wordCount
            appDb.bookChapterDao.upWordCount(bookChapter.bookUrl, bookChapter.url, wordCount)
        }
    }

    fun flowImages(bookChapter: BookChapter, content: String): Flow<String> {
        return flow {
            val matcher = AppPattern.imgPattern.matcher(content)
            while (matcher.find()) {
                val src = matcher.group(1) ?: continue
                val mSrc = NetworkUtils.getAbsoluteURL(bookChapter.url, src)
                emit(mSrc)
            }
        }
    }

    suspend fun saveImages(
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        content: String,
        concurrency: Int = AppConfig.threadCount
    ) = coroutineScope {
        flowImages(bookChapter, content).onEachParallel(concurrency) { mSrc ->
            saveImage(bookSource, book, mSrc, bookChapter)
        }.collect()
    }

    suspend fun saveImage(
        bookSource: BookSource?,
        book: Book,
        src: String,
        chapter: BookChapter? = null
    ) {
        if (BodyOfflineState.isStoredImageComplete(book, src)) {
            return
        }
        val mutex = synchronized(this) {
            downloadImages.getOrPut(src) { Mutex() }
        }
        mutex.lock()
        try {
            if (BodyOfflineState.isStoredImageComplete(book, src)) {
                return
            }
            getImage(book, src).takeIf { it.exists() }?.let { invalidImage ->
                require(invalidImage.delete()) {
                    "cannot replace unreadable cached image: ${invalidImage.absolutePath}"
                }
            }
            val analyzeUrl = AnalyzeUrl(
                src, source = bookSource, coroutineContext = currentCoroutineContext()
            )
            val bytes = analyzeUrl.getByteArrayAwait()
            //某些图片被加密，需要进一步解密
            val decoded = runScriptWithContext {
                ImageUtils.decode(
                    src, bytes, isCover = false, bookSource, book
                )
            } ?: error("image decoder returned no data: $src")
            require(checkImage(decoded)) { "downloaded image is unreadable: $src" }
            writeImage(book, src, decoded)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            val msg = "${book.name} ${chapter?.title} 图片 $src 下载失败\n${e.localizedMessage}"
            AppLog.put(msg, e)
            throw e
        } finally {
            downloadImages.remove(src)
            mutex.unlock()
        }
    }

    fun getImage(book: Book, src: String): File {
        val storageSrc = ImageSource.normalizeForStorage(src)
        if (storageSrc.startsWith(IllustrationHelp.SRC_PREFIX)) {
            return IllustrationHelp.getImageFile(book, storageSrc)
        }
        return downloadDir.getFile(
            cacheFolderName,
            book.getFolderName(),
            cacheImageFolderName,
            "${MD5Utils.md5Encode16(storageSrc)}.${getImageSuffix(storageSrc)}"
        )
    }

    @Synchronized
    fun writeImage(book: Book, src: String, bytes: ByteArray) {
        getImage(book, src).createFileIfNotExist().writeBytes(bytes)
    }

    @Synchronized
    fun isImageExist(book: Book, src: String): Boolean {
        return getImage(book, src).exists()
    }

    fun getImageSuffix(src: String): String {
        return UrlUtil.getSuffix(src, "jpg")
    }

    @Throws(IOException::class, FileNotFoundException::class)
    fun getEpubFile(book: Book): ZipFile {
        val uri = book.getLocalUri()
        if (uri.isContentScheme()) {
            FileUtils.createFolderIfNotExist(downloadDir, cacheEpubFolderName)
            val path = FileUtils.getPath(downloadDir, cacheEpubFolderName, book.originName)
            val file = File(path)
            val doc = DocumentFile.fromSingleUri(appCtx, uri)
                ?: throw IOException("文件不存在")
            if (!file.exists() || doc.lastModified() > book.latestChapterTime) {
                LocalBook.getBookInputStream(book).use { inputStream ->
                    FileOutputStream(file).use { outputStream ->
                        inputStream.copyTo(outputStream)
                    }
                }
            }
            return ZipFile(file)
        }
        return ZipFile(uri.path)
    }

    /**
     * 获取本地书籍文件的ParcelFileDescriptor
     *
     * @param book
     * @return
     */
    @Throws(IOException::class, FileNotFoundException::class)
    fun getBookPFD(book: Book): ParcelFileDescriptor? {
        val uri = book.getLocalUri()
        return if (uri.isContentScheme()) {
            appCtx.contentResolver.openFileDescriptor(uri, "r")
        } else {
            ParcelFileDescriptor.open(File(uri.path!!), ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    fun getChapterFiles(book: Book): HashSet<String> {
        val fileNames = hashSetOf<String>()
        if (book.isLocalTxt) {
            return fileNames
        }
        FileUtils.createFolderIfNotExist(
            downloadDir,
            subDirs = arrayOf(cacheFolderName, book.getFolderName())
        ).list()?.let {
            fileNames.addAll(it)
        }
        return fileNames
    }

    fun getChapterCacheFileNames(
        book: Book,
        chapter: BookChapter,
        suffix: String = "nb"
    ): Set<String> {
        return getContentFileCandidates(book, chapter, suffix)
            .mapTo(linkedSetOf()) { it.name }
    }

    /**
     * 检测该章节是否下载
     */
    fun hasContent(book: Book, bookChapter: BookChapter): Boolean {
        return if (book.isLocalTxt ||
            (bookChapter.isVolume && bookChapter.url.startsWith(bookChapter.title))
        ) {
            true
        } else {
            getContentFileCandidates(book, bookChapter).any { it.exists() }
        }
    }

    /** Read-only BODY checker input. Unlike [getContent], this never migrates legacy files. */
    internal fun readStoredContent(book: Book, chapter: BookChapter): String? {
        val file = getContentFileCandidates(book, chapter).firstOrNull { it.isFile } ?: return null
        return file.readText().takeIf { it.isNotEmpty() }
    }

    private fun checkImage(bytes: ByteArray): Boolean {
        val op = BitmapFactory.Options()
        op.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, op)
        if (op.outWidth < 1 && op.outHeight < 1) {
            return SvgUtils.getSize(ByteArrayInputStream(bytes)) != null
        }
        return true
    }

    /**
     * 读取章节内容
     */
    fun getContent(book: Book, bookChapter: BookChapter): String? {
        // 阅读/分析优先使用 AI 净化层的正文；净化层缺失时回退原始缓存正文。
        getPurifiedContent(book, bookChapter)?.let { return it }
        return getRawContent(book, bookChapter)
    }

    /** 原始缓存正文（不经过 AI 净化层），供净化服务生成/校验使用。 */
    fun getRawContent(book: Book, bookChapter: BookChapter): String? {
        val primaryFile = getPrimaryContentFile(book, bookChapter)
        val file = getContentFileCandidates(book, bookChapter).firstOrNull { it.exists() }
        if (file != null) {
            val string = file.readText()
            if (string.isEmpty()) {
                return null
            }
            if (file.absolutePath != primaryFile.absolutePath) {
                primaryFile.parentFile?.mkdirs()
                kotlin.runCatching {
                    file.copyTo(primaryFile, overwrite = true)
                    file.delete()
                }
            }
            val needRefreshEpubContent = book.isEpub && when (AppConfig.epubParseMode) {
                AppConfig.EPUB_PARSE_MODE_CLASSIC ->
                    !string.contains(EpubFile.NATIVE_CONTENT_FLAG) ||
                        !string.contains(EpubFile.NATIVE_LAYOUT_FLAG) ||
                        !string.contains(EpubFile.NATIVE_CONTENT_VERSION_FLAG)
                else -> string.contains(EpubFile.NATIVE_CONTENT_FLAG) ||
                    string.contains("<usehtml", ignoreCase = true) ||
                    !string.contains(EpubFile.READABLE_CONTENT_VERSION_FLAG)
            }
            if (needRefreshEpubContent) {
                val epubContent = LocalBook.getContent(book, bookChapter)
                if (epubContent != null) {
                    saveText(book, bookChapter, epubContent)
                    return epubContent
                }
            }
            return string
        }
        if (book.isLocal) {
            val string = LocalBook.getContent(book, bookChapter)
            if (string != null && book.isEpub) {
                saveText(book, bookChapter, string)
            }
            return string
        }
        return null
    }

    /** 读取 AI 净化层正文。 */
    fun getPurifiedContent(book: Book, bookChapter: BookChapter): String? {
        val file = getContentFileCandidates(book, bookChapter, PURIFIED_SUFFIX)
            .firstOrNull { it.isFile } ?: return null
        return file.readText().takeIf { it.isNotBlank() }
    }

    /** 写入 AI 净化层正文；与原始正文同章节缓存目录、同缓存生命周期。 */
    fun savePurifiedContent(book: Book, bookChapter: BookChapter, content: String): Boolean {
        if (content.isBlank()) return false
        val primary = getPrimaryContentFile(book, bookChapter, PURIFIED_SUFFIX)
        primary.parentFile?.mkdirs()
        primary.writeText(content)
        getLegacyContentFile(book, bookChapter, PURIFIED_SUFFIX)
            ?.takeIf { it.absolutePath != primary.absolutePath }
            ?.delete()
        return true
    }

    fun delPurifiedContent(book: Book, bookChapter: BookChapter) {
        getContentFileCandidates(book, bookChapter, PURIFIED_SUFFIX).forEach {
            if (it.exists()) it.delete()
        }
    }

    /**
     * 删除章节内容
     */
    fun delContent(book: Book, bookChapter: BookChapter) {
        getContentFileCandidates(book, bookChapter).forEach {
            if (it.exists()) it.delete()
        }
        delPurifiedContent(book, bookChapter)
        appDb.aiChapterPurifyRecordDao.delete(book.bookUrl, bookChapter.index)
    }

    /**
     * 删除单章缓存。漫画会一并删除正文中引用的图片缓存，
     * 同时删除该章节的评论页快照，避免删除正文重新缓存后命中旧评论；
     * 并删除该章节的 TTS 音频缓存（tts_cache 子目录）。
     */
    fun delChapterCache(book: Book, bookChapter: BookChapter) {
        if (book.isImage) {
            delChapterImages(book, bookChapter)
        }
        delContent(book, bookChapter)
        io.legado.app.help.review.ReviewSnapshotStore.deleteChapter(book, bookChapter)
        io.legado.app.help.tts.TtsCacheStore.deleteChapter(book, bookChapter)
    }

    private fun delChapterImages(book: Book, bookChapter: BookChapter) {
        val content = getContent(book, bookChapter) ?: return
        val matcher = AppPattern.imgPattern.matcher(content)
        while (matcher.find()) {
            val src = matcher.group(1) ?: continue
            val mSrc = NetworkUtils.getAbsoluteURL(bookChapter.url, src)
            getImage(book, mSrc).takeIf { it.exists() }?.delete()
        }
    }

    /**
     * 设置是否禁用正文的去除重复标题,针对单个章节
     */
    fun setRemoveSameTitle(book: Book, bookChapter: BookChapter, removeSameTitle: Boolean) {
        val file = getPrimaryContentFile(book, bookChapter, "nr")
        val contentProcessor = ContentProcessor.get(book)
        if (removeSameTitle) {
            contentProcessor.removeSameTitleCache.remove(file.name)
            getContentFileCandidates(book, bookChapter, "nr").forEach {
                contentProcessor.removeSameTitleCache.remove(it.name)
                it.delete()
            }
        } else {
            file.createFileIfNotExist()
            contentProcessor.removeSameTitleCache.add(file.name)
        }
    }

    fun remapContentCache(book: Book, oldChapters: List<BookChapter>, newChapters: List<BookChapter>) {
        if (book.isLocal || oldChapters.isEmpty() || newChapters.isEmpty()) return
        val oldByUrlKey = oldChapters
            .filter { !it.isVolume && it.url.isNotBlank() }
            .associateBy { it.contentCacheIdentity() }
        val oldByTitle = oldChapters
            .groupBy { it.title.trim() }
            .mapValues { (_, value) -> value.singleOrNull() }
        newChapters.forEach { newChapter ->
            val oldChapter = oldByUrlKey[newChapter.contentCacheIdentity()]
                ?: oldByTitle[newChapter.title.trim()]
                ?: return@forEach
            migrateChapterCacheFiles(book, oldChapter, newChapter, "nb")
            migrateChapterCacheFiles(book, oldChapter, newChapter, "nr")
        }
    }

    private fun migrateChapterCacheFiles(
        book: Book,
        oldChapter: BookChapter,
        newChapter: BookChapter,
        suffix: String
    ) {
        val target = getPrimaryContentFile(book, newChapter, suffix)
        if (target.exists()) return
        val candidates = linkedSetOf<File>()
        getLegacyContentFile(book, oldChapter, suffix)?.let(candidates::add)
        getStableContentFile(book, oldChapter, suffix)?.let(candidates::add)
        val source = candidates.firstOrNull { it.exists() } ?: return
        target.parentFile?.mkdirs()
        kotlin.runCatching {
            source.copyTo(target, overwrite = true)
            if (source.absolutePath != target.absolutePath) {
                source.delete()
            }
        }
    }

    private fun getContentFileCandidates(book: Book, chapter: BookChapter, suffix: String = "nb"): List<File> {
        val files = linkedSetOf<File>()
        getPrimaryContentFile(book, chapter, suffix).let(files::add)
        getLegacyContentFile(book, chapter, suffix)?.let(files::add)
        return files.toList()
    }

    private fun getPrimaryContentFile(book: Book, chapter: BookChapter, suffix: String = "nb"): File {
        return if (book.isLocal) {
            downloadDir.getFile(cacheFolderName, book.getFolderName(), chapter.getFileName(suffix))
        } else {
            getStableContentFile(book, chapter, suffix)
                ?: downloadDir.getFile(cacheFolderName, book.getFolderName(), chapter.getFileName(suffix))
        }
    }

    private fun getLegacyContentFile(book: Book, chapter: BookChapter, suffix: String = "nb"): File? {
        return if (book.isLocal) {
            null
        } else {
            downloadDir.getFile(cacheFolderName, book.getFolderName(), chapter.getFileName(suffix))
        }
    }

    private fun getStableContentFile(book: Book, chapter: BookChapter, suffix: String = "nb"): File? {
        return if (book.isLocal) {
            null
        } else {
            downloadDir.getFile(cacheFolderName, book.getFolderName(), chapter.contentCacheFileName(suffix))
        }
    }

    /**
     * 获取是否去除重复标题
     */
    fun removeSameTitle(book: Book, bookChapter: BookChapter): Boolean {
        return getContentFileCandidates(book, bookChapter, "nr").none { it.exists() }
    }

    /**
     * 格式化书名
     */
    fun formatBookName(name: String): String {
        return name
            .replace(AppPattern.nameRegex, "")
            .trim { it <= ' ' }
    }

    /**
     * 格式化作者
     */
    fun formatBookAuthor(author: String): String {
        return author
            .replace(AppPattern.authorRegex, "")
            .trim { it <= ' ' }
    }

    private val jaccardSimilarity by lazy {
        JaccardSimilarity()
    }

    /**
     * 根据目录名获取当前章节
     */
    fun getDurChapter(
        oldDurChapterIndex: Int,
        oldDurChapterName: String?,
        newChapterList: List<BookChapter>,
        oldChapterListSize: Int = 0
    ): Int {
        if (oldDurChapterIndex <= 0) return 0
        if (newChapterList.isEmpty()) return oldDurChapterIndex
        val oldChapterNum = getChapterNum(oldDurChapterName)
        val oldName = getPureChapterName(oldDurChapterName)
        val newChapterSize = newChapterList.size
        val durIndex =
            if (oldChapterListSize == 0) oldDurChapterIndex
            else oldDurChapterIndex * oldChapterListSize / newChapterSize
        val min = max(0, min(oldDurChapterIndex, durIndex) - 10)
        val max = min(newChapterSize - 1, max(oldDurChapterIndex, durIndex) + 10)
        var nameSim = 0.0
        var newIndex = 0
        var newNum = 0
        if (oldName.isNotEmpty()) {
            for (i in min..max) {
                val newName = getPureChapterName(newChapterList[i].title)
                val temp = jaccardSimilarity.apply(oldName, newName)
                if (temp > nameSim) {
                    nameSim = temp
                    newIndex = i
                }
            }
        }
        if (nameSim < 0.96 && oldChapterNum > 0) {
            for (i in min..max) {
                val temp = getChapterNum(newChapterList[i].title)
                if (temp == oldChapterNum) {
                    newNum = temp
                    newIndex = i
                    break
                } else if (abs(temp - oldChapterNum) < abs(newNum - oldChapterNum)) {
                    newNum = temp
                    newIndex = i
                }
            }
        }
        return if (nameSim > 0.96 || abs(newNum - oldChapterNum) < 1) {
            newIndex
        } else {
            min(max(0, newChapterList.size - 1), oldDurChapterIndex)
        }
    }

    fun getDurChapter(
        oldBook: Book,
        newChapterList: List<BookChapter>
    ): Int {
        return oldBook.run {
            getDurChapter(durChapterIndex, durChapterTitle, newChapterList, totalChapterNum)
        }
    }

    private val regexA by lazy {
        return@lazy "\\s".toRegex()
    }

    /**
     * 解析章节名中的章节号（中文/阿拉伯数字，支持“第N章/回/集……”“N、标题”等形态）；
     * 解析失败返回 -1。统一委托 [ChapterTitle]，与音频文本融合等场景共用同一解析口径。
     */
    fun getChapterNum(chapterName: String?): Int = ChapterTitle.num(chapterName)

    private val regexOther by lazy {
        // 所有非字母数字中日韩文字 CJK区+扩展A-F区
        @Suppress("RegExpDuplicateCharacterInClass")
        return@lazy "[^\\w\\u4E00-\\u9FEF〇\\u3400-\\u4DBF\\u20000-\\u2A6DF\\u2A700-\\u2EBEF]".toRegex()
    }

    @Suppress("RegExpUnnecessaryNonCapturingGroup", "RegExpSimplifiable")
    private val regexB by lazy {
        //章节序号，排除处于结尾的状况，避免将章节名替换为空字串
        return@lazy "^.*?第(?:[\\d零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+)[章节篇回集话](?!$)|^(?:[\\d零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+[,:、])*(?:[\\d零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+)(?:[,:、](?!$)|\\.(?=[^\\d]))".toRegex()
    }

    private val regexC by lazy {
        //前后附加内容，整个章节名都在括号中时只剔除首尾括号，避免将章节名替换为空字串
        return@lazy "(?!^)(?:[〖【《〔\\[{(][^〖【《〔\\[{()〕》】〗\\]}]+)?[)〕》】〗\\]}]$|^[〖【《〔\\[{(](?:[^〖【《〔\\[{()〕》】〗\\]}]+[〕》】〗\\]})])?(?!$)".toRegex()
    }

    private fun getPureChapterName(chapterName: String?): String {
        return if (chapterName == null) "" else StringUtils.fullToHalf(chapterName)
            .replace(regexA, "")
            .replace(regexB, "")
            .replace(regexC, "")
            .replace(regexOther, "")
    }

}
