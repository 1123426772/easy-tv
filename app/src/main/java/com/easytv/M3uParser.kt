package com.easytv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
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
        "https://fastly.jsdelivr.net/gh/amygoTV/MyTV@master/TVLives_v2.m3u",
        "https://raw.githubusercontent.com/best-fan/iptv-sources/master/cn_all_status.m3u8",
        "https://raw.githubusercontent.com/best-fan/iptv-sources/master/cn_all.m3u8",
        "https://raw.githubusercontent.com/ssili126/tv/main/itvlist.m3u",
        "https://raw.githubusercontent.com/imDazui/Tvlist-awesome-m3u-m3u8/master/m3u/移动IPV6IPTV直播源.m3u"
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    suspend fun loadAll(): List<Channel> = coroutineScope {
        val lists = sources.map { url ->
            async(Dispatchers.IO) {
                withTimeoutOrNull(12_000L) { load(url) } ?: emptyList()
            }
        }.awaitAll()

        mergeChannels(lists)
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
                    if (!line.startsWith("http://") && !line.startsWith("https://")) {
                        return@forEach
                    }
                    val lastChannel = map.values.lastOrNull() ?: return@forEach
                    if (lastChannel.urls.size < 12 && !lastChannel.urls.contains(line)) {
                        lastChannel.urls.add(line)
                    }
                }
            }
        }

        return map.values.filter { it.urls.isNotEmpty() }.toList()
    }

    private fun mergeChannels(lists: List<List<Channel>>): List<Channel> {
        val merged = linkedMapOf<String, Channel>()

        lists.forEach { list ->
            list.forEach { channel ->
                if (channel.name.isBlank() || channel.urls.isEmpty()) return@forEach

                val key = normalizeKey(channel.name)
                val target = merged.getOrPut(key) {
                    Channel(channel.name, channel.group)
                }

                channel.urls.forEach { url ->
                    if (target.urls.size < 12 && !target.urls.contains(url)) {
                        target.urls.add(url)
                    }
                }
            }
        }

        return merged.values.filter { it.urls.isNotEmpty() }.toList()
    }

    private fun normalizeKey(name: String): String {
        var s = name.trim().uppercase()
        s = s.replace(" ", "").replace("-", "").replace("_", "")

        val cctv = Regex("CCTV(\\d+\\+?)").find(s)
        if (cctv != null) {
            return "CCTV${cctv.groupValues[1]}"
        }

        val qualityTags = listOf(
            "4K", "8K", "FHD", "HD", "SD",
            "超清", "高清", "标清", "蓝光",
            "IPV6", "[IPV6]", "(IPV6)", "备用", "测试"
        )

        for (tag in qualityTags) {
            s = s.replace(tag, "")
        }

        s = s.replace(Regex("[\\[\\]()（）【】]"), "")
        return s.ifBlank { name.trim() }
    }

    private fun extractGroup(extinf: String): String {
        val regex = Regex("group-title=\"([^\"]*)\"")
        return regex.find(extinf)?.groupValues?.getOrNull(1)
            .orEmpty()
            .ifBlank { "未分组" }
    }
}
