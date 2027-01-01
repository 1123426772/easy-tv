package com.easytv

import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var channelList: RecyclerView

    private var channels: List<Channel> = emptyList()
    private var currentChannel: Channel? = null
    private var currentUrlIndex = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        player = ExoPlayer.Builder(this).build()

        playerView = PlayerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            player = this@MainActivity.player
            useController = false
        }

        channelList = RecyclerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                dp(280),
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            layoutManager = LinearLayoutManager(this@MainActivity)
            setBackgroundColor(Color.parseColor("#CC000000"))
            isFocusable = true
            requestFocus()
        }

        val root = FrameLayout(this).apply {
            addView(playerView)
            addView(channelList)
        }
        setContentView(root)

        loadChannels()
    }

    private fun loadChannels() {
        CoroutineScope(Dispatchers.IO).launch {
            val list = M3uParser.loadWithFallback()
            withContext(Dispatchers.Main) {
                channels = list
                channelList.adapter = ChannelAdapter(channels) { channel ->
                    playChannel(channel)
                    hideChannelList()
                }
                channels.firstOrNull()?.let { playChannel(it) }
            }
        }
    }

    private fun playChannel(channel: Channel) {
        currentChannel = channel
        currentUrlIndex = 0
        playUrl(channel.urls.firstOrNull())
    }

    private fun playUrl(url: String?) {
        if (url.isNullOrBlank()) return
        player.setMediaItem(MediaItem.fromUri(url))
        player.prepare()
        player.playWhenReady = true
    }

    private fun switchToNextSource() {
        val channel = currentChannel ?: return
        if (channel.urls.size <= 1) return

        currentUrlIndex = (currentUrlIndex + 1) % channel.urls.size
        playUrl(channel.urls[currentUrlIndex])
    }

    private fun switchChannel(offset: Int) {
        if (channels.isEmpty()) return

        val currentIndex = channels.indexOfFirst { it.name == currentChannel?.name }
        val nextIndex = if (currentIndex < 0) {
            if (offset >= 0) 0 else channels.lastIndex
        } else {
            (currentIndex + offset + channels.size) % channels.size
        }

        playChannel(channels[nextIndex])
    }

    private fun showChannelList() {
        channelList.visibility = View.VISIBLE
        channelList.requestFocus()
    }

    private fun hideChannelList() {
        channelList.visibility = View.GONE
        playerView.requestFocus()
    }

    private fun toggleChannelList() {
        if (channelList.visibility == View.VISIBLE) {
            hideChannelList()
        } else {
            showChannelList()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_MENU -> {
                toggleChannelList()
                return true
            }

            KeyEvent.KEYCODE_CHANNEL_UP -> {
                switchChannel(1)
                return true
            }

            KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                switchChannel(-1)
                return true
            }

            KeyEvent.KEYCODE_INFO -> {
                switchToNextSource()
                return true
            }

            KeyEvent.KEYCODE_BACK -> {
                if (channelList.visibility == View.VISIBLE) {
                    hideChannelList()
                    return true
                }
            }
        }

        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
