package com.easytv

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var channelList: RecyclerView
    private lateinit var resizeBtn: TextView
    private lateinit var sourceBtn: TextView
    private lateinit var listBtn: TextView
    private lateinit var topBar: LinearLayout

    private var adapter: ChannelAdapter? = null
    private var channels: List<Channel> = emptyList()

    private var currentChannel: Channel? = null
    private var currentChannelIndex: Int = -1
    private var currentUrlIndex: Int = 0
    private var playbackReady: Boolean = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var watchdogRunnable: Runnable? = null
    private var bufferingRunnable: Runnable? = null
    private var autoHideTopBarRunnable: Runnable? = null

    private var sourceRefreshJob: Job? = null

    private val resizeModes = listOf(
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "裁剪铺满",
        AspectRatioFrameLayout.RESIZE_MODE_FILL to "拉伸铺满",
        AspectRatioFrameLayout.RESIZE_MODE_FIT to "完整比例"
    )
    private var resizeModeIndex = 0

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val trackSelector = DefaultTrackSelector(this).apply {
            parameters = buildUponParameters()
                .setAllowAudioNonSeamlessAdaptiveness(true)
                .setTunnelingEnabled(false)
                .build()
        }

        player = ExoPlayer.Builder(this)
            .setTrackSelector(trackSelector)
            .build()

        // 修复：Media3 的常量位于 C 类中，而不是 AudioAttributes
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true
        )

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    playbackReady = true
                    cancelWatchdog()
                    cancelBufferingWatchdog()
                }
                if (playbackState == Player.STATE_BUFFERING) {
                    startBufferingWatchdog()
                } else {
                    cancelBufferingWatchdog()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    playbackReady = true
                    cancelWatchdog()
                    cancelBufferingWatchdog()
                }
            }

            override fun onRenderedFirstFrame() {
                playbackReady = true
                cancelWatchdog()
                cancelBufferingWatchdog()
            }

            override fun onPlayerError(error: PlaybackException) {
                cancelWatchdog()
                cancelBufferingWatchdog()
                switchToNextSource(auto = true)
            }
        })

        playerView = PlayerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            player = this@MainActivity.player
            useController = false
            setShutterBackgroundColor(Color.BLACK)
            setBackgroundColor(Color.BLACK)
            setPadding(0, 0, 0, 0)
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        }

        val gestureDetector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    toggleTopBarAndList()
                    return true
                }

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    cycleResizeMode()
                    return true
                }
            }
        )

        playerView.setOnTouchListener { _, event ->
            gestureDetector.onTouchEvent(event)
            true
        }

        channelList = RecyclerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                dp(230),
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                gravity = Gravity.START
            }
            layoutManager = LinearLayoutManager(this@MainActivity)
            setBackgroundColor(Color.parseColor("#CC000000"))
            visibility = View.GONE
        }

        resizeBtn = createOverlayButton("比例: 裁剪铺满") {
            cycleResizeMode()
        }

        sourceBtn = createOverlayButton("换源") {
            switchToNextSource(auto = false)
        }

        listBtn = createOverlayButton("列表") {
            toggleChannelPanel()
        }

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = dp(12)
                marginEnd = dp(12)
            }
            addView(resizeBtn)
            addView(sourceBtn)
            addView(listBtn)
            visibility = View.GONE
        }

        val root = FrameLayout(this).apply {
            addView(playerView)
            addView(channelList)
            addView(topBar)
        }

        setContentView(root)
        applyResizeMode()

        loadChannels()
        startSourceRefreshLoop()
    }

    private fun loadChannels() {
        CoroutineScope(Dispatchers.IO).launch {
            val list = M3uParser.loadAll()
            withContext(Dispatchers.Main) {
                channels = list
                if (channels.isEmpty()) {
                    Toast.makeText(
                        this@MainActivity,
                        "直播源加载失败，请检查网络",
                        Toast.LENGTH_LONG
                    ).show()
                    return@withContext
                }

                adapter = ChannelAdapter(channels) { channel, index ->
                    playChannel(channel, index)
                    hideChannelPanel()
                    hideTopBar()
                }
                channelList.adapter = adapter

                playChannel(channels.first(), 0)
            }
        }
    }

    private fun startSourceRefreshLoop() {
        sourceRefreshJob?.cancel()
        sourceRefreshJob = CoroutineScope(Dispatchers.IO).launch {
            while (isActive) {
                delay(6 * 60 * 60 * 1000L)
                val list = M3uParser.loadAll()
                if (list.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        channels = list
                        adapter = ChannelAdapter(channels) { channel, index ->
                            playChannel(channel, index)
                            hideChannelPanel()
                            hideTopBar()
                        }
                        channelList.adapter = adapter
                    }
                }
            }
        }
    }

    private fun playChannel(channel: Channel, index: Int) {
        currentChannel = channel
        currentChannelIndex = index
        currentUrlIndex = 0
        adapter?.setSelectedIndex(index)
        playUrl(channel.urls.firstOrNull())
    }

    private fun playUrl(url: String?) {
        cancelWatchdog()
        cancelBufferingWatchdog()
        playbackReady = false

        if (url.isNullOrBlank()) {
            switchToNextSource(auto = true)
            return
        }

        player.stop()
        player.clearMediaItems()
        player.setMediaItem(MediaItem.fromUri(url))
        player.prepare()
        player.playWhenReady = true

        val runnable = Runnable {
            if (!playbackReady) {
                Toast.makeText(
                    this@MainActivity,
                    "3秒未播放，自动换源",
                    Toast.LENGTH_SHORT
                ).show()
                switchToNextSource(auto = true)
            }
        }
        watchdogRunnable = runnable
        mainHandler.postDelayed(runnable, 3_000L)
    }

    private fun startBufferingWatchdog() {
        if (bufferingRunnable != null) return
        val r = Runnable {
            if (player.playbackState == Player.STATE_BUFFERING) {
                Toast.makeText(
                    this@MainActivity,
                    "卡顿3秒，自动换源",
                    Toast.LENGTH_SHORT
                ).show()
                switchToNextSource(auto = true)
            }
        }
        bufferingRunnable = r
        mainHandler.postDelayed(r, 3_000L)
    }

    private fun cancelBufferingWatchdog() {
        bufferingRunnable?.let { mainHandler.removeCallbacks(it) }
        bufferingRunnable = null
    }

    private fun cancelWatchdog() {
        watchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        watchdogRunnable = null
    }

    private fun switchToNextSource(auto: Boolean) {
        val channel = currentChannel ?: return

        if (channel.urls.isEmpty()) {
            switchChannel(1)
            return
        }

        if (currentUrlIndex + 1 < channel.urls.size) {
            currentUrlIndex++
            playUrl(channel.urls[currentUrlIndex])
        } else {
            if (auto) {
                switchChannel(1)
            } else {
                currentUrlIndex = 0
                playUrl(channel.urls[currentUrlIndex])
            }
        }
    }

    private fun switchChannel(offset: Int) {
        if (channels.isEmpty()) return

        val nextIndex = if (currentChannelIndex < 0) {
            if (offset >= 0) 0 else channels.lastIndex
        } else {
            (currentChannelIndex + offset + channels.size) % channels.size
        }

        playChannel(channels[nextIndex], nextIndex)
    }

    private fun toggleChannelPanel() {
        if (channelList.visibility == View.VISIBLE) {
            hideChannelPanel()
        } else {
            showChannelPanel()
        }
    }

    private fun showChannelPanel() {
        channelList.visibility = View.VISIBLE
    }

    private fun hideChannelPanel() {
        channelList.visibility = View.GONE
    }

    private fun toggleTopBarAndList() {
        if (topBar.visibility == View.VISIBLE) {
            hideTopBar()
            hideChannelPanel()
        } else {
            showTopBar()
            showChannelPanel()
            scheduleAutoHideTopBar()
        }
    }

    private fun scheduleAutoHideTopBar() {
        autoHideTopBarRunnable?.let { mainHandler.removeCallbacks(it) }
        autoHideTopBarRunnable = Runnable {
            if (!isFinishing) {
                hideTopBar()
                hideChannelPanel()
            }
        }
        mainHandler.postDelayed(autoHideTopBarRunnable!!, 5_000L)
    }

    private fun showTopBar() {
        topBar.visibility = View.VISIBLE
    }

    private fun hideTopBar() {
        topBar.visibility = View.GONE
        autoHideTopBarRunnable?.let { mainHandler.removeCallbacks(it) }
        autoHideTopBarRunnable = null
    }

    private fun applyResizeMode() {
        val (mode, label) = resizeModes[resizeModeIndex]
        playerView.resizeMode = mode
        resizeBtn.text = "比例: $label"
    }

    private fun cycleResizeMode() {
        resizeModeIndex = (resizeModeIndex + 1) % resizeModes.size
        applyResizeMode()
        Toast.makeText(
            this,
            "播放比例: ${resizeModes[resizeModeIndex].second}",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun createOverlayButton(text: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#AA000000"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(8)
            }
            setOnClickListener { onClick() }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP -> {
                switchChannel(1)
                return true
            }

            KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                switchChannel(-1)
                return true
            }

            KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_INFO -> {
                switchToNextSource(auto = false)
                return true
            }
        }

        return super.onKeyDown(keyCode, event)
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
    }

    override fun onDestroy() {
        sourceRefreshJob?.cancel()
        cancelWatchdog()
        cancelBufferingWatchdog()
        hideTopBar()
        player.release()
        super.onDestroy()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
