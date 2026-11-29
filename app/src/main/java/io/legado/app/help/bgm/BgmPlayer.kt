package io.legado.app.help.bgm

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.legado.app.constant.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * 背景音乐播放器。
 *
 * 所有 ExoPlayer 访问都收敛在主线程：media3 会在非主线程访问时直接抛
 * "Player is accessed on the wrong thread"，而调用方可能运行在 IO 线程。
 *
 * 曲目默认单曲循环，只在「换章」或「AI 分段编排要求换曲」时才切换；
 * 且受「单首最少时长」保护，避免配乐一直在换。
 */
class BgmPlayer(private val context: Context) {

    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var player: ExoPlayer? = null
    private var tracks: List<BgmTrack> = emptyList()
    private var trackIndex = 0
    private var baseVolume = 1f
    private var started = false
    private var released = false
    private var fadeJob: Job? = null
    private var lastTrackStartAt = 0L
    private var minTrackMs = 60_000L

    private fun ensurePlayer(): ExoPlayer? {
        if (released) return null
        player?.let { return it }
        val created = ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
            volume = 0f
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED && started) playNext()
                }

                override fun onPlayerError(error: PlaybackException) {
                    AppLog.put("背景音乐播放失败：" + error.errorCodeName, error)
                    if (started) playNext()
                }
            })
        }
        player = created
        return created
    }

    fun setMinTrackDuration(ms: Long) {
        mainScope.launch { minTrackMs = ms.coerceAtLeast(0L) }
    }

    fun setTracks(newTracks: List<BgmTrack>, volume: Float) {
        mainScope.launch {
            baseVolume = volume.coerceIn(0f, 1f)
            val usable = newTracks.filter { it.isUsable }
            if (usable == tracks) {
                applyVolume(animated = false)
                return@launch
            }
            tracks = usable
            trackIndex = 0
            if (tracks.isEmpty()) {
                stopInternal()
            } else if (started) {
                playCurrent(immediate = true)
            }
        }
    }

    /** 按章节推进配乐；目标曲目已在播放时只校准音量，绝不重头起播。 */
    fun startForChapter(chapterIndex: Int) {
        mainScope.launch {
            if (tracks.isEmpty()) return@launch
            val target = ((chapterIndex % tracks.size) + tracks.size) % tracks.size
            val exo = player
            if (started && target == trackIndex && exo != null && exo.isPlaying) {
                applyVolume(animated = false)
                return@launch
            }
            trackIndex = target
            started = true
            playCurrent(immediate = true)
        }
    }

    /** 按曲目名切换（AI 分段编排用）。 */
    fun playTrackByName(name: String) {
        mainScope.launch {
            val index = tracks.indexOfFirst { it.name == name }
            if (index < 0) return@launch
            val exo = player
            if (started && index == trackIndex && exo != null && exo.isPlaying) return@launch
            val playedMs = System.currentTimeMillis() - lastTrackStartAt
            if (started && exo != null && exo.isPlaying && playedMs < minTrackMs) return@launch
            trackIndex = index
            started = true
            playCurrent(immediate = true)
        }
    }

    fun pause() {
        mainScope.launch {
            if (!started) return@launch
            fadeTo(0f, FADE_OUT_MS) { ensurePlayer()?.pause() }
        }
    }

    fun resume() {
        mainScope.launch {
            if (!started || tracks.isEmpty()) return@launch
            val exo = ensurePlayer() ?: return@launch
            if (exo.playbackState == Player.STATE_IDLE) {
                playCurrent(immediate = false)
            } else {
                exo.play()
                applyVolume(animated = true)
            }
        }
    }

    fun stop() {
        mainScope.launch { stopInternal() }
    }

    fun release() {
        mainScope.launch {
            stopInternal()
            released = true
            runCatching { player?.release() }
            player = null
            tracks = emptyList()
        }
    }

    private fun stopInternal() {
        started = false
        fadeJob?.cancel()
        fadeJob = null
        runCatching {
            player?.pause()
            player?.clearMediaItems()
            player?.volume = 0f
        }
    }

    private fun playNext() {
        if (tracks.isEmpty()) return
        trackIndex = (trackIndex + 1) % tracks.size
        playCurrent(immediate = false)
    }

    private fun playCurrent(immediate: Boolean) {
        val track = tracks.getOrNull(trackIndex) ?: return
        val exo = ensurePlayer() ?: return
        val item = buildMediaItem(track) ?: run {
            AppLog.put("背景音乐不可用：" + track.name)
            if (tracks.size > 1) playNext()
            return
        }
        runCatching {
            exo.setMediaItem(item)
            exo.repeatMode = if (track.loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            exo.prepare()
            exo.play()
            lastTrackStartAt = System.currentTimeMillis()
            if (immediate) {
                applyVolume(animated = false)
            } else {
                exo.volume = 0f
                applyVolume(animated = true)
            }
        }.onFailure {
            AppLog.put("背景音乐起播失败：" + track.name, it)
            if (tracks.size > 1) playNext()
        }
    }

    private fun buildMediaItem(track: BgmTrack): MediaItem? {
        val path = track.filePath
        if (path.isBlank()) return null
        if (path.startsWith("http", true)) return MediaItem.fromUri(path)
        if (!File(path).isFile) return null
        return MediaItem.fromUri(File(path).toURI().toString())
    }

    private fun applyVolume(animated: Boolean) {
        val trackVolume = tracks.getOrNull(trackIndex)?.volume?.coerceIn(0f, 1f) ?: 1f
        val target = (baseVolume * trackVolume).coerceIn(0f, 1f)
        if (animated) fadeTo(target, FADE_MS) else {
            fadeJob?.cancel()
            ensurePlayer()?.volume = target
        }
    }

    private fun fadeTo(target: Float, durationMs: Long, onDone: (() -> Unit)? = null) {
        fadeJob?.cancel()
        val exo = ensurePlayer()
        if (exo == null) {
            onDone?.invoke()
            return
        }
        val from = exo.volume
        if (from == target) {
            onDone?.invoke()
            return
        }
        fadeJob = mainScope.launch {
            val steps = (durationMs / FADE_STEP_MS).coerceAtLeast(1)
            val total = steps.toFloat()
            var step = 1
            while (step <= steps.toInt()) {
                if (!isActive) return@launch
                delay(FADE_STEP_MS)
                ensurePlayer()?.volume = from + (target - from) * (step.toFloat() / total)
                step += 1
            }
            ensurePlayer()?.volume = target
            onDone?.invoke()
        }
    }

    private companion object {
        const val FADE_MS = 600L
        const val FADE_OUT_MS = 800L
        const val FADE_STEP_MS = 40L
    }
}
