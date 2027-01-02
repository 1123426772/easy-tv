package com.easytv

import android.annotation.SuppressLint
import android.content.Context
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
import androidx.media3.common.Tracks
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
import org.json.JSONArray
import org.json.JSONObject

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
    private var currentAttemptUrl: String? = null
    private var playbackReady: Boolean = false
    private var firstFrameRendered: Boolean = false

    private val failedUrlsInCycle = mutableSetOf<String>()

    private val prefs by lazy {
        getSharedPreferences("easy_tv_last_source", Context.MODE_PRIVATE)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var watchdogRunnable: Runnable? = null
    private var bufferingRunnable: Runnable? = null
    private var autoHideUiRunnable: Runnable? = null

    private var sourceRefreshJob: Job? = null
    private var cacheRefreshJob: Job? = null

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

        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true
        )

        player.addListener(object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                tryConfirmPlaybackSuccess()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> {
                        playbackReady = true
                        cancelBufferingWatchdog()
                        tryConfirmPlaybackSuccess()
                    }
                    Player.STATE_BUFFERING -> {
                        if (playbackReady) {
                            startBufferingWatchdog()
                        }
                    }
                    Player.STATE_ENDED, Player.STATE_IDLE -> {
                        cancelBufferingWatchdog()
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    tryConfirmPlaybackSuccess()
                }
            }

            override fun onRenderedFirstFrame() {
                firstFrameRendered = true
                tryConfirmPlaybackSuccess()
            }

            override fun onPlayerError(error: PlaybackException) {
                cancelWatchdog()
                cancelBufferingWatchdog()
                handleAutoSourceFailure()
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
            isFocusable = true
            isFocusableInTouchMode = true
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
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
            isFocusable = true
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
            isFocusable = true
            isFocusableInTouchMode = true
        }

        setContentView(root)
        applyResizeMode()

        playerView.requestFocus()

        // 优先读取缓存，立即展示并播放，消除启动等待
        val cached = loadChannelsFromCache()
        if (!cached.isNullOrEmpty()) {
            applyChannelList(cached, playFirst = true)
        }

        // 后台静默刷新直播源，完成后更新缓存和列表
        startCacheRefresh()

        // 每 6 小时定时刷新
        startSourceRefreshLoop()
    }

    private fun applyChannelList(list: List<Channel>, playFirst: Boolean) {
        if (list.isEmpty()) return

        val previousChannelName = currentChannel?.name
        channels = list

        adapter = ChannelAdapter(channels) { channel, index ->
            playChannel(channel, index)
            hideAllUi()
        }
        channelList.adapter = adapter

        if (playFirst || currentChannel == null) {
            playChannel(channels.first(), 0)
        } else {
            val idx = channels.indexOfFirst { it.name == previousChannelName }
            if (idx >= 0) {
                adapter?.setSelectedIndex(idx)
                currentChannelIndex = idx
                currentChannel = channels[idx]
            } else {
                playChannel(channels.first(), 0)
            }
        }
    }

    private fun startCacheRefresh() {
        cacheRefreshJob?.cancel()
        cacheRefreshJob = CoroutineScope(Dispatchers.IO).launch {
            val fresh = M3uParser.loadAll()
            if (fresh.isNotEmpty()) {
                saveChannelsToCache(fresh)
                withContext(Dispatchers.Main) {
                    if (!isFinishing) {
                        applyChannelList(fresh, playFirst = currentChannel == null)
                    }
                }
            }
        }
    }

    private fun saveChannelsToCache(list: List<Channel>) {
        val arr = JSONArray()
        list.forEach { ch ->
            val obj = JSONObject()
            obj.put("name", ch.name)
            obj.put("group", ch.group)
            obj.put("urls", JSONArray(ch.urls))
            arr.put(obj)
        }
        prefs.edit().putString("cached_channels", arr.toString()).apply()
    }

    private fun loadChannelsFromCache(): List<Channel>? {
        val str = prefs.getString("cached_channels", null) ?: return null
        return try {
            val arr = JSONArray(str)
            val list = mutableListOf<Channel>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val urls = mutableListOf<String>()
                val urlArr = obj.getJSONArray("urls")
                for (j in 0 until urlArr.length()) {
                    urls.add(urlArr.getString(j))
                }
                list.add(Channel(obj.getString("name"), obj.getString("group"), urls))
            }
            list
        } catch (_: Exception) {
            null
        }
    }

    private fun hasSupportedAudio(): Boolean {
        return player.currentTracks.groups.any { group ->
            group.type == C.TRACK_TYPE_AUDIO && group.isSupported
        }
    }

    private fun hasSupportedVideo(): Boolean {
        return player.currentTracks.groups.any { group ->
            group.type == C.TRACK_TYPE_VIDEO && group.isSupported
        }
    }

    private fun tryConfirmPlaybackSuccess() {
        if (!playbackReady) return
        if (!firstFrameRendered) return
        if (!hasSupportedVideo()) return
        if (!hasSupportedAudio()) return

        confirmPlaybackSuccess()
    }

    private fun confirmPlaybackSuccess() {
        val channel = currentChannel ?: return
        val url = currentAttemptUrl ?: return

        cancelWatchdog()
        cancelBufferingWatchdog()

        prefs.edit().putString(channel.name, url).apply()
        failedUrlsInCycle.clear()
    }

    private fun startSourceRefreshLoop() {
        sourceRefreshJob?.cancel()
        sourceRefreshJob = CoroutineScope(Dispatchers.IO).launch {
            while (isActive) {
                delay(6 * 60 * 60 * 1000L)
                val list = M3uParser.loadAll()
                if (list.isNotEmpty()) {
                    saveChannelsToCache(list)
                    withContext(Dispatchers.Main) {
                        if (!isFinishing) {
                            applyChannelList(list, playFirst = false)
                        }
                    }
                }
            }
        }
    }

    private fun playChannel(channel: Channel, index: Int) {
        currentChannel = channel
        currentChannelIndex = index
        failedUrlsInCycle.clear()
        adapter?.setSelectedIndex(index)

        val savedUrl = prefs.getString(channel.name, null)
        val savedIndex = if (!savedUrl.isNullOrBlank()) {
            channel.urls.indexOf(savedUrl)
        } else {
            -1
        }

        currentUrlIndex = if (savedIndex >= 0) savedIndex else 0
        playUrl(channel.urls.getOrNull(currentUrlIndex))
    }

    private fun playUrl(url: String?) {
        cancelWatchdog()
        cancelBufferingWatchdog()

        playbackReady = false
        firstFrameRendered = false
        currentAttemptUrl = url

        if (url.isNullOrBlank()) {
            handleAutoSourceFailure()
            return
        }

        player.stop()
        player.clearMediaItems()
        player.setMediaItem(MediaItem.fromUri(url))
        player.prepare()
        player.playWhenReady = true

        val runnable = Runnable {
            if (isFinishing) return@Runnable

            val videoOk = firstFrameRendered && hasSupportedVideo()
            val audioOk = hasSupportedAudio()

            if (!playbackReady || !videoOk || !audioOk) {
                val msg = when {
                    !videoOk -> "3秒无画面，自动换源"
                    !audioOk -> "无声音，自动换源"
                    else -> "无法播放，自动换源"
                }
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                handleAutoSourceFailure()
            }
        }
        watchdogRunnable = runnable
        mainHandler.postDelayed(runnable, 3_000L)
    }

    private fun startBufferingWatchdog() {
        if (bufferingRunnable != null) return

        val r = Runnable {
            if (isFinishing) return@Runnable

            if (player.playbackState == Player.STATE_BUFFERING) {
                Toast.makeText(
                    this@MainActivity,
                    "卡顿3秒，自动换源",
                    Toast.LENGTH_SHORT
                ).show()
                handleAutoSourceFailure()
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

    private fun handleAutoSourceFailure() {
        val channel = currentChannel ?: return

        currentAttemptUrl?.takeIf { it.isNotBlank() }?.let {
            failedUrlsInCycle.add(it)
        }
        channel.urls.getOrNull(currentUrlIndex)?.let {
            failedUrlsInCycle.add(it)
        }

        val urls = channel.urls
        if (urls.isEmpty()) {
            failedUrlsInCycle.clear()
            switchChannel(1)
            return
        }

        var nextIndex = -1
        for (step in 1..urls.size) {
            val candidateIndex = (currentUrlIndex + step) % urls.size
            if (!failedUrlsInCycle.contains(urls[candidateIndex])) {
                nextIndex = candidateIndex
                break
            }
        }

        if (nextIndex != -1) {
            currentUrlIndex = nextIndex
            playUrl(urls[currentUrlIndex])
        } else {
            failedUrlsInCycle.clear()
            switchChannel(1)
        }
    }

    private fun switchToNextSource(auto: Boolean) {
        if (auto) {
            handleAutoSourceFailure()
            return
        }

        val channel = currentChannel ?: return
        if (channel.urls.isEmpty()) return

        currentUrlIndex = (currentUrlIndex + 1) % channel.urls.size
        failedUrlsInCycle.remove(channel.urls[currentUrlIndex])
        playUrl(channel.urls[currentUrlIndex])
        scheduleAutoHideUi()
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
            hideAllUi()
        } else {
            showChannelPanelAndFocus()
        }
    }

    private fun showChannelPanelAndFocus() {
        showTopBar()
        showChannelPanel()
        scheduleAutoHideUi()

        if (channels.isEmpty() || adapter == null) {
            channelList.requestFocus()
            return
        }

        val index = currentChannelIndex.coerceIn(0, channels.lastIndex)
        (channelList.layoutManager as? LinearLayoutManager)
            ?.scrollToPositionWithOffset(index, 0)

        channelList.post {
            if (isFinishing) return@post
            val vh = channelList.findViewHolderForAdapterPosition(index)
            if (vh != null) {
                vh.itemView.requestFocus()
            } else {
                channelList.postDelayed({
                    if (!isFinishing) {
                        val vh2 = channelList.findViewHolderForAdapterPosition(index)
                        if (vh2 != null) vh2.itemView.requestFocus()
                        else channelList.requestFocus()
                    }
                }, 80L)
            }
        }
    }

    private fun showChannelPanel() {
        channelList.visibility = View.VISIBLE
    }

    private fun hideChannelPanel() {
        channelList.visibility = View.GONE
    }

    private fun hideAllUi() {
        hideChannelPanel()
        hideTopBar()
        playerView.requestFocus()
    }

    private fun toggleTopBarAndList() {
        if (topBar.visibility == View.VISIBLE || channelList.visibility == View.VISIBLE) {
            hideAllUi()
        } else {
            showChannelPanelAndFocus()
        }
    }

    private fun scheduleAutoHideUi() {
        autoHideUiRunnable?.let { mainHandler.removeCallbacks(it) }
        autoHideUiRunnable = Runnable {
            if (!isFinishing) {
                hideAllUi()
            }
        }
        mainHandler.postDelayed(autoHideUiRunnable!!, 5_000L)
    }

    private fun showTopBar() {
        topBar.visibility = View.VISIBLE
    }

    private fun hideTopBar() {
        topBar.visibility = View.GONE
        autoHideUiRunnable?.let { mainHandler.removeCallbacks(it) }
        autoHideUiRunnable = null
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
        scheduleAutoHideUi()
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
            setOnFocusChangeListener { view, hasFocus ->
                view.setBackgroundColor(
                    if (hasFocus) Color.parseColor("#3A6EA5")
                    else Color.parseColor("#AA000000")
                )
            }
            setOnClickListener { onClick() }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val listFocused = channelList.visibility == View.VISIBLE && channelList.hasFocus()
            val topBarFocused = topBar.visibility == View.VISIBLE && topBar.hasFocus()

            if (topBarFocused) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        showChannelPanelAndFocus()
                        return true
                    }
                    KeyEvent.KEYCODE_BACK -> {
                        hideAllUi()
                        return true
                    }
                    else -> return super.dispatchKeyEvent(event)
                }
            }

            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (!listFocused) {
                        showChannelPanelAndFocus()
                        return true
                    }
                    return super.dispatchKeyEvent(event)
                }

                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_CHANNEL_UP -> {
                    if (listFocused) {
                        scheduleAutoHideUi()
                        return super.dispatchKeyEvent(event)
                    }
                    if (event.repeatCount == 0) {
                        switchChannel(-1)
                    }
                    return true
                }

                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    if (listFocused) {
                        scheduleAutoHideUi()
                        return super.dispatchKeyEvent(event)
                    }
                    if (event.repeatCount == 0) {
                        switchChannel(1)
                    }
                    return true
                }

                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (listFocused) {
                        hideAllUi()
                        return true
                    }
                    if (event.repeatCount == 0) {
                        switchToNextSource(auto = false)
                    }
                    return true
                }

                KeyEvent.KEYCODE_MENU -> {
                    if (listFocused) {
                        switchToNextSource(auto = false)
                    } else {
                        showChannelPanelAndFocus()
                    }
                    return true
                }

                KeyEvent.KEYCODE_INFO -> {
                    cycleResizeMode()
                    return true
                }

                KeyEvent.KEYCODE_BACK -> {
                    if (channelList.visibility == View.VISIBLE || topBar.visibility == View.VISIBLE) {
                        hideAllUi()
                        return true
                    }
                    return super.dispatchKeyEvent(event)
                }
            }
        }

        return super.dispatchKeyEvent(event)
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        if (currentFocus == null) {
            playerView.requestFocus()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
            if (currentFocus == null) {
                playerView.requestFocus()
            }
        }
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
        cacheRefreshJob?.cancel()
        cancelWatchdog()
        cancelBufferingWatchdog()
        hideTopBar()
        player.release()
        super.onDestroy()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
