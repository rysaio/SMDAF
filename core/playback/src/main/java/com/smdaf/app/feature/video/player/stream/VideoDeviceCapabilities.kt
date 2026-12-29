package com.smdaf.app.feature.video.player.stream

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.CodecDecodeSupport
import com.smdaf.app.domain.DeviceCodecReport
import com.smdaf.app.domain.VideoCodecPreference

/** 播放内核无关的标准音视频 MIME 常量（与 Android MediaCodec / Media3 保持字节一致）。 */
object StreamMimeTypes {
    const val VIDEO_AV1 = "video/av01"
    const val VIDEO_H265 = "video/hevc"
    const val VIDEO_H264 = "video/avc"
    const val VIDEO_VP9 = "video/x-vnd.on2.vp9"
    const val VIDEO_DOLBY_VISION = "video/dolby-vision"
    const val VIDEO_MP4 = "video/mp4"
    const val VIDEO_WEBM = "video/webm"

    const val AUDIO_FLAC = "audio/flac"
    const val AUDIO_E_AC3_JOC = "audio/eac3-joc"
    const val AUDIO_E_AC3 = "audio/eac3"
    const val AUDIO_AC3 = "audio/ac3"
    const val AUDIO_OPUS = "audio/opus"
    const val AUDIO_AAC = "audio/mp4a-latm"
    const val AUDIO_MP4 = "audio/mp4"
    const val AUDIO_WEBM = "audio/webm"

    fun isVideo(mimeType: String?): Boolean = mimeType?.startsWith("video/") == true
    fun isAudio(mimeType: String?): Boolean = mimeType?.startsWith("audio/") == true
}

/**
 * 设备端实际视频硬解与屏幕动态范围能力画像：
 * - 通过 `MediaCodecList` 区分真实硬件解码器与软件解码器（如 `c2.android.av1-dav1d` 等软件实现不计入硬解）；
 * - 采集 AV1 / HEVC / AVC 各自硬解/软解可用性、最高硬解分辨率档位与 10-bit profile 支持，供选流策略与设置页展示共用；
 * - 通过 `Display` 检测屏幕 HDR10/HLG/杜比视界链路与刷新率，避免无 HDR 硬件链路时直出 HDR 发灰或偏色。
 */
data class VideoDeviceCapabilities(
    val hardwareVideoMimeTypes: Set<String>,
    val supportedDisplayHdrTypes: Set<VideoDynamicRange>,
    val supportsHdr10HardwareDecode: Boolean,
    val supportsDolbyVisionHardwareDecode: Boolean,
    val maxDisplayRefreshRate: Float = 60f,
    val maxDisplayLongEdgePx: Int = 1920,
    val maxDisplayShortEdgePx: Int = 1080,
    val isWideColorGamutDisplay: Boolean = false,
    val softwareVideoMimeTypes: Set<String> = DEFAULT_SOFTWARE_VIDEO_MIMES,
    val codecSupports: Map<VideoCodecPreference, CodecDecodeSupport> = emptyMap(),
) {
    fun supportsHardwareDecode(mimeType: String?): Boolean =
        mimeType != null && mimeType in hardwareVideoMimeTypes

    fun supportsDynamicRange(dynamicRange: VideoDynamicRange): Boolean = when (dynamicRange) {
        VideoDynamicRange.SDR -> true
        VideoDynamicRange.HDR ->
            supportsHdr10HardwareDecode && VideoDynamicRange.HDR in supportedDisplayHdrTypes
        VideoDynamicRange.DOLBY_VISION ->
            supportsDolbyVisionHardwareDecode && VideoDynamicRange.DOLBY_VISION in supportedDisplayHdrTypes
    }

    /** 参考 PiliPlus 策略：结合设备真实硬解条件，自动优先推荐高画质高效编码（AV1 -> HEVC -> AVC）。 */
    fun recommendedAutoCodec(): VideoCodecPreference = when {
        supportsHardwareDecode(StreamMimeTypes.VIDEO_AV1) -> VideoCodecPreference.AV1
        supportsHardwareDecode(StreamMimeTypes.VIDEO_H265) -> VideoCodecPreference.HEVC
        else -> VideoCodecPreference.AVC
    }

    /** 生成传给 libmpv `--hwdec-codecs` 的硬件加速编码白名单，避免在无硬解编码上空转 MediaCodec。 */
    fun mpvHardwareCodecAllowlist(): String = buildList {
        if (supportsHardwareDecode(StreamMimeTypes.VIDEO_H264)) add("h264")
        if (supportsHardwareDecode(StreamMimeTypes.VIDEO_H265)) add("hevc")
        if (supportsHardwareDecode(StreamMimeTypes.VIDEO_AV1)) add("av1")
        if (supportsHardwareDecode(StreamMimeTypes.VIDEO_VP9)) add("vp9")
    }.ifEmpty { listOf("h264", "hevc") }
        .filterNot { it == "h264" && codecSupports[VideoCodecPreference.AVC]?.hardwareDecoderName == "c2.goldfish.h264.decoder" }
        .joinToString(",")

    /** 导出供设置页消费的纯 Kotlin 设备解码能力报告（保持 `:feature:settings` 不依赖 `:core:playback`）。 */
    fun toDeviceCodecReport(): DeviceCodecReport = DeviceCodecReport(
        av1 = codecSupportFor(VideoCodecPreference.AV1, StreamMimeTypes.VIDEO_AV1),
        hevc = codecSupportFor(VideoCodecPreference.HEVC, StreamMimeTypes.VIDEO_H265),
        avc = codecSupportFor(VideoCodecPreference.AVC, StreamMimeTypes.VIDEO_H264),
        supportsHdr10Display = VideoDynamicRange.HDR in supportedDisplayHdrTypes,
        supportsHdr10HardwareDecode = supportsHdr10HardwareDecode,
        supportsDolbyVisionDisplay = VideoDynamicRange.DOLBY_VISION in supportedDisplayHdrTypes,
        supportsDolbyVisionHardwareDecode = supportsDolbyVisionHardwareDecode,
        maxDisplayRefreshRate = maxDisplayRefreshRate,
    )

    private fun codecSupportFor(
        codec: VideoCodecPreference,
        mimeType: String,
    ): CodecDecodeSupport = codecSupports[codec] ?: CodecDecodeSupport(
        codec = codec,
        hardwareSupported = supportsHardwareDecode(mimeType),
        softwareSupported = mimeType in softwareVideoMimeTypes || supportsHardwareDecode(mimeType),
    )

    companion object {
        private val DEFAULT_SOFTWARE_VIDEO_MIMES = setOf(
            StreamMimeTypes.VIDEO_H264,
            StreamMimeTypes.VIDEO_H265,
            StreamMimeTypes.VIDEO_AV1,
            StreamMimeTypes.VIDEO_VP9,
        )

        fun conservativeFallback(): VideoDeviceCapabilities = VideoDeviceCapabilities(
            hardwareVideoMimeTypes = setOf(StreamMimeTypes.VIDEO_H264, StreamMimeTypes.VIDEO_H265),
            supportedDisplayHdrTypes = emptySet(),
            supportsHdr10HardwareDecode = false,
            supportsDolbyVisionHardwareDecode = false,
            maxDisplayRefreshRate = 60f,
            maxDisplayLongEdgePx = 1920,
            maxDisplayShortEdgePx = 1080,
            isWideColorGamutDisplay = false,
        )

        fun detect(context: Context): VideoDeviceCapabilities = runCatching {
            val hardwareMimes = LinkedHashSet<String>()
            val softwareMimes = LinkedHashSet<String>()
            val hwDecoderNames = HashMap<String, String>()
            val hwMaxResolution = HashMap<String, Int>()
            val hwMaxResolutionLabel = HashMap<String, String>()
            val hw10Bit = HashSet<String>()
            var hdr10HwDecode = false
            var dolbyVisionHwDecode = false

            val codecInfos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            for (info in codecInfos) {
                if (info.isEncoder) continue
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info.isAlias) continue
                val isHardware = isHardwareVideoDecoder(info)
                for (rawType in info.supportedTypes) {
                    val mime = rawType.lowercase()
                    if (!mime.startsWith("video/")) continue
                    if (!isHardware) {
                        softwareMimes.add(mime)
                        continue
                    }
                    hardwareMimes.add(mime)
                    hwDecoderNames.putIfAbsent(mime, info.name)
                    if (mime == StreamMimeTypes.VIDEO_DOLBY_VISION) {
                        dolbyVisionHwDecode = true
                    }
                    val caps = runCatching { info.getCapabilitiesForType(rawType) }.getOrNull()
                    if (caps != null) {
                        val (tierScore, tierLabel) = resolveHardwareResolutionCapability(caps.videoCapabilities)
                        if (tierScore > (hwMaxResolution[mime] ?: 0)) {
                            hwMaxResolution[mime] = tierScore
                            hwMaxResolutionLabel[mime] = tierLabel
                        }
                        if (has10BitProfile(mime, caps.profileLevels)) {
                            hw10Bit.add(mime)
                        }
                        if ((mime == StreamMimeTypes.VIDEO_H265 ||
                                mime == StreamMimeTypes.VIDEO_AV1 ||
                                mime == StreamMimeTypes.VIDEO_VP9) &&
                            hasHdr10Profile(mime, caps.profileLevels)
                        ) {
                            hdr10HwDecode = true
                        }
                    }
                }
            }

            val codecSupports = mapOf(
                VideoCodecPreference.AV1 to buildSupport(
                    codec = VideoCodecPreference.AV1,
                    mime = StreamMimeTypes.VIDEO_AV1,
                    hardwareMimes = hardwareMimes,
                    softwareMimes = softwareMimes,
                    hwDecoderNames = hwDecoderNames,
                    hwMaxResolutionLabel = hwMaxResolutionLabel,
                    hw10Bit = hw10Bit,
                ),
                VideoCodecPreference.HEVC to buildSupport(
                    codec = VideoCodecPreference.HEVC,
                    mime = StreamMimeTypes.VIDEO_H265,
                    hardwareMimes = hardwareMimes,
                    softwareMimes = softwareMimes,
                    hwDecoderNames = hwDecoderNames,
                    hwMaxResolutionLabel = hwMaxResolutionLabel,
                    hw10Bit = hw10Bit,
                ),
                VideoCodecPreference.AVC to buildSupport(
                    codec = VideoCodecPreference.AVC,
                    mime = StreamMimeTypes.VIDEO_H264,
                    hardwareMimes = hardwareMimes,
                    softwareMimes = softwareMimes,
                    hwDecoderNames = hwDecoderNames,
                    hwMaxResolutionLabel = hwMaxResolutionLabel,
                    hw10Bit = hw10Bit,
                ),
            )

            val displayManager = context.getSystemService(DisplayManager::class.java)
            val display = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
            val displayHdrTypes = detectDisplayHdrTypes(display)
            val maxRefreshRate = display?.supportedModes
                ?.maxOfOrNull { it.refreshRate }
                ?.takeIf { it.isFinite() && it > 0f }
                ?: 60f
            val mode = display?.mode
            val longEdge = if (mode != null) maxOf(mode.physicalWidth, mode.physicalHeight) else 1920
            val shortEdge = if (mode != null) minOf(mode.physicalWidth, mode.physicalHeight) else 1080
            val wideGamut = display?.isWideColorGamut == true

            VideoDeviceCapabilities(
                hardwareVideoMimeTypes = hardwareMimes,
                supportedDisplayHdrTypes = displayHdrTypes,
                supportsHdr10HardwareDecode = hdr10HwDecode,
                supportsDolbyVisionHardwareDecode = dolbyVisionHwDecode,
                maxDisplayRefreshRate = maxRefreshRate,
                maxDisplayLongEdgePx = longEdge,
                maxDisplayShortEdgePx = shortEdge,
                isWideColorGamutDisplay = wideGamut,
                softwareVideoMimeTypes = softwareMimes,
                codecSupports = codecSupports,
            )
        }.getOrElse { conservativeFallback() }

        private fun buildSupport(
            codec: VideoCodecPreference,
            mime: String,
            hardwareMimes: Set<String>,
            softwareMimes: Set<String>,
            hwDecoderNames: Map<String, String>,
            hwMaxResolutionLabel: Map<String, String>,
            hw10Bit: Set<String>,
        ): CodecDecodeSupport = CodecDecodeSupport(
            codec = codec,
            hardwareSupported = mime in hardwareMimes,
            softwareSupported = mime in softwareMimes || mime == StreamMimeTypes.VIDEO_AV1,
            hardwareDecoderName = hwDecoderNames[mime].orEmpty(),
            maxHardwareResolutionLabel = hwMaxResolutionLabel[mime].orEmpty(),
            supports10BitHardware = mime in hw10Bit,
        )

        internal fun isSoftwareDecoderName(rawName: String): Boolean {
            val name = rawName.lowercase()
            return name.startsWith("omx.google.") ||
                name.startsWith("c2.android.") ||
                name.startsWith("c2.google.") ||
                name.contains(".sw.") ||
                name.contains("ffmpeg") ||
                name.contains("dav1d") ||
                name.contains("libvpx") ||
                name.contains("openh264")
        }

        private fun isHardwareVideoDecoder(info: MediaCodecInfo): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                if (info.isSoftwareOnly) return false
                if (info.isHardwareAccelerated) return true
            }
            return !isSoftwareDecoderName(info.name)
        }

        private fun resolveHardwareResolutionCapability(
            videoCaps: MediaCodecInfo.VideoCapabilities?,
        ): Pair<Int, String> {
            if (videoCaps == null) return 0 to ""
            return when {
                runCatching { videoCaps.areSizeAndRateSupported(7680, 4320, 30.0) }.getOrDefault(false) -> 8000 to "8K"
                runCatching { videoCaps.areSizeAndRateSupported(3840, 2160, 60.0) }.getOrDefault(false) -> 4060 to "4K60"
                runCatching { videoCaps.areSizeAndRateSupported(3840, 2160, 30.0) }.getOrDefault(false) -> 4030 to "4K"
                runCatching { videoCaps.areSizeAndRateSupported(2560, 1440, 60.0) }.getOrDefault(false) -> 2060 to "2K60"
                runCatching { videoCaps.areSizeAndRateSupported(1920, 1080, 60.0) }.getOrDefault(false) -> 1060 to "1080P60"
                runCatching { videoCaps.areSizeAndRateSupported(1920, 1080, 30.0) }.getOrDefault(false) -> 1030 to "1080P"
                runCatching { videoCaps.areSizeAndRateSupported(1280, 720, 30.0) }.getOrDefault(false) -> 720 to "720P"
                else -> {
                    val maxH = runCatching { videoCaps.supportedHeights.upper }.getOrDefault(0)
                    when {
                        maxH >= 4320 -> 8000 to "8K"
                        maxH >= 2160 -> 4030 to "4K"
                        maxH >= 1080 -> 1030 to "1080P"
                        maxH >= 720 -> 720 to "720P"
                        else -> 0 to ""
                    }
                }
            }
        }

        private fun has10BitProfile(
            mime: String,
            profileLevels: Array<MediaCodecInfo.CodecProfileLevel>?,
        ): Boolean {
            val entries = profileLevels ?: return false
            return when (mime) {
                StreamMimeTypes.VIDEO_H265 -> entries.any { entry ->
                    entry.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                        entry.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            entry.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus)
                }
                StreamMimeTypes.VIDEO_AV1 -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    entries.any { entry ->
                        entry.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10 ||
                            entry.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10 ||
                            entry.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10Plus
                    }
                } else {
                    false
                }
                else -> false
            }
        }

        private fun hasHdr10Profile(
            mime: String,
            profileLevels: Array<MediaCodecInfo.CodecProfileLevel>?,
        ): Boolean {
            val entries = profileLevels ?: return false
            return when (mime) {
                StreamMimeTypes.VIDEO_H265 -> entries.any { entry ->
                    entry.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                        entry.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            entry.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus)
                }
                StreamMimeTypes.VIDEO_AV1 -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    entries.any { entry ->
                        entry.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10 ||
                            entry.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10 ||
                            entry.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10Plus
                    }
                } else {
                    false
                }
                StreamMimeTypes.VIDEO_VP9 -> entries.any { entry ->
                    entry.profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            entry.profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR10Plus)
                }
                else -> false
            }
        }

        private fun detectDisplayHdrTypes(display: Display?): Set<VideoDynamicRange> {
            if (display == null) return emptySet()
            val rawTypes: IntArray = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val modeTypes = display.mode?.supportedHdrTypes
                if (modeTypes != null && modeTypes.isNotEmpty()) {
                    modeTypes
                } else {
                    @Suppress("DEPRECATION")
                    display.hdrCapabilities?.supportedHdrTypes ?: IntArray(0)
                }
            } else {
                @Suppress("DEPRECATION")
                display.hdrCapabilities?.supportedHdrTypes ?: IntArray(0)
            }
            val result = LinkedHashSet<VideoDynamicRange>()
            for (hdrType in rawTypes) {
                when (hdrType) {
                    Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> result.add(VideoDynamicRange.DOLBY_VISION)
                    Display.HdrCapabilities.HDR_TYPE_HDR10,
                    Display.HdrCapabilities.HDR_TYPE_HLG,
                    -> result.add(VideoDynamicRange.HDR)
                    else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                        hdrType == Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS
                    ) {
                        result.add(VideoDynamicRange.HDR)
                    }
                }
            }
            return result
        }
    }
}
