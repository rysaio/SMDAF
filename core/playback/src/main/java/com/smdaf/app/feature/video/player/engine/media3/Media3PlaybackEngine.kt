package com.smdaf.app.feature.video.player.engine.media3

import android.content.Context
import android.os.Handler
import android.view.LayoutInflater
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.movableContentOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.viewinterop.AndroidView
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
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import com.smdaf.app.core.playback.R
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.feature.video.player.PlaybackRuntime
import com.smdaf.app.feature.video.player.engine.EngineCallbacks
import com.smdaf.app.feature.video.player.engine.EngineMediaMetadata
import com.smdaf.app.feature.video.player.engine.EnginePlaybackState
import com.smdaf.app.feature.video.player.engine.EngineTransitionReason
import com.smdaf.app.feature.video.player.engine.PlaybackEngine
import com.smdaf.app.feature.video.player.engine.resolveLongPressPlaybackSpeed
import com.smdaf.app.feature.video.player.engine.shouldSelfHealRenderedFirstFrame
import com.smdaf.app.feature.video.player.host.SurfaceFrameCapture
import com.smdaf.app.feature.video.player.stream.PREFERRED_AUDIO_MIME_TYPES
import com.smdaf.app.feature.video.player.stream.VideoDeviceCapabilities
import com.smdaf.app.feature.video.player.stream.VideoTrackCandidate
import com.smdaf.app.feature.video.player.stream.audioMimeType
import com.smdaf.app.feature.video.player.stream.preferredVideoMimeTypes
import com.smdaf.app.feature.video.player.stream.rankVideoCandidates
import com.smdaf.app.feature.video.player.stream.selectAutoVideoCandidate
import com.smdaf.app.feature.video.player.stream.shortVideoCodecLabel
import com.smdaf.app.feature.video.player.stream.videoMimeType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 默认省电流畅内核（Jetpack Media3 / ExoPlayer 独立实现）：
 * - 零拷贝 `SurfaceView` HWC 直出（保留 10-bit HDR/杜比视界与 60fps `Surface.setFrameRate`）+ `TextureView` 小窗平滑移交；
 * - 原生多条目播放列表 + `DeferredBilibiliMediaSource` 后台预缓冲切集；
 * - 结合设备硬解检测支持 `AUTO / AV1 / HEVC / AVC` 编码偏好，并在同一 DASH 清单内即时切换免重载；
 * - 独立 512MB LRU 磁盘缓存、OkHttp 连接池选路与高精度浮点 PCM 响度均衡器。
 */
