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

    // 只加载央视/卫视 + 高清/4K 订阅源
    private val sources = listOf(
        "https://raw.githubusercontent.com/zxb7500644/tv-source/main/output/cctv.m3u",
        "https://raw.githubusercontent.com/zxb7500644/tv-source/main/output/satellite.m3u",
        "https://raw.githubusercontent.com/zxb7500644/tv-source/main/output/4k.m3u",
        "https://raw.githubusercontent.com/zxb7500644/tv-source/main/output/1080p.m3u",
        "https://raw.githubusercontent.com/best-fan/iptv-sources/master/cn_cctv.m3u8",
        "https://raw.githubusercontent.com/best-fan/iptv-sources/master/cn_province.m3u8"
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    // 央视正则
    private val cctvPatterns = listOf(
        Regex("CCTV\\d+\\+?", RegexOption.IGNORE_CASE),
        Regex("CCTV-?\\d+", RegexOption.IGNORE_CASE),
        Regex("CGTN", RegexOption.IGNORE_CASE),
        Regex("CCTV4K|CCTV8K", RegexOption.IGNORE_CASE)
    )

    // 省级卫视白名单
    private val satelliteNames = setOf(
        "北京卫视", "上海东方卫视", "湖南卫视", "浙江卫视", "江苏卫视",
        "广东卫视", "深圳卫视", "安徽卫视", "山东卫视", "天津卫视",
        "四川卫视", "湖北卫视", "河南卫视", "河北卫视", "福建东南卫视",
        "江西卫视", "辽宁卫视", "黑龙江卫视", "吉林卫视", "山西卫视",
        "陕西卫视", "甘肃卫视", "宁夏卫视", "青海卫视", "云南卫视",
        "贵州卫视", "广西卫视", "海南卫视", "内蒙古卫视", "新疆卫视",
        "西藏卫视", "重庆卫视", "东南卫视", "厦门卫视", "兵团卫视"
    )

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
                    if (name.isEmpty()) return@forEach
                    if (!isAllowedChannel(name)) return@forEach

                    val group = extractGroup(line)
                    map.putIfAbsent(name, Channel(name, group))
                }

                line.isNotEmpty() && !line.startsWith("#") -> {
                    if (!line.startsWith("http://") && !line.startsWith("https://")) {
                        return@forEach
                    }
                    val lastChannel = map.values.lastOrNull() ?: return@forEach
                    if (lastChannel.urls.size < 10 && !lastChannel.urls.contains(line)) {
                        lastChannel.urls.add(line)
                    }
                }
            }
        }

        return map.values.filter { it.urls.isNotEmpty() }.toList()
    }

    private fun isAllowedChannel(name: String): Boolean {
        val n = name.trim()
        if (satelliteNames.any { n.contains(it) }) return true
        return cctvPatterns.any { it.containsMatchIn(n) }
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
                    if (target.urls.size < 10 && !target.urls.contains(url)) {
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
        if (cctv != null) return "CCTV${cctv.groupValues[1]}"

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
