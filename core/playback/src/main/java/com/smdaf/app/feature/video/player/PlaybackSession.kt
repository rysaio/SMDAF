package com.smdaf.app.feature.video.player

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.PlaylistItem

internal const val LONG_PRESS_BOOST_SPEED = 2f
internal const val FIRST_FRAME_HEAL_POSITION_MS = 250L

internal fun resolveLongPressPlaybackSpeed(baseSpeed: Float, boosting: Boolean): Float =
    if (boosting) LONG_PRESS_BOOST_SPEED else baseSpeed.coerceIn(0.25f, 3f)

internal fun isSameMediaItemSeek(
    currentMediaId: String,
    nextMediaId: String,
    reason: Int,
): Boolean = nextMediaId.isNotBlank() &&
    nextMediaId == currentMediaId &&
    reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK

internal fun shouldShowPlayerControls(
    displayPlayer: Boolean,
    hasRenderedFirstFrame: Boolean,
    hasSource: Boolean,
    isTransitioningMediaItem: Boolean,
    playWhenReady: Boolean,
): Boolean = displayPlayer && (
    (hasRenderedFirstFrame && hasSource) ||
        (isTransitioningMediaItem && (hasSource || playWhenReady))
    )

internal fun shouldSelfHealRenderedFirstFrame(
    hasRenderedFirstFrame: Boolean,
    playbackState: Int,
    isPlaying: Boolean,
    videoWidth: Int,
    videoHeight: Int,
    currentPositionMs: Long,
): Boolean = !hasRenderedFirstFrame &&
    playbackState == Player.STATE_READY &&
    isPlaying &&
    videoWidth > 0 &&
    videoHeight > 0 &&
    currentPositionMs >= FIRST_FRAME_HEAL_POSITION_MS

internal fun playOnSourceLoad(sameVideo: Boolean, playWhenReady: Boolean, autoPlay: Boolean): Boolean =
    if (sameVideo) playWhenReady else autoPlay

/** 将单集循环/列表循环开关映射为 Media3 原生 `Player.RepeatMode`：列表循环对应 `REPEAT_MODE_ALL`（单条目队列天然单集循环）。 */
internal fun resolvePlayerRepeatMode(singleLoop: Boolean, listLoop: Boolean): Int = when {
    singleLoop -> Player.REPEAT_MODE_ONE
    listLoop -> Player.REPEAT_MODE_ALL
    else -> Player.REPEAT_MODE_OFF
}

/** 在不中断当前正在播放条目的前提下，计算将 Media3 原生播放列表同步至目标队列所需的最小前后缀增删操作。 */
internal data class QueuePlaylistSyncPlan(
    val removePrefixCount: Int,
    val insertPrefixIndices: IntRange,
    val anchorIndexAfterPrefix: Int,
    val removeSuffixStart: Int,
    val removeSuffixEndExclusive: Int,
    val insertSuffixIndices: IntRange,
) {
    val hasStructuralChanges: Boolean
        get() = removePrefixCount > 0 ||
            !insertPrefixIndices.isEmpty() ||
            removeSuffixEndExclusive > removeSuffixStart ||
            !insertSuffixIndices.isEmpty()
}

