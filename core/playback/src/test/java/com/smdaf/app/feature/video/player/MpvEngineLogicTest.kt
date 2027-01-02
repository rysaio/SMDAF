package com.smdaf.app.feature.video.player

import com.smdaf.app.data.bilibili.PlaybackPart
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.feature.video.player.engine.localDownloadFile
import com.smdaf.app.feature.video.player.engine.mpv.MpvConfig
import com.smdaf.app.feature.video.player.engine.mpv.MpvQueueNavigation
import com.smdaf.app.feature.video.player.engine.mpv.MpvTrackPlanner
import com.smdaf.app.feature.video.player.stream.StreamMimeTypes
import com.smdaf.app.feature.video.player.stream.VideoDeviceCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** libmpv 独立高画质内核纯逻辑测试：初始化参数、请求头拆分、DASH 选流与 CDN/编码容错回退。 */
class MpvEngineLogicTest {
    @Test
    fun `system queue commands follow current item and only wrap in list loop`() {
        val first = MpvQueueNavigation(index = 0, size = 3, repeatAll = false)
        assertFalse(first.hasPrevious)
        assertTrue(first.hasNext)
        val last = first.copy(index = 2)
        assertTrue(last.hasPrevious)
        assertFalse(last.hasNext)
        assertTrue(last.copy(repeatAll = true).hasNext)
        assertTrue(first.copy(repeatAll = true).hasPrevious)
        val missing = first.copy(index = -1, repeatAll = true)
        assertFalse(missing.hasPrevious)
        assertFalse(missing.hasNext)
        assertFalse(first.copy(size = 1, repeatAll = true).hasNext)
    }

    @Test
    fun `mpv init options reflect hardware codec allowlist and split headers without comma corruption`() {
        val av1Device = VideoDeviceCapabilities(
            hardwareVideoMimeTypes = setOf(StreamMimeTypes.VIDEO_H264, StreamMimeTypes.VIDEO_H265, StreamMimeTypes.VIDEO_AV1),
            supportedDisplayHdrTypes = emptySet(),
            supportsHdr10HardwareDecode = false,
            supportsDolbyVisionHardwareDecode = false,
        )
        val options = MpvConfig.buildInitOptions(av1Device)
        assertEquals("0.0", MpvConfig.buildInitOptions(av1Device, 0f)["volume"])
        assertEquals("null", options["vo"])
        assertEquals("mediacodec,mediacodec-copy", options["hwdec"])
        assertEquals("h264,hevc,av1", options["hwdec-codecs"])
        assertEquals("bt.2446a", options["tone-mapping"])
        assertEquals("audiotrack,aaudio", options["ao"])
        assertEquals("auto", options["aid"])
        assertEquals("no", options["audio-file-auto"])
        assertEquals("yes", options["audio-normalize-downmix"])
        assertEquals("no", options["mute"])
        assertEquals("yes", options["hr-seek"])
        assertTrue(options["stream-lavf-o"].orEmpty().contains("reconnect=1"))
        assertTrue(options["stream-lavf-o"].orEmpty().contains("reconnect_streamed=1"))

        assertTrue(MpvConfig.isPrematureEof(positionMs = 60_000L, durationMs = 300_000L, lastHttpErrorCode = null))
        assertTrue(MpvConfig.isPrematureEof(positionMs = 299_500L, durationMs = 300_000L, lastHttpErrorCode = 403))
        assertFalse(MpvConfig.isPrematureEof(positionMs = 298_500L, durationMs = 300_000L, lastHttpErrorCode = null))
        assertFalse(MpvConfig.isPrematureEof(positionMs = 5_000L, durationMs = 8_000L, lastHttpErrorCode = null))

        val hevcOnly = av1Device.copy(hardwareVideoMimeTypes = setOf(StreamMimeTypes.VIDEO_H264, StreamMimeTypes.VIDEO_H265))
        assertEquals("h264,hevc", MpvConfig.buildInitOptions(hevcOnly)["hwdec-codecs"])

        val headers = MpvConfig.buildHeaderProperties(
            mapOf(
                "User-Agent" to "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15, Safari/605.1.15",
                "Referer" to "https://www.bilibili.com/",
                "Origin" to "https://www.bilibili.com",
            ),
        )
        assertEquals(
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15, Safari/605.1.15",
            headers.userAgent,
        )
        assertEquals("https://www.bilibili.com/", headers.referrer)
        assertEquals("Origin: https://www.bilibili.com", headers.extraHeaderFields)
        assertEquals(listOf("Origin: https://www.bilibili.com"), headers.extraHeaderLines)
        assertEquals(
            listOf(
                listOf("change-list", "http-header-fields", "clr", ""),
                listOf("change-list", "http-header-fields", "append", "Origin: https://www.bilibili.com"),
            ),
            MpvConfig.buildExtraHeaderCommands(headers.extraHeaderLines),
        )
        assertEquals(
            listOf(
                listOf("change-list", "audio-files", "clr", ""),
                listOf(
                    "change-list",
                    "audio-files",
                    "append",
                    "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/audio.m4s?a=1:2",
                ),
            ),
            MpvConfig.buildAudioFilesCommands("https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/audio.m4s?a=1:2"),
        )
        assertEquals(
            listOf(listOf("change-list", "audio-files", "clr", "")),
            MpvConfig.buildAudioFilesCommands(null),
        )

        assertEquals(1.0, MpvConfig.aspectProperties(PlayerAspectMode.FILL).panscan, 0.001)
        assertEquals("no", MpvConfig.aspectProperties(PlayerAspectMode.STRETCH).keepAspect)
        assertEquals("16:9", MpvConfig.aspectProperties(PlayerAspectMode.RATIO_16_9).videoAspectOverride)
    }

