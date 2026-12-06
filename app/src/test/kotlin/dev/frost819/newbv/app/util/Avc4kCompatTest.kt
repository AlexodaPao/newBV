package dev.frost819.newbv.app.util

import com.google.common.truth.Truth.assertThat
import dev.frost819.newbv.biliapi.entity.DashVideo
import dev.frost819.newbv.biliapi.entity.PlayData
import dev.frost819.newbv.data.datastore.VideoCodec
import org.junit.jupiter.api.Test

/**
 * 「4K AVC 兼容模式」单测。
 *
 * 覆盖限制判定本身，以及判定接入 [pickDecodableProfile] 后的选流结果：
 * 同档逃到 HEVC、无 HEVC 时降档到 1080P60。
 */
class Avc4kCompatTest {
    private fun profile(
        codec: VideoCodec,
        height: Int = 2160,
        frameRate: Float? = 60f,
    ) = VideoDecodeProfile(
        codec = codec,
        width = height * 16 / 9,
        height = height,
        frameRate = frameRate,
        codecs = "avc1.640033",
    )

    @Test
    fun `avc at 2160p60 exceeds the limit`() {
        assertThat(exceedsAvc4kLimit(profile(VideoCodec.AVC))).isTrue()
    }

    @Test
    fun `avc at 2160p30 stays within the limit`() {
        assertThat(exceedsAvc4kLimit(profile(VideoCodec.AVC, frameRate = 30f))).isFalse()
    }

    @Test
    fun `avc at 1080p60 is not limited`() {
        assertThat(exceedsAvc4kLimit(profile(VideoCodec.AVC, height = 1080))).isFalse()
    }

    @Test
    fun `hevc at 2160p60 is not limited`() {
        assertThat(exceedsAvc4kLimit(profile(VideoCodec.HEVC))).isFalse()
    }

    @Test
    fun `unknown frame rate is treated as acceptable`() {
        assertThat(exceedsAvc4kLimit(profile(VideoCodec.AVC, frameRate = null))).isFalse()
    }

    private fun dashVideo(
        quality: Int,
        codecId: Int,
        codecs: String,
        height: Int,
        frameRate: String,
    ) = DashVideo(
        quality = quality,
        baseUrl = "https://example.com/$quality-$codecId.m4s",
        bandwidth = 1_000_000,
        codecId = codecId,
        width = height * 16 / 9,
        height = height,
        frameRate = frameRate,
        backUrl = emptyList(),
        codecs = codecs,
    )

    private fun playData(videos: List<DashVideo>) =
        PlayData(dashVideos = videos, dashAudios = emptyList(), codec = emptyMap())

    /** 模拟开启兼容模式后的能力查询：只有「AVC 4K 高帧率」被判为不可解码。 */
    private fun compatCapability(): VideoCapabilityProvider =
        object : VideoCapabilityProvider {
            override fun isDecodable(profile: VideoDecodeProfile): Boolean = !exceedsAvc4kLimit(profile)
        }

    @Test
    fun `compat mode moves 4K AVC to HEVC at the same quality`() {
        val data =
            playData(
                listOf(
                    dashVideo(120, 7, "avc1.640033", height = 2160, frameRate = "60"),
                    dashVideo(120, 12, "hev1.2.4.L150", height = 2160, frameRate = "60"),
                ),
            )

        val picked = pickDecodableProfile(data, 120, VideoCodec.AVC, compatCapability())

        assertThat(picked).isEqualTo(PlaybackCandidate(quality = 120, codec = VideoCodec.HEVC))
    }

    @Test
    fun `compat mode downgrades to 1080P60 when 4K has no HEVC`() {
        val data =
            playData(
                listOf(
                    dashVideo(120, 7, "avc1.640033", height = 2160, frameRate = "60"),
                    dashVideo(116, 7, "avc1.640033", height = 1080, frameRate = "60"),
                ),
            )

        val picked = pickDecodableProfile(data, 120, VideoCodec.AVC, compatCapability())

        assertThat(picked).isEqualTo(PlaybackCandidate(quality = 116, codec = VideoCodec.AVC))
    }

    @Test
    fun `4K 30fps AVC is still selectable in compat mode`() {
        val data =
            playData(
                listOf(
                    dashVideo(120, 7, "avc1.640033", height = 2160, frameRate = "30"),
                    dashVideo(120, 12, "hev1.2.4.L150", height = 2160, frameRate = "30"),
                ),
            )

        val picked = pickDecodableProfile(data, 120, VideoCodec.AVC, compatCapability())

        assertThat(picked).isEqualTo(PlaybackCandidate(quality = 120, codec = VideoCodec.AVC))
    }
}