internal fun planQueuePlaylistSync(
    existingBvids: List<String>,
    currentIndex: Int,
    desiredBvids: List<String>,
): QueuePlaylistSyncPlan? {
    if (currentIndex !in existingBvids.indices || desiredBvids.isEmpty()) return null
    val currentBvid = existingBvids[currentIndex]
    if (currentBvid.isBlank()) return null
    val targetIndex = desiredBvids.indexOf(currentBvid)
    if (targetIndex < 0) return null

    val existingPrefix = existingBvids.subList(0, currentIndex)
    val desiredPrefix = desiredBvids.subList(0, targetIndex)
    val prefixMatches = existingPrefix == desiredPrefix
    val removePrefixCount = if (prefixMatches) 0 else currentIndex
    val insertPrefixIndices = if (prefixMatches) IntRange.EMPTY else 0 until targetIndex
    val anchorAfterPrefix = if (prefixMatches) currentIndex else targetIndex

    val existingSuffix = existingBvids.subList(currentIndex + 1, existingBvids.size)
    val desiredSuffix = desiredBvids.subList(targetIndex + 1, desiredBvids.size)
    val suffixMatches = existingSuffix == desiredSuffix
    val countAfterPrefix = anchorAfterPrefix + 1 + existingSuffix.size
    val removeSuffixStart = anchorAfterPrefix + 1
    val removeSuffixEndExclusive = if (suffixMatches) removeSuffixStart else countAfterPrefix
    val insertSuffixIndices = if (suffixMatches) IntRange.EMPTY else (targetIndex + 1) until desiredBvids.size

    return QueuePlaylistSyncPlan(
        removePrefixCount = removePrefixCount,
        insertPrefixIndices = insertPrefixIndices,
        anchorIndexAfterPrefix = anchorAfterPrefix,
        removeSuffixStart = removeSuffixStart,
        removeSuffixEndExclusive = removeSuffixEndExclusive,
        insertSuffixIndices = insertSuffixIndices,
    )
}

/**
 * 判断同一 `(bvid, cid)` 是否可直接复用当前健康播放流：
 * - MiniPlayer 展开或后台切集回前台新建 ViewModel（`revision <= 1`）时，只要当前流无错误，一律零中断复用；
 * - 仅在流已失败或显式触发刷新（`revision > 1 && revision != loadedRevision`）时重新 open。
 */
internal fun shouldReuseLoadedStream(
    sameVideo: Boolean,
    hasCurrentSource: Boolean,
    hasFailure: Boolean,
    revision: Int,
    loadedRevision: Int?,
): Boolean {
    if (!sameVideo || !hasCurrentSource || hasFailure) return false
    val explicitRefresh = revision > 1 && revision != loadedRevision
    return !explicitRefresh
}

