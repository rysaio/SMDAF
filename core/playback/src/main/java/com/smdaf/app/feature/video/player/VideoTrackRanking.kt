package com.smdaf.app.feature.video.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.data.bilibili.inferResolutionTier

internal data class ParsedTrackFormatMeta(
    val qualityId: Int = 0,
    val dynamicRange: VideoDynamicRange = VideoDynamicRange.SDR,
)

internal data class VideoTrackCandidate(
    val label: String,
    val qualityId: Int,
    val mimeType: String?,
    val bitrate: Int,
    val width: Int,
    val height: Int,
    val frameRate: Float,
    val dynamicRange: VideoDynamicRange,
)

internal fun encodeTrackFormatId(type: Int, index: Int, track: PlaybackTrack): String {
    val prefix = if (type == C.TRACK_TYPE_VIDEO) "v" else "a"
    return "$prefix:$index:qn=${track.qualityId}:dr=${track.dynamicRange.ordinal}"
}

internal fun parseTrackFormatMeta(formatId: String?): ParsedTrackFormatMeta {
    if (formatId.isNullOrBlank()) return ParsedTrackFormatMeta()
    var qn = 0
    var dr = VideoDynamicRange.SDR
    for (part in formatId.split(':')) {
        when {
            part.startsWith("qn=") -> qn = part.substringAfter("qn=").toIntOrNull() ?: 0
            part.startsWith("dr=") -> {
                val ordinal = part.substringAfter("dr=").toIntOrNull() ?: 0
                dr = VideoDynamicRange.entries.getOrElse(ordinal) { VideoDynamicRange.SDR }
            }
        }
    }
    return ParsedTrackFormatMeta(qualityId = qn, dynamicRange = dr)
}

@OptIn(UnstableApi::class)
internal fun resolveFormatDynamicRange(format: Format): VideoDynamicRange {
    val parsed = parseTrackFormatMeta(format.id).dynamicRange
    if (parsed != VideoDynamicRange.SDR) return parsed
    if (format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION) return VideoDynamicRange.DOLBY_VISION
    val colorInfo: ColorInfo = format.colorInfo ?: return VideoDynamicRange.SDR
    return when (colorInfo.colorTransfer) {
        C.COLOR_TRANSFER_ST2084,
        C.COLOR_TRANSFER_HLG,
        -> VideoDynamicRange.HDR
        else -> VideoDynamicRange.SDR
    }
}

@OptIn(UnstableApi::class)
internal fun PlaybackTrack.toVideoCandidate(): VideoTrackCandidate = VideoTrackCandidate(
    label = qualityLabel,
    qualityId = qualityId,
    mimeType = videoMimeType,
    bitrate = bandwidth,
    width = width,
    height = height,
    frameRate = frameRate,
    dynamicRange = dynamicRange,
)

@OptIn(UnstableApi::class)
internal fun Format.toVideoCandidate(): VideoTrackCandidate {
    val meta = parseTrackFormatMeta(id)
    val effectiveBitrate = when {
        bitrate != Format.NO_VALUE && bitrate > 0 -> bitrate
        averageBitrate != Format.NO_VALUE && averageBitrate > 0 -> averageBitrate
        peakBitrate != Format.NO_VALUE && peakBitrate > 0 -> peakBitrate
        else -> 0
    }
    val fps = if (frameRate != Format.NO_VALUE.toFloat() && frameRate > 0f) frameRate else 0f
    val fallbackLabel = label ?: height.takeIf { it > 0 }?.let { "${it}P" } ?: "自动"
    return VideoTrackCandidate(
        label = fallbackLabel,
        qualityId = meta.qualityId,
        mimeType = sampleMimeType,
        bitrate = effectiveBitrate,
        width = width.coerceAtLeast(0),
        height = height.coerceAtLeast(0),
        frameRate = fps,
        dynamicRange = resolveFormatDynamicRange(this),
    )
}

/**
 * 编解码器压缩效率权重（相对 AVC 1.00）：
 * - 在同档位（如 1080P+ / 1080P60 / 4K）内结合实际码率计算「等效有效码率」，
 *   既体现 AV1 / HEVC / VP9 单位码率画质优势，又避免盲目选择被过度压低码率的轨道。
 */