    @Test
    fun `mpv track planner selects hardware av1 keeps hdr for manual tonemapping and fails over cdn then codec`() {
        val av1SdrDevice = VideoDeviceCapabilities(
            hardwareVideoMimeTypes = setOf(StreamMimeTypes.VIDEO_H264, StreamMimeTypes.VIDEO_H265, StreamMimeTypes.VIDEO_AV1),
            supportedDisplayHdrTypes = emptySet(),
            supportsHdr10HardwareDecode = false,
            supportsDolbyVisionHardwareDecode = false,
        )
        val dash = PlaybackSource.Dash(
            video = listOf(
                PlaybackTrack(
                    urls = listOf(
                        "https://upos-sz-mirrorali.bilivideo.com/av1-1080p60.m4s",
                        "https://upos-sz-mirrorcos.bilivideo.com/av1-1080p60.m4s",
                    ),
                    qualityLabel = "1080P60",
                    codec = "av01.0.09M.08",
                    bandwidth = 4_100_000,
                    width = 1920,
                    height = 1080,
                    frameRate = 60f,
                    index = null,
                    qualityId = 116,
                ),
                PlaybackTrack(
                    urls = listOf("https://upos-sz-mirrorhw.bilivideo.com/hevc-1080p60.m4s"),
                    qualityLabel = "1080P60",
                    codec = "hev1.1.6.L123.90",
                    bandwidth = 4_800_000,
                    width = 1920,
                    height = 1080,
                    frameRate = 60f,
                    index = null,
                    qualityId = 116,
                ),
                PlaybackTrack(
                    urls = listOf("https://upos-sz-mirrorhw.bilivideo.com/hdr-4k.m4s"),
                    qualityLabel = "HDR",
                    codec = "hev1.2.4.L153.B0",
                    bandwidth = 12_000_000,
                    width = 3840,
                    height = 2160,
                    frameRate = 60f,
                    index = null,
                    qualityId = 125,
                    dynamicRange = VideoDynamicRange.HDR,
                ),
            ),
            audio = listOf(
                PlaybackTrack(
                    urls = listOf("https://upos-sz-mirrorcos.bilivideo.com/flac.m4s"),
                    qualityLabel = "Hi-Res 无损",
                    codec = "fLaC",
                    bandwidth = 1_200_000,
                    width = 0,
                    height = 0,
                    frameRate = 0f,
                    index = null,
                    qualityId = 30251,
                ),
                PlaybackTrack(
                    urls = listOf("https://upos-sz-mirrorcos.bilivideo.com/aac.m4s"),
                    qualityLabel = "192K",
                    codec = "mp4a.40.2",
                    bandwidth = 192_000,
                    width = 0,
                    height = 0,
                    frameRate = 0f,
                    index = null,
                    qualityId = 30280,
                ),
            ),
            durationMs = 120_000L,
        )

        val failedHosts = mutableListOf<Pair<String, Int?>>()
        val planner = MpvTrackPlanner(dash, av1SdrDevice) { host, code -> failedHosts += host to code }

        // 1. AUTO 模式：SDR 屏自动选中 1080P60 AV1 + Hi-Res FLAC，同时保留 HDR 供手动色调映射切换
        val initial = checkNotNull(planner.plan(preferredQuality = null, codecPreference = VideoCodecPreference.AUTO))
        assertEquals("1080P60", initial.selectedQualityLabel)
        assertEquals("AV1", initial.selectedVideoCodecLabel)
        assertEquals("https://upos-sz-mirrorali.bilivideo.com/av1-1080p60.m4s", initial.videoUrl)
        assertEquals("https://upos-sz-mirrorcos.bilivideo.com/flac.m4s", initial.audioUrl)
        assertEquals(listOf("HDR", "1080P60"), initial.qualities)

        // 2. 手动切 HDR（即使在 SDR 屏上，libmpv 的 libplacebo 也允许色调映射播放）
        val manualHdr = checkNotNull(planner.plan(preferredQuality = "HDR", codecPreference = VideoCodecPreference.AUTO))
        assertEquals("HDR", manualHdr.selectedQualityLabel)
        assertEquals(VideoDynamicRange.HDR, manualHdr.selectedDynamicRange)

        // 3. 回到自动档位并模拟首线路 503：先切换备用 CDN，再模拟解码失败回退至 HEVC
        planner.plan(preferredQuality = null, codecPreference = VideoCodecPreference.AUTO)
        val afterCdnFail = checkNotNull(
            planner.advanceCdnOnLoadFailure(
                statusCode = 503,
                preferredQuality = null,
                codecPreference = VideoCodecPreference.AUTO,
            ),
        )
        assertEquals("https://upos-sz-mirrorcos.bilivideo.com/av1-1080p60.m4s", afterCdnFail.videoUrl)
        assertEquals(listOf("upos-sz-mirrorali.bilivideo.com" to 503), failedHosts)
        assertNull(
            planner.advanceCdnOnLoadFailure(
                statusCode = 503,
                preferredQuality = null,
                codecPreference = VideoCodecPreference.AUTO,
            ),
        )

        val afterCodecFail = checkNotNull(
            planner.fallbackAfterDecodeOrTrackError(
                preferredQuality = null,
                codecPreference = VideoCodecPreference.AUTO,
            ),
        )
        assertEquals("HEVC", afterCodecFail.selectedVideoCodecLabel)
        assertEquals("https://upos-sz-mirrorhw.bilivideo.com/hevc-1080p60.m4s", afterCodecFail.videoUrl)
    }

    private fun dashWithExternalAudio(): PlaybackSource.Dash {
        return PlaybackSource.Dash(
            video = listOf(
                PlaybackTrack(
                    urls = listOf("https://upos-sz-mirrorcos.bilivideo.com/v.m4s"),
                    qualityLabel = "1080P60",
                    codec = "avc1.640032",
                    bandwidth = 4_000_000,
                    width = 1920,
                    height = 1080,
                    frameRate = 60f,
                    index = null,
                    qualityId = 116,
                ),
            ),
            audio = listOf(
                PlaybackTrack(
                    urls = listOf(
                        "https://upos-sz-mirrorcos.bilivideo.com/flac.m4s",
                        "https://upos-sz-mirrorali.bilivideo.com/flac.m4s",
                    ),
                    qualityLabel = "Hi-Res 无损",
                    codec = "fLaC",
                    bandwidth = 1_200_000,
                    width = 0,
                    height = 0,
                    frameRate = 0f,
                    index = null,
                    qualityId = 30251,
                ),
                PlaybackTrack(
                    urls = listOf("https://upos-sz-mirrorcos.bilivideo.com/aac.m4s"),
                    qualityLabel = "192K",
                    codec = "mp4a.40.2",
                    bandwidth = 192_000,
                    width = 0,
                    height = 0,
                    frameRate = 0f,
                    index = null,
                    qualityId = 30280,
                ),
            ),
            durationMs = 90_000L,
        )
    }

    @Test
    fun `switching to prepared video retains DASH audio and refreshed URLs without reselecting a failed track`() {
        val source = dashWithExternalAudio()
        val capabilities = VideoDeviceCapabilities.conservativeFallback()
        val planner = MpvTrackPlanner(source, capabilities)
        val original = checkNotNull(planner.plan(null, VideoCodecPreference.AUTO))
        val file = File("interpolated.mp4")
        val local = planner.withLocalVideo(original, file, "720P")
        assertEquals(file.absolutePath, local.videoUrl)
        assertEquals("720P", local.selectedQualityLabel)
        assertEquals(original.audioUrl, local.audioUrl)
        assertEquals(source.headers, local.headers)
        assertTrue(local.localVideo)

        planner.advanceAudioOnMissingOrFailedTrack(403)
        val aac = checkNotNull(planner.advanceAudioOnMissingOrFailedTrack(403))
        assertNull(planner.advanceAudioOnMissingOrFailedTrack(403))
        assertEquals(aac, planner.plan(null, VideoCodecPreference.AUTO)?.audioUrl)
        val refreshed = source.copy(
            audio = source.audio.map { it.copy(urls = listOf(it.urls.first() + "?fresh")) },
            headers = mapOf("Referer" to "https://www.bilibili.com/video/"),
        )
        val next = MpvTrackPlanner(refreshed, capabilities, planner.activeAudioTrack?.qualityId)
        val remote = checkNotNull(next.plan(null, VideoCodecPreference.AUTO))
        val resumed = next.withLocalVideo(remote, file, "720P")
        assertEquals(local.videoUrl, resumed.videoUrl)
        assertEquals("$aac?fresh", resumed.audioUrl)
        assertEquals(refreshed.headers, resumed.headers)
        // 未启用 RIFE 补帧时在线播放保持纯在线流，不替换为任何本地原片
        assertEquals(remote, next.withLocalVideo(remote, null, null))
        assertNull(source.localDownloadFile())

        // 本地下载 file: 源可提取真实文件路径供离线切换 RIFE 时复用本地音频
        val localMp4 = PlaybackSource.Dash(
            video = listOf(
                PlaybackTrack(
                    urls = listOf("file:///storage/emulated/0/Download/SMDAF/demo%20%5BBV1-4%5D.mp4"),
                    qualityLabel = "720P",
                    codec = "avc1",
                    bandwidth = 900_000,
                    width = 1280,
                    height = 720,
                    frameRate = 30f,
                    index = null,
                ),
            ),
            audio = emptyList(),
            durationMs = 90_000L,
            partId = 4L,
        )
        assertEquals(
            File("/storage/emulated/0/Download/SMDAF/demo [BV1-4].mp4"),
            localMp4.localDownloadFile(),
        )
    }

    @Test
    fun `mpv planner advances backup audio cdn then falls back to aac when external audio is missing`() {
        val dash = dashWithExternalAudio()
        val planner = MpvTrackPlanner(dash, VideoDeviceCapabilities.conservativeFallback())
        val initial = checkNotNull(planner.plan(preferredQuality = null, codecPreference = VideoCodecPreference.AUTO))
        assertEquals("https://upos-sz-mirrorcos.bilivideo.com/flac.m4s", initial.audioUrl)

        assertEquals(
            "https://upos-sz-mirrorali.bilivideo.com/flac.m4s",
            planner.advanceAudioOnMissingOrFailedTrack(statusCode = 503),
        )
        assertEquals(
            "https://upos-sz-mirrorcos.bilivideo.com/aac.m4s",
            planner.advanceAudioOnMissingOrFailedTrack(statusCode = null),
        )
        assertNull(planner.advanceAudioOnMissingOrFailedTrack(statusCode = null))
    }

    @Test
    fun `mpv planner handles multi-part progressive streams and failure message mapping`() {
        val progressive = PlaybackSource.Progressive(
            parts = listOf(
                PlaybackPart(listOf("https://cdn.example.com/p1.mp4"), 30_000L),
                PlaybackPart(listOf("https://cdn.example.com/p2.mp4"), 45_000L),
            ),
            qualityLabel = "720P",
        )
        val planner = MpvTrackPlanner(progressive, VideoDeviceCapabilities.conservativeFallback())
        val plan = planner.plan(preferredQuality = null, codecPreference = VideoCodecPreference.AUTO)
        assertNotNull(plan)
        assertEquals("https://cdn.example.com/p1.mp4", plan?.videoUrl)
        assertEquals(listOf("https://cdn.example.com/p2.mp4"), plan?.extraPartUrls)
        assertNull(plan?.audioUrl)
        assertEquals(75_000L, plan?.durationMs)

        assertTrue(MpvConfig.formatFailureMessage(403, "").contains("403"))
        assertTrue(MpvConfig.formatFailureMessage(404, "").contains("404"))
        assertTrue(MpvConfig.formatFailureMessage(null, "vd: codec failed").contains("解码"))
    }
}
