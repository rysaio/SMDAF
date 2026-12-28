package com.smdaf.app.feature.video.player.engine.media3

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.AdaptationSet
import androidx.media3.exoplayer.dash.manifest.BaseUrl
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.dash.manifest.Period
import androidx.media3.exoplayer.dash.manifest.RangedUri
import androidx.media3.exoplayer.dash.manifest.Representation
import androidx.media3.exoplayer.dash.manifest.SegmentBase
import androidx.media3.exoplayer.source.ConcatenatingMediaSource2
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.FallbackOptions
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.FallbackSelection
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.feature.video.player.PlaybackRuntime
import com.smdaf.app.feature.video.player.engine.inferInitialVideoDimensions
import com.smdaf.app.feature.video.player.stream.CdnRoutes
import com.smdaf.app.feature.video.player.stream.VideoDeviceCapabilities
import com.smdaf.app.feature.video.player.stream.audioMimeType
import com.smdaf.app.feature.video.player.stream.compatibleVideo
import com.smdaf.app.feature.video.player.stream.encodeTrackFormatId
import com.smdaf.app.feature.video.player.stream.filterPlayableVideoTracks
import com.smdaf.app.feature.video.player.stream.rankAudioTracks
import com.smdaf.app.feature.video.player.stream.rankVideoCandidates
import com.smdaf.app.feature.video.player.stream.selectAutoVideoCandidate
import com.smdaf.app.feature.video.player.stream.toVideoCandidate
import com.smdaf.app.feature.video.player.stream.videoMimeType
import java.io.File

internal fun PlaybackSource.Dash.rankedVideoTracks(
    deviceCapabilities: VideoDeviceCapabilities,
    codecPreference: VideoCodecPreference,
    excludedVideoMimeTypes: Set<String>,
    excludedDynamicRanges: Set<VideoDynamicRange>,
): List<PlaybackTrack> {
    val playableVideos = filterPlayableVideoTracks(
        tracks = video,
        capabilities = deviceCapabilities,
        excludedVideoMimeTypes = excludedVideoMimeTypes,
        excludedDynamicRanges = excludedDynamicRanges,
        allowHdrToneMapping = false,
    ).ifEmpty {
        video.filter { it.videoMimeType !in excludedVideoMimeTypes }.ifEmpty { video }
    }
    return rankVideoCandidates(
        items = playableVideos,
        capabilities = deviceCapabilities,
        codecPreference = codecPreference,
        allowHdrToneMapping = false,
        selector = PlaybackTrack::toVideoCandidate,
    )
}

@OptIn(UnstableApi::class)
internal class Media3SourceFactory(
    private val source: PlaybackSource,
    private val runtime: PlaybackRuntime? = null,
) {
    val initialVideoDimensions: Pair<Int, Int>?
        get() = inferInitialVideoDimensions(source)

    private val urlGroups = extractUrlGroups(source)
    private val routes = CdnRoutes(
        groups = urlGroups,
        onHostFailed = { host, status -> runtime?.cdnHealth?.recordFailure(host, status) },
    )

    /** 零中断原位热替换签名 URL：要求所有音轨（DASH）或全部分段（Progressive）均匹配，避免音轨漏更新导致后续 403。 */
    fun hotSwapUrls(freshSource: PlaybackSource): Boolean {
        val freshGroups = extractUrlGroups(freshSource)
        if (freshGroups.isEmpty()) return false
        val updated = HashSet<String>()
        if (routes.replaceGroupsByStreamKey(freshGroups, ::canonicalMediaCacheKey, updated::add) == 0) return false
        return when (source) {
            is PlaybackSource.Dash -> {
                val audio = source.audio.mapNotNull { it.urls.firstOrNull()?.takeIf(String::isNotBlank) }
                val video = source.video.mapNotNull { it.urls.firstOrNull()?.takeIf(String::isNotBlank) }
                audio.all(updated::contains) && (video.isEmpty() || if (audio.isEmpty()) video.all(updated::contains) else video.any(updated::contains))
            }
            is PlaybackSource.Progressive -> source.parts.mapNotNull { it.urls.firstOrNull()?.takeIf(String::isNotBlank) }.let {
                it.isNotEmpty() && it.all(updated::contains)
            }
        }
    }
    private val http: DataSource.Factory = if (runtime != null) {
        OkHttpMediaDataSource.Factory(
            callFactory = runtime.mediaHttpClient,
            onHostSuccess = runtime.cdnHealth::recordSuccess,
            onHostFailure = runtime.cdnHealth::recordFailure,
        ).setDefaultRequestProperties(source.headers)
    } else {
        DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(source.headers)
            .setConnectTimeoutMs(5_000)
            .setReadTimeoutMs(12_000)
    }
    private val resolving: DataSource.Factory = ResolvingDataSource.Factory(http) { spec ->
        val primary = spec.uri.toString()
        val current = routes.current(primary)
        if (current == primary) spec else spec.withUri(current.toUri())
    }
    private val data: DataSource.Factory = runtime?.mediaCache?.wrapUpstream(resolving) ?: resolving
    private val policy = object : DefaultLoadErrorHandlingPolicy(
        maxOf(DEFAULT_MIN_LOADABLE_RETRY_COUNT, (urlGroups.maxOfOrNull { it.size } ?: 1) + 1),
    ) {
        override fun getFallbackSelectionFor(options: FallbackOptions, info: LoadErrorInfo): FallbackSelection? =
            if (routes.hasBackup(info.loadEventInfo.dataSpec.uri.toString())) null
            else super.getFallbackSelectionFor(options, info)

        override fun getRetryDelayMsFor(info: LoadErrorInfo): Long {
            val error = generateSequence<Throwable>(info.exception) { it.cause }
                .filterIsInstance<HttpDataSource.HttpDataSourceException>()
                .firstOrNull()
                ?: return super.getRetryDelayMsFor(info)
            val status = (error as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            val reroutable = status == null || status in REROUTABLE_HTTP_STATUSES || status >= 500
            if (reroutable && routes.advance(
                    primary = info.loadEventInfo.dataSpec.uri.toString(),
                    failed = error.dataSpec.uri.toString(),
                    statusCode = status,
                )
            ) {
                return 0
            }
            if (status == 429 || (status != null && status in 400..499)) return C.TIME_UNSET
            return super.getRetryDelayMsFor(info)
        }
    }
    private val progressive = ProgressiveMediaSource.Factory(data).setLoadErrorHandlingPolicy(policy)

    fun openTrack(url: String): DataSourceInputStream {
        val input = runtime?.mediaCache?.wrapUpstream(resolving, write = false) ?: resolving
        return DataSourceInputStream(input.createDataSource(), DataSpec(url.toUri()))
    }

    private fun videoData(dash: PlaybackSource.Dash, mediaId: String): DataSource.Factory {
        val runtime = runtime ?: return data
        val keys = dash.video.associate { it.urls.firstOrNull() to it.cacheKey("$mediaId:${dash.partId}") }
        return ResolvingDataSource.Factory(runtime.mediaCache.withLocalFiles(data)) { spec ->
            val key = keys[spec.uri.toString()]
            val local = key?.let(runtime.rifeTasks::cachedFile)
            if (local == null) spec else spec.withUri(local.toUri())
        }
    }

    fun localVideo(video: File, metadata: MediaMetadata, id: String, audio: Boolean = true): MediaSource {
        val item = MediaItem.Builder().setUri(video.toUri()).setMediaId(id).setMediaMetadata(metadata).build()
        val picture = ProgressiveMediaSource.Factory(FileDataSource.Factory()).createMediaSource(item)
        val dash = source as? PlaybackSource.Dash ?: return picture
        val sound = if (audio) rankAudioTracks(dash.audio).firstOrNull() else null
        return if (sound == null) picture else MergingMediaSource(true, picture, file(sound.urls.first()))
    }

    fun create(
        excludedVideoMimeTypes: Set<String> = emptySet(),
        excludedAudioMimeTypes: Set<String> = emptySet(),
        excludedDynamicRanges: Set<VideoDynamicRange> = emptySet(),
        deviceCapabilities: VideoDeviceCapabilities = runtime?.deviceCapabilities
            ?: VideoDeviceCapabilities.conservativeFallback(),
        codecPreference: VideoCodecPreference = VideoCodecPreference.AUTO,
        preferredQualityLabel: String? = null,
        mediaMetadata: MediaMetadata = MediaMetadata.EMPTY,
        mediaId: String = "",
    ): MediaSource = when (source) {
        is PlaybackSource.Progressive -> {
            if (source.parts.size == 1) file(source.parts.first().urls.first(), mediaMetadata, mediaId)
            else ConcatenatingMediaSource2.Builder()
                .setMediaItem(canonicalMediaItem(mediaId, mediaMetadata))
                .apply {
                    source.parts.forEach { add(file(it.urls.first()), it.durationMs) }
                }.build()
        }
        is PlaybackSource.Dash -> {
            val rankedVideos = source.rankedVideoTracks(deviceCapabilities, codecPreference, excludedVideoMimeTypes, excludedDynamicRanges)
            val playableAudio = rankAudioTracks(source.audio, excludedAudioMimeTypes)

            val videoSets = videoAdaptationSets(rankedVideos)
            val audioSets = audioAdaptationSets(playableAudio)
            if (source.durationMs > 0 && videoSets.isNotEmpty() && (playableAudio.isEmpty() || audioSets.isNotEmpty())) {
                val period = Period(null, 0, videoSets + audioSets)
                val unset = C.TIME_UNSET
                val manifest = DashManifest(
                    unset, source.durationMs, 0, false, unset, unset, unset, unset,
                    null, null, null, listOf(period), emptyList(),
                )
                DashMediaSource.Factory(videoData(source, mediaId))
                    .setLoadErrorHandlingPolicy(policy)
                    .createMediaSource(manifest, canonicalMediaItem(mediaId, mediaMetadata))
            } else {
                val chosenVideo = preferredQualityLabel?.let { wanted ->
                    rankedVideos.firstOrNull { it.qualityLabel == wanted }
                } ?: selectAutoVideoCandidate(
                    rankedItems = rankedVideos,
                    capabilities = deviceCapabilities,
                    codecPreference = codecPreference,
                    selector = PlaybackTrack::toVideoCandidate,
                ) ?: rankedVideos.compatibleVideo(deviceCapabilities, codecPreference)
                val cached = runtime?.rifeTasks?.cachedFile(chosenVideo.cacheKey("$mediaId:${source.partId}"))
                val video = cached?.let { localVideo(it, mediaMetadata, mediaId, audio = false) }
                    ?: file(chosenVideo.urls.first(), mediaMetadata, mediaId)
                val audio = playableAudio.firstOrNull()
                if (audio == null) video else MergingMediaSource(video, file(audio.urls.first()))
            }
        }
    }

    private fun canonicalMediaItem(mediaId: String, mediaMetadata: MediaMetadata): MediaItem =
        MediaItem.Builder()
            .setMediaMetadata(mediaMetadata)
            .apply {
                if (mediaId.isNotBlank()) {
                    setMediaId(mediaId)
                    setUri("$CANONICAL_VIDEO_URI_PREFIX$mediaId")
                }
            }
            .build()

    private fun file(
        url: String,
        mediaMetadata: MediaMetadata = MediaMetadata.EMPTY,
        mediaId: String = "",
    ) = progressive.createMediaSource(
        MediaItem.Builder()
            .setUri(url)
            .setMediaMetadata(mediaMetadata)
            .apply { if (mediaId.isNotBlank()) setMediaId(mediaId) }
            .build(),
    )

    /**
     * 按 `(视频编解码 MIME, 动态范围)` 拆分为独立 `AdaptationSet`，避免 AVC / HEVC / AV1 / HDR / 杜比视界
     * 混排在同一轨道组内导致 Media3 拒绝跨编码自适应或按保守码率选错轨。
     */
    private fun videoAdaptationSets(tracks: List<PlaybackTrack>): List<AdaptationSet> {
        val grouped = LinkedHashMap<Pair<String, VideoDynamicRange>, MutableList<Pair<Int, PlaybackTrack>>>()
        tracks.forEachIndexed { index, track ->
            val mime = track.videoMimeType ?: return@forEachIndexed
            if (track.index == null) return@forEachIndexed
            grouped.getOrPut(mime to track.dynamicRange) { ArrayList() }.add(index to track)
        }
        return grouped.values.mapIndexedNotNull { groupIdx, groupTracks ->
            buildAdaptationSet(
                id = VIDEO_ADAPTATION_SET_ID_BASE + groupIdx,
                type = C.TRACK_TYPE_VIDEO,
                indexedTracks = groupTracks,
            )
        }
    }

    private fun audioAdaptationSets(tracks: List<PlaybackTrack>): List<AdaptationSet> {
        val grouped = LinkedHashMap<String, MutableList<Pair<Int, PlaybackTrack>>>()
        tracks.forEachIndexed { index, track ->
            val mime = track.audioMimeType ?: return@forEachIndexed
            if (track.index == null) return@forEachIndexed
            grouped.getOrPut(mime) { ArrayList() }.add(index to track)
        }
        return grouped.values.mapIndexedNotNull { groupIdx, groupTracks ->
            buildAdaptationSet(
                id = AUDIO_ADAPTATION_SET_ID_BASE + groupIdx,
                type = C.TRACK_TYPE_AUDIO,
                indexedTracks = groupTracks,
            )
        }
    }

    private fun buildAdaptationSet(
        id: Long,
        type: Int,
        indexedTracks: List<Pair<Int, PlaybackTrack>>,
    ): AdaptationSet? {
        val isVideo = type == C.TRACK_TYPE_VIDEO
        val representations = indexedTracks.mapNotNull { (index, track) ->
            val ranges = track.index ?: return@mapNotNull null
            val mime = if (isVideo) track.videoMimeType else track.audioMimeType
            if (mime == null) return@mapNotNull null
            val containerMime = resolveContainerMimeType(track, isVideo)
            val bitrate = track.bandwidth.takeIf { it > 0 } ?: Format.NO_VALUE
            val format = Format.Builder()
                .setId(encodeTrackFormatId(isVideo, index, track))
                .setSampleMimeType(mime)
                .setContainerMimeType(containerMime)
                .setCodecs(track.codec.takeIf { it.isNotBlank() })
                .setAverageBitrate(bitrate)
                .setPeakBitrate(bitrate)
                .apply {
                    if (track.qualityLabel.isNotBlank()) setLabel(track.qualityLabel)
                    if (isVideo) {
                        if (track.width > 0) setWidth(track.width)
                        if (track.height > 0) setHeight(track.height)
                        if (track.frameRate > 0f) setFrameRate(track.frameRate)
                    } else {
                        if (track.channelCount > 0) setChannelCount(track.channelCount)
                        if (track.sampleRate > 0) setSampleRate(track.sampleRate)
                    }
                }
                .build()
            val init = ranges.initialization
            val segments = ranges.segments
            val segmentBase = SegmentBase.SingleSegmentBase(
                RangedUri(null, init.first, init.last - init.first + 1), 1, 0,
                segments.first, segments.last - segments.first + 1,
            )
            Representation.newInstance(0, format, listOf(BaseUrl(track.urls.first())), segmentBase)
        }
        if (representations.isEmpty()) return null
        return AdaptationSet(id, type, representations, emptyList(), emptyList(), emptyList())
    }

    private fun resolveContainerMimeType(track: PlaybackTrack, isVideo: Boolean): String {
        val raw = track.mimeType.trim().lowercase()
        val path = track.urls.firstOrNull()?.substringBefore('?')?.lowercase().orEmpty()
        return when {
            raw == MimeTypes.VIDEO_WEBM || raw == MimeTypes.AUDIO_WEBM || path.endsWith(".webm") ->
                if (isVideo) MimeTypes.VIDEO_WEBM else MimeTypes.AUDIO_WEBM
            !isVideo && raw == MimeTypes.AUDIO_FLAC && path.endsWith(".flac") ->
                MimeTypes.AUDIO_FLAC
            else -> if (isVideo) MimeTypes.VIDEO_MP4 else MimeTypes.AUDIO_MP4
        }
    }

    companion object {
        private const val VIDEO_ADAPTATION_SET_ID_BASE = 100L
        private const val AUDIO_ADAPTATION_SET_ID_BASE = 200L
        private val REROUTABLE_HTTP_STATUSES = setOf(403, 404, 408, 410, 416, 429)

        private fun extractUrlGroups(source: PlaybackSource): List<List<String>> = when (source) {
            is PlaybackSource.Dash -> (source.video + source.audio).map { it.urls }
            is PlaybackSource.Progressive -> source.parts.map { it.urls }
        }
    }
}
