package com.smdaf.app.feature.video.player.engine.mpv

import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.feature.video.player.stream.CdnRoutes
import com.smdaf.app.feature.video.player.stream.StreamMimeTypes
import com.smdaf.app.feature.video.player.stream.VideoDeviceCapabilities
import com.smdaf.app.feature.video.player.stream.audioMimeType
import com.smdaf.app.feature.video.player.stream.filterPlayableVideoTracks
import com.smdaf.app.feature.video.player.stream.rankAudioTracks
import com.smdaf.app.feature.video.player.stream.rankVideoCandidates
import com.smdaf.app.feature.video.player.stream.selectAutoVideoCandidate
import com.smdaf.app.feature.video.player.stream.shortVideoCodecLabel
import com.smdaf.app.feature.video.player.stream.toVideoCandidate
import com.smdaf.app.feature.video.player.stream.videoMimeType
import java.io.File

internal data class MpvPlaybackPlan(
    val videoUrl: String,
    val audioUrl: String?,
    val extraPartUrls: List<String>,
    val headers: Map<String, String>,
    val qualities: List<String>,
    val selectedQualityLabel: String,
    val selectedVideoCodecLabel: String?,
    val selectedVideoMimeType: String?,
    val selectedAudioMimeType: String?,
    val selectedDynamicRange: VideoDynamicRange,
    val selectedFrameRate: Float,
    val durationMs: Long,
    val localVideo: Boolean = false,
)

/**
 * 面向 libmpv 内核的 DASH / Progressive 选流、画质切换与容错回退规划器（纯 Kotlin，可完整 JVM 单测）：
 * - 复用 `stream/StreamSelection.kt` 的设备硬解检测与编码偏好排序，并开启 `allowHdrToneMapping = true`
 *   使 libplacebo 在 SDR 屏幕上也能按需手动选择 HDR10 轨道进行高质量色调映射；
 * - 独立管理每条音视频轨的 `CdnRoutes` 备用地址，在加载失败时先切备用 CDN，再依次降级动态范围、视频编码与音频编码。
 */