@OptIn(UnstableApi::class)
internal fun codecEfficiencyFactor(mimeType: String?): Double = when (mimeType) {
    MimeTypes.VIDEO_AV1 -> 1.45
    MimeTypes.VIDEO_DOLBY_VISION -> 1.40
    MimeTypes.VIDEO_H265 -> 1.32
    MimeTypes.VIDEO_VP9 -> 1.25
    MimeTypes.VIDEO_H264 -> 1.00
    else -> 0.95
}

@OptIn(UnstableApi::class)
internal fun codecTieBreakPriority(mimeType: String?): Int = when (mimeType) {
    MimeTypes.VIDEO_AV1 -> 5
    MimeTypes.VIDEO_DOLBY_VISION -> 4
    MimeTypes.VIDEO_H265 -> 3
    MimeTypes.VIDEO_VP9 -> 2
    MimeTypes.VIDEO_H264 -> 1
    else -> 0
}

internal fun effectiveVideoBitrate(bitrate: Int, mimeType: String?): Double =
    bitrate.coerceAtLeast(0).toDouble() * codecEfficiencyFactor(mimeType)

/**
 * 统一画质档位权重：
 * - 显式区分 B 站同 1080 高度的 `1080P (80)`、`1080P+ (112)`、`1080P60 (116)`，以及 4K / HDR / 杜比视界 / 8K；
 * - 兼容未来其他视频站点（无 B 站 `qn` 时按短边/等效分辨率 + 高帧率 + 码率 + 动态范围无缝映射至同一标尺）；
 * - 当设备不支持 HDR 或杜比视界硬解/显示时，将对应轨道权重压至 SDR 之下，避免发灰、低对比度或偏色。
 */
internal fun qualityTierRank(
    candidate: VideoTrackCandidate,
    dynamicRangeSupported: Boolean,
): Int {
    if (candidate.dynamicRange != VideoDynamicRange.SDR && !dynamicRangeSupported) {
        return -100 - candidate.dynamicRange.rank
    }
    val bilibiliBase = when (candidate.qualityId) {
        127 -> 1270
        126 -> 1260
        125 -> 1250
        120 -> if (candidate.frameRate >= 50f) 1230 else 1200
        116 -> 1160
        112 -> 1120
        80 -> 800
        74 -> 740
        64 -> 640
        32 -> 320
        16 -> 160
        else -> null
    }
    if (bilibiliBase != null) return bilibiliBase

    val tier = inferResolutionTier(candidate.width, candidate.height)
    val effectiveBps = effectiveVideoBitrate(candidate.bitrate, candidate.mimeType)
    val base = when {
        tier >= 4320 -> if (candidate.frameRate >= 50f) 1300 else 1270
        tier >= 2160 -> if (candidate.frameRate >= 50f) 1230 else 1200
        tier >= 1440 -> if (candidate.frameRate >= 50f) 1195 else 1180
        tier >= 1080 -> when {
            candidate.frameRate >= 50f -> 1160
            effectiveBps >= 4_500_000.0 -> 1120
            else -> 800
        }
        tier >= 720 -> if (candidate.frameRate >= 50f) 740 else 640
        tier >= 480 -> 320
        tier >= 360 -> 160
        tier > 0 -> (tier * 4) / 10
        else -> 0
    }
    val drBonus = when (candidate.dynamicRange) {
        VideoDynamicRange.DOLBY_VISION -> 60
        VideoDynamicRange.HDR -> 50
        VideoDynamicRange.SDR -> 0
    }
    return base + drBonus
}

internal fun <T> rankVideoCandidates(
    items: List<T>,
    capabilities: VideoDeviceCapabilities,
    selector: (T) -> VideoTrackCandidate,
): List<T> = items.sortedWith(
    compareByDescending<T> { item ->
        capabilities.supportsDynamicRange(selector(item).dynamicRange)
    }.thenByDescending { item ->
        val c = selector(item)
        qualityTierRank(c, capabilities.supportsDynamicRange(c.dynamicRange))
    }.thenByDescending { item ->
        capabilities.supportsHardwareDecode(selector(item).mimeType)
    }.thenByDescending { item ->
        val c = selector(item)
        effectiveVideoBitrate(c.bitrate, c.mimeType)
    }.thenByDescending { item ->
        selector(item).frameRate
    }.thenByDescending { item ->
        codecTieBreakPriority(selector(item).mimeType)
    }.thenByDescending { item ->
        selector(item).bitrate
    },
)

