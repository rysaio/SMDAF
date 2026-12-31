package com.smdaf.app.feature.video.player.stream

import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.data.bilibili.inferResolutionTier
import com.smdaf.app.domain.VideoCodecPreference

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

internal fun encodeTrackFormatId(isVideo: Boolean, index: Int, track: PlaybackTrack): String {
    val prefix = if (isVideo) "v" else "a"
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

internal val PlaybackTrack.videoMimeType: String?
    get() = resolveVideoSampleMimeType(codec = codec, fallbackMimeType = mimeType)

internal val PlaybackTrack.audioMimeType: String?
    get() {
        val resolved = resolveAudioSampleMimeType(codec = codec, fallbackMimeType = mimeType)
        return if (isDolbyAtmos && resolved == StreamMimeTypes.AUDIO_E_AC3) {
            StreamMimeTypes.AUDIO_E_AC3_JOC
        } else {
            resolved
        }
    }

internal fun resolveVideoSampleMimeType(codec: String, fallbackMimeType: String = ""): String? {
    val lower = codec.trim().lowercase()
    return when {
        lower.startsWith("dvh1") || lower.startsWith("dvhe") || lower.startsWith("dav1") || lower.startsWith("dvav") ->
            StreamMimeTypes.VIDEO_DOLBY_VISION
        lower.startsWith("av01") || lower == "av1" -> StreamMimeTypes.VIDEO_AV1
        lower.startsWith("hev1") || lower.startsWith("hvc1") || lower == "hevc" || lower == "h265" ->
            StreamMimeTypes.VIDEO_H265
        lower.startsWith("vp09") || lower.startsWith("vp9") -> StreamMimeTypes.VIDEO_VP9
        lower.startsWith("avc") || lower == "h264" -> StreamMimeTypes.VIDEO_H264
        fallbackMimeType.isNotBlank() && StreamMimeTypes.isVideo(fallbackMimeType) &&
            fallbackMimeType != StreamMimeTypes.VIDEO_MP4 && fallbackMimeType != StreamMimeTypes.VIDEO_WEBM ->
            fallbackMimeType.lowercase()
        else -> null
    }
}

internal fun resolveAudioSampleMimeType(codec: String, fallbackMimeType: String = ""): String? {
    val lower = codec.trim().lowercase()
    return when {
        lower.startsWith("flac") -> StreamMimeTypes.AUDIO_FLAC
        lower.startsWith("ec+3") || lower == "eac3-joc" -> StreamMimeTypes.AUDIO_E_AC3_JOC
        lower.startsWith("ec-3") || lower.startsWith("eac3") -> StreamMimeTypes.AUDIO_E_AC3
        lower.startsWith("ac-3") || lower.startsWith("ac3") -> StreamMimeTypes.AUDIO_AC3
        lower.startsWith("opus") -> StreamMimeTypes.AUDIO_OPUS
        lower.startsWith("mp4a") -> StreamMimeTypes.AUDIO_AAC
        fallbackMimeType.equals(StreamMimeTypes.AUDIO_FLAC, ignoreCase = true) -> StreamMimeTypes.AUDIO_FLAC
        else -> null
    }
}

internal fun shortVideoCodecLabel(mimeType: String?, rawCodec: String = ""): String? {
    val resolved = mimeType ?: resolveVideoSampleMimeType(rawCodec)
    return when (resolved) {
        StreamMimeTypes.VIDEO_AV1 -> "AV1"
        StreamMimeTypes.VIDEO_H265 -> "HEVC"
        StreamMimeTypes.VIDEO_H264 -> "AVC"
        StreamMimeTypes.VIDEO_VP9 -> "VP9"
        StreamMimeTypes.VIDEO_DOLBY_VISION -> "DV"
        else -> null
    }
}

internal fun videoCodecPreferenceToMime(preference: VideoCodecPreference): String? = when (preference) {
    VideoCodecPreference.AUTO -> null
    VideoCodecPreference.AV1 -> StreamMimeTypes.VIDEO_AV1
    VideoCodecPreference.HEVC -> StreamMimeTypes.VIDEO_H265
    VideoCodecPreference.AVC -> StreamMimeTypes.VIDEO_H264
}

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

/**
 * 编解码器压缩效率权重（相对 AVC 1.00）：
 * - AV1 (1.65) 在常见 B 站高码率 1080P+/1080P60/4K（码率约为 HEVC 75%~95%）中自动胜出；
 * - 针对 B 站普通 1080P (qn=80) 部分视频将 AV1 激进压码到低码率（< 1.8 Mbps）导致涂抹发糊的情况，
 *   通过 `effectiveVideoBitrate` 在低码率区间平滑收敛 AV1 系数至 1.18，自动保护画质选用更高码率的 HEVC / AVC。
 */
internal fun codecEfficiencyFactor(mimeType: String?): Double = when (mimeType) {
    StreamMimeTypes.VIDEO_AV1 -> 1.65
    StreamMimeTypes.VIDEO_DOLBY_VISION -> 1.42
    StreamMimeTypes.VIDEO_H265 -> 1.32
    StreamMimeTypes.VIDEO_VP9 -> 1.25
    StreamMimeTypes.VIDEO_H264 -> 1.00
    else -> 0.95
}

internal fun codecTieBreakPriority(mimeType: String?): Int = when (mimeType) {
    StreamMimeTypes.VIDEO_AV1 -> 5
    StreamMimeTypes.VIDEO_DOLBY_VISION -> 4
    StreamMimeTypes.VIDEO_H265 -> 3
    StreamMimeTypes.VIDEO_VP9 -> 2
    StreamMimeTypes.VIDEO_H264 -> 1
    else -> 0
}

internal fun effectiveVideoBitrate(bitrate: Int, mimeType: String?): Double {
    val safeBitrate = bitrate.coerceAtLeast(0).toDouble()
    val factor = if (mimeType == StreamMimeTypes.VIDEO_AV1 && safeBitrate in 1.0..2_400_000.0) {
        // 低于 1.8Mbps 区间收敛至 1.18；1.8Mbps..2.4Mbps 平滑过渡至 1.65
        val t = ((safeBitrate - 1_600_000.0) / 800_000.0).coerceIn(0.0, 1.0)
        1.18 + (1.65 - 1.18) * t
    } else {
        codecEfficiencyFactor(mimeType)
    }
    return safeBitrate * factor
}

/**
 * 统一画质档位权重：
 * - 显式区分 B 站同 1080 高度的 `1080P (80)`、`1080P+ (112)`、`1080P60 (116)`，以及 4K / HDR / 杜比视界 / 8K；
 * - 兼容未来其他视频站点（无 B 站 `qn` 时按短边/等效分辨率 + 高帧率 + 码率 + 动态范围无缝映射至同一标尺）；
 * - 当设备与当前内核均不支持该动态范围时，将对应轨道权重压至 SDR 之下，避免发灰或偏色。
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

/**
 * 综合排序视频候选轨：
 * - `AUTO` 模式：结合设备硬解能力，同档位优先硬解轨与等效画质更高的高压缩比编码（支持 AV1 硬解时自动优先 AV1）；
 * - 显式编码模式（`AV1` / `HEVC` / `AVC`）：参考 PiliPlus 策略，同画质档位内首选用户指定编码，缺失时按硬解能力回退次选编码。
 */
internal fun <T> rankVideoCandidates(
    items: List<T>,
    capabilities: VideoDeviceCapabilities,
    codecPreference: VideoCodecPreference = VideoCodecPreference.AUTO,
    allowHdrToneMapping: Boolean = false,
    selector: (T) -> VideoTrackCandidate,
): List<T> {
    val explicitPreferredMime = videoCodecPreferenceToMime(codecPreference)
    fun isPlayableDynamicRange(dr: VideoDynamicRange): Boolean =
        capabilities.supportsDynamicRange(dr) || (allowHdrToneMapping && dr == VideoDynamicRange.HDR)

    return items.sortedWith(
        compareByDescending<T> { item ->
            isPlayableDynamicRange(selector(item).dynamicRange)
        }.thenByDescending { item ->
            val c = selector(item)
            qualityTierRank(c, isPlayableDynamicRange(c.dynamicRange))
        }.thenByDescending { item ->
            explicitPreferredMime != null && selector(item).mimeType == explicitPreferredMime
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
}

/**
 * 为「自动」画质模式选择综合最优轨：
 * 1. 仅从设备原生支持动态范围的轨道中自动挑选（SDR 屏自动模式不抢选 HDR/杜比视界，避免色偏或额外色调映射开销）；
 * 2. 若用户指定了显式编码（AV1/HEVC/AVC）且在可用轨中存在，优先满足用户编码偏好；否则在 `AUTO` 模式下优先硬件解码轨道；
 * 3. 在 1080P/2K 常规手机屏上，若同时存在 4K/1080P60/1080P+ 等高画质轨，自动模式跳过 8K（8K 仍在手动画质菜单顶部可供显式切换）。
 */
internal fun <T> selectAutoVideoCandidate(
    rankedItems: List<T>,
    capabilities: VideoDeviceCapabilities,
    codecPreference: VideoCodecPreference = VideoCodecPreference.AUTO,
    selector: (T) -> VideoTrackCandidate,
): T? {
    if (rankedItems.isEmpty()) return null
    val drSupported = rankedItems.filter { capabilities.supportsDynamicRange(selector(it).dynamicRange) }
        .ifEmpty { rankedItems }
    val explicitPreferredMime = videoCodecPreferenceToMime(codecPreference)
    val decodePreferred = when {
        explicitPreferredMime != null -> {
            // 用户显式指定编码时，保留已按「画质档位 > 指定编码 > 硬解」排好序的序列，避免仅因无硬解就把用户选定的 AV1 过滤掉
            drSupported
        }
        else -> {
            drSupported.filter { capabilities.supportsHardwareDecode(selector(it).mimeType) }
                .ifEmpty { drSupported }
        }
    }
    val allowAuto8k = capabilities.maxDisplayShortEdgePx >= 2160
    if (!allowAuto8k) {
        val non8k = decodePreferred.filterNot { item ->
            val c = selector(item)
            c.qualityId == 127 || inferResolutionTier(c.width, c.height) >= 4320
        }
        if (non8k.isNotEmpty()) return non8k.first()
    }
    return decodePreferred.first()
}

/**
 * 在加载或构建清单前过滤不可用轨道：
 * - 移除解码失败黑名单中的 MIME 与动态范围；
 * - 对不支持 HDR 色调映射的内核（Media3），在设备无真实 HDR/杜比视界链路且存在 SDR 备选轨时提前剔除；
 * - 对支持 libplacebo 色调映射的内核（libmpv），允许保留 HDR10/HLG 轨供高画质手动切换（仅剔除无链路支持的杜比视界）。
 */
internal fun filterPlayableVideoTracks(
    tracks: List<PlaybackTrack>,
    capabilities: VideoDeviceCapabilities,
    excludedVideoMimeTypes: Set<String> = emptySet(),
    excludedDynamicRanges: Set<VideoDynamicRange> = emptySet(),
    allowHdrToneMapping: Boolean = false,
): List<PlaybackTrack> {
    val mimeAllowed = tracks.filter { track ->
        track.videoMimeType !in excludedVideoMimeTypes &&
            track.dynamicRange !in excludedDynamicRanges
    }
    if (mimeAllowed.isEmpty()) return emptyList()
    val drSupported = mimeAllowed.filter { track ->
        capabilities.supportsDynamicRange(track.dynamicRange) ||
            (allowHdrToneMapping && track.dynamicRange == VideoDynamicRange.HDR)
    }
    return drSupported.ifEmpty { mimeAllowed }
}

internal fun preferredVideoMimeTypes(
    capabilities: VideoDeviceCapabilities,
    codecPreference: VideoCodecPreference = VideoCodecPreference.AUTO,
): Array<String> {
    val baseOrder = listOf(
        StreamMimeTypes.VIDEO_AV1,
        StreamMimeTypes.VIDEO_H265,
        StreamMimeTypes.VIDEO_VP9,
        StreamMimeTypes.VIDEO_H264,
    )
    val explicitMime = videoCodecPreferenceToMime(codecPreference)
    val hw = baseOrder.filter { capabilities.supportsHardwareDecode(it) && it != explicitMime }
    val sw = baseOrder.filter { !capabilities.supportsHardwareDecode(it) && it != explicitMime }
    val ordered = buildList {
        if (explicitMime != null) add(explicitMime)
        addAll(hw)
        addAll(sw)
    }
    return ordered.toTypedArray()
}

internal val PREFERRED_AUDIO_MIME_TYPES: Array<String> = arrayOf(
    StreamMimeTypes.AUDIO_FLAC,
    StreamMimeTypes.AUDIO_E_AC3_JOC,
    StreamMimeTypes.AUDIO_E_AC3,
    StreamMimeTypes.AUDIO_OPUS,
    StreamMimeTypes.AUDIO_AAC,
    StreamMimeTypes.AUDIO_AC3,
)

internal fun rankAudioTracks(
    tracks: List<PlaybackTrack>,
    excludedAudioMimeTypes: Set<String> = emptySet(),
): List<PlaybackTrack> {
    val filtered = tracks.filter { it.audioMimeType !in excludedAudioMimeTypes }.ifEmpty { tracks }
    return filtered.sortedWith(
        compareByDescending<PlaybackTrack> { track ->
            val idx = PREFERRED_AUDIO_MIME_TYPES.indexOf(track.audioMimeType)
            if (idx >= 0) PREFERRED_AUDIO_MIME_TYPES.size - idx else 0
        }.thenByDescending { it.bandwidth }
            .thenByDescending { it.qualityId },
    )
}

internal fun PlaybackSource.Dash.rankedVideoTracks(
    capabilities: VideoDeviceCapabilities,
    codecPreference: VideoCodecPreference,
    excludedVideoMimeTypes: Set<String> = emptySet(),
    excludedDynamicRanges: Set<VideoDynamicRange> = emptySet(),
    allowHdrToneMapping: Boolean = false,
): List<PlaybackTrack> {
    val playableVideos = filterPlayableVideoTracks(
        tracks = video,
        capabilities = capabilities,
        excludedVideoMimeTypes = excludedVideoMimeTypes,
        excludedDynamicRanges = excludedDynamicRanges,
        allowHdrToneMapping = allowHdrToneMapping,
    ).ifEmpty {
        video.filter { it.videoMimeType !in excludedVideoMimeTypes }.ifEmpty { video }
    }
    return rankVideoCandidates(
        items = playableVideos,
        capabilities = capabilities,
        codecPreference = codecPreference,
        allowHdrToneMapping = allowHdrToneMapping,
        selector = PlaybackTrack::toVideoCandidate,
    )
}

internal fun List<PlaybackTrack>.selectTargetVideoTrack(
    preferredQualityLabel: String?,
    capabilities: VideoDeviceCapabilities,
    codecPreference: VideoCodecPreference,
): PlaybackTrack? {
    if (isEmpty()) return null
    return preferredQualityLabel?.let { wanted -> firstOrNull { it.qualityLabel == wanted } }
        ?: selectAutoVideoCandidate(
            rankedItems = this,
            capabilities = capabilities,
            codecPreference = codecPreference,
            selector = PlaybackTrack::toVideoCandidate,
        )
        ?: firstOrNull()
}
