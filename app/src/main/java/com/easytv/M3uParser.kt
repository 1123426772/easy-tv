package com.easytv

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class Channel(
    val name: String,
    val group: String,
    val urls: MutableList<String> = mutableListOf()
)

object M3uParser {

    // 默认使用 amygoTV/MyTV 的自动更新源
    const val DEFAULT_URL =
        "https://gcore.jsdelivr.net/gh/amygoTV/MyTV@master/TVLives_v2.m3u"

    private val client = OkHttpClient()

    fun load(url: String = DEFAULT_URL): List<Channel> {
        val request = Request.Builder().url(url).build()
        val body = client.newCall(request).execute().body?.string() ?: return emptyList()
        return parse(body)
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
                    if (lastChannel.urls.size < 6 && !lastChannel.urls.contains(line)) {
                        lastChannel.urls.add(line)
                    }
                }
            }
        }
        return map.values.toList()
    }

    private fun extractGroup(extinf: String): String {
        val regex = Regex("group-title=\"([^\"]*)\"")
        return regex.find(extinf)?.groupValues?.getOrNull(1).orEmpty().ifBlank { "未分组" }
    }
}