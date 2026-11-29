package io.legado.app.help.bgm

import android.content.Context
import io.legado.app.constant.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 朗读背景音乐门面。
 *
 * 与 TTS 播放器是两个独立 ExoPlayer，由系统混音，所以不需要把音乐与语音拼成一条音轨。
 * 调用方只需要在朗读开始/暂停/恢复/换章/销毁时各喊一声。
 *
 * 曲目来源优先级：AI 为本章选定的曲目 → 音乐库按章节顺序轮换。
 */
class AloudBgmEngine(private val context: Context) {

    private val player = BgmPlayer(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var bookUrl: String? = null
    private var chapterIndex: Int = -1
    private var attached = false
    private var currentTrackName: String? = null
    private var aiJob: Job? = null

    fun attach(bookUrl: String?, chapterIndex: Int, segments: List<String> = emptyList()) {
        if (attached) detach()
        this.bookUrl = bookUrl
        this.chapterIndex = chapterIndex
        attached = true
        if (!BgmConfig.enabled) {
            player.stop()
            return
        }
        player.setMinTrackDuration(BgmConfig.minTrackMs.toLong())
        val tracks = BgmLibrary.entries().map { entry ->
            BgmTrack(
                id = entry.name,
                name = entry.name,
                filePath = entry.file.absolutePath,
                volume = 1f,
                loop = true
            )
        }
        if (tracks.isEmpty()) {
            AppLog.put("音乐目录为空，背景音乐不可用：" + BgmPaths.root().absolutePath)
            player.stop()
            return
        }
        player.setTracks(tracks, BgmConfig.volumePercent / 100f)
        val cached = bookUrl?.takeIf { it.isNotBlank() }?.let {
            AiBgmHelper.loadCached(it, chapterIndex)
        }
        if (cached != null) {
            playTimelineTrack(cached)
        } else {
            player.startForChapter(chapterIndex)
            requestTimeline(segments)
        }
    }

    fun onChapterChanged(chapterIndex: Int, segments: List<String> = emptyList()) {
        if (!attached || !BgmConfig.enabled) return
        if (chapterIndex == this.chapterIndex) return
        this.chapterIndex = chapterIndex
        currentTrackName = null
        val cached = bookUrl?.takeIf { it.isNotBlank() }?.let {
            AiBgmHelper.loadCached(it, chapterIndex)
        }
        if (cached != null) {
            playTimelineTrack(cached)
        } else {
            player.startForChapter(chapterIndex)
            requestTimeline(segments)
        }
    }

    private fun playTimelineTrack(timeline: AiBgmHelper.Timeline) {
        val name = timeline.cues.firstOrNull()?.name
            ?.takeIf { it.isNotBlank() }
            ?: timeline.chapterTrack.takeIf { it.isNotBlank() }
        if (name == null) {
            player.startForChapter(chapterIndex)
            return
        }
        currentTrackName = name
        player.playTrackByName(name)
    }

    private fun requestTimeline(segments: List<String>) {
        val url = bookUrl ?: return
        if (!BgmConfig.aiMatch) return
        if (segments.isEmpty()) return
        if (aiJob?.isActive == true) return
        if (!AiBgmHelper.isAvailable()) return
        val index = chapterIndex
        aiJob = scope.launch {
            runCatching {
                AiBgmHelper.generate(url, index, segments)
            }.onSuccess { timeline ->
                if (!attached || index != chapterIndex) return@onSuccess
                playTimelineTrack(timeline)
            }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                AppLog.put("配乐编排失败，改用按章轮换", it)
            }
        }
    }

    fun pause() {
        if (attached) player.pause()
    }

    fun resume() {
        if (attached) player.resume()
    }

    fun detach() {
        if (!attached) return
        attached = false
        currentTrackName = null
        aiJob?.cancel()
        aiJob = null
        player.stop()
    }

    fun release() {
        detach()
        aiJob?.cancel()
        player.release()
        scope.cancel()
    }
}
