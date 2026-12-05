package com.smdaf.app.feature.video.player

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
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

@OptIn(UnstableApi::class)
internal class PlaybackMediaSource(
    private val source: PlaybackSource,
    runtime: PlaybackRuntime? = null,
) {
    private val urlGroups = when (source) {
        is PlaybackSource.Dash -> (source.video + source.audio).map { it.urls }
        is PlaybackSource.Progressive -> source.parts.map { it.urls }
    }
    private val routes = CdnRoutes(
        groups = urlGroups,
        onHostFailed = { host, status -> runtime?.cdnHealth?.recordFailure(host, status) },
    )
    private val http: DataSource.Factory = if (runtime != null) {
        OkHttpMediaDataSource.Factory(
            callFactory = runtime.mediaHttpClient,
            onHostSuccess = runtime.cdnHealth::recordSuccess,
            onHostFailure = runtime.cdnHealth::recordFailure,
        ).setDefaultRequestProperties(source.headers)
    } else {
        DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(source.headers)
            .setConnectTimeoutMs(4_000)
            .setReadTimeoutMs(8_000)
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

    fun create(
        excludedVideoMimeTypes: Set<String>,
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
            val videos = source.video.filter { it.videoMimeType !in excludedVideoMimeTypes }
            val videoSet = adaptationSet(C.TRACK_TYPE_VIDEO, videos)
            val audioSet = adaptationSet(C.TRACK_TYPE_AUDIO, source.audio)
            if (source.durationMs > 0 && videoSet != null && (source.audio.isEmpty() || audioSet != null)) {
                val period = Period(null, 0, listOfNotNull(videoSet, audioSet))
                val unset = C.TIME_UNSET
                val manifest = DashManifest(
                    unset, source.durationMs, 0, false, unset, unset, unset, unset,
                    null, null, null, listOf(period), emptyList(),
                )
                DashMediaSource.Factory(data)
                    .setLoadErrorHandlingPolicy(policy)
                    .createMediaSource(manifest, canonicalMediaItem(mediaId, mediaMetadata))
            } else {
                val video = file(videos.compatibleVideo().urls.first(), mediaMetadata, mediaId)
                val audio = source.audio.maxByOrNull { it.bandwidth }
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

    private fun adaptationSet(type: Int, tracks: List<PlaybackTrack>): AdaptationSet? {
        val representations = tracks.mapIndexedNotNull { index, track ->
            val ranges = track.index ?: return@mapIndexedNotNull null
            val mime = MimeTypes.getMediaMimeType(track.codec) ?: return@mapIndexedNotNull null
            val isVideo = type == C.TRACK_TYPE_VIDEO
            val format = Format.Builder()
                .setId("$type-$index")
                .setSampleMimeType(mime)
                .setContainerMimeType(if (isVideo) MimeTypes.VIDEO_MP4 else MimeTypes.AUDIO_MP4)
                .setCodecs(track.codec)
                .setAverageBitrate(track.bandwidth.takeIf { it > 0 } ?: Format.NO_VALUE)
                .apply {
                    if (isVideo) {
                        setLabel(track.qualityLabel)
                        if (track.width > 0) setWidth(track.width)
                        if (track.height > 0) setHeight(track.height)
                        if (track.frameRate > 0) setFrameRate(track.frameRate)
                    }
                }.build()
            val init = ranges.initialization
            val segments = ranges.segments
            val segmentBase = SegmentBase.SingleSegmentBase(
                RangedUri(null, init.first, init.last - init.first + 1), 1, 0,
                segments.first, segments.last - segments.first + 1,
            )
            Representation.newInstance(0, format, listOf(BaseUrl(track.urls.first())), segmentBase)
        }
        if (representations.isEmpty()) return null
        return AdaptationSet(type.toLong(), type, representations, emptyList(), emptyList(), emptyList())
    }

    companion object {
        private val REROUTABLE_HTTP_STATUSES = setOf(403, 404, 408, 410, 416, 429)
    }
}

internal val PlaybackTrack.videoMimeType: String?
    @OptIn(UnstableApi::class) get() = MimeTypes.getMediaMimeType(codec)

internal fun List<PlaybackTrack>.compatibleVideo(): PlaybackTrack =
    filter { it.codec.startsWith("avc", ignoreCase = true) }.ifEmpty { this }.maxBy { it.height }
