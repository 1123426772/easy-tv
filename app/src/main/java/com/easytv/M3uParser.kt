package com.easytv

import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class Channel(
    val name: String,
    val group: String,
    val urls: MutableList<String> = mutableListOf()
)

object M3uParser {

    private val sources = listOf(
        "https://gcore.jsdelivr.net/gh/amygoTV/MyTV@master/TVLives_v2.m3u",
        "https://raw.githubusercontent.com/best-fan/iptv-sources/master/cn_all_status.m3u8",
        "https://raw.githubusercontent.com/imDazui/Tvlist-awesome-m3u-m3u8/master/m3u/移动IPV6IPTV直播源.m3u"
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun loadWithFallback(): List<Channel> {
        for (url in sources) {
            val list = load(url)
            if (list.isNotEmpty()) {
                return list
            }
        }
        return emptyList()
    }

    private fun load(url: String): List<Channel> {
        return try {
            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return emptyList()
                val body = response.body?.string() ?: return emptyList()
                parse(body)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parse(content: String): List<Channel> {
        val map = linkedMapOf<String, Channel>()

        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()

            when {
                line.startsWith("#EXTINF") -> {
                    val name = line.substringAfter(",").trim()
                    val group = extractGroup(line)
                    if (name.isNotEmpty()) {
                        map.putIfAbsent(name, Channel(name, group))
                    }
                }

                line.isNotEmpty() && !line.startsWith("#") -> {
                    val lastChannel = map.values.lastOrNull() ?: return@forEach
                    if (lastChannel.urls.size < 8 && !lastChannel.urls.contains(line)) {
                        lastChannel.urls.add(line)
                    }
                }
            }
        }

        return map.values.filter { it.urls.isNotEmpty() }.toList()
    }

    private fun extractGroup(extinf: String): String {
        val regex = Regex("group-title=\"([^\"]*)\"")
        return regex.find(extinf)?.groupValues?.getOrNull(1)
            .orEmpty()
            .ifBlank { "未分组" }
    }
}