/**
 * 为「自动」画质模式选择综合最优轨：
 * 1. 仅从设备实际支持动态范围的轨道中选择（有支持轨时绝不自动选中无硬解/无屏显支持的 HDR 或杜比视界）；
 * 2. 优先硬件解码轨道（避免无 AV1 硬解机型自动落入软解 AV1 掉帧）；
 * 3. 在 1080P/2K 常规手机屏上，若同时存在 4K/1080P60/1080P+ 等高画质轨，自动模式跳过 8K 以避免极端带宽开销
 *    （8K 仍在手动画质菜单顶部可供显式切换）。
 */
internal fun <T> selectAutoVideoCandidate(
    rankedItems: List<T>,
    capabilities: VideoDeviceCapabilities,
    selector: (T) -> VideoTrackCandidate,
): T? {
    if (rankedItems.isEmpty()) return null
    val drSupported = rankedItems.filter { capabilities.supportsDynamicRange(selector(it).dynamicRange) }
        .ifEmpty { rankedItems }
    val hwPreferred = drSupported.filter { capabilities.supportsHardwareDecode(selector(it).mimeType) }
        .ifEmpty { drSupported }
    val allowAuto8k = capabilities.maxDisplayShortEdgePx >= 2160
    if (!allowAuto8k) {
        val non8k = hwPreferred.filterNot { item ->
            val c = selector(item)
            c.qualityId == 127 || inferResolutionTier(c.width, c.height) >= 4320
        }
        if (non8k.isNotEmpty()) return non8k.first()
    }
    return hwPreferred.first()
}

/**
 * 在构建 DASH 源前过滤不可用轨道：
 * - 移除解码失败黑名单中的 MIME 与动态范围；
 * - 若设备不具备真实 HDR / 杜比视界硬解 + 显示支持且存在 SDR 备选轨，则提前剔除不支持的 HDR/DV 轨，
 *   防止渲染管线降级为发灰/低对比度或紫绿偏色。
 */
internal fun filterPlayableVideoTracks(
    tracks: List<PlaybackTrack>,
    capabilities: VideoDeviceCapabilities,
    excludedVideoMimeTypes: Set<String> = emptySet(),
    excludedDynamicRanges: Set<VideoDynamicRange> = emptySet(),
): List<PlaybackTrack> {
    val mimeAllowed = tracks.filter { track ->
        track.videoMimeType !in excludedVideoMimeTypes &&
            track.dynamicRange !in excludedDynamicRanges
    }
    if (mimeAllowed.isEmpty()) return emptyList()
    val drSupported = mimeAllowed.filter { capabilities.supportsDynamicRange(it.dynamicRange) }
    return drSupported.ifEmpty { mimeAllowed }
}

@OptIn(UnstableApi::class)
internal fun preferredVideoMimeTypes(capabilities: VideoDeviceCapabilities): Array<String> {
    val baseOrder = listOf(
        MimeTypes.VIDEO_AV1,
        MimeTypes.VIDEO_H265,
        MimeTypes.VIDEO_VP9,
        MimeTypes.VIDEO_H264,
    )
    val hw = baseOrder.filter { capabilities.supportsHardwareDecode(it) }
    val sw = baseOrder.filterNot { capabilities.supportsHardwareDecode(it) }
    return (hw + sw).toTypedArray()
}

@OptIn(UnstableApi::class)
internal val PREFERRED_AUDIO_MIME_TYPES: Array<String> = arrayOf(
    MimeTypes.AUDIO_FLAC,
    MimeTypes.AUDIO_E_AC3_JOC,
    MimeTypes.AUDIO_E_AC3,
    MimeTypes.AUDIO_OPUS,
    MimeTypes.AUDIO_AAC,
    MimeTypes.AUDIO_AC3,
)
