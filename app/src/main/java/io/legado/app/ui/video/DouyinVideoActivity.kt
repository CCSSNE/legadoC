package io.legado.app.ui.video

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.help.http.getSourceClient
import io.legado.app.help.source.exploreKinds
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.dpToPx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 抖音模式：随机播放当前书源的视频。
 *
 * - 默认在书源全部分类内随机；可在顶部「分类」里手动选定一个分类，之后只在该分类内随机。
 * - 上下滑动切换视频，切到当前页自动播放。
 */
@OptIn(UnstableApi::class)
class DouyinVideoActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_SOURCE_URL = "sourceUrl"
        private const val EXTRA_SOURCE_NAME = "sourceName"

        fun start(context: Context, sourceUrl: String, sourceName: String?) {
            context.startActivity(
                Intent(context, DouyinVideoActivity::class.java).apply {
                    putExtra(EXTRA_SOURCE_URL, sourceUrl)
                    putExtra(EXTRA_SOURCE_NAME, sourceName)
                }
            )
        }
    }

    private lateinit var pager: ViewPager2
    private lateinit var sourceTitle: TextView
    private lateinit var categoryButton: TextView
    private lateinit var loading: ProgressBar
    private lateinit var statusText: TextView
    private var adapter: DouyinAdapter? = null

    private var source: BookSource? = null
    private var kinds: List<ExploreKind> = emptyList()
    private var selectedKind: ExploreKind? = null
    private val items = mutableListOf<SearchBook>()
    private var currentIndex = 0
    private var paused = false
    private var loadJob: Job? = null

    private data class ResolvedVideo(val url: String, val headers: Map<String, String>)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val sourceUrl = intent.getStringExtra(EXTRA_SOURCE_URL).orEmpty()
        initViews()
        if (sourceUrl.isBlank()) {
            finish()
            return
        }
        lifecycleScope.launch {
            showStatus("正在读取书源…")
            val src = withContext(Dispatchers.IO) {
                runCatching { appDb.bookSourceDao.getBookSource(sourceUrl) }.getOrNull()
            }
            if (src == null) {
                statusText.text = "未找到书源"
                Toast.makeText(this@DouyinVideoActivity, "未找到书源", Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }
            source = src
            sourceTitle.text = src.bookSourceName
            kinds = withContext(Dispatchers.IO) {
                runCatching { src.exploreKinds() }.getOrNull().orEmpty()
            }.filter { kind ->
                kind.type == ExploreKind.Type.url && !kind.url.isNullOrBlank() && kind.title.isNotBlank()
            }
            loadPlaylist()
        }
    }

    private fun initViews() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        pager = ViewPager2(this).apply {
            orientation = ViewPager2.ORIENTATION_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(pager)

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(10.dpToPx(), 12.dpToPx(), 12.dpToPx(), 0)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }
        val back = TextView(this).apply {
            text = "←"
            textSize = 22f
            setTextColor(Color.WHITE)
            setPadding(8.dpToPx(), 0, 12.dpToPx(), 0)
            setOnClickListener { finish() }
        }
        sourceTitle = TextView(this).apply {
            text = intent.getStringExtra(EXTRA_SOURCE_NAME).orEmpty()
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        categoryButton = TextView(this).apply {
            text = "分类：全部"
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(12.dpToPx(), 6.dpToPx(), 12.dpToPx(), 6.dpToPx())
            background = GradientDrawable().apply {
                cornerRadius = 16.dpToPx().toFloat()
                setColor(Color.argb(150, 0, 0, 0))
            }
            setOnClickListener { showCategoryDialog() }
        }
        topBar.addView(back)
        topBar.addView(sourceTitle)
        topBar.addView(categoryButton)
        root.addView(topBar)

        loading = ProgressBar(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            visibility = View.GONE
        }
        statusText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        root.addView(loading)
        root.addView(statusText)

        setContentView(root)
        adapter = DouyinAdapter()
        pager.adapter = adapter
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                currentIndex = position
                ensureMoreItems(position)
                pager.post { playPosition(position) }
            }
        })
    }

    private fun showStatus(text: String) {
        statusText.text = text
        statusText.visibility = View.VISIBLE
        loading.visibility = View.VISIBLE
    }

    private fun hideStatus() {
        loading.visibility = View.GONE
        statusText.visibility = View.GONE
    }

    private fun showCategoryDialog() {
        if (kinds.isEmpty()) {
            Toast.makeText(this, "该书源没有可用分类", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = arrayOf("全部类别") + kinds.map { it.title }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("选择分类")
            .setItems(labels) { _, which ->
                selectedKind = if (which == 0) null else kinds.getOrNull(which - 1)
                categoryButton.text = selectedKind?.let { "分类：${it.title}" } ?: "分类：全部"
                loadPlaylist()
            }
            .show()
    }

    private fun loadPlaylist() {
        val src = source ?: return
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            showStatus("正在加载视频…")
            releaseAllPages()
            val loaded = withContext(Dispatchers.IO) {
                val targetKinds = selectedKind?.let { listOf(it) } ?: kinds
                loadBooksForKinds(src, targetKinds)
            }
            if (!isActive) return@launch
            if (loaded.isEmpty()) {
                items.clear()
                adapter?.notifyDataSetChanged()
                showStatus("没有找到可播放的视频")
                return@launch
            }
            items.clear()
            items.addAll(loaded.shuffled())
            adapter?.notifyDataSetChanged()
            currentIndex = 0
            pager.setCurrentItem(0, false)
            hideStatus()
            pager.post { playPosition(0) }
        }
    }

    private suspend fun loadBooksForKinds(
        src: BookSource,
        targetKinds: List<ExploreKind>
    ): List<SearchBook> {
        if (targetKinds.isEmpty()) return emptyList()
        val semaphore = Semaphore(6)
        return coroutineScope {
            targetKinds.map { kind ->
                async {
                    semaphore.withPermit {
                        val url = kind.url.orEmpty()
                        if (url.isBlank()) {
                            emptyList()
                        } else {
                            withTimeoutOrNull(12_000) {
                                runCatching {
                                    WebBook.exploreBookAwait(src, url, 1)
                                }.getOrNull().orEmpty()
                            } ?: emptyList()
                        }
                    }
                }
            }.awaitAll().flatten().distinctBy { it.bookUrl }
        }
    }

    private fun ensureMoreItems(position: Int) {
        if (position < items.size - 3) return
        if (items.size >= 2000 || items.isEmpty()) return
        val more = items.toList().shuffled()
        items.addAll(more)
        adapter?.notifyItemRangeInserted(items.size - more.size, more.size)
    }

    private fun releaseAllPages() {
        val rv = pager.getChildAt(0) as? RecyclerView ?: return
        for (i in 0 until rv.childCount) {
            (rv.getChildViewHolder(rv.getChildAt(i)) as? PageHolder)?.release()
        }
    }

    private fun playPosition(position: Int) {
        if (position !in items.indices) return
        val rv = pager.getChildAt(0) as? RecyclerView ?: return
        for (i in 0 until rv.childCount) {
            val vh = rv.getChildViewHolder(rv.getChildAt(i)) as? PageHolder ?: continue
            if (vh.bindingAdapterPosition != position) {
                vh.player?.playWhenReady = false
                vh.player?.pause()
            }
        }
        val holder = rv.findViewHolderForAdapterPosition(position) as? PageHolder ?: return
        val item = items[position]
        if (holder.item?.bookUrl == item.bookUrl && holder.player != null) {
            holder.player?.playWhenReady = !paused
            return
        }
        holder.release()
        holder.item = item
        holder.title.text = item.name
        holder.loading.visibility = View.VISIBLE
        holder.error.visibility = View.GONE
        val src = source ?: return
        holder.resolveJob = lifecycleScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                runCatching { resolveVideo(src, item) }.getOrNull()
            }
            if (!isActive) return@launch
            if (resolved == null) {
                holder.loading.visibility = View.GONE
                holder.error.text = "解析失败，自动切换下一个"
                holder.error.visibility = View.VISIBLE
                pager.postDelayed({
                    if (!isFinishing && currentIndex == position && position + 1 < items.size) {
                        pager.setCurrentItem(position + 1, true)
                    }
                }, 900)
                return@launch
            }
            val exo = createPlayer(src, resolved)
            holder.player = exo
            holder.playerView.player = exo
            holder.startProgressUpdates(this@DouyinVideoActivity)
            exo.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    when (playbackState) {
                        Player.STATE_BUFFERING -> holder.loading.visibility = View.VISIBLE
                        Player.STATE_READY -> {
                            holder.loading.visibility = View.GONE
                            holder.error.visibility = View.GONE
                        }
                        Player.STATE_ENDED -> {
                            holder.loading.visibility = View.GONE
                            if (currentIndex == position && position + 1 < items.size) {
                                pager.setCurrentItem(position + 1, true)
                            }
                        }
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    holder.loading.visibility = View.GONE
                    holder.error.text = "播放失败，自动切换下一个：${error.message?.take(80) ?: "未知错误"}"
                    holder.error.visibility = View.VISIBLE
                    pager.postDelayed({
                        if (!isFinishing && currentIndex == position && position + 1 < items.size) {
                            pager.setCurrentItem(position + 1, true)
                        }
                    }, 900)
                }
            })
            exo.prepare()
            exo.playWhenReady = !paused
        }
    }

    private fun createPlayer(src: BookSource, resolved: ResolvedVideo): ExoPlayer {
        val client = getSourceClient(null, src).newBuilder()
            .callTimeout(0, TimeUnit.SECONDS)
            .build()
        val dataSourceFactory = OkHttpDataSource.Factory(client)
            .setDefaultRequestProperties(resolved.headers)
        val mediaSource = DefaultMediaSourceFactory(dataSourceFactory)
            .setLiveTargetOffsetMs(5000)
            .createMediaSource(MediaItem.fromUri(resolved.url))
        return ExoPlayer.Builder(this).build().apply {
            setMediaSource(mediaSource)
        }
    }

    /**
     * 解析一个书源视频的最终播放地址：
     * 拿目录 -> 取第一章（或随机一集）-> 正文规则出 media URL -> AnalyzeUrl 解析规则/请求头。
     */
    private suspend fun resolveVideo(src: BookSource, item: SearchBook): ResolvedVideo? {
        val book = item.toBook()
        if (book.origin.isBlank()) book.origin = src.bookSourceUrl
        if (book.tocUrl.isBlank()) book.tocUrl = book.bookUrl
        var chapters = WebBook.getChapterListAwait(src, book).getOrNull().orEmpty()
        if (chapters.isEmpty()) {
            runCatching { WebBook.getBookInfoAwait(src, book) }
            chapters = WebBook.getChapterListAwait(src, book).getOrNull().orEmpty()
        }
        val playable = chapters.filter { !it.isVolume }
        val chapter = playable.randomOrNull() ?: chapters.firstOrNull() ?: return null
        val content = WebBook.getContentAwait(src, book, chapter, needSave = false).trim()
        if (content.isEmpty()) return null
        val mediaUrl = if (content.startsWith("<")) {
            val file = File(cacheDir, "douyin_${item.bookUrl.hashCode()}.mpd")
            file.writeText(content)
            Uri.fromFile(file).toString()
        } else {
            content
        }
        val analyzeUrl = AnalyzeUrl(
            mUrl = mediaUrl,
            source = src,
            ruleData = book,
            chapter = chapter
        )
        val playUrl = analyzeUrl.url
        if (playUrl.isBlank()) return null
        return ResolvedVideo(playUrl, analyzeUrl.headerMap.toMap())
    }

    override fun onPause() {
        super.onPause()
        paused = true
        val rv = pager.getChildAt(0) as? RecyclerView ?: return
        for (i in 0 until rv.childCount) {
            (rv.getChildViewHolder(rv.getChildAt(i)) as? PageHolder)?.player?.pause()
        }
    }

    override fun onResume() {
        super.onResume()
        paused = false
        val rv = pager.getChildAt(0) as? RecyclerView ?: return
        (rv.findViewHolderForAdapterPosition(currentIndex) as? PageHolder)?.player?.playWhenReady = true
    }

    override fun onDestroy() {
        loadJob?.cancel()
        releaseAllPages()
        super.onDestroy()
    }

    private inner class DouyinAdapter : RecyclerView.Adapter<PageHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder {
            return PageHolder(parent, this@DouyinVideoActivity)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: PageHolder, position: Int) {
            val item = items[position]
            if (holder.item != null && holder.item?.bookUrl != item.bookUrl) {
                holder.release()
            }
            holder.item = item
            holder.title.text = item.name
            holder.loading.visibility = View.GONE
            holder.error.visibility = View.GONE
            if (position == currentIndex) {
                pager.post { playPosition(position) }
            }
        }

        override fun onViewRecycled(holder: PageHolder) {
            holder.release()
            super.onViewRecycled(holder)
        }
    }

    private class PageHolder(
        parent: ViewGroup,
        private val activity: DouyinVideoActivity
    ) : RecyclerView.ViewHolder(
        FrameLayout(parent.context).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
    ) {
        val playerView = PlayerView(parent.context).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            setShutterBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val title = TextView(parent.context).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding(16.dpToPx(), 8.dpToPx(), 16.dpToPx(), 8.dpToPx())
            background = GradientDrawable().apply {
                setColor(Color.argb(140, 0, 0, 0))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val currentTime = TextView(parent.context).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            text = "00:00"
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(42.dpToPx(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val seekBar = SeekBar(parent.context).apply {
            max = 1000
            progress = 0
            progressTintList = ColorStateList.valueOf(Color.WHITE)
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val totalTime = TextView(parent.context).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            text = "00:00"
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(42.dpToPx(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val controls = LinearLayout(parent.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12.dpToPx(), 4.dpToPx(), 12.dpToPx(), 8.dpToPx())
            background = GradientDrawable().apply {
                setColor(Color.argb(110, 0, 0, 0))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(currentTime)
            addView(seekBar)
            addView(totalTime)
        }
        val bottomPanel = LinearLayout(parent.context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
            // 进度条在视频名称上面，避免贴底不好点
            addView(controls)
            addView(title)
        }
        val loading = ProgressBar(parent.context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            visibility = View.GONE
        }
        val error = TextView(parent.context).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(24.dpToPx(), 0, 24.dpToPx(), 0)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            visibility = View.GONE
        }
        var player: ExoPlayer? = null
        var resolveJob: Job? = null
        var progressJob: Job? = null
        var item: SearchBook? = null
        private var seeking = false

        init {
            val root = itemView as FrameLayout
            root.addView(playerView)
            root.addView(bottomPanel)
            root.addView(loading)
            root.addView(error)
            root.setOnClickListener {
                val p = player ?: return@setOnClickListener
                if (p.isPlaying) {
                    p.pause()
                } else {
                    p.playWhenReady = true
                }
            }
            seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) = Unit
                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    seeking = true
                }
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    seeking = false
                    val p = player ?: return
                    val duration = p.duration
                    if (duration > 0 && p.isCurrentMediaItemSeekable) {
                        p.seekTo((seekBar?.progress ?: 0) * duration / 1000)
                    }
                }
            })
        }

        fun startProgressUpdates(activity: DouyinVideoActivity) {
            progressJob?.cancel()
            progressJob = activity.lifecycleScope.launch {
                while (isActive) {
                    val p = player ?: break
                    val duration = p.duration
                    val position = p.currentPosition.coerceAtLeast(0L)
                    if (duration > 0) {
                        if (!seeking) {
                            seekBar.progress = (position * 1000 / duration).toInt().coerceIn(0, 1000)
                        }
                        totalTime.text = formatTime(duration)
                    } else {
                        if (!seeking) seekBar.progress = 0
                        totalTime.text = "直播"
                    }
                    currentTime.text = formatTime(position)
                    delay(300)
                }
            }
        }

        private fun formatTime(ms: Long): String {
            val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return if (hours > 0) {
                String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
            }
        }

        fun release() {
            progressJob?.cancel()
            progressJob = null
            resolveJob?.cancel()
            resolveJob = null
            player?.release()
            player = null
            playerView.player = null
            item = null
            seeking = false
            seekBar.progress = 0
            currentTime.text = "00:00"
            totalTime.text = "00:00"
        }
    }
}
