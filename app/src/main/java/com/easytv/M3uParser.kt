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

    private data class RawItem(
        val channelName: String,
        val group: String,
        val url: String,
        val score: Int
    )

    private val sources = listOf(
        // 央视
        "https://gcore.jsdelivr.net/gh/zxb7500644/tv-source@main/output/cctv.m3u",
        "https://fastly.jsdelivr.net/gh/zxb7500644/tv-source@main/output/cctv.m3u",
        "https://gh-proxy.org/https://raw.githubusercontent.com/zxb7500644/tv-source/main/output/cctv.m3u",

        // 卫视
        "https://gcore.jsdelivr.net/gh/zxb7500644/tv-source@main/output/satellite.m3u",
        "https://fastly.jsdelivr.net/gh/zxb7500644/tv-source@main/output/satellite.m3u",
        "https://gh-proxy.org/https://raw.githubusercontent.com/zxb7500644/tv-source/main/output/satellite.m3u",

        // 4K
        "https://gcore.jsdelivr.net/gh/zxb7500644/tv-source@main/output/4k.m3u",
        "https://fastly.jsdelivr.net/gh/zxb7500644/tv-source@main/output/4k.m3u",

        // 1080P
        "https://gcore.jsdelivr.net/gh/zxb7500644/tv-source@main/output/1080p.m3u",
        "https://fastly.jsdelivr.net/gh/zxb7500644/tv-source@main/output/1080p.m3u",

        // best-fan 央视/卫视补充
        "https://gcore.jsdelivr.net/gh/best-fan/iptv-sources@master/cn_cctv.m3u8",
        "https://fastly.jsdelivr.net/gh/best-fan/iptv-sources@master/cn_cctv.m3u8",
        "https://gh-proxy.org/https://raw.githubusercontent.com/best-fan/iptv-sources/master/cn_cctv.m3u8",

        "https://gcore.jsdelivr.net/gh/best-fan/iptv-sources@master/cn_province.m3u8",
        "https://fastly.jsdelivr.net/gh/best-fan/iptv-sources@master/cn_province.m3u8",
        "https://gh-proxy.org/https://raw.githubusercontent.com/best-fan/iptv-sources/master/cn_province.m3u8",

        // IPv6 / 4K
        "https://live.zbds.top/tv/iptv6.m3u",
        "https://gh-proxy.org/https://raw.githubusercontent.com/zzgpy1/ipv6-iptv/main/iptv6.m3u",

        // 潮汕订阅（每日自动重测，用于发现新的 HTTP 线路）
        "https://raw.githubusercontent.com/a1461750564/chaoshan-tv-sources/main/builtin_iptv.txt",
        "https://cdn.jsdelivr.net/gh/a1461750564/chaoshan-tv-sources@main/builtin_iptv.txt",

        // 广东 IPTV 补充
        "https://cdn.jsdelivr.net/gh/SMXCXLM/Guangdong-IPTV@main/province/alive.m3u",
        "https://raw.githubusercontent.com/SMXCXLM/Guangdong-IPTV/main/province/alive.m3u"
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    // ===== 潮汕频道硬编码直连源（扩充版） =====
    private val chaoshanHardcodedUrls: Map<String, List<String>> = mapOf(
        "潮州综合" to listOf(
            // iptv-org 公开索引（HLS，较稳定）
            "http://113.64.146.48:1688/hls/3/index.m3u8",
            // 恩山论坛 tsfile 线路
            "http://www.zzlag.top:9087/tsfile/live/1066_1.m3u8?key=txiptv",
            // 潮州官方 CDN
            "http://vod-zjst-time.sobeylive.com/czbtv2019/czzhpd.m3u8",
            "http://time-vod-qhlive.sobeylive.com/czbtv2019/czzhpd.m3u8",
            // biaozhun114 代理
            "http://biaozhun114.com/tv/iptv2.php?id=1",
            // 120.86.230.81 线路（潮州/汕头/揭阳综合池）
            "http://120.86.230.81:9003/hls/1/index.m3u8"
        ),
        "潮州公共" to listOf(
            "http://113.64.146.48:1688/hls/4/index.m3u8",
            "http://www.zzlag.top:9087/tsfile/live/1009_1.m3u8?key=txiptv",
            "http://vod-zjst-time.sobeylive.com/czbtv2019/czggpd.m3u8",
            "http://biaozhun114.com/tv/iptv2.php?id=2"
        ),
        "潮州民生" to listOf(
            "http://120.86.230.81:9003/hls/2/index.m3u8",
            "http://27.41.247.251:9003/hls/47/index.m3u8",
            // 广东电信组播 HTTP 代理
            "http://gddx.zubo.cc.cd:8888/rtp/239.253.43.75:5146"
        ),
        "汕头综合" to listOf(
            // 汕头官方 CDN（HLS）
            "https://sttv-tsl.cutv.com/lKGXIQa/23sl5G0.m3u8",
            // 汕头综合高清 HLS
            "http://211.97.63.3:801/hls/81/index.m3u8",
            // 120.86.230.81 线路
            "http://120.86.230.81:9003/hls/3/index.m3u8",
            // 113.117.74.47 揭阳电信池（含汕头台）
            "http://113.117.74.47:8081/hls/24/index.m3u8"
        ),
        "汕头生活" to listOf(
            "http://119.140.58.190:9901/hls/5/index.m3u8",
            "http://113.117.74.47:8081/hls/24/index.m3u8"
        ),
        "揭阳综合" to listOf(
            "http://119.140.58.190:9901/hls/2/index.m3u8",
            "http://113.117.74.47:8081/hls/21/index.m3u8",
            "http://120.86.230.81:9003/hls/10/index.m3u8"
        ),
        "揭阳生活" to listOf(
            "http://119.140.58.190:9901/hls/1/index.m3u8",
            "http://113.117.74.47:8081/hls/22/index.m3u8" // 揭阳公共
        ),
        "普宁台" to listOf(
            "http://120.86.230.81:9003/hls/5/index.m3u8",
            "http://113.117.74.47:8081/hls/19/index.m3u8" // 同池普宁
        ),
        "揭西台" to listOf(
            "http://120.86.230.81:9003/hls/6/index.m3u8",
            "http://113.117.74.47:8081/hls/19/index.m3u8", // 揭西台
            "http://113.117.74.47:8081/hls/39/index.m3u8"  // 揭西高清
        )
    )

    // 卫视别名
    private val satelliteAliases = linkedMapOf(
        "上海东方卫视" to "东方卫视", "上海卫视" to "东方卫视", "东方卫视" to "东方卫视",
        "福建东南卫视" to "东南卫视", "东南卫视" to "东南卫视",
        "北京卫视" to "北京卫视", "湖南卫视" to "湖南卫视", "浙江卫视" to "浙江卫视",
        "江苏卫视" to "江苏卫视", "广东卫视" to "广东卫视", "深圳卫视" to "深圳卫视",
        "安徽卫视" to "安徽卫视", "山东卫视" to "山东卫视", "天津卫视" to "天津卫视",
        "四川卫视" to "四川卫视", "湖北卫视" to "湖北卫视", "河南卫视" to "河南卫视",
        "河北卫视" to "河北卫视", "江西卫视" to "江西卫视", "辽宁卫视" to "辽宁卫视",
        "黑龙江卫视" to "黑龙江卫视", "吉林卫视" to "吉林卫视", "山西卫视" to "山西卫视",
        "陕西卫视" to "陕西卫视", "甘肃卫视" to "甘肃卫视", "宁夏卫视" to "宁夏卫视",
        "青海卫视" to "青海卫视", "云南卫视" to "云南卫视", "贵州卫视" to "贵州卫视",
        "广西卫视" to "广西卫视", "海南卫视" to "海南卫视", "内蒙古卫视" to "内蒙古卫视",
        "新疆卫视" to "新疆卫视", "西藏卫视" to "西藏卫视", "重庆卫视" to "重庆卫视",
        "厦门卫视" to "厦门卫视", "兵团卫视" to "兵团卫视"
    )

    private val satelliteOrder = listOf(
        "北京卫视", "东方卫视", "湖南卫视", "浙江卫视", "江苏卫视",
        "广东卫视", "深圳卫视", "安徽卫视", "山东卫视", "天津卫视",
        "四川卫视", "湖北卫视", "河南卫视", "河北卫视", "东南卫视",
        "江西卫视", "辽宁卫视", "黑龙江卫视", "吉林卫视", "山西卫视",
        "陕西卫视", "甘肃卫视", "宁夏卫视", "青海卫视", "云南卫视",
        "贵州卫视", "广西卫视", "海南卫视", "内蒙古卫视", "新疆卫视",
        "西藏卫视", "重庆卫视", "厦门卫视", "兵团卫视"
    )

    // 潮汕频道标准名与别名（扩展匹配）
    private val chaoshanChannels = linkedMapOf(
        "潮州综合" to "潮州综合",
        "潮州公共" to "潮州公共",
        "潮州民生" to "潮州民生",
        "朝州台" to "潮州综合",
        "潮州台" to "潮州综合",
        "汕头综合" to "汕头综合",
        "汕头生活" to "汕头生活",
        "汕头经济生活" to "汕头生活",
        "汕头一台" to "汕头综合",
        "汕头1" to "汕头综合",
        "揭阳综合" to "揭阳综合",
        "揭阳生活" to "揭阳生活",
        "揭阳公共" to "揭阳生活",
        "揭阳台" to "揭阳综合",
        "普宁台" to "普宁台",
        "普宁综合" to "普宁台",
        "揭西台" to "揭西台",
        "揭西综合" to "揭西台",
        "揭西高清" to "揭西台"
    )

    private val chaoshanFallback = linkedMapOf(
        "潮州" to "潮州综合",
        "朝州" to "潮州综合",
        "汕头" to "汕头综合",
        "揭阳" to "揭阳综合",
        "揭西" to "揭西台",
        "普宁" to "普宁台"
    )

    private val lowQualityKeywords = listOf(
        "标清", "低清", "流畅", "480P", "480p", "360P", "360p",
        "SD", "sd", "测试", "test", "Test"
    )

    suspend fun loadAll(): List<Channel> = coroutineScope {
        val results = sources.map { url ->
            async(Dispatchers.IO) {
                withTimeoutOrNull(18_000L) { loadAndParse(url) } ?: emptyList()
            }
        }.awaitAll()

        val merged = mergeAll(results)
        injectChaoshanHardcoded(merged)
    }

    private fun injectChaoshanHardcoded(channels: List<Channel>): List<Channel> {
        val list = channels.toMutableList()

        chaoshanHardcodedUrls.forEach { (channelName, urls) ->
            val existing = list.firstOrNull { it.name == channelName }
            if (existing != null) {
                urls.forEach { url ->
                    if (!existing.urls.contains(url) && existing.urls.size < 30) {
                        existing.urls.add(0, url)
                    }
                }
            } else {
                val newChannel = Channel(channelName, "潮汕")
                urls.forEach { url ->
                    if (newChannel.urls.size < 30) {
                        newChannel.urls.add(url)
                    }
                }
                list.add(newChannel)
            }
        }

        return list.sortedWith(compareBy({ channelSortKey(it.name) }, { it.name }))
    }

    private fun loadAndParse(url: String): List<RawItem> {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 EasyTV/1.0")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return emptyList()
                val body = response.body?.string() ?: return emptyList()
                if (!body.contains("#EXTINF")) return emptyList()
                parseRaw(body)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseRaw(content: String): List<RawItem> {
        val out = mutableListOf<RawItem>()
        var pendingChannel: String? = null
        var pendingGroup: String = "未分组"
        var pendingLowQuality: Boolean = false
        var pendingExtinf: String = ""

        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()

            when {
                line.startsWith("#EXTINF") -> {
                    val rawName = line.substringAfter(",").trim()
                    val group = extractGroup(line)

                    val normalized = normalizeChannelName(rawName)
                    if (normalized == null) {
                        pendingChannel = null
                        return@forEach
                    }

                    val isLow = lowQualityKeywords.any { line.contains(it, ignoreCase = true) }
                    pendingChannel = normalized
                    pendingGroup = when {
                        normalized.startsWith("CCTV") || normalized == "CGTN" -> "央视"
                        normalized in chaoshanChannels.values -> "潮汕"
                        else -> "卫视"
                    }
                    pendingLowQuality = isLow
                    pendingExtinf = line
                }

                line.isNotEmpty() && !line.startsWith("#") -> {
                    val ch = pendingChannel
                    if (ch != null && !pendingLowQuality && isHttpUrl(line)) {
                        val score = qualityScore(pendingExtinf, line)
                        if (score > 0) {
                            out.add(RawItem(ch, pendingGroup, line, score))
                        }
                    }
                    pendingChannel = null
                    pendingLowQuality = false
                    pendingExtinf = ""
                }
            }
        }

        return out
    }

    private fun mergeAll(results: List<List<RawItem>>): List<Channel> {
        val map = linkedMapOf<String, Channel>()
        val urlScores = mutableMapOf<String, MutableMap<String, Int>>()

        results.forEach { list ->
            list.forEach { item ->
                val channel = map.getOrPut(item.channelName) {
                    Channel(item.channelName, item.group)
                }

                val scores = urlScores.getOrPut(item.channelName) { mutableMapOf() }
                val old = scores[item.url]
                if (old == null || item.score > old) {
                    scores[item.url] = item.score
                }

                if (!channel.urls.contains(item.url) && channel.urls.size < 30) {
                    channel.urls.add(item.url)
                }
            }
        }

        map.values.forEach { channel ->
            val scores = urlScores[channel.name] ?: emptyMap()
            channel.urls.sortByDescending { scores[it] ?: 40 }
        }

        return map.values.sortedWith(compareBy({ channelSortKey(it.name) }, { it.name }))
    }

    private fun normalizeChannelName(rawName: String): String? {
        val name = rawName.trim()
        if (name.isEmpty()) return null

        val upper = name.uppercase()

        if (name.contains("国际") || name.contains("海外") || name.contains("剧场")) {
            return null
        }

        for ((alias, standard) in chaoshanChannels) {
            if (name.contains(alias)) {
                return standard
            }
        }
        for ((alias, standard) in chaoshanFallback) {
            if (name.contains(alias)) {
                return standard
            }
        }

        if (Regex("CCTV[\\s-]?4K", RegexOption.IGNORE_CASE).containsMatchIn(name)) {
            return "CCTV-4K"
        }
        if (Regex("CCTV[\\s-]?8K", RegexOption.IGNORE_CASE).containsMatchIn(name)) {
            return "CCTV-8K"
        }
        if (upper.contains("CGTN")) {
            return "CGTN"
        }

        val cctvMatch = Regex("CCTV[\\s-]?(\\d{1,2})(\\+)?", RegexOption.IGNORE_CASE).find(name)
        if (cctvMatch != null) {
            val num = cctvMatch.groupValues[1].toIntOrNull() ?: return null
            val plus = if (cctvMatch.groupValues[2] == "+") "+" else ""
            return if (num in 1..17) "CCTV-$num$plus" else null
        }

        val cleaned = name.replace(" ", "").replace("-", "").replace("_", "")
        if (!cleaned.contains("卫视")) return null

        for ((alias, standard) in satelliteAliases) {
            if (cleaned.contains(alias)) {
                return standard
            }
        }

        return null
    }

    private fun qualityScore(extinf: String, url: String): Int {
        val text = "$extinf $url".lowercase()

        if (lowQualityKeywords.any { text.contains(it.lowercase()) }) {
            return 0
        }

        return when {
            text.contains("4k") || text.contains("2160") || text.contains("uhd") -> 100
            text.contains("1080") || text.contains("fhd") || text.contains("全高清") -> 80
            text.contains("hd") || text.contains("高清") || text.contains("超清") || text.contains("蓝光") -> 60
            else -> 40
        }
    }

    private fun channelSortKey(name: String): Int {
        if (name in chaoshanHardcodedUrls.keys) {
            return 500 + chaoshanHardcodedUrls.keys.indexOf(name)
        }
        if (name in chaoshanChannels.values) {
            return 500 + chaoshanChannels.values.indexOf(name)
        }

        if (name == "CCTV-4K") return 90
        if (name == "CCTV-8K") return 91
        if (name == "CGTN") return 95

        val cctv = Regex("CCTV-(\\d+)(\\+)?").matchEntire(name)
        if (cctv != null) {
            val n = cctv.groupValues[1].toIntOrNull() ?: 99
            val plus = if (cctv.groupValues[2] == "+") 1 else 0
            return n * 2 + plus
        }

        val idx = satelliteOrder.indexOf(name)
        if (idx >= 0) return 100 + idx
        return 999
    }

    private fun isHttpUrl(line: String): Boolean {
        return line.startsWith("http://") || line.startsWith("https://")
    }

    private fun extractGroup(extinf: String): String {
        val regex = Regex("group-title=\"([^\"]*)\"")
        return regex.find(extinf)?.groupValues?.getOrNull(1)
            .orEmpty()
            .ifBlank { "未分组" }
    }
}