@OptIn(UnstableApi::class)
internal class Media3PlaybackEngine(
    context: Context,
    private val runtime: PlaybackRuntime? = null,
    private val resolveScope: CoroutineScope? = null,
) : PlaybackEngine, Player.Listener {

    override val engineType: PlayerEngineType = PlayerEngineType.MEDIA3
    override val callbacks = EngineCallbacks()

    private val appContext = context.applicationContext
    private val volumeEqualizer = VolumeEqualizerAudioProcessor()
    private val deviceCapabilities: VideoDeviceCapabilities =
        runtime?.deviceCapabilities ?: VideoDeviceCapabilities.detect(appContext)

    @Volatile
    private var codecPreference: VideoCodecPreference = VideoCodecPreference.AUTO

    private val trackSelector: DefaultTrackSelector = DefaultTrackSelector(
        appContext,
        AdaptiveTrackSelection.Factory(
            ADAPTIVE_MIN_DURATION_FOR_QUALITY_INCREASE_MS,
            ADAPTIVE_MAX_DURATION_FOR_QUALITY_DECREASE_MS,
            ADAPTIVE_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS,
            ADAPTIVE_BANDWIDTH_FRACTION,
        ),
    ).apply {
        parameters = buildUponParameters()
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
            .setPreferredVideoMimeTypes(*preferredVideoMimeTypes(deviceCapabilities, codecPreference))
            .setPreferredAudioMimeTypes(*PREFERRED_AUDIO_MIME_TYPES)
            .build()
    }

    internal val player: ExoPlayer = ExoPlayer.Builder(appContext)
        .setTrackSelector(trackSelector)
        .setRenderersFactory(
            object : DefaultRenderersFactory(appContext) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean,
                ): AudioSink = DefaultAudioSink.Builder(context)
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
        .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
        .setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(10_000)
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .build()
        .also { it.addListener(this) }

    override var allowBackgroundPlayback: Boolean = false

    private val mutableState = MutableStateFlow(EnginePlaybackState(engineType = PlayerEngineType.MEDIA3))
    override val state: StateFlow<EnginePlaybackState> = mutableState.asStateFlow()

    private val appHandler = Handler(player.applicationLooper)
    private var pendingTransitionToken: Long = 0L
    private var defaultPlaybackSpeed: Float = 1f
    private var preferredPlaybackSpeed: Float = 1f
    private var isLongPressBoosting: Boolean = false
    private var source: PlaybackSource? = null
    private var activeMediaId: String = ""
    private var currentMetadata: MediaMetadata = MediaMetadata.EMPTY
    private var sourceFactory: Media3SourceFactory? = null
    private val excludedVideoCodecs = mutableSetOf<String>()
    private val excludedAudioCodecs = mutableSetOf<String>()
    private val excludedDynamicRanges = mutableSetOf<VideoDynamicRange>()
    private var resumeOnStart = false
    private var expiredRefreshAttempted = false
    private var endedNotified = false
    private var isInternalPlaylistMutation = false

    private var failure: String? = null
    private var qualities: List<String> = emptyList()
    private var preferredQuality: String? = null
    private var hasRenderedFirstFrame: Boolean = false
    private var surfaceRenderEpoch: Int = 0
    private var isTransitioningMediaItem: Boolean = false
    private var hasStartedPlayback: Boolean = false

    private var activePlayerView: PlayerView? = null
    private var attachedSurfaceView: SurfaceView? = null
    private var attachedTexture: TextureView? = null
    private var lastAppliedAspectView: PlayerView? = null
    private var lastAppliedAspectMode: PlayerAspectMode? = null

    private val movableSurfacePlayer: @Composable (Modifier, PlayerAspectMode) -> Unit =
        movableContentOf { modifier, aspectMode ->
            val resizeMode = aspectMode.toMedia3ResizeMode()
            AndroidView(
                factory = { ctx ->
                    (LayoutInflater.from(ctx).inflate(R.layout.view_exo_surface_player, null, false) as PlayerView)
                        .apply {
                            useController = false
                            artworkDisplayMode = PlayerView.ARTWORK_DISPLAY_MODE_OFF
                            setKeepContentOnPlayerReset(false)
                            this.resizeMode = resizeMode
                            attachPlayerView(this)
                            applyAspectMode(this, aspectMode, force = true)
                        }
                },
                update = { view ->
                    val switched = attachPlayerView(view)
                    applyAspectMode(view, aspectMode, force = switched)
                },
                onRelease = { view -> detachPlayerView(view) },
                modifier = modifier,
            )
        }

    private val movableTexturePlayer: @Composable (Modifier, PlayerAspectMode) -> Unit =
        movableContentOf { modifier, aspectMode ->
            val resizeMode = aspectMode.toMedia3ResizeMode()
            AndroidView(
                factory = { ctx ->
                    (LayoutInflater.from(ctx).inflate(R.layout.view_exo_texture_player, null, false) as PlayerView)
                        .apply {
                            useController = false
                            artworkDisplayMode = PlayerView.ARTWORK_DISPLAY_MODE_OFF
                            setKeepContentOnPlayerReset(false)
                            this.resizeMode = resizeMode
                            attachPlayerView(this)
                            applyAspectMode(this, aspectMode, force = true)
                        }
                },
                update = { view ->
                    val switched = attachPlayerView(view)
                    applyAspectMode(view, aspectMode, force = switched)
                },
                onRelease = { view -> detachPlayerView(view) },
                modifier = modifier,
            )
        }

    override val currentSource: PlaybackSource?
        get() = source

    override val currentMediaId: String
        get() = activeMediaId

    @Composable
    override fun RenderSurface(
        modifier: Modifier,
        aspectMode: PlayerAspectMode,
        useTextureView: Boolean,
    ) {
        if (useTextureView) {
            movableTexturePlayer(modifier, aspectMode)
        } else {
            movableSurfacePlayer(modifier, aspectMode)
        }
    }

    override fun captureCurrentFrame(): ImageBitmap? =
        SurfaceFrameCapture.capture(
            hasRenderedFirstFrame = hasRenderedFirstFrame,
            surfaceView = attachedSurfaceView,
            textureView = attachedTexture,
        )

    override fun mediaSessionPlayer(): Player = player

    private fun attachPlayerView(view: PlayerView): Boolean {
        val previous = activePlayerView
        var switched = false
        if (previous !== view) {
            if (previous != null) {
                PlayerView.switchTargetView(player, previous, view)
            } else {
                view.player = player
            }
            activePlayerView = view
            switched = true
        } else if (view.player !== player) {
            view.player = player
            switched = true
        }
        attachedSurfaceView = view.videoSurfaceView as? SurfaceView
        attachedTexture = view.videoSurfaceView as? TextureView
        return switched
    }

    private fun applyAspectMode(view: PlayerView, aspectMode: PlayerAspectMode, force: Boolean) {
        val resizeMode = aspectMode.toMedia3ResizeMode()
        val resizeChanged = view.resizeMode != resizeMode
        if (resizeChanged) {
            view.resizeMode = resizeMode
        }
        val modeChanged = lastAppliedAspectView !== view || lastAppliedAspectMode != aspectMode
        if (force || resizeChanged || modeChanged) {
            lastAppliedAspectView = view
            lastAppliedAspectMode = aspectMode
            forceRelayoutPlayerView(view)
        }
    }

    /**
     * 在 Compose `AndroidView` 容器内强制同步重排 `PlayerView` 及其 `AspectRatioFrameLayout`/`SurfaceView`：
     * 避免外层 `Modifier.fillMaxSize()` 约束未变或正处布局事务（`isInLayout`）时子 View 的 `requestLayout()` 被吞掉，
     * 导致首次切换画面比例（如适应屏幕 -> 铺满画面/拉伸填满）视觉上未立即生效。
     */
    private fun forceRelayoutPlayerView(view: PlayerView) {
        fun markHierarchyForLayout(node: View) {
            node.forceLayout()
            if (node is ViewGroup) {
                for (i in 0 until node.childCount) {
                    markHierarchyForLayout(node.getChildAt(i))
                }
            }
        }
        fun performRelayout() {
            if (!view.isAttachedToWindow) return
            markHierarchyForLayout(view)
            val w = view.width
            val h = view.height
            if (w > 0 && h > 0 && !view.isInLayout) {
                view.measure(
                    View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
                )
                view.layout(view.left, view.top, view.right, view.bottom)
            }
            view.videoSurfaceView?.requestLayout()
            view.requestLayout()
            view.invalidate()
        }
        if (!view.isInLayout) {
            performRelayout()
        }
        view.post { performRelayout() }
    }

    private fun detachPlayerView(view: PlayerView) {
        if (activePlayerView === view) {
            activePlayerView = null
            if (lastAppliedAspectView === view) {
                lastAppliedAspectView = null
                lastAppliedAspectMode = null
            }
            if (attachedSurfaceView === view.videoSurfaceView) attachedSurfaceView = null
            if (attachedTexture === view.videoSurfaceView) attachedTexture = null
            view.player = null
        }
    }

    override fun open(
        source: PlaybackSource,
        startPositionMs: Long,
        autoPlay: Boolean,
        metadata: EngineMediaMetadata,
        resetForNewVideo: Boolean,
        mediaId: String,
    ) {
        if (resetForNewVideo) {
            setLongPressBoost(false)
            selectPlaybackSpeed(defaultPlaybackSpeed)
            resumeOnStart = false
            expiredRefreshAttempted = false
            qualities = emptyList()
            preferredQuality = null
            hasStartedPlayback = false
            volumeEqualizer.resetForNewVideo()
            clearVideoTrackOverrides()
        }
        val wasStarted = hasStartedPlayback
        this.source = source
        activeMediaId = mediaId
        currentMetadata = metadata.toMedia3Metadata()
        val builtMedia = Media3SourceFactory(source, runtime)
        sourceFactory = builtMedia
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
        publishState()
        if (!wasStarted && hasStartedPlayback) {
            callbacks.onPlaybackStarted?.invoke()
        }
    }

    override fun attachResolvedSource(mediaId: String, source: PlaybackSource) {
        if (activeMediaId.isNotEmpty() && activeMediaId != mediaId) return
        activeMediaId = mediaId
        this.source = source
        sourceFactory = Media3SourceFactory(source, runtime)
        excludedVideoCodecs.clear()
        excludedAudioCodecs.clear()
        excludedDynamicRanges.clear()
        failure = null
        publishState()
    }

    override fun updateMediaMetadata(metadata: EngineMediaMetadata, mediaId: String) {
        val incoming = metadata.toMedia3Metadata()
        val count = player.mediaItemCount
        if (count == 0) {
            if (mediaId.isBlank() || mediaId == activeMediaId) {
                currentMetadata = incoming
            }
            return
        }
        val targetIndex = if (mediaId.isNotBlank()) {
            (0 until count).firstOrNull { player.getMediaItemAt(it).mediaId == mediaId }
        } else {
            player.currentMediaItemIndex.takeIf { it in 0 until count }
        } ?: return
        val existing = player.getMediaItemAt(targetIndex)
        val merged = mergeMediaMetadataPreferIncoming(existing.mediaMetadata, incoming)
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

    override fun syncQueue(
        items: List<PlaylistItem>,
        resolveMedia: suspend (String) -> Pair<VideoDetail, PlaybackSource>,
        onDeferredResolved: (String, VideoDetail, PlaybackSource) -> Unit,
    ) {
        val scope = resolveScope ?: return
        val count = player.mediaItemCount
        if (count == 0) return
        val currentIdx = player.currentMediaItemIndex
        if (items.isEmpty()) {
            if (count > 1 && currentIdx in 0 until count) {
                isInternalPlaylistMutation = true
                try {
                    if (currentIdx + 1 < count) {
                        player.removeMediaItems(currentIdx + 1, count)
                    }
                    if (currentIdx > 0) {
                        player.removeMediaItems(0, currentIdx)
                    }
                } finally {
                    isInternalPlaylistMutation = false
                }
            }
            return
        }
        val existingBvids = List(count) { player.getMediaItemAt(it).mediaId }
        val desiredBvids = items.map { it.bvid }
        val plan = planQueuePlaylistSync(existingBvids, currentIdx, desiredBvids) ?: return

        fun createDeferred(item: PlaylistItem): MediaSource = DeferredBilibiliMediaSource(
            bvid = item.bvid,
            initialMediaItem = item.toQueueMediaItem(),
            runtime = runtime,
            codecPreferenceProvider = { codecPreference },
            resolveScope = scope,
            resolveMedia = resolveMedia,
            onResolved = onDeferredResolved,
        )

        if (plan.hasStructuralChanges) {
            isInternalPlaylistMutation = true
            try {
                if (plan.removePrefixCount > 0) {
                    player.removeMediaItems(0, plan.removePrefixCount)
                }
                if (!plan.insertPrefixIndices.isEmpty()) {
                    player.addMediaSources(0, plan.insertPrefixIndices.map { createDeferred(items[it]) })
                }
                if (plan.removeSuffixEndExclusive > plan.removeSuffixStart) {
                    player.removeMediaItems(plan.removeSuffixStart, plan.removeSuffixEndExclusive)
                }
                if (!plan.insertSuffixIndices.isEmpty()) {
                    player.addMediaSources(plan.removeSuffixStart, plan.insertSuffixIndices.map { createDeferred(items[it]) })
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
                    val merged = mergeMediaMetadata(existing.mediaMetadata, items[i].toMedia3Metadata())
                    if (merged != existing.mediaMetadata) {
                        player.replaceMediaItem(i, existing.buildUpon().setMediaMetadata(merged).build())
                    }
                }
            } finally {
                isInternalPlaylistMutation = false
            }
        }
    }

    override fun canReuseDeferredItem(mediaId: String): Boolean =
        mediaId.isNotBlank() &&
            player.currentMediaItem?.mediaId == mediaId &&
            player.playbackState != Player.STATE_IDLE &&
            failure == null

    override fun seekToQueueItem(mediaId: String, autoPlay: Boolean): Boolean {
        if (mediaId.isBlank() || player.mediaItemCount == 0) return false
        val targetIndex = (0 until player.mediaItemCount).firstOrNull {
            player.getMediaItemAt(it).mediaId == mediaId
        } ?: return false
        if (targetIndex == player.currentMediaItemIndex &&
            failure == null &&
            player.playbackState != Player.STATE_IDLE
        ) {
            if (autoPlay && !player.playWhenReady) {
                player.play()
                publishState()
            }
            return true
        }
        player.playWhenReady = autoPlay
        player.seekToDefaultPosition(targetIndex)
        if (player.playbackState == Player.STATE_IDLE) {
            player.prepare()
        }
        return true
    }

    override fun play() {
        player.play()
        publishState()
    }

    override fun pause() {
        player.pause()
        publishState()
    }

    override fun seekTo(positionMs: Long) {
        player.seekTo(positionMs.coerceAtLeast(0L))
        publishState()
    }

    override fun refreshPositionSnapshot(): EnginePlaybackState = publishState()

    override fun selectQuality(label: String?) {
        preferredQuality = label
        if (isDirectDashMergeSource()) {
            sourceFactory?.let(::reloadCurrentSource)
            publishState()
            return
        }
        applyQuality(player.currentTracks.videoOptions())
        publishState()
    }

    override fun setVideoCodecPreference(preference: VideoCodecPreference) {
        if (codecPreference == preference) return
        codecPreference = preference
        trackSelector.parameters = trackSelector.buildUponParameters()
            .setPreferredVideoMimeTypes(*preferredVideoMimeTypes(deviceCapabilities, preference))
            .build()
        if (isDirectDashMergeSource()) {
            qualities = directDashQualityLabels()
            if (preferredQuality !in qualities) preferredQuality = null
            sourceFactory?.let(::reloadCurrentSource)
            publishState()
            return
        }
        val options = player.currentTracks.videoOptions()
        if (options.isNotEmpty()) {
            qualities = options.map { it.label }.distinct()
            if (preferredQuality !in qualities) preferredQuality = null
            applyQuality(options)
        }
        publishState()
    }

    override fun setDefaultPlaybackSpeed(speed: Float, applyImmediately: Boolean) {
        val clamped = speed.coerceIn(0.25f, 3f)
        defaultPlaybackSpeed = clamped
        if (applyImmediately) {
            selectPlaybackSpeed(clamped)
        }
    }

    override fun selectPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3f)
        preferredPlaybackSpeed = clamped
        isLongPressBoosting = false
        if (player.playbackParameters.speed != clamped) {
            player.setPlaybackSpeed(clamped)
        }
        publishState()
    }

    override fun setLongPressBoost(active: Boolean) {
        if (isLongPressBoosting == active) return
        isLongPressBoosting = active
        val target = resolveLongPressPlaybackSpeed(preferredPlaybackSpeed, active)
        if (player.playbackParameters.speed != target) {
            player.setPlaybackSpeed(target)
        }
        publishState()
    }

    override fun setLoopMode(singleLoop: Boolean, listLoop: Boolean) {
        val target = resolvePlayerRepeatMode(singleLoop = singleLoop, listLoop = listLoop)
        if (player.repeatMode != target) {
            player.repeatMode = target
        }
    }

    override fun setPlayerVolume(volume: Float) {
        val target = volume.coerceIn(0f, 1f)
        if (player.volume != target) {
            player.volume = target
        }
    }

    override fun setVolumeEqualizerEnabled(enabled: Boolean) {
        if (volumeEqualizer.enabled == enabled) return
        volumeEqualizer.enabled = enabled
    }

    override fun background() {
        setLongPressBoost(false)
        if (allowBackgroundPlayback) {
            resumeOnStart = false
            return
        }
        resumeOnStart = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        player.pause()
        publishState()
    }

    override fun foreground() {
        if (resumeOnStart) player.play()
        resumeOnStart = false
        publishState()
    }

    override fun pauseForCover() {
        setLongPressBoost(false)
        resumeOnStart = false
        if (player.playWhenReady) {
            player.pause()
        }
        publishState()
    }

    override fun pauseAwaitingManualStart() {
        setLongPressBoost(false)
        resumeOnStart = false
        if (player.playWhenReady) {
            player.pause()
        }
        hasStartedPlayback = false
        publishState()
    }

    override fun stopAndReset() {
        isInternalPlaylistMutation = true
        try {
            setLongPressBoost(false)
            selectPlaybackSpeed(defaultPlaybackSpeed)
            resumeOnStart = false
            expiredRefreshAttempted = false
            endedNotified = false
            source = null
            sourceFactory = null
            activeMediaId = ""
            currentMetadata = MediaMetadata.EMPTY
            excludedVideoCodecs.clear()
            excludedAudioCodecs.clear()
            excludedDynamicRanges.clear()
            failure = null
            qualities = emptyList()
            preferredQuality = null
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
        publishState()
    }

    override fun release() {
        pendingTransitionToken += 1
        appHandler.removeCallbacksAndMessages(null)
        activePlayerView?.player = null
        activePlayerView = null
        lastAppliedAspectView = null
        lastAppliedAspectMode = null
        attachedSurfaceView = null
        attachedTexture = null
        player.removeListener(this)
        player.release()
    }

    override fun onRenderedFirstFrame() {
        hasRenderedFirstFrame = true
        surfaceRenderEpoch += 1
        isTransitioningMediaItem = false
        expiredRefreshAttempted = false
        publishState()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (isInternalPlaylistMutation) return
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
            endedNotified = false
            return
        }
        val mappedReason = when (reason) {
            Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> EngineTransitionReason.AUTO
            Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> EngineTransitionReason.SEEK
            else -> return
        }
        val nextId = mediaItem?.mediaId.orEmpty()
        if (isSameMediaItemSeek(activeMediaId, nextId, reason)) {
            endedNotified = false
            return
        }
        isLongPressBoosting = false
        preferredPlaybackSpeed = defaultPlaybackSpeed
        resumeOnStart = false
        expiredRefreshAttempted = false
        endedNotified = false
        excludedVideoCodecs.clear()
        excludedAudioCodecs.clear()
        excludedDynamicRanges.clear()
        failure = null
        qualities = emptyList()
        preferredQuality = null
        hasRenderedFirstFrame = false
        isTransitioningMediaItem = true
        hasStartedPlayback = player.playWhenReady
        source = null
        sourceFactory = null
        activeMediaId = nextId
        currentMetadata = mediaItem?.mediaMetadata ?: MediaMetadata.EMPTY
        volumeEqualizer.resetForNewVideo()
        publishState()

        val token = ++pendingTransitionToken
        appHandler.post {
            if (token != pendingTransitionToken || activeMediaId != nextId) return@post
            clearVideoTrackOverrides()
            if (player.playbackParameters.speed != defaultPlaybackSpeed) {
                player.setPlaybackSpeed(defaultPlaybackSpeed)
            }
            callbacks.onMediaItemTransitioned?.invoke(nextId, mappedReason)
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        val speed = this.player.playbackParameters.speed
        if (!isLongPressBoosting && speed != preferredPlaybackSpeed) {
            preferredPlaybackSpeed = speed
        }
        val videoSize = this.player.videoSize
        if (shouldSelfHealRenderedFirstFrame(
                hasRenderedFirstFrame = hasRenderedFirstFrame,
                isReady = this.player.playbackState == Player.STATE_READY,
                isPlaying = this.player.isPlaying,
                videoWidth = videoSize.width,
                videoHeight = videoSize.height,
                currentPositionMs = this.player.currentPosition,
            )
        ) {
            hasRenderedFirstFrame = true
            surfaceRenderEpoch += 1
            isTransitioningMediaItem = false
        }
        publishState()
        if ((!player.isPlaying && events.contains(Player.EVENT_IS_PLAYING_CHANGED)) ||
            events.contains(Player.EVENT_POSITION_DISCONTINUITY) ||
            player.playbackState == Player.STATE_ENDED
        ) {
            callbacks.onSavePositionRequested?.invoke()
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (playWhenReady && (source != null || player.mediaItemCount > 0) && !hasStartedPlayback) {
            hasStartedPlayback = true
            publishState()
            callbacks.onPlaybackStarted?.invoke()
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED &&
            player.repeatMode == Player.REPEAT_MODE_OFF &&
            !endedNotified
        ) {
            endedNotified = true
            publishState()
            callbacks.onPlaybackEnded?.invoke()
        } else if (playbackState != Player.STATE_ENDED) {
            endedNotified = false
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        val dash = source as? PlaybackSource.Dash
        val builtMedia = sourceFactory
        val rendererFormat = (error as? ExoPlaybackException)?.rendererFormat
        val mime = rendererFormat?.sampleMimeType
        if (dash != null && builtMedia != null && error.isDecoderFailure && rendererFormat != null && mime != null) {
            if (MimeTypes.isVideo(mime)) {
                val failingDr = resolveFormatDynamicRange(rendererFormat)
                if (failingDr != VideoDynamicRange.SDR &&
                    excludedDynamicRanges.add(failingDr) &&
                    dash.video.any { it.videoMimeType !in excludedVideoCodecs && it.dynamicRange !in excludedDynamicRanges }
                ) {
                    reloadCurrentSource(builtMedia)
                    return
                }
                if (excludedVideoCodecs.add(mime) &&
                    dash.video.any { it.videoMimeType !in excludedVideoCodecs }
                ) {
                    reloadCurrentSource(builtMedia)
                    return
                }
            }
            if (MimeTypes.isAudio(mime) &&
                excludedAudioCodecs.add(mime) &&
                dash.audio.any { it.audioMimeType !in excludedAudioCodecs }
            ) {
                reloadCurrentSource(builtMedia)
                return
            }
        }
        val refresh = callbacks.onExpiredUrlRefresh
        if (error.isExpiredMediaUrlError && !expiredRefreshAttempted && refresh != null) {
            expiredRefreshAttempted = true
            refresh()
            return
        }
        failure = error.playbackMessage()
        publishState()
    }

    override fun onTracksChanged(tracks: Tracks) {
        val video = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        if (video.isNotEmpty() && video.none { it.isSupported(true) }) {
            failure = "当前设备无法解码此播放流"
            player.stop()
            publishState()
            return
        }
        if (isDirectDashMergeSource()) {
            qualities = directDashQualityLabels()
            if (preferredQuality !in qualities) preferredQuality = null
            publishState()
            return
        }
        val options = tracks.videoOptions()
        qualities = options.map { it.label }.distinct()
        if (qualities.isNotEmpty()) {
            if (preferredQuality !in qualities) preferredQuality = null
            applyQuality(options)
        }
        publishState()
    }

    private fun isDirectDashMergeSource(): Boolean {
        val dash = source as? PlaybackSource.Dash ?: return false
        return dash.video.isNotEmpty() && dash.video.all { it.index == null }
    }

    private fun directDashQualityLabels() = (source as? PlaybackSource.Dash)
        ?.rankedVideoTracks(deviceCapabilities, codecPreference, excludedVideoCodecs, excludedDynamicRanges)
        .orEmpty().map { it.qualityLabel }.distinct()

    private fun buildCurrentMediaSource(builtMedia: Media3SourceFactory): MediaSource =
        builtMedia.create(
            excludedVideoMimeTypes = excludedVideoCodecs,
            excludedAudioMimeTypes = excludedAudioCodecs,
            excludedDynamicRanges = excludedDynamicRanges,
            deviceCapabilities = deviceCapabilities,
            codecPreference = codecPreference,
            preferredQualityLabel = preferredQuality,
            mediaMetadata = currentMetadata,
            mediaId = activeMediaId,
        )

    private fun prepareSingleSourceAt(builtMedia: Media3SourceFactory, position: Long) {
        isInternalPlaylistMutation = true
        try {
            player.setMediaSource(buildCurrentMediaSource(builtMedia), position)
            player.prepare()
        } finally {
            isInternalPlaylistMutation = false
        }
    }

    private fun reloadCurrentSource(builtMedia: Media3SourceFactory) {
        val position = player.currentPosition.coerceAtLeast(0L)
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
            selectAutoVideoCandidate(options, deviceCapabilities, codecPreference) { it.candidate }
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
        return rankVideoCandidates(
            items = raw,
            capabilities = deviceCapabilities,
            codecPreference = codecPreference,
            allowHdrToneMapping = false,
            selector = { it.candidate },
        )
    }

    private fun publishState(): EnginePlaybackState {
        val activeFormat = player.videoFormat
        val formatLabel = activeFormat?.let { format ->
            format.label ?: format.height.takeIf { it > 0 }?.let { "${it}P" }
        }
        val codecLabel = activeFormat?.let { shortVideoCodecLabel(it.sampleMimeType, it.codecs.orEmpty()) }
        val dynamicRange = activeFormat?.let(::resolveFormatDynamicRange) ?: VideoDynamicRange.SDR
        val fps = activeFormat?.frameRate?.takeIf { it.isFinite() && it > 0f } ?: 0f
        val size = player.videoSize
        val next = EnginePlaybackState(
            engineType = PlayerEngineType.MEDIA3,
            positionMs = player.currentPosition.coerceAtLeast(0L),
            durationMs = player.duration.coerceAtLeast(0L),
            bufferedMs = player.bufferedPosition.coerceAtLeast(0L),
            isPlaying = player.isPlaying,
            playWhenReady = player.playWhenReady,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            isEnded = player.playbackState == Player.STATE_ENDED,
            isSeekable = player.isCurrentMediaItemSeekable,
            playbackSpeed = if (isLongPressBoosting) preferredPlaybackSpeed else player.playbackParameters.speed,
            isLongPressBoosting = isLongPressBoosting,
            hasRenderedFirstFrame = hasRenderedFirstFrame,
            surfaceRenderEpoch = surfaceRenderEpoch,
            isTransitioningMediaItem = isTransitioningMediaItem,
            hasStartedPlayback = hasStartedPlayback,
            qualities = qualities,
            preferredQuality = preferredQuality,
            currentQualityLabel = formatLabel,
            activeVideoCodecLabel = codecLabel,
            activeVideoDynamicRange = dynamicRange,
            activeVideoFrameRate = fps,
            videoWidth = size.width,
            videoHeight = size.height,
            pixelWidthHeightRatio = size.pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0f } ?: 1f,
            failure = failure,
        )
        mutableState.value = next
        callbacks.onStateChanged?.invoke(next)
        return next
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