internal class MpvTrackPlanner(
    private val source: PlaybackSource,
    private val capabilities: VideoDeviceCapabilities,
    private val preferredAudioId: Int? = null,
    private val onHostFailed: (host: String, statusCode: Int?) -> Unit = { _, _ -> },
) {
    private val routes = CdnRoutes(
        groups = when (source) {
            is PlaybackSource.Dash -> (source.video + source.audio).map { it.urls }
            is PlaybackSource.Progressive -> source.parts.map { it.urls }
        },
        onHostFailed = onHostFailed,
    )

    private val excludedVideoMimes = LinkedHashSet<String>()
    private val excludedAudioMimes = LinkedHashSet<String>()
    private val excludedDynamicRanges = LinkedHashSet<VideoDynamicRange>()

    private var activeVideoPrimaryUrl: String? = null
    private var activeAudioPrimaryUrl: String? = null
    private var activeVideoTrack: PlaybackTrack? = null
    var activeAudioTrack: PlaybackTrack? = null
        private set

    fun plan(
        preferredQuality: String?,
        codecPreference: VideoCodecPreference,
    ): MpvPlaybackPlan? = when (source) {
        is PlaybackSource.Progressive -> planProgressive(source)
        is PlaybackSource.Dash -> planDash(source, preferredQuality, codecPreference)
    }

    fun withLocalVideo(
        dash: MpvPlaybackPlan,
        prepared: File?,
        preparedQuality: String?,
        cachedOriginal: (PlaybackTrack?) -> File?,
    ): MpvPlaybackPlan {
        if (source !is PlaybackSource.Dash) return dash
        if (prepared != null) return dash.copy(
            videoUrl = prepared.absolutePath,
            localVideo = true,
            selectedQualityLabel = preparedQuality ?: dash.selectedQualityLabel,
            selectedVideoCodecLabel = shortVideoCodecLabel(StreamMimeTypes.VIDEO_H264),
            selectedVideoMimeType = StreamMimeTypes.VIDEO_H264,
            selectedDynamicRange = VideoDynamicRange.SDR,
            selectedFrameRate = 0f,
        )
        val cached = cachedOriginal(activeVideoTrack) ?: return dash
        return dash.copy(videoUrl = cached.absolutePath, localVideo = true)
    }

    /** 尝试将当前失败的视频或音频轨道切换至下一个可用 CDN 备用镜像。 */
    fun advanceCdnOnLoadFailure(
        statusCode: Int? = null,
        preferredQuality: String?,
        codecPreference: VideoCodecPreference,
    ): MpvPlaybackPlan? {
        val videoPrimary = activeVideoPrimaryUrl
        val audioPrimary = activeAudioPrimaryUrl
        var advanced = false
        if (videoPrimary != null && routes.hasBackup(videoPrimary)) {
            val failedUrl = routes.current(videoPrimary)
            if (routes.advance(videoPrimary, failedUrl, statusCode)) {
                advanced = true
            }
        }
        if (!advanced && audioPrimary != null && routes.hasBackup(audioPrimary)) {
            val failedAudio = routes.current(audioPrimary)
            if (routes.advance(audioPrimary, failedAudio, statusCode)) {
                advanced = true
            }
        }
        return if (advanced) plan(preferredQuality, codecPreference) else null
    }

    /** 当前轨无法解码或线路耗尽时，按「动态范围 HDR/DV -> 视频编码 -> 音频编码」顺序回退并生成新计划。 */
    fun fallbackAfterDecodeOrTrackError(
        preferredQuality: String?,
        codecPreference: VideoCodecPreference,
    ): MpvPlaybackPlan? {
        val dash = source as? PlaybackSource.Dash ?: return null
        val currentVideo = activeVideoTrack
        if (currentVideo != null) {
            if (currentVideo.dynamicRange != VideoDynamicRange.SDR &&
                excludedDynamicRanges.add(currentVideo.dynamicRange) &&
                dash.video.any { it.videoMimeType !in excludedVideoMimes && it.dynamicRange !in excludedDynamicRanges }
            ) {
                return plan(preferredQuality, codecPreference)
            }
            val videoMime = currentVideo.videoMimeType
            if (videoMime != null &&
                excludedVideoMimes.add(videoMime) &&
                dash.video.any { it.videoMimeType !in excludedVideoMimes }
            ) {
                return plan(preferredQuality, codecPreference)
            }
        }
        val currentAudio = activeAudioTrack
        val audioMime = currentAudio?.audioMimeType
        if (audioMime != null &&
            excludedAudioMimes.add(audioMime) &&
            dash.audio.any { it.audioMimeType !in excludedAudioMimes }
        ) {
            return plan(preferredQuality, codecPreference)
        }
        return null
    }

    /**
     * 当视频流已正常加载但外部 DASH 音轨缺失或加载失败时，在不重载视频的前提下切换下一条备用音频 CDN，
     * 线路耗尽则降级音频编码（如 Hi-Res FLAC / 杜比全景声 -> AAC）并返回新的外部音轨 URL。
     */
    fun advanceAudioOnMissingOrFailedTrack(statusCode: Int? = null): String? {
        val audioPrimary = activeAudioPrimaryUrl
        if (audioPrimary != null && routes.hasBackup(audioPrimary)) {
            val failedUrl = routes.current(audioPrimary)
            if (routes.advance(audioPrimary, failedUrl, statusCode)) {
                return routes.current(audioPrimary)
            }
        }
        val dash = source as? PlaybackSource.Dash ?: return null
        val currentMime = activeAudioTrack?.audioMimeType ?: return null
        if (dash.audio.none { it.audioMimeType != currentMime && it.audioMimeType !in excludedAudioMimes }) return null
        excludedAudioMimes.add(currentMime)
        val nextAudio = rankAudioTracks(dash.audio, excludedAudioMimes).firstOrNull() ?: return null
        val nextPrimary = nextAudio.urls.firstOrNull() ?: return null
        activeAudioTrack = nextAudio
        activeAudioPrimaryUrl = nextPrimary
        return routes.current(nextPrimary)
    }

    private fun planProgressive(progressive: PlaybackSource.Progressive): MpvPlaybackPlan? {
        val firstPart = progressive.parts.firstOrNull() ?: return null
        val primaryUrl = firstPart.urls.firstOrNull() ?: return null
        activeVideoPrimaryUrl = primaryUrl
        activeAudioPrimaryUrl = null
        activeVideoTrack = null
        activeAudioTrack = null
        val extraUrls = progressive.parts.drop(1).mapNotNull { part ->
            part.urls.firstOrNull()?.let(routes::current)
        }
        val totalDuration = progressive.parts.sumOf { it.durationMs.coerceAtLeast(0L) }
        return MpvPlaybackPlan(
            videoUrl = routes.current(primaryUrl),
            audioUrl = null,
            extraPartUrls = extraUrls,
            headers = progressive.headers,
            qualities = listOf(progressive.qualityLabel),
            selectedQualityLabel = progressive.qualityLabel,
            selectedVideoCodecLabel = null,
            selectedVideoMimeType = null,
            selectedAudioMimeType = null,
            selectedDynamicRange = VideoDynamicRange.SDR,
            selectedFrameRate = 0f,
            durationMs = totalDuration,
        )
    }

    private fun planDash(
        dash: PlaybackSource.Dash,
        preferredQuality: String?,
        codecPreference: VideoCodecPreference,
    ): MpvPlaybackPlan? {
        val playableVideos = filterPlayableVideoTracks(
            tracks = dash.video,
            capabilities = capabilities,
            excludedVideoMimeTypes = excludedVideoMimes,
            excludedDynamicRanges = excludedDynamicRanges,
            allowHdrToneMapping = true,
        ).ifEmpty {
            dash.video.filter { it.videoMimeType !in excludedVideoMimes }.ifEmpty { dash.video }
        }
        if (playableVideos.isEmpty()) return null

        val rankedVideos = rankVideoCandidates(
            items = playableVideos,
            capabilities = capabilities,
            codecPreference = codecPreference,
            allowHdrToneMapping = true,
            selector = PlaybackTrack::toVideoCandidate,
        )
        val qualities = rankedVideos.map { it.qualityLabel }.distinct()
        val chosenVideo = if (preferredQuality != null) {
            rankedVideos.firstOrNull { it.qualityLabel == preferredQuality }
        } else {
            null
        } ?: selectAutoVideoCandidate(
            rankedItems = rankedVideos,
            capabilities = capabilities,
            codecPreference = codecPreference,
            selector = PlaybackTrack::toVideoCandidate,
        ) ?: rankedVideos.first()

        val audio = rankAudioTracks(dash.audio, excludedAudioMimes)
        val chosenAudio = audio.firstOrNull { it.qualityId == preferredAudioId } ?: audio.firstOrNull()
        val videoPrimary = chosenVideo.urls.firstOrNull() ?: return null
        val audioPrimary = chosenAudio?.urls?.firstOrNull()

        activeVideoPrimaryUrl = videoPrimary
        activeAudioPrimaryUrl = audioPrimary
        activeVideoTrack = chosenVideo
        activeAudioTrack = chosenAudio

        return MpvPlaybackPlan(
            videoUrl = routes.current(videoPrimary),
            audioUrl = audioPrimary?.let(routes::current),
            extraPartUrls = emptyList(),
            headers = dash.headers,
            qualities = qualities,
            selectedQualityLabel = chosenVideo.qualityLabel,
            selectedVideoCodecLabel = shortVideoCodecLabel(chosenVideo.videoMimeType, chosenVideo.codec),
            selectedVideoMimeType = chosenVideo.videoMimeType,
            selectedAudioMimeType = chosenAudio?.audioMimeType,
            selectedDynamicRange = chosenVideo.dynamicRange,
            selectedFrameRate = chosenVideo.frameRate,
            durationMs = dash.durationMs.coerceAtLeast(0L),
        )
    }
}
