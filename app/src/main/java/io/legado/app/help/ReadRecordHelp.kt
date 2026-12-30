package io.legado.app.help

import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.help.book.isTextMedia
import io.legado.app.help.config.AppConfig
import io.legado.app.constant.AppLog
import io.legado.app.ui.about.ReadRecordWidgetStore

/**
 * 「这本书是否记录阅读记录与阅读时长」的唯一判定入口。
 *
 * 三条写入链路（ReadBook / ReadManga / VideoPlay）必须共用这里，禁止各自写条件：
 * - 全局开关 [AppConfig.enableReadRecord] 关闭 → 不记录；
 * - 图片、音频、视频书源一律不记录（不计入阅读时长与阅读记录），只统计文本书源；
 * - 书籍详情页逐本关闭（[AppConfig.readRecordExcludeBooks]）→ 该书不记录。
 */

object ReadRecordHelp {

    /** 清理旧版本留下的图片/音频/视频阅读历史与时长记录。幂等，可每次启动执行。 */
    fun cleanupNonTextHistory() {
        runCatching {
            val recentDeleted = appDb.readRecentBookDao.deleteNonTextHistory()
            val recordDeleted = appDb.readRecordDao.deleteNonTextHistory()
            ReadRecordWidgetStore.removeNonTextSnapshots()
            if (recentDeleted > 0 || recordDeleted > 0) {
                AppLog.put(
                    "已清理非文本书源历史：最近阅读 ${recentDeleted} 条，阅读时长 ${recordDeleted} 条"
                )
            }
        }.onFailure {
            AppLog.put("清理非文本书源历史失败", it)
        }
    }

    fun shouldRecord(book: Book?): Boolean {
        if (book == null) return false
        if (!AppConfig.enableReadRecord) return false
        // 图片、音频、视频书源不记录阅读时长/阅读历史；只统计文本书源。
        if (!book.isTextMedia) return false
        return !AppConfig.isReadRecordExcluded(book.bookUrl)
    }
}
