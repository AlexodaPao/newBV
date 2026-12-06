package dev.frost819.newbv.biliapi.entity.live

import java.net.URI

/**
 * 直播 `play-gateway` 主播放列表中的一个变体。
 *
 * 该列表由 `/xlive/play-gateway/master/url` 返回（HLS 文本），
 * 与 `getRoomPlayInfo` 的 JSON 契约不同，需要自行解析。
 *
 * @property url 已签名的 CDN 地址（短时效，不要持久化）
 * @property host URL 主机名
 * @property qn 画质 qn（`BILI-QN`）
 * @property bandwidth 带宽（`BANDWIDTH`，bps）
 * @property width 宽（`RESOLUTION`，未知为 0）
 * @property height 高（`RESOLUTION`，未知为 0）
 * @property display 服务端展示名（`BILI-DISPLAY`，如「原画真彩」）
 * @property codecs RFC 6381 编码串（`CODECS`，形如 `hvc1.1.6.L150,mp4a.40.2`）
 */
data class LiveOriginVariant(
    val url: String,
    val host: String,
    val qn: Int,
    val bandwidth: Int,
    val width: Int,
    val height: Int,
    val display: String,
    val codecs: String,
) {
    /** B 站自有源站 CDN，是观测到的未转码线路中延迟最低的一路。 */
    val isOriginCdn: Boolean
        get() = host.startsWith("d1--cn-gotcha")

    /** 视频编码串（去掉音轨部分）。 */
    val videoCodec: String
        get() = codecs.substringBefore(',').trim()
}

/**
 * 直播「臻彩原画」(qn 25000，未转码推流) 的播放列表解析与选路。
 *
 * 只有 `play-gateway` 会下发这个档位，且必须带 `stream_name`（推流名）；
 * 带 `_bluray` 后缀时服务端只返回转码档，因此推流名只保留 `live_` 后三段。
 */
object LiveOriginPlaylist {
    /** 未转码原画的 qn。 */
    const val QN = 25000

    /** 档位展示名（与设置页、播放器菜单保持一致）。 */
    const val LABEL = "臻彩原画"

    private const val MAX_VARIANTS = 64
    private const val MAX_LINES = 8

    /** 推流名形如 `live_kmllu_SPUqEsu_taw5`，后接 `_bluray` / `_4000` 等画质后缀。 */
    private val streamNameRegex = Regex("live_[A-Za-z0-9]+_[A-Za-z0-9]+_[A-Za-z0-9]+")

    /** 允许进入播放器的 CDN 域名后缀（列表来自远端，必须校验）。 */
    private val allowedHostSuffixes = listOf("bilivideo.com", "bilivideo.cn", "bilibili.com", "hdslb.com")

    private val qnRegex = Regex("BILI-QN=(\\d{1,8})")
    private val bandwidthRegex = Regex("BANDWIDTH=(\\d{1,12})")
    private val resolutionRegex = Regex("RESOLUTION=(\\d{1,5})x(\\d{1,5})")
    private val codecsRegex = Regex("CODECS=\"([^\"]*)\"")
    private val displayRegex = Regex("BILI-DISPLAY=\"([^\"]*)\"")

    /**
     * 从 `base_url` 中提取推流名。
     *
     * `base_url` 形如 `/live-bvc/507564/live_1pee89_SzcvKCH_126mu3_bluray/index.m3u8`：
     * 只保留 `live_` 后三段，丢掉 `_bluray`（转码分支）等后缀。
     *
     * @param baseUrl 服务端下发的 `base_url`
     * @return 推流名，无法识别返回 null
     */
    fun streamName(baseUrl: String): String? = streamNameRegex.find(baseUrl)?.value

    /**
     * 解析主播放列表中的 `#EXT-X-STREAM-INF` 变体。
     *
     * 未知标签忽略；URL 必须通过 [isPlayableUri] 校验。
     *
     * @param playlist HLS 文本
     * @param maxVariants 变体数量上限
     * @return 按出现顺序排列的变体
     */
    fun parse(
        playlist: String,
        maxVariants: Int = MAX_VARIANTS,
    ): List<LiveOriginVariant> {
        val lines = playlist.lineSequence().map { it.trim() }.toList()
        val variants = mutableListOf<LiveOriginVariant>()
        var index = 0
        while (index < lines.size && variants.size < maxVariants) {
            val header = lines[index]
            index++
            if (!header.startsWith("#EXT-X-STREAM-INF")) continue
            var target: String? = null
            while (index < lines.size) {
                val candidate = lines[index]
                index++
                if (candidate.isEmpty() || candidate.startsWith("#")) continue
                target = candidate
                break
            }
            val uri = target?.let { runCatching { URI(it) }.getOrNull() } ?: continue
            if (!isPlayableUri(uri)) continue
            val qn = qnRegex.find(header)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val (width, height) = resolutionOf(header)
            variants.add(
                LiveOriginVariant(
                    url = uri.toString(),
                    host = uri.host.lowercase(),
                    qn = qn,
                    bandwidth = bandwidthRegex.find(header)?.groupValues?.get(1)?.toIntOrNull() ?: 0,
                    width = width,
                    height = height,
                    display = displayRegex.find(header)?.groupValues?.get(1)?.trim().orEmpty(),
                    codecs = codecsRegex.find(header)?.groupValues?.get(1)?.trim().orEmpty(),
                ),
            )
        }
        return variants
    }

    /**
     * 选出指定 qn 的线路，源站 CDN 排第一，其次按带宽降序。
     *
     * @param variants [parse] 的结果
     * @param qn 目标 qn，默认未转码原画
     * @param maxLines 线路数量上限
     * @return 去重并排序后的线路；没有该档位返回空列表
     */
    fun select(
        variants: List<LiveOriginVariant>,
        qn: Int = QN,
        maxLines: Int = MAX_LINES,
    ): List<LiveOriginVariant> =
        variants
            .filter { it.qn == qn }
            .distinctBy { it.url }
            .sortedWith(
                compareByDescending<LiveOriginVariant> { it.isOriginCdn }
                    .thenByDescending { it.bandwidth }
                    .thenByDescending { it.width * it.height },
            ).take(maxLines)

    /** 远端地址校验：https、443、无用户信息、`.m3u8` 结尾、域名在白名单内。 */
    internal fun isPlayableUri(uri: URI): Boolean {
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.userInfo != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase() ?: return false
        if (!uri.path.orEmpty().lowercase().endsWith(".m3u8")) return false
        return allowedHostSuffixes.any { suffix -> host == suffix || host.endsWith(".$suffix") }
    }

    private fun resolutionOf(header: String): Pair<Int, Int> {
        val match = resolutionRegex.find(header) ?: return 0 to 0
        return (match.groupValues[1].toIntOrNull() ?: 0) to (match.groupValues[2].toIntOrNull() ?: 0)
    }
}