@OptIn(UnstableApi::class)
internal class PlaybackSession(
    context: Context,
    private val runtime: PlaybackRuntime? = null,
) : Player.Listener {
    private val volumeEqualizer = VolumeEqualizerAudioProcessor()
    private val deviceCapabilities: VideoDeviceCapabilities =
        runtime?.deviceCapabilities ?: VideoDeviceCapabilities.detect(context.applicationContext)

    private val trackSelector: DefaultTrackSelector = DefaultTrackSelector(
        context,
        AdaptiveTrackSelection.Factory(
            ADAPTIVE_MIN_DURATION_FOR_QUALITY_INCREASE_MS,
            ADAPTIVE_MAX_DURATION_FOR_QUALITY_DECREASE_MS,
            ADAPTIVE_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS,
            ADAPTIVE_BANDWIDTH_FRACTION,
        ),
    ).apply {
        parameters = buildUponParameters()
            // 放开码率、分辨率与帧率上限（无视视口像素裁剪），防止 4K/1080P60/未来高码率外站流被自动压低
            .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
            .setMaxVideoFrameRate(Int.MAX_VALUE)
            .setMaxVideoBitrate(Int.MAX_VALUE)
            .setMaxAudioBitrate(Int.MAX_VALUE)
            .setMaxAudioChannelCount(Int.MAX_VALUE)
            .clearViewportSizeConstraints()
            .setExceedVideoConstraintsIfNecessary(true)
            .setExceedRendererCapabilitiesIfNecessary(false)
            .setAllowVideoMixedMimeTypeAdaptiveness(true)
            .setAllowVideoNonSeamlessAdaptiveness(true)
            .setAllowMultipleAdaptiveSelections(true)
            .setPreferredVideoMimeTypes(*preferredVideoMimeTypes(deviceCapabilities))
            .setPreferredAudioMimeTypes(*PREFERRED_AUDIO_MIME_TYPES)
            .build()
    }

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setTrackSelector(trackSelector)
        .setRenderersFactory(
            object : DefaultRenderersFactory(context) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean,
                ): AudioSink = DefaultAudioSink.Builder(context)
                    // 启用高精度浮点 PCM 输出，保留 Hi-Res FLAC 与多声道解码动态并降低处理量化损失
                    .setEnableFloatOutput(true)
                    .setAudioProcessors(arrayOf(volumeEqualizer))
                    .build()
            }.setEnableDecoderFallback(true),
        )
        .apply { runtime?.bandwidthMeter?.let(::setBandwidthMeter) }
        .setLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMsForStreaming(
                    MIN_BUFFER_MS,
                    MAX_BUFFER_MS,
                    BUFFER_FOR_PLAYBACK_MS,
                    BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
                )
                .setBackBuffer(BACK_BUFFER_MS, true)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build(),
        )
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true,
        )
        // 60fps/高帧率流通过 SurfaceView 原生 Surface.setFrameRate 无缝协商刷新率，消除帧抖动
        .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
        .setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(10_000)
        .setHandleAudioBecomingNoisy(true)
        // 播放期间持有 CPU 与 Wi-Fi 锁，熄屏后台播放不因休眠断流
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .build().also { it.addListener(this) }

    var failure by mutableStateOf<String?>(null)
        private set
    var qualities by mutableStateOf(emptyList<String>())
        private set
    var preferredQuality by mutableStateOf<String?>(null)
        private set
    var currentQualityLabel by mutableStateOf<String?>(null)
        private set
    var activeVideoDynamicRange by mutableStateOf(VideoDynamicRange.SDR)
        private set
    var activeVideoFrameRate by mutableFloatStateOf(0f)
        private set
    var playbackSpeed by mutableStateOf(1f)
        private set
    var isLongPressBoosting by mutableStateOf(false)
        private set
    var hasRenderedFirstFrame by mutableStateOf(false)
        private set
    var isTransitioningMediaItem by mutableStateOf(false)
        private set
    var hasStartedPlayback by mutableStateOf(false)
        private set
    var allowBackgroundPlayback: Boolean = false
    var onExpiredUrlRefresh: (() -> Unit)? = null
    var onPlaybackStarted: (() -> Unit)? = null
    var onPlaybackEnded: (() -> Unit)? = null
    var onMediaItemTransitioned: ((mediaId: String, reason: Int) -> Unit)? = null

    private val appHandler = Handler(player.applicationLooper)
    private var pendingTransitionToken: Long = 0L
    private var defaultPlaybackSpeed: Float = 1f
    private var preferredPlaybackSpeed: Float = 1f
    private var source: PlaybackSource? = null
    private var currentMediaId: String = ""
    private var currentMetadata: MediaMetadata = MediaMetadata.EMPTY
    private var media: PlaybackMediaSource? = null
    private val excludedVideoCodecs = mutableSetOf<String>()
    private val excludedAudioCodecs = mutableSetOf<String>()
    private val excludedDynamicRanges = mutableSetOf<VideoDynamicRange>()
    private var resumeOnStart = false
    private var expiredRefreshAttempted = false
    private var endedNotified = false
    private var isInternalPlaylistMutation = false

    val currentSource: PlaybackSource?
        get() = source

    fun open(
        source: PlaybackSource,
        startPositionMs: Long = player.currentPosition,
        autoPlay: Boolean = false,
        mediaMetadata: MediaMetadata = MediaMetadata.EMPTY,
        resetForNewVideo: Boolean = false,
        mediaId: String = "",
    ) {
        if (resetForNewVideo) {
            setLongPressBoost(false)
            selectPlaybackSpeed(defaultPlaybackSpeed)
            resumeOnStart = false
            expiredRefreshAttempted = false
            qualities = emptyList()
            preferredQuality = null
            currentQualityLabel = null
            activeVideoDynamicRange = VideoDynamicRange.SDR
            activeVideoFrameRate = 0f
            hasStartedPlayback = false
            volumeEqualizer.resetForNewVideo()
            clearVideoTrackOverrides()
        }
        val wasStarted = hasStartedPlayback
        this.source = source
        this.currentMediaId = mediaId
        currentMetadata = mediaMetadata
        val builtMedia = PlaybackMediaSource(source, runtime)
        media = builtMedia
        excludedVideoCodecs.clear()
        excludedAudioCodecs.clear()
        excludedDynamicRanges.clear()
        failure = null
        pendingTransitionToken += 1
        hasRenderedFirstFrame = false
        isTransitioningMediaItem = false
        hasStartedPlayback = hasStartedPlayback || autoPlay
        endedNotified = false
        if (player.playlistMetadata != MediaMetadata.EMPTY) {
            player.playlistMetadata = MediaMetadata.EMPTY
        }
        player.playWhenReady = autoPlay
        prepareSingleSourceAt(builtMedia, startPositionMs)
        if (!wasStarted && hasStartedPlayback) {
            onPlaybackStarted?.invoke()
        }
    }

    /** 懒解析队列条目完成解析后挂接当前活跃流元信息，供解码回退与失效刷新复用。 */
    fun attachResolvedSource(mediaId: String, source: PlaybackSource) {
        if (currentMediaId.isNotEmpty() && currentMediaId != mediaId) return
        currentMediaId = mediaId
        this.source = source
        this.media = PlaybackMediaSource(source, runtime)
        excludedVideoCodecs.clear()
        excludedAudioCodecs.clear()
        excludedDynamicRanges.clear()
        failure = null
    }

    /** 以 Media3 原生 `replaceMediaItem` 原地刷新条目元信息（依赖规范 URI，不触发清缓冲与重连）。 */
    fun updateMediaMetadata(metadata: MediaMetadata, mediaId: String = currentMediaId) {
        val count = player.mediaItemCount
        if (count == 0) {
            if (mediaId.isBlank() || mediaId == currentMediaId) {
                currentMetadata = metadata
            }
            return
        }
        val targetIndex = if (mediaId.isNotBlank()) {
            (0 until count).firstOrNull { player.getMediaItemAt(it).mediaId == mediaId }
        } else {
            player.currentMediaItemIndex.takeIf { it in 0 until count }
        } ?: return
        val existing = player.getMediaItemAt(targetIndex)
        val merged = mergeMediaMetadataPreferIncoming(existing.mediaMetadata, metadata)
        if (targetIndex == player.currentMediaItemIndex) {
            currentMetadata = merged
        }
        if (existing.mediaMetadata != merged) {
            isInternalPlaylistMutation = true
            try {
                player.replaceMediaItem(
                    targetIndex,
                    existing.buildUpon().setMediaMetadata(merged).build(),
                )
            } finally {
                isInternalPlaylistMutation = false
            }
        }
    }

    /** 将应用播放队列同步到 Media3 原生播放列表（仅微调当前项前后的懒解析条目，零中断当前播放）。 */
    fun syncQueue(
        items: List<PlaylistItem>,
        createDeferredSource: (PlaylistItem) -> MediaSource,
    ) {
        val count = player.mediaItemCount
        if (count == 0 || items.isEmpty()) return
        val currentIdx = player.currentMediaItemIndex
        val existingBvids = List(count) { player.getMediaItemAt(it).mediaId }
        val desiredBvids = items.map { it.bvid }
        val plan = planQueuePlaylistSync(existingBvids, currentIdx, desiredBvids) ?: return

        if (plan.hasStructuralChanges) {
            isInternalPlaylistMutation = true
            try {
                if (plan.removePrefixCount > 0) {
                    player.removeMediaItems(0, plan.removePrefixCount)
                }
                if (!plan.insertPrefixIndices.isEmpty()) {
                    val prefixSources = plan.insertPrefixIndices.map { createDeferredSource(items[it]) }
                    player.addMediaSources(0, prefixSources)
                }
                if (plan.removeSuffixEndExclusive > plan.removeSuffixStart) {
                    player.removeMediaItems(plan.removeSuffixStart, plan.removeSuffixEndExclusive)
                }
                if (!plan.insertSuffixIndices.isEmpty()) {
                    val suffixSources = plan.insertSuffixIndices.map { createDeferredSource(items[it]) }
                    player.addMediaSources(plan.removeSuffixStart, suffixSources)
                }
            } finally {
                isInternalPlaylistMutation = false
            }
        }

        val updatedCount = player.mediaItemCount
        if (updatedCount == items.size) {
            isInternalPlaylistMutation = true
            try {
                for (i in items.indices) {
                    val existing = player.getMediaItemAt(i)
                    if (existing.mediaId != items[i].bvid) continue
                    val merged = mergeMediaMetadata(existing.mediaMetadata, items[i].toMediaMetadata())
                    if (merged != existing.mediaMetadata) {
                        player.replaceMediaItem(i, existing.buildUpon().setMediaMetadata(merged).build())
                    }
                }
            } finally {
                isInternalPlaylistMutation = false
            }
        }
    }

    override fun onRenderedFirstFrame() {
        hasRenderedFirstFrame = true
        isTransitioningMediaItem = false
        expiredRefreshAttempted = false
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (isInternalPlaylistMutation) return
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
            endedNotified = false
            return
        }
        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
            reason != Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
        ) {
            return
        }
        val nextId = mediaItem?.mediaId.orEmpty()
        if (isSameMediaItemSeek(currentMediaId, nextId, reason)) {
            endedNotified = false
            return
        }
        // 在 ExoPlayer 监听分发期间只更新纯状态，禁止同步重入 player.setPlaybackSpeed / replaceMediaItem / pause
        isLongPressBoosting = false
        preferredPlaybackSpeed = defaultPlaybackSpeed
        playbackSpeed = defaultPlaybackSpeed
        resumeOnStart = false
        expiredRefreshAttempted = false
        endedNotified = false
        excludedVideoCodecs.clear()
        excludedAudioCodecs.clear()
        excludedDynamicRanges.clear()
        failure = null
        qualities = emptyList()
        preferredQuality = null
        currentQualityLabel = null
        activeVideoDynamicRange = VideoDynamicRange.SDR
        activeVideoFrameRate = 0f
        hasRenderedFirstFrame = false
        isTransitioningMediaItem = true
        hasStartedPlayback = player.playWhenReady
        source = null
        media = null
        currentMediaId = nextId
        currentMetadata = mediaItem?.mediaMetadata ?: MediaMetadata.EMPTY
        volumeEqualizer.resetForNewVideo()
        val token = ++pendingTransitionToken
        appHandler.post {
            if (token != pendingTransitionToken || currentMediaId != nextId) return@post
            clearVideoTrackOverrides()
            if (player.playbackParameters.speed != defaultPlaybackSpeed) {
                player.setPlaybackSpeed(defaultPlaybackSpeed)
            }
            onMediaItemTransitioned?.invoke(nextId, reason)
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        val activeFormat = this.player.videoFormat
        val formatLabel = activeFormat?.let { format ->
            format.label ?: format.height.takeIf { it > 0 }?.let { "${it}P" }
        }
        if (formatLabel != currentQualityLabel) {
            currentQualityLabel = formatLabel
        }
        val dynamicRange = activeFormat?.let(::resolveFormatDynamicRange) ?: VideoDynamicRange.SDR
        if (dynamicRange != activeVideoDynamicRange) {
            activeVideoDynamicRange = dynamicRange
        }
        val fps = activeFormat?.frameRate?.takeIf { it.isFinite() && it > 0f } ?: 0f
        if (fps != activeVideoFrameRate) {
            activeVideoFrameRate = fps
        }
        val speed = this.player.playbackParameters.speed
        if (!isLongPressBoosting && speed != playbackSpeed) {
            preferredPlaybackSpeed = speed
            playbackSpeed = speed
        }
        val videoSize = this.player.videoSize
        if (shouldSelfHealRenderedFirstFrame(
                hasRenderedFirstFrame = hasRenderedFirstFrame,
                playbackState = this.player.playbackState,
                isPlaying = this.player.isPlaying,
                videoWidth = videoSize.width,
                videoHeight = videoSize.height,
                currentPositionMs = this.player.currentPosition,
            )
        ) {
            hasRenderedFirstFrame = true
            isTransitioningMediaItem = false
        }
    }

    fun setDefaultPlaybackSpeed(speed: Float, applyImmediately: Boolean = false) {
        val clamped = speed.coerceIn(0.25f, 3f)
        defaultPlaybackSpeed = clamped
        if (applyImmediately) {
            selectPlaybackSpeed(clamped)
        }
    }

    fun selectPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3f)
        preferredPlaybackSpeed = clamped
        isLongPressBoosting = false
        if (player.playbackParameters.speed != clamped) {
            player.setPlaybackSpeed(clamped)
        }
        playbackSpeed = clamped
    }

    /** 长按临时 2 倍速加速，松手或异常中断时恢复用户选定倍速。 */
    fun setLongPressBoost(active: Boolean) {
        if (isLongPressBoosting == active) return
        isLongPressBoosting = active
        val target = resolveLongPressPlaybackSpeed(preferredPlaybackSpeed, active)
        if (player.playbackParameters.speed != target) {
            player.setPlaybackSpeed(target)
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (playWhenReady && (source != null || player.mediaItemCount > 0) && !hasStartedPlayback) {
            hasStartedPlayback = true
            onPlaybackStarted?.invoke()
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED &&
            player.repeatMode == Player.REPEAT_MODE_OFF &&
            !endedNotified
        ) {
            endedNotified = true
            onPlaybackEnded?.invoke()
        } else if (playbackState != Player.STATE_ENDED) {
            endedNotified = false
        }
    }

    fun setLoopMode(singleLoop: Boolean, listLoop: Boolean) {
        val target = resolvePlayerRepeatMode(singleLoop = singleLoop, listLoop = listLoop)
        if (player.repeatMode != target) {
            player.repeatMode = target
        }
    }

    fun setPlayerVolume(volume: Float) {
        val target = volume.coerceIn(0f, 1f)
        if (player.volume != target) {
            player.volume = target
        }
    }

    fun setVolumeEqualizerEnabled(enabled: Boolean) {
        if (volumeEqualizer.enabled == enabled) return
        volumeEqualizer.enabled = enabled
        // 音频管线仅在 flush 时重检 isActive()；在设置页暂停态切换后就地 flush 一次使其立即生效且无听感卡顿
        if (player.mediaItemCount > 0 && !player.isPlaying) {
            player.seekTo(player.currentPosition.coerceAtLeast(0L))
        }
    }

    private fun buildCurrentMediaSource(builtMedia: PlaybackMediaSource): MediaSource =
        builtMedia.create(
            excludedVideoMimeTypes = excludedVideoCodecs,
            excludedAudioMimeTypes = excludedAudioCodecs,
            excludedDynamicRanges = excludedDynamicRanges,
            deviceCapabilities = deviceCapabilities,
            mediaMetadata = currentMetadata,
            mediaId = currentMediaId,
        )

    private fun prepareSingleSourceAt(builtMedia: PlaybackMediaSource, position: Long) {
        isInternalPlaylistMutation = true
        try {
            player.setMediaSource(buildCurrentMediaSource(builtMedia), position)
            player.prepare()
        } finally {
            isInternalPlaylistMutation = false
        }
    }

    private fun replaceCurrentSourceForCodecFallback(builtMedia: PlaybackMediaSource, position: Long) {
        val idx = player.currentMediaItemIndex
        isInternalPlaylistMutation = true
        try {
            clearVideoTrackOverrides()
            val replacement = buildCurrentMediaSource(builtMedia)
            if (idx in 0 until player.mediaItemCount && player.mediaItemCount > 1) {
                player.removeMediaItem(idx)
                player.addMediaSource(idx, replacement)
                player.seekTo(idx, position)
            } else {
                player.setMediaSource(replacement, position)
            }
            player.prepare()
        } finally {
            isInternalPlaylistMutation = false
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        val dash = source as? PlaybackSource.Dash
        val builtMedia = media
        val rendererFormat = (error as? ExoPlaybackException)?.rendererFormat
        val mime = rendererFormat?.sampleMimeType
        if (dash != null && builtMedia != null && error.isDecoderFailure && rendererFormat != null && mime != null) {
            // 1. 视频 HDR / 杜比视界解码失败时，优先回退到同编码 SDR 而非整套废弃 HEVC/AV1
            if (MimeTypes.isVideo(mime)) {
                val failingDr = resolveFormatDynamicRange(rendererFormat)
                if (failingDr != VideoDynamicRange.SDR &&
                    excludedDynamicRanges.add(failingDr) &&
                    dash.video.any { it.videoMimeType !in excludedVideoCodecs && it.dynamicRange !in excludedDynamicRanges }
                ) {
                    replaceCurrentSourceForCodecFallback(builtMedia, player.currentPosition.coerceAtLeast(0L))
                    return
                }
                if (excludedVideoCodecs.add(mime) &&
                    dash.video.any { it.videoMimeType !in excludedVideoCodecs }
                ) {
                    replaceCurrentSourceForCodecFallback(builtMedia, player.currentPosition.coerceAtLeast(0L))
                    return
                }
            }
            // 2. 高规格音频（如杜比 E-AC-3 / Hi-Res FLAC）在特定机型解码失败时，自动无缝回退至 AAC
            if (MimeTypes.isAudio(mime) &&
                excludedAudioCodecs.add(mime) &&
                dash.audio.any { it.audioMimeType !in excludedAudioCodecs }
            ) {
                replaceCurrentSourceForCodecFallback(builtMedia, player.currentPosition.coerceAtLeast(0L))
                return
            }
        }
        val refresh = onExpiredUrlRefresh
        if (error.isExpiredMediaUrlError && !expiredRefreshAttempted && refresh != null) {
            expiredRefreshAttempted = true
            refresh()
            return
        }
        failure = error.playbackMessage()
    }

    override fun onTracksChanged(tracks: Tracks) {
        val video = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        if (video.isNotEmpty() && video.none { it.isSupported(true) }) {
            failure = "当前设备无法解码此播放流"
            player.stop()
            return
        }
        val options = tracks.videoOptions()
        qualities = options.map { it.label }.distinct()
        if (qualities.isEmpty()) return
        if (preferredQuality !in qualities) preferredQuality = null
        applyQuality(options)
    }

    fun selectQuality(label: String?) {
        preferredQuality = label
        applyQuality(player.currentTracks.videoOptions())
    }

    private fun clearVideoTrackOverrides() {
        val parameters = player.trackSelectionParameters
        val updated = parameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .build()
        if (updated != parameters) {
            player.trackSelectionParameters = updated
        }
    }

    private fun applyQuality(options: List<VideoOption>) {
        if (options.isEmpty()) return
        val parameters = player.trackSelectionParameters
        val target = if (preferredQuality != null) {
            options.firstOrNull { it.label == preferredQuality }
        } else {
            selectAutoVideoCandidate(options, deviceCapabilities) { it.candidate }
        }
        val updated = parameters.buildUpon().apply {
            if (target == null) {
                clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            } else {
                setOverrideForType(TrackSelectionOverride(target.group.mediaTrackGroup, target.index))
            }
        }.build()
        if (updated != parameters) player.trackSelectionParameters = updated
    }

    private data class VideoOption(
        val label: String,
        val group: Tracks.Group,
        val index: Int,
        val candidate: VideoTrackCandidate,
    )

    private fun Tracks.videoOptions(): List<VideoOption> {
        val raw = groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { group ->
            (0 until group.length).filter(group::isTrackSupported).mapNotNull { index ->
                val format = group.getTrackFormat(index)
                val candidate = format.toVideoCandidate()
                val label = format.label ?: candidate.label
                VideoOption(label = label, group = group, index = index, candidate = candidate)
            }
        }
        return rankVideoCandidates(raw, deviceCapabilities) { it.candidate }
    }

    fun background() {
        setLongPressBoost(false)
        if (allowBackgroundPlayback) {
            resumeOnStart = false
            return
        }
        resumeOnStart = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        player.pause()
    }

    fun foreground() {
        if (resumeOnStart) player.play()
        resumeOnStart = false
    }

    fun pauseForCover() {
        setLongPressBoost(false)
        resumeOnStart = false
        if (player.playWhenReady) {
            player.pause()
        }
    }

    /** 自动切集但当前策略要求停留封面待播时，暂停并重置起播标记以便播放页展示封面。 */
    fun pauseAwaitingManualStart() {
        setLongPressBoost(false)
        resumeOnStart = false
        if (player.playWhenReady) {
            player.pause()
        }
        hasStartedPlayback = false
    }

    fun stopAndReset() {
        isInternalPlaylistMutation = true
        try {
            setLongPressBoost(false)
            selectPlaybackSpeed(defaultPlaybackSpeed)
            resumeOnStart = false
            expiredRefreshAttempted = false
            endedNotified = false
            source = null
            media = null
            currentMediaId = ""
            currentMetadata = MediaMetadata.EMPTY
            excludedVideoCodecs.clear()
            excludedAudioCodecs.clear()
            excludedDynamicRanges.clear()
            failure = null
            qualities = emptyList()
            preferredQuality = null
            currentQualityLabel = null
            activeVideoDynamicRange = VideoDynamicRange.SDR
            activeVideoFrameRate = 0f
            pendingTransitionToken += 1
            hasRenderedFirstFrame = false
            isTransitioningMediaItem = false
            hasStartedPlayback = false
            volumeEqualizer.resetForNewVideo()
            clearVideoTrackOverrides()
            player.stop()
            player.clearMediaItems()
            player.playlistMetadata = MediaMetadata.EMPTY
        } finally {
            isInternalPlaylistMutation = false
        }
    }

    fun release() {
        pendingTransitionToken += 1
        appHandler.removeCallbacksAndMessages(null)
        player.removeListener(this)
        player.release()
    }

    companion object {
        private const val MIN_BUFFER_MS = 25_000
        private const val MAX_BUFFER_MS = 60_000
        private const val BUFFER_FOR_PLAYBACK_MS = 600
        private const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 2_000
        private const val BACK_BUFFER_MS = 20_000
        private const val ADAPTIVE_MIN_DURATION_FOR_QUALITY_INCREASE_MS = 3_000
        private const val ADAPTIVE_MAX_DURATION_FOR_QUALITY_DECREASE_MS = 25_000
        private const val ADAPTIVE_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS = 25_000
        private const val ADAPTIVE_BANDWIDTH_FRACTION = 0.85f
    }
}

private fun mergeMediaMetadata(existing: MediaMetadata, incoming: MediaMetadata): MediaMetadata =
    existing.buildUpon().apply {
        if (existing.title.isNullOrBlank() && !incoming.title.isNullOrBlank()) setTitle(incoming.title)
        if (existing.artist.isNullOrBlank() && !incoming.artist.isNullOrBlank()) setArtist(incoming.artist)
        if (existing.artworkUri == null && incoming.artworkUri != null) setArtworkUri(incoming.artworkUri)
    }.build()

private fun mergeMediaMetadataPreferIncoming(existing: MediaMetadata, incoming: MediaMetadata): MediaMetadata =
    existing.buildUpon().apply {
        if (!incoming.title.isNullOrBlank()) setTitle(incoming.title)
        if (!incoming.artist.isNullOrBlank()) setArtist(incoming.artist)
        if (incoming.artworkUri != null) setArtworkUri(incoming.artworkUri)
    }.build()

private val PlaybackException.isExpiredMediaUrlError: Boolean
    @OptIn(UnstableApi::class)
    get() = generateSequence(cause) { it.cause }
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull()
        ?.responseCode in setOf(403, 404, 410)

private val PlaybackException.isDecoderFailure: Boolean get() = when (errorCode) {
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> true
    else -> false
}

@OptIn(UnstableApi::class)
private fun PlaybackException.playbackMessage(): String {
    val status = generateSequence(cause) { it.cause }
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
    return when {
        status == 403 -> "媒体服务器拒绝访问（HTTP 403），请重试或切换网络"
        status == 404 || status == 410 -> "播放地址已失效（HTTP $status），请重试获取新地址"
        status == 429 -> "媒体请求过于频繁（HTTP 429），请稍后重试"
        status != null -> "媒体服务器返回 HTTP $status，请稍后重试"
        isDecoderFailure -> "当前设备无法解码此播放流"
        errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "媒体网络连接失败，请检查网络后重试"
        else -> "播放失败（错误码 $errorCode），请重试"
    }
}
