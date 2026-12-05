package com.smdaf.app.feature.video.player

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import com.smdaf.app.data.bilibili.VideoDynamicRange

/**
 * 设备端实际视频硬解与屏幕动态范围能力画像：
 * - 通过 `MediaCodecList` 区分真实硬件解码器与软件解码器（避免无 AV1 硬解机型误选软解 AV1 卡顿掉帧）；
 * - 通过 `Display` 检测屏幕是否真实支持 HDR10/HLG/杜比视界，避免无 HDR 硬件链路时硬播 HDR 导致发灰/低对比度或偏色。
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

    companion object {
        @OptIn(UnstableApi::class)
        fun conservativeFallback(): VideoDeviceCapabilities = VideoDeviceCapabilities(
            hardwareVideoMimeTypes = setOf(MimeTypes.VIDEO_H264, MimeTypes.VIDEO_H265),
            supportedDisplayHdrTypes = emptySet(),
            supportsHdr10HardwareDecode = false,
            supportsDolbyVisionHardwareDecode = false,
            maxDisplayRefreshRate = 60f,
            maxDisplayLongEdgePx = 1920,
            maxDisplayShortEdgePx = 1080,
            isWideColorGamutDisplay = false,
        )

        @OptIn(UnstableApi::class)
        fun detect(context: Context): VideoDeviceCapabilities = runCatching {
            val hardwareMimes = LinkedHashSet<String>()
            var hdr10HwDecode = false
            var dolbyVisionHwDecode = false

            val codecInfos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            for (info in codecInfos) {
                if (info.isEncoder) continue
                if (!isHardwareVideoDecoder(info)) continue
                for (rawType in info.supportedTypes) {
                    val mime = rawType.lowercase()
                    if (!mime.startsWith("video/")) continue
                    hardwareMimes.add(mime)
                    if (mime == MimeTypes.VIDEO_DOLBY_VISION) {
                        dolbyVisionHwDecode = true
                    }
                    if (mime == MimeTypes.VIDEO_H265 ||
                        mime == MimeTypes.VIDEO_AV1 ||
                        mime == MimeTypes.VIDEO_VP9
                    ) {
                        val caps = runCatching { info.getCapabilitiesForType(rawType) }.getOrNull()
                        if (caps != null && hasHdr10Profile(mime, caps.profileLevels)) {
                            hdr10HwDecode = true
                        }
                    }
                }
            }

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
            )
        }.getOrElse { conservativeFallback() }

        private fun isHardwareVideoDecoder(info: MediaCodecInfo): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                if (info.isSoftwareOnly) return false
                if (info.isHardwareAccelerated) return true
            }
            val name = info.name.lowercase()
            return !name.startsWith("omx.google.") &&
                !name.startsWith("c2.android.") &&
                !name.startsWith("c2.google.") &&
                !name.contains(".sw.") &&
                !name.contains("ffmpeg") &&
                !name.contains("dav1d")
        }

        @OptIn(UnstableApi::class)
        private fun hasHdr10Profile(
            mime: String,
            profileLevels: Array<MediaCodecInfo.CodecProfileLevel>?,
        ): Boolean {
            val entries = profileLevels ?: return false
            return when (mime) {
                MimeTypes.VIDEO_H265 -> entries.any { entry ->
                    entry.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                        entry.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            entry.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus)
                }
                MimeTypes.VIDEO_AV1 -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    entries.any { entry ->
                        entry.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10 ||
                            entry.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10 ||
                            entry.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10Plus
                    }
                } else {
                    false
                }
                MimeTypes.VIDEO_VP9 -> entries.any { entry ->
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
