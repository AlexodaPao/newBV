package dev.frost819.newbv.biliapi.entity.live

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * [LiveOriginPlaylist] 纯函数单测。
 *
 * 覆盖：主播放列表解析、源站 CDN 优先的线路排序、远端地址白名单、
 * 以及推流名只保留 `live_` 后三段的截取规则。
 */
class LiveOriginPlaylistTest {
    private val playlist =
        """
        #EXTM3U
        #EXT-X-CONTENT-STEERING:SERVER-URI="reserved",PATHWAY-ID="https://cn-gddg-cu-01-41.bilivideo.com",BILI-CTR-MODE=1
        #EXT-X-STREAM-INF:BANDWIDTH=9510831,RESOLUTION=2560x1440,CODECS="hvc1.1.6.L150,mp4a.40.2",BILI-ORDER=0,BILI-DISPLAY="原画真彩",BILI-QN=25000,PATHWAY-ID="https://cn-gddg-cu-01-41.bilivideo.com"
        https://cn-gddg-cu-01-41.bilivideo.com/live-bvc/1/live_x/index.m3u8?qn=25000&sign=a
        #EXT-X-STREAM-INF:BANDWIDTH=9510831,RESOLUTION=2560x1440,CODECS="hvc1.1.6.L150,mp4a.40.2",BILI-ORDER=0,BILI-DISPLAY="原画真彩",BILI-QN=25000,PATHWAY-ID="https://d1--cn-gotcha209b.bilivideo.com"
        https://d1--cn-gotcha209b.bilivideo.com/live-bvc/1/live_x/index.m3u8?qn=25000&sign=b
        #EXT-X-STREAM-INF:BANDWIDTH=1327784,RESOLUTION=1920x1080,CODECS="hvc1.1.6.L150,hvc1.1.6.L150",BILI-ORDER=1,BILI-DISPLAY="原画",BILI-QN=10000
        https://cn-jstz-cu-01-04.bilivideo.com/live-bvc/2/live_x_bluray/index.m3u8?qn=10000
        """.trimIndent()

    @Test
    fun `parses qn, display, codecs and resolution`() {
        val variants = LiveOriginPlaylist.parse(playlist)

        assertThat(variants).hasSize(3)
        val first = variants.first()
        assertThat(first.qn).isEqualTo(25000)
        assertThat(first.display).isEqualTo("原画真彩")
        assertThat(first.videoCodec).isEqualTo("hvc1.1.6.L150")
        assertThat(first.width).isEqualTo(2560)
        assertThat(first.height).isEqualTo(1440)
        assertThat(first.bandwidth).isEqualTo(9510831)
        assertThat(first.isOriginCdn).isFalse()
        assertThat(variants[1].isOriginCdn).isTrue()
    }

    @Test
    fun `select keeps only the untranscoded quality with the origin CDN first`() {
        val selected = LiveOriginPlaylist.select(LiveOriginPlaylist.parse(playlist))

        assertThat(selected).hasSize(2)
        assertThat(selected.all { it.qn == LiveOriginPlaylist.QN }).isTrue()
        assertThat(selected.first().host).isEqualTo("d1--cn-gotcha209b.bilivideo.com")
    }

    @Test
    fun `select returns nothing for a transcoded-only playlist`() {
        val transcodedOnly = playlist.lines().filterNot { it.contains("BILI-QN=25000") }.joinToString("\n")

        assertThat(LiveOriginPlaylist.select(LiveOriginPlaylist.parse(transcodedOnly))).isEmpty()
    }

    @Test
    fun `unsafe or non-playlist urls are rejected`() {
        val text =
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BILI-QN=25000,CODECS="avc1.64002a",BANDWIDTH=100
            http://d1--cn-gotcha1.bilivideo.com/live/index.m3u8
            #EXT-X-STREAM-INF:BILI-QN=25000,CODECS="avc1.64002a",BANDWIDTH=100
            https://evil.example.com/live/index.m3u8
            #EXT-X-STREAM-INF:BILI-QN=25000,CODECS="avc1.64002a",BANDWIDTH=100
            https://d1--cn-gotcha1.bilivideo.com/live/index.ts
            #EXT-X-STREAM-INF:BILI-QN=25000,CODECS="avc1.64002a",BANDWIDTH=100
            https://d1--cn-gotcha1.bilivideo.com/live/index.m3u8
            """.trimIndent()

        val variants = LiveOriginPlaylist.parse(text)

        assertThat(variants).hasSize(1)
        assertThat(variants.single().host).isEqualTo("d1--cn-gotcha1.bilivideo.com")
    }

    @Test
    fun `stream name drops the quality suffix`() {
        assertThat(
            LiveOriginPlaylist.streamName(
                "/live-bvc/507564/live_1pee89_SzcvKCH_126mu3_bluray/index.m3u8",
            ),
        ).isEqualTo("live_1pee89_SzcvKCH_126mu3")
        assertThat(
            LiveOriginPlaylist.streamName(
                "/live-bvc/788839/live_1pee89_SzcvKCH_126mu3_4000/index.m3u8",
            ),
        ).isEqualTo("live_1pee89_SzcvKCH_126mu3")
        assertThat(
            LiveOriginPlaylist.streamName(
                "/live-bvc/118395/live_kmllu_SPUqEsu_taw5_bluray/index.m3u8",
            ),
        ).isEqualTo("live_kmllu_SPUqEsu_taw5")
        assertThat(LiveOriginPlaylist.streamName("/live/preview.m3u8")).isNull()
    }
}
