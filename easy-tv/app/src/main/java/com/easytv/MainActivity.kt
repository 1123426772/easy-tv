package com.easytv

import android.os.Bundle
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.leanback.widget.HorizontalGridView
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
    private lateinit var adapter: ChannelAdapter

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
        }

        channelList = RecyclerView(this).apply {
            layoutParams = RecyclerView.LayoutParams(
                dp(260), ViewGroup.LayoutParams.MATCH_PARENT
            )
            layoutManager = LinearLayoutManager(this@MainActivity)
            setBackgroundColor(0xCC000000.toInt())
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
            val list = M3uParser.load()
            withContext(Dispatchers.Main) {
                channels = list
                adapter = ChannelAdapter(channels) { channel -> playChannel(channel) }
                channelList.adapter = adapter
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

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                channelList.visibility =
                    if (channelList.visibility == android.view.View.VISIBLE)
                        android.view.View.GONE
                    else android.view.View.VISIBLE
                return true
            }
            KeyEvent.KEYCODE_MENU -> {
                switchToNextSource()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER -> {
                channelList.visibility = android.view.View.VISIBLE
                return true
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