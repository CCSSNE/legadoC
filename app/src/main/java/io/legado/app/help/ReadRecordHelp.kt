package io.legado.app.help

import io.legado.app.data.entities.Book
import io.legado.app.help.book.isTextMedia
import io.legado.app.help.config.AppConfig

/**
 * 「这本书是否记录阅读记录与阅读时长」的唯一判定入口。
 *
 * 三条写入链路（ReadBook / ReadManga / VideoPlay）必须共用这里，禁止各自写条件：
 * - 全局开关 [AppConfig.enableReadRecord] 关闭 → 不记录；
 * - 图片、音频、视频书源一律不记录（不计入阅读时长与阅读记录），只统计文本书源；
 * - 书籍详情页逐本关闭（[AppConfig.readRecordExcludeBooks]）→ 该书不记录。
 */

object ReadRecordHelp {

    fun shouldRecord(book: Book?): Boolean {
        if (book == null) return false
        if (!AppConfig.enableReadRecord) return false
        // 图片、音频、视频书源不记录阅读时长/阅读历史；只统计文本书源。
        if (!book.isTextMedia) return false
        return !AppConfig.isReadRecordExcluded(book.bookUrl)
    }
}
