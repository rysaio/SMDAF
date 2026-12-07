package com.smdaf.app.feature.video.player

import androidx.media3.common.MimeTypes
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.feature.video.player.stream.StreamMimeTypes
import com.smdaf.app.feature.video.player.stream.VideoDeviceCapabilities
import com.smdaf.app.feature.video.player.stream.rankVideoCandidates
import com.smdaf.app.feature.video.player.stream.toVideoCandidate
import com.smdaf.app.feature.video.player.stream.videoMimeType
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamSelectionBitrateGuardTest {
    private val flagshipDevice = VideoDeviceCapabilities(
        hardwareVideoMimeTypes = setOf(
            StreamMimeTypes.VIDEO_H264,
            StreamMimeTypes.VIDEO_H265,
            StreamMimeTypes.VIDEO_AV1,
        ),
        softwareVideoMimeTypes = setOf(
            StreamMimeTypes.VIDEO_H264,
            StreamMimeTypes.VIDEO_H265,
            StreamMimeTypes.VIDEO_AV1,
        ),
        supportedDisplayHdrTypes = setOf(VideoDynamicRange.HDR, VideoDynamicRange.DOLBY_VISION),
        supportsHdr10HardwareDecode = true,
        supportsDolbyVisionHardwareDecode = true,
        maxDisplayRefreshRate = 120f,
        maxDisplayLongEdgePx = 3200,
        maxDisplayShortEdgePx = 1440,
    )

    private fun track(qn: Int, label: String, codec: String, bw: Int, fps: Float = 30f) = PlaybackTrack(
        urls = listOf("https://upos.bilivideo.com/$qn-$codec.m4s"),
        qualityLabel = label,
        codec = codec,
        bandwidth = bw,
        width = 1920,
        height = 1080,
        frameRate = fps,
        index = null,
        qualityId = qn,
        mimeType = "video/mp4",
    )

    @Test
    fun `over-compressed low-bitrate 1080P AV1 yields to crisper higher-bitrate HEVC`() {
        val tracks = listOf(
            track(qn = 80, label = "1080P", codec = "av01.0.08M.08", bw = 1_150_000),
            track(qn = 80, label = "1080P", codec = "hev1.1.6.L120.90", bw = 1_650_000),
            track(qn = 80, label = "1080P", codec = "avc1.640028", bw = 1_900_000),
        )
        val ranked = rankVideoCandidates(
            items = tracks,
            capabilities = flagshipDevice,
            selector = PlaybackTrack::toVideoCandidate,
        )
        assertEquals(MimeTypes.VIDEO_H265, ranked.first().videoMimeType)
    }

    @Test
    fun `healthy high-bitrate 1080P60 AV1 still wins over HEVC on AV1 hardware devices`() {
        val tracks = listOf(
            track(qn = 116, label = "1080P60", codec = "av01.0.09M.08", bw = 4_000_000, fps = 60f),
            track(qn = 116, label = "1080P60", codec = "hev1.1.6.L123.90", bw = 4_900_000, fps = 60f),
        )
        val ranked = rankVideoCandidates(
            items = tracks,
            capabilities = flagshipDevice,
            selector = PlaybackTrack::toVideoCandidate,
        )
        assertEquals(MimeTypes.VIDEO_AV1, ranked.first().videoMimeType)
    }
}
