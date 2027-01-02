package com.smdaf.app.feature.video.player.engine.media3

import android.content.Context
import android.os.Build
import android.os.Handler
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.smdaf.app.data.bilibili.PlaybackLoudness
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.PlaybackDebugTrace
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.memc.MEMC_TARGET_OUTPUT_FPS
import com.smdaf.app.memc.MemcEglRenderer
import com.smdaf.app.memc.shouldPassthroughFrame
import com.smdaf.app.feature.video.player.PlaybackRuntime
import com.smdaf.app.feature.video.player.engine.EngineCallbacks
import com.smdaf.app.feature.video.player.engine.EngineMediaMetadata
import com.smdaf.app.feature.video.player.engine.EnginePlaybackState
import com.smdaf.app.feature.video.player.engine.EngineTransitionReason
import com.smdaf.app.feature.video.player.engine.FrameInterpolationCapable
import com.smdaf.app.feature.video.player.engine.PlaybackEngine
import com.smdaf.app.feature.video.player.engine.PlaybackSelection
import com.smdaf.app.feature.video.player.engine.VideoFrameReading
import com.smdaf.app.feature.video.player.engine.VideoFrameSource
import com.smdaf.app.feature.video.player.engine.PlaybackProgress
import com.smdaf.app.feature.video.player.engine.StreamRecoveryPolicy
import com.smdaf.app.feature.video.player.engine.computeVideoSurfaceSize
import com.smdaf.app.feature.video.player.engine.inferInitialVideoDimensions
import com.smdaf.app.feature.video.player.engine.resolveLongPressPlaybackSpeed
import com.smdaf.app.feature.video.player.engine.rife.RifeSession
import com.smdaf.app.feature.video.player.engine.shouldSelfHealRenderedFirstFrame
import com.smdaf.app.feature.video.player.host.SurfaceFrameCapture
import com.smdaf.app.feature.video.player.stream.PREFERRED_AUDIO_MIME_TYPES
import com.smdaf.app.feature.video.player.stream.VideoDeviceCapabilities
import com.smdaf.app.feature.video.player.stream.VideoTrackCandidate
import com.smdaf.app.feature.video.player.stream.audioMimeType
import com.smdaf.app.feature.video.player.stream.parseTrackFormatMeta
import com.smdaf.app.feature.video.player.stream.preferredVideoMimeTypes
import com.smdaf.app.feature.video.player.stream.rankVideoCandidates
import com.smdaf.app.feature.video.player.stream.rankedVideoTracks
import com.smdaf.app.feature.video.player.stream.selectAutoVideoCandidate
import com.smdaf.app.feature.video.player.stream.selectTargetVideoTrack
import com.smdaf.app.feature.video.player.stream.shortVideoCodecLabel
import com.smdaf.app.feature.video.player.stream.videoMimeType
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 默认省电流畅内核（Jetpack Media3 / ExoPlayer 独立实现）：
 * - 零拷贝 `SurfaceView` HWC 直出（保留 10-bit HDR/杜比视界与 60fps `Surface.setFrameRate`）+ `TextureView` 小窗平滑移交；
 * - 原生多条目播放列表 + `DeferredBilibiliMediaSource` 后台预缓冲切集；
 * - 结合设备硬解检测支持 `AUTO / AV1 / HEVC / AVC` 编码偏好，并在同一 DASH 清单内即时切换免重载；
 * - 独立 512MB LRU 磁盘缓存、OkHttp 连接池选路与逐条目响度均衡。
 */
@OptIn(UnstableApi::class)
internal class Media3PlaybackEngine(
    context: Context,
    private val runtime: PlaybackRuntime? = null,
    private val resolveScope: CoroutineScope? = null,
    exoPlayerBuilderCustomizer: ((ExoPlayer.Builder) -> Unit)? = null,
) : PlaybackEngine, Player.Listener, FrameInterpolationCapable, VideoFrameSource {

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
                ): AudioSink = EqualizingAudioSink(
                    DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(true)
                        .setEnableAudioOutputPlaybackParameters(true)
                        .setAudioOutputProvider(playbackAudioOutput(context))
                        .build(),
                    volumeEqualizer,
                )

                override fun buildAudioRenderers(
                    context: Context,
                    extensionRendererMode: Int,
                    mediaCodecSelector: MediaCodecSelector,
                    enableDecoderFallback: Boolean,
                    audioSink: AudioSink,
                    eventHandler: Handler,
                    eventListener: AudioRendererEventListener,
                    out: ArrayList<Renderer>,
                ) {
                    val audioRenderer = object : MediaCodecAudioRenderer(
                        context,
                        codecAdapterFactory,
                        mediaCodecSelector,
                        enableDecoderFallback,
                        eventHandler,
                        eventListener,
                        audioSink,
                    ) {
                        override fun onStreamChanged(
                            formats: Array<out Format>,
                            startPositionUs: Long,
                            offsetUs: Long,
                            mediaPeriodId: MediaSource.MediaPeriodId,
                        ) {
                            val index = timeline.getIndexOfPeriod(mediaPeriodId.periodUid)
                            val loudness = if (index == C.INDEX_UNSET) null else {
                                val period = timeline.getPeriod(index, Timeline.Period())
                                val item = timeline.getWindow(period.windowIndex, Timeline.Window()).mediaItem
                                item.localConfiguration?.tag as? PlaybackLoudness
                            }
                            volumeEqualizer.onStreamInputChanged(startPositionUs, loudness)
                            super.onStreamChanged(formats, startPositionUs, offsetUs, mediaPeriodId)
                        }

                        override fun onPositionReset(
                            positionUs: Long,
                            joining: Boolean,
                            sampleStreamIsResetToKeyFrame: Boolean,
                        ) {
                            super.onPositionReset(positionUs, joining, sampleStreamIsResetToKeyFrame)
                            volumeEqualizer.onStreamPositionReset()
                        }
                    }
                    out.add(audioRenderer)
                }
            }.setEnableDecoderFallback(true),
        )
        .apply { runtime?.bandwidthMeter?.let(::setBandwidthMeter) }
        .setLoadControl(
            TailAwareLoadControl(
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
            ),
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
        .setSeekParameters(SeekParameters.CLOSEST_SYNC)
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(10_000)
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        // 避免长时间来电/临时音频焦点抑制超过 10 分钟后被 Media3 1.11 StuckSuppressedDetector 误判为超时停机
        .setStuckSuppressedDetectionTimeoutMs(Int.MAX_VALUE)
        .apply { exoPlayerBuilderCustomizer?.invoke(this) }
        .build()
        .also { it.addListener(this) }

    override var allowBackgroundPlayback: Boolean = false
    override var backgroundKeepVideoStream: Boolean = false

    private val mutableState = MutableStateFlow(EnginePlaybackState(engineType = PlayerEngineType.MEDIA3))
    override val state: StateFlow<EnginePlaybackState> = mutableState.asStateFlow()

    private var frameInterpolationEnabled = false
    private var memcFallbackDisabled: Boolean = false
    private var memcFailedForCurrentVideo = false
    private var memcDecoderFallback = false
    private var memcRenderer: MemcEglRenderer? = null
    private var surfaceHolderCallbackView: SurfaceView? = null
    private val surfaceHolderCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            if (frameInterpolationEnabled) {
                reconcileVideoSurfaceBinding()
            }
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            if (!frameInterpolationEnabled) return
            reconcileVideoSurfaceBinding()
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            videoOutputRouter.onSurfaceDestroyed()
            publishState()
        }
    }

    private val videoOutputRouter = Media3VideoOutputRouter(
        object : Media3VideoOutputOps<SurfaceView, TextureView, Surface> {
            override fun setVideoSurfaceView(view: SurfaceView) = player.setVideoSurfaceView(view)
            override fun clearVideoSurfaceView(view: SurfaceView) = player.clearVideoSurfaceView(view)
            override fun setVideoTextureView(view: TextureView) = player.setVideoTextureView(view)
            override fun clearVideoTextureView(view: TextureView) = player.clearVideoTextureView(view)
            override fun setVideoSurface(surface: Surface) = player.setVideoSurface(surface)
            override fun clearVideoSurface(surface: Surface) = player.clearVideoSurface(surface)

            override fun registerSurfaceHolderCallback(view: SurfaceView) =
                this@Media3PlaybackEngine.registerSurfaceHolderCallback(view)

            override fun unregisterSurfaceHolderCallback() =
                this@Media3PlaybackEngine.unregisterSurfaceHolderCallback()

            override fun acquireMemcDecoderSurface(): Surface? {
                val renderer = ensureMemcRenderer() ?: return null
                return renderer.inputSurface?.takeIf { it.isValid }
            }

            override fun attachMemcOutputSurface(surface: Surface, width: Int, height: Int) {
                memcRenderer?.attachOutputSurface(surface, width, height)
            }

            override fun resizeMemcOutputSurface(width: Int, height: Int) {
                memcRenderer?.resizeOutputSurface(width, height)
            }

            override fun detachMemcOutputSurfaceSync() {
                memcRenderer?.detachOutputSurfaceSync()
            }

            override fun releaseMemcRenderer() {
                this@Media3PlaybackEngine.releaseMemcRenderer()
            }

            override fun onMemcInitFailed() {
                memcFallbackDisabled = true
            }
        },
    )

    private val appHandler = Handler(player.applicationLooper)
    private var audioQualityId: Int? = null
    override val selection get() = PlaybackSelection(preferredQuality, audioQualityId, rife.playingKey)
    override val rife: RifeSession = RifeSession(
        appContext, runtime,
        metadata = {
            EngineMediaMetadata(
                currentMetadata.title?.toString().orEmpty(),
                currentMetadata.artist?.toString().orEmpty(),
                currentMetadata.artworkUri?.toString().orEmpty(),
            )
        },
        reload = {
            reconcileVideoSurfaceBinding()
            sourceFactory?.let(::reloadCurrentSource)
            publishState()
        },
    )
    private var pendingTransitionToken: Long = 0L
    private val progress = PlaybackProgress()
    private val checkProgress = object : Runnable {
        override fun run() {
            if (!player.isPlaying || player.currentMediaItem?.mediaId != activeMediaId || failure != null) return
            if (progress.observe(player.currentPosition, playing = true)) {
                publishState()
                callbacks.onPlaybackConfirmed?.invoke()
            } else if (!progress.confirmed) {
                appHandler.postDelayed(this, 50L)
            }
        }
    }
    private var defaultPlaybackSpeed: Float = 1f
    private var preferredPlaybackSpeed: Float = 1f
    private var isLongPressBoosting: Boolean = false
    private var desiredPlayerVolume: Float = 1f
    private var source: PlaybackSource? = null
    private var activeMediaId: String = ""
    private var currentMetadata: MediaMetadata = MediaMetadata.EMPTY
    private var sourceFactory: Media3SourceFactory? = null
    private val deferredRequests = mutableMapOf<String, Any>()
    private val deferredSourceFactories = object : LinkedHashMap<String, Media3SourceFactory>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Media3SourceFactory>?): Boolean =
            size > MAX_DEFERRED_FACTORIES
    }
    private val deferredDownloadKeys = mutableMapOf<String, String>()
    private val excludedVideoCodecs = mutableSetOf<String>()
    private val excludedAudioCodecs = mutableSetOf<String>()
    private val excludedDynamicRanges = mutableSetOf<VideoDynamicRange>()
    private var resumeOnStart = false
    private var videoTrackDisabledForBackground = false
    private var backgroundLightweightVideoActive = false
    private val streamRecoveryPolicy = StreamRecoveryPolicy()
    private var endedNotified = false
    private var endSeekAutoTransitionMediaId: String? = null
    private var isInternalPlaylistMutation = false
    private var playerListenerDepth = 0

    private data class PendingQueueSync(
        val items: List<PlaylistItem>,
        val resolveMedia: suspend (String) -> Pair<VideoDetail, PlaybackSource>,
        val onDeferredResolved: (String, VideoDetail, PlaybackSource) -> Unit,
    )

    private var pendingQueueSync: PendingQueueSync? = null
    private var pendingMetadataUpdates = LinkedHashMap<String, EngineMediaMetadata>()
    private var pendingLoopMode: Pair<Boolean, Boolean>? = null
    private var pendingMutationsScheduled = false
    private val flushPendingMutationsRunnable = Runnable {
        pendingMutationsScheduled = false
        flushPendingMutations()
    }

    private inline fun inPlayerListener(block: () -> Unit) {
        playerListenerDepth += 1
        try {
            block()
        } finally {
            playerListenerDepth -= 1
        }
    }

    private fun schedulePendingMutationsFlush() {
        if (pendingMutationsScheduled) return
        pendingMutationsScheduled = true
        appHandler.post(flushPendingMutationsRunnable)
    }

    private fun clearPendingMutations() {
        appHandler.removeCallbacks(flushPendingMutationsRunnable)
        pendingMutationsScheduled = false
        pendingQueueSync = null
        pendingMetadataUpdates.clear()
        pendingLoopMode = null
    }

    private fun flushPendingMutations() {
        if (playerListenerDepth > 0) {
            schedulePendingMutationsFlush()
            return
        }
        val loop = pendingLoopMode
        if (loop != null) {
            pendingLoopMode = null
            setLoopMode(singleLoop = loop.first, listLoop = loop.second)
        }
        val queueSync = pendingQueueSync
        if (queueSync != null) {
            pendingQueueSync = null
            syncQueue(queueSync.items, queueSync.resolveMedia, queueSync.onDeferredResolved)
        }
        if (pendingMetadataUpdates.isNotEmpty()) {
            val updates = LinkedHashMap(pendingMetadataUpdates)
            pendingMetadataUpdates.clear()
            updates.forEach { (id, meta) ->
                updateMediaMetadata(meta, mediaId = id)
            }
        }
    }

    private var failure: String? = null
    private var qualities: List<String> = emptyList()
    private var preferredQuality: String? = null
    private var hasRenderedFirstFrame: Boolean = false
    private var surfaceRenderEpoch: Int = 0
    private var isTransitioningMediaItem: Boolean = false
    private var hasStartedPlayback: Boolean = false

    private var attachedSurfaceView: SurfaceView? = null
    private var attachedTexture: TextureView? = null
    private var videoAspectRatio by mutableFloatStateOf(0f)
    private var fallbackVideoWidth: Int = 0
    private var fallbackVideoHeight: Int = 0

    private val movableSurfaceView: @Composable (Modifier) -> Unit =
        movableContentOf { modifier ->
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        attachSurfaceView(this)
                    }
                },
                update = { view -> attachSurfaceView(view) },
                onRelease = { view -> detachSurfaceView(view) },
                modifier = modifier,
            )
        }

    private val movableTextureView: @Composable (Modifier) -> Unit =
        movableContentOf { modifier ->
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        isOpaque = true
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        attachTextureView(this)
                    }
                },
                update = { view -> attachTextureView(view) },
                onRelease = { view -> detachTextureView(view) },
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
        val density = LocalDensity.current
        BoxWithConstraints(
            modifier = modifier.then(if (useTextureView) Modifier.clipToBounds() else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            val surfaceSize = computeVideoSurfaceSize(
                containerWidthPx = constraints.maxWidth.toFloat(),
                containerHeightPx = constraints.maxHeight.toFloat(),
                videoAspectRatio = videoAspectRatio,
                aspectMode = aspectMode,
            )
            val surfaceModifier = with(density) {
                Modifier.requiredSize(
                    width = surfaceSize.widthPx.roundToInt().coerceAtLeast(1).toDp(),
                    height = surfaceSize.heightPx.roundToInt().coerceAtLeast(1).toDp(),
                )
            }
            if (useTextureView) {
                movableTextureView(surfaceModifier)
            } else {
                movableSurfaceView(surfaceModifier)
            }
        }
    }

    override fun captureCurrentFrame(): ImageBitmap? =
        SurfaceFrameCapture.capture(
            hasRenderedFirstFrame = hasRenderedFirstFrame,
            surfaceView = attachedSurfaceView,
            textureView = attachedTexture,
        )

    override fun mediaSessionPlayer(): Player = player

    private fun attachSurfaceView(view: SurfaceView) {
        if (attachedSurfaceView === view && attachedTexture == null) return
        attachedTexture = null
        attachedSurfaceView = view
        reconcileVideoSurfaceBinding()
        publishState()
    }

    private fun detachSurfaceView(view: SurfaceView) {
        if (attachedSurfaceView === view) {
            attachedSurfaceView = null
            reconcileVideoSurfaceBinding()
        }
    }

    private fun attachTextureView(view: TextureView) {
        if (attachedTexture === view && attachedSurfaceView == null) return
        attachedSurfaceView = null
        attachedTexture = view
        reconcileVideoSurfaceBinding()
        if (frameInterpolationEnabled) {
            publishState()
        }
    }

    private fun detachTextureView(view: TextureView) {
        if (attachedTexture === view) {
            attachedTexture = null
            reconcileVideoSurfaceBinding()
        }
    }

    private fun registerSurfaceHolderCallback(view: SurfaceView) {
        if (surfaceHolderCallbackView === view) return
        unregisterSurfaceHolderCallback()
        view.holder.addCallback(surfaceHolderCallback)
        surfaceHolderCallbackView = view
    }

    private fun unregisterSurfaceHolderCallback() {
        surfaceHolderCallbackView?.holder?.removeCallback(surfaceHolderCallback)
        surfaceHolderCallbackView = null
    }

    private fun ensureMemcRenderer(): MemcEglRenderer? {
        if (memcFallbackDisabled) return null
        memcRenderer?.let { existing ->
            if (existing.isInitialized) return existing
        }
        val created = MemcEglRenderer { renderer ->
            appHandler.post {
                if (memcRenderer !== renderer) return@post
                memcFallbackDisabled = true
                memcFailedForCurrentVideo = true
                reconcileVideoSurfaceBinding()
                publishState()
                runtime?.disableFrameInterpolation(renderer.unsupportedReason)
            }
        }
        if (!created.initializeSync()) {
            created.release()
            memcFallbackDisabled = true
            memcFailedForCurrentVideo = true
            runtime?.disableFrameInterpolation(created.unsupportedReason)
            return null
        }
        memcRenderer = created
        return created
    }

    private fun releaseMemcRenderer() {
        val renderer = memcRenderer ?: return
        renderer.release()
        memcRenderer = null
    }

    private fun currentVideoDynamicRange(): VideoDynamicRange =
        player.videoFormat?.let(::resolveFormatDynamicRange) ?: VideoDynamicRange.SDR

    private fun currentSourceFrameRate(): Float =
        player.videoFormat?.frameRate?.takeIf { it.isFinite() && it > 0f } ?: 0f

    override fun readVideoFrames(): VideoFrameReading? {
        if (videoOutputRouter.isMemcActive) {
            val renderer = memcRenderer ?: return null
            return VideoFrameReading(
                counter = renderer,
                submitted = renderer.submittedFrames,
                interpolationPasses = renderer.interpolationPasses,
            )
        }
        val counters = player.videoDecoderCounters ?: return null
        counters.ensureUpdated()
        return VideoFrameReading(
            counter = counters,
            submitted = counters.renderedOutputBufferCount.toLong(),
            fallback = memcDecoderFallback || memcFailedForCurrentVideo,
        )
    }

    private fun reconcileVideoSurfaceBinding() {
        val surfaceView = attachedSurfaceView
        val holderSurface = surfaceView?.holder?.surface
        val outputState = videoOutputRouter.reconcile(
            VideoOutputRouteRequest(
                surfaceView = surfaceView,
                textureView = attachedTexture,
                surfaceHolderSurface = holderSurface,
                surfaceHolderValid = holderSurface?.isValid == true,
                surfaceWidth = surfaceView?.width ?: 0,
                surfaceHeight = surfaceView?.height ?: 0,
                enabled = frameInterpolationEnabled && !rife.active,
                isSdr = currentVideoDynamicRange() == VideoDynamicRange.SDR,
                sourceFps = currentSourceFrameRate(),
                memcFallbackDisabled = memcFallbackDisabled || memcDecoderFallback,
            ),
        )
        if (outputState == Media3VideoOutputState.MEMC_ACTIVE) {
            val size = player.videoSize
            if (size.width > 0 && size.height > 0) {
                memcRenderer?.updateVideoSize(size.width, size.height)
            }
            syncMemcPlaybackParams()
        }
    }

    private fun syncMemcPlaybackParams() {
        val renderer = memcRenderer ?: return
        if (!videoOutputRouter.isMemcActive) return
        renderer.updatePlaybackParams(
            playbackSpeed = player.playbackParameters.speed,
            isPlaying = player.isPlaying,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            sourceFps = currentSourceFrameRate(),
        )
    }

    override fun open(
        source: PlaybackSource,
        startPositionMs: Long,
        autoPlay: Boolean,
        metadata: EngineMediaMetadata,
        resetForNewVideo: Boolean,
        mediaId: String,
        selection: PlaybackSelection?,
    ) {
        if (resetForNewVideo) {
            memcDecoderFallback = false
            memcFailedForCurrentVideo = false
            setLongPressBoost(false)
            selectPlaybackSpeed(defaultPlaybackSpeed)
            resumeOnStart = false
            streamRecoveryPolicy.reset()
            qualities = emptyList()
            preferredQuality = null
            audioQualityId = null
            hasStartedPlayback = false
            applyInitialVideoDimensions(inferInitialVideoDimensions(source))
            clearVideoTrackOverrides()
        }
        if (selection != null) {
            preferredQuality = selection.quality
            audioQualityId = selection.audioQualityId
        }
        val wasStarted = hasStartedPlayback
        rife.bind(source, mediaId, preferredQuality, selection?.rifeKey)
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
        clearPendingMutations()
        appHandler.removeCallbacks(checkProgress)
        progress.reset()
        deferredRequests.clear()
        deferredSourceFactories.clear()
        deferredDownloadKeys.clear()
        hasRenderedFirstFrame = false
        isTransitioningMediaItem = false
        hasStartedPlayback = hasStartedPlayback || autoPlay
        endedNotified = false
        endSeekAutoTransitionMediaId = null
        if (player.playlistMetadata != MediaMetadata.EMPTY) {
            player.playlistMetadata = MediaMetadata.EMPTY
        }
        player.volume = desiredPlayerVolume
        player.playWhenReady = autoPlay
        prepareSingleSourceAt(builtMedia, startPositionMs)
        publishState()
        if (!wasStarted && hasStartedPlayback) {
            callbacks.onPlaybackStarted?.invoke()
        }
    }

    override fun attachResolvedSource(mediaId: String, source: PlaybackSource) {
        if (activeMediaId.isNotEmpty() && activeMediaId != mediaId) return
        rife.bind(source, mediaId, preferredQuality)
        activeMediaId = mediaId
        this.source = source
        sourceFactory = deferredSourceFactories[mediaId] ?: Media3SourceFactory(source, runtime)
        deferredDownloadKeys.remove(mediaId)?.let(rife::downloadedFileByKey)
        applyInitialVideoDimensions(inferInitialVideoDimensions(source))
        excludedVideoCodecs.clear()
        excludedAudioCodecs.clear()
        excludedDynamicRanges.clear()
        failure = null
        if (rife.usingDownload) {
            qualities = directDashQualityLabels()
            if (preferredQuality !in qualities) preferredQuality = null
        }
        publishState()
    }

    override fun refreshStreamUrlsInPlace(mediaId: String, source: PlaybackSource): Boolean {
        if (mediaId.isBlank() || activeMediaId != mediaId) return false
        val factory = sourceFactory ?: deferredSourceFactories[mediaId] ?: return false
        if (!factory.hotSwapUrls(source)) return false
        this.source = source
        rife.bind(source, mediaId, preferredQuality)
        return true
    }

    override fun updateMediaMetadata(metadata: EngineMediaMetadata, mediaId: String) {
        if (playerListenerDepth > 0) {
            pendingMetadataUpdates[mediaId] = metadata
            schedulePendingMutationsFlush()
            return
        }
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
        if (playerListenerDepth > 0) {
            pendingQueueSync = PendingQueueSync(items, resolveMedia, onDeferredResolved)
            PlaybackDebugTrace.record("Media3") { "syncQueue deferred(depth=$playerListenerDepth) desired=${items.map { it.bvid }}" }
            schedulePendingMutationsFlush()
            return
        }
        val scope = resolveScope ?: return
        val count = player.mediaItemCount
        if (count == 0) return
        val currentIdx = player.currentMediaItemIndex
        if (items.isEmpty()) {
            deferredRequests.clear()
            deferredDownloadKeys.clear()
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

        fun createDeferred(item: PlaylistItem): MediaSource {
            val request = Any()
            deferredRequests[item.bvid] = request
            deferredSourceFactories.remove(item.bvid)
            deferredDownloadKeys.remove(item.bvid)
            return DeferredBilibiliMediaSource(
                bvid = item.bvid,
                initialMediaItem = item.toQueueMediaItem(),
                runtime = runtime,
                codecPreferenceProvider = { codecPreference },
                resolveScope = scope,
                resolveMedia = resolveMedia,
                onResolved = { id, detail, resolved, factory, downloadKey ->
                    if (deferredRequests[id] === request) {
                        deferredSourceFactories[id] = factory
                        if (downloadKey != null) deferredDownloadKeys[id] = downloadKey
                        else deferredDownloadKeys.remove(id)
                        if (activeMediaId == id) sourceFactory = factory
                        onDeferredResolved(id, detail, resolved)
                    }
                },
            )
        }

        if (plan.hasStructuralChanges) {
            PlaybackDebugTrace.record("Media3") {
                "syncQueue apply existing=$existingBvids@$currentIdx desired=$desiredBvids " +
                    "rmPre=[${plan.removePrefixStart},${plan.removePrefixEndExclusive}) addPre=${plan.insertPrefixIndices} " +
                    "rmSuf=[${plan.removeSuffixStart},${plan.removeSuffixEndExclusive}) addSuf=${plan.insertSuffixIndices}"
            }
            val desiredSet = desiredBvids.toSet()
            deferredRequests.keys.retainAll(desiredSet)
            deferredDownloadKeys.keys.retainAll(desiredSet)
            isInternalPlaylistMutation = true
            try {
                if (plan.removePrefixEndExclusive > plan.removePrefixStart) {
                    player.removeMediaItems(plan.removePrefixStart, plan.removePrefixEndExclusive)
                }
                if (!plan.insertPrefixIndices.isEmpty()) {
                    player.addMediaSources(plan.removePrefixStart, plan.insertPrefixIndices.map { createDeferred(items[it]) })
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
        isInternalPlaylistMutation = true
        try {
            player.playWhenReady = autoPlay
        } finally {
            isInternalPlaylistMutation = false
        }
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
        val target = positionMs.coerceAtLeast(0L)
        val durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) {
            player.prepare()
        }
        if (durationMs > 0L && (durationMs - target) <= NEAR_END_PREFETCH_WINDOW_MS) {
            callbacks.onNearEndSeek?.invoke()
        }
        val nearEnd = durationMs > 0L && target >= (durationMs - END_SEEK_SKIP_THRESHOLD_MS).coerceAtLeast(0L)
        if (nearEnd && player.playWhenReady) {
            if (player.repeatMode == Player.REPEAT_MODE_ONE) {
                endedNotified = false
                endSeekAutoTransitionMediaId = null
                player.seekTo(0L)
                publishState()
                return
            }
            if (player.hasNextMediaItem()) {
                val nextIndex = player.nextMediaItemIndex
                val nextId = if (nextIndex in 0 until player.mediaItemCount) {
                    player.getMediaItemAt(nextIndex).mediaId
                } else {
                    ""
                }
                if (nextId.isNotBlank() && nextId != activeMediaId) {
                    PlaybackDebugTrace.record("Media3") { "seekTo end-skip pos=$target/$durationMs -> next=$nextId" }
                    endSeekAutoTransitionMediaId = nextId
                    player.seekToNextMediaItem()
                    publishState()
                    return
                }
            }
        }
        val effectiveTarget = if (durationMs > END_SEEK_CLAMP_MARGIN_MS && target >= durationMs) {
            (durationMs - END_SEEK_CLAMP_MARGIN_MS).coerceAtLeast(0L)
        } else {
            target
        }
        PlaybackDebugTrace.record("Media3") {
            "seekTo target=$target effective=$effectiveTarget dur=$durationMs state=${player.playbackState} pwr=${player.playWhenReady}"
        }
        if (player.playbackState == Player.STATE_ENDED &&
            (durationMs <= END_SEEK_CLAMP_MARGIN_MS || effectiveTarget < durationMs - END_SEEK_CLAMP_MARGIN_MS)
        ) {
            endedNotified = false
        }
        endSeekAutoTransitionMediaId = null
        memcRenderer?.resetHistory()
        player.seekTo(effectiveTarget)
        publishState()
    }

    override fun refreshPositionSnapshot(): EnginePlaybackState = publishState()

    override fun selectQuality(label: String?) {
        preferredQuality = label
        rife.bind(source, activeMediaId, label)
        if (rife.active) {
            rife.selectRifeVersion(null)
            return
        }
        if (rife.active) {
            publishState()
            return
        }
        if (isDirectDashMergeSource() || rife.hasDownloadedAudio(targetVideoTrack())) {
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
        if (rife.active) {
            publishState()
            return
        }
        if (isDirectDashMergeSource() || rife.hasDownloadedAudio(targetVideoTrack())) {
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

    override fun setFrameInterpolationEnabled(enabled: Boolean) {
        val available = enabled && runtime?.frameInterpolationUnsupported?.value == null
        if (frameInterpolationEnabled == available) return
        frameInterpolationEnabled = available
        if (available) memcFailedForCurrentVideo = false
        memcDecoderFallback = false
        memcFallbackDisabled = false
        reconcileVideoSurfaceBinding()
        publishState()
    }

    override fun setDefaultPlaybackSpeed(speed: Float, applyImmediately: Boolean) {
        val clamped = speed.coerceIn(0.25f, MAX_PLAYBACK_SPEED)
        defaultPlaybackSpeed = clamped
        if (applyImmediately) {
            selectPlaybackSpeed(clamped)
        }
    }

    override fun selectPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, MAX_PLAYBACK_SPEED)
        preferredPlaybackSpeed = clamped
        isLongPressBoosting = false
        if (player.playbackParameters.speed != clamped) {
            player.setPlaybackSpeed(clamped)
        }
        syncMemcPlaybackParams()
        publishState()
    }

    override fun setLongPressBoost(active: Boolean) {
        if (isLongPressBoosting == active) return
        isLongPressBoosting = active
        val target = resolveLongPressPlaybackSpeed(preferredPlaybackSpeed, active)
        if (player.playbackParameters.speed != target) {
            player.setPlaybackSpeed(target)
        }
        syncMemcPlaybackParams()
        publishState()
    }

    override fun setLoopMode(singleLoop: Boolean, listLoop: Boolean) {
        if (playerListenerDepth > 0) {
            pendingLoopMode = singleLoop to listLoop
            schedulePendingMutationsFlush()
            return
        }
        val target = resolvePlayerRepeatMode(singleLoop = singleLoop, listLoop = listLoop)
        if (player.repeatMode != target) {
            player.repeatMode = target
        }
    }

    override fun setPlayerVolume(volume: Float) {
        val target = volume.coerceIn(0f, 1f)
        desiredPlayerVolume = target
        player.volume = target
    }

    override fun setVolumeEqualizerEnabled(enabled: Boolean) {
        volumeEqualizer.enabled = enabled
    }

    override fun background() {
        setLongPressBoost(false)
        if (allowBackgroundPlayback) {
            resumeOnStart = false
            if (backgroundKeepVideoStream) {
                // 后台维持轻量视频流：保持视频轨持续拉流缓冲（多轨 DASH 自动降至轻量档位，不重建源），回前台零加载无缝出画
                applyBackgroundVideoPolicy(
                    disableVideo = false,
                    lightweightVideo = !isDirectDashMergeSource(),
                )
            } else {
                // 默认后台仅音频：禁用视频轨，大幅降低后台流量与功耗
                applyBackgroundVideoPolicy(
                    disableVideo = true,
                    lightweightVideo = false,
                )
            }
            return
        }
        resumeOnStart = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        player.pause()
        syncMemcPlaybackParams()
        publishState()
    }

    override fun foreground() {
        val wasLightweight = backgroundLightweightVideoActive
        applyBackgroundVideoPolicy(disableVideo = false, lightweightVideo = false)
        if (wasLightweight && !isDirectDashMergeSource()) {
            applyQuality(player.currentTracks.videoOptions())
        }
        if (resumeOnStart) player.play()
        resumeOnStart = false
        if (frameInterpolationEnabled) {
            reconcileVideoSurfaceBinding()
        }
        publishState()
    }

    private fun applyBackgroundVideoPolicy(disableVideo: Boolean, lightweightVideo: Boolean) {
        if (videoTrackDisabledForBackground == disableVideo &&
            backgroundLightweightVideoActive == lightweightVideo
        ) {
            return
        }
        videoTrackDisabledForBackground = disableVideo
        backgroundLightweightVideoActive = lightweightVideo
        val parameters = player.trackSelectionParameters
        val builder = parameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, disableVideo)
        if (lightweightVideo) {
            builder
                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                .setMaxVideoSize(BACKGROUND_LIGHTWEIGHT_MAX_WIDTH, BACKGROUND_LIGHTWEIGHT_MAX_HEIGHT)
                .setMaxVideoBitrate(BACKGROUND_LIGHTWEIGHT_MAX_BITRATE_BPS)
        } else {
            builder
                .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
                .setMaxVideoBitrate(Int.MAX_VALUE)
        }
        val updated = builder.build()
        if (updated != parameters) {
            player.trackSelectionParameters = updated
        }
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
        audioQualityId = null
        rife.clear()
        deferredRequests.clear()
        clearPendingMutations()
        appHandler.removeCallbacks(checkProgress)
        isInternalPlaylistMutation = true
        try {
            setLongPressBoost(false)
            selectPlaybackSpeed(defaultPlaybackSpeed)
            resumeOnStart = false
            streamRecoveryPolicy.reset()
            applyBackgroundVideoPolicy(disableVideo = false, lightweightVideo = false)
            deferredSourceFactories.clear()
            deferredDownloadKeys.clear()
            endedNotified = false
            endSeekAutoTransitionMediaId = null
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
            videoAspectRatio = 0f
            fallbackVideoWidth = 0
            fallbackVideoHeight = 0
            memcRenderer?.resetHistory()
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
        clearPendingMutations()
        appHandler.removeCallbacksAndMessages(null)
        deferredRequests.clear()
        deferredSourceFactories.clear()
        deferredDownloadKeys.clear()
        videoOutputRouter.releaseAll()
        attachedSurfaceView = null
        attachedTexture = null
        player.removeListener(this)
        player.release()
        rife.release()
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) = inPlayerListener {
        val ratio = computeDisplayAspectRatio(videoSize)
        if (ratio > 0f) {
            videoAspectRatio = ratio
        }
        if (frameInterpolationEnabled) {
            reconcileVideoSurfaceBinding()
        }
        publishState()
    }

    override fun onRenderedFirstFrame() = inPlayerListener {
        hasRenderedFirstFrame = true
        surfaceRenderEpoch += 1
        isTransitioningMediaItem = false
        publishState()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = inPlayerListener {
        if (isInternalPlaylistMutation) return@inPlayerListener
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
            endedNotified = false
            return@inPlayerListener
        }
        val nextId = mediaItem?.mediaId.orEmpty()
        val isEndSeekAuto = reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK &&
            nextId.isNotBlank() &&
            nextId == endSeekAutoTransitionMediaId
        endSeekAutoTransitionMediaId = null
        val mappedReason = when {
            isEndSeekAuto -> EngineTransitionReason.AUTO
            reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> EngineTransitionReason.AUTO
            reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> EngineTransitionReason.SEEK
            else -> return@inPlayerListener
        }
        if (isSameMediaItemSeek(activeMediaId, nextId, reason)) {
            endedNotified = false
            return@inPlayerListener
        }
        if (rife.active || rife.usingDownload) {
            val oldId = activeMediaId
            val original = sourceFactory?.let(::buildCurrentMediaSource)
            appHandler.post {
                val idx = (0 until player.mediaItemCount).firstOrNull {
                    player.getMediaItemAt(it).mediaId == oldId
                }
                if (original != null && idx != null && idx != player.currentMediaItemIndex) {
                    player.addMediaSource(idx + 1, original)
                    player.removeMediaItem(idx)
                }
            }
        }
        rife.clear()
        audioQualityId = null
        memcDecoderFallback = false
        memcFailedForCurrentVideo = false
        appHandler.removeCallbacks(checkProgress)
        progress.reset()
        isLongPressBoosting = false
        preferredPlaybackSpeed = defaultPlaybackSpeed
        resumeOnStart = false
        streamRecoveryPolicy.reset()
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
        applyInitialVideoDimensions(deferredSourceFactories[nextId]?.initialVideoDimensions)
        memcRenderer?.resetHistory()
        source = null
        sourceFactory = null
        activeMediaId = nextId
        currentMetadata = mediaItem?.mediaMetadata ?: MediaMetadata.EMPTY
        val token = ++pendingTransitionToken
        PlaybackDebugTrace.record("Media3") {
            "onMediaItemTransition next=$nextId reason=$reason mapped=$mappedReason idx=${player.currentMediaItemIndex}/${player.mediaItemCount}"
        }
        publishState()
        appHandler.post {
            if (token != pendingTransitionToken || activeMediaId != nextId) return@post
            clearVideoTrackOverrides()
            if (player.playbackParameters.speed != defaultPlaybackSpeed) {
                player.setPlaybackSpeed(defaultPlaybackSpeed)
            }
            callbacks.onMediaItemTransitioned?.invoke(nextId, mappedReason)
        }
    }

    override fun onEvents(player: Player, events: Player.Events) = inPlayerListener {
        if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) ||
            events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
            events.contains(Player.EVENT_POSITION_DISCONTINUITY)
        ) {
            appHandler.removeCallbacks(checkProgress)
            progress.observe(0L, playing = false)
            if (player.isPlaying && !progress.confirmed && callbacks.onPlaybackConfirmed != null) {
                progress.observe(player.currentPosition, playing = true)
                appHandler.postDelayed(checkProgress, 50L)
            }
        }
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
        if (this.player.playbackState == Player.STATE_READY && this.player.isPlaying) {
            streamRecoveryPolicy.onPlaybackHealthy(System.currentTimeMillis())
        }
        if (frameInterpolationEnabled) {
            if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) {
                memcRenderer?.resetHistory()
            }
            reconcileVideoSurfaceBinding()
        }
        publishState()
        val positionReady = player.playbackState == Player.STATE_ENDED ||
            player.playbackState == Player.STATE_READY ||
            hasRenderedFirstFrame
        if (!isInternalPlaylistMutation && positionReady &&
            ((!player.isPlaying && events.contains(Player.EVENT_IS_PLAYING_CHANGED)) ||
                events.contains(Player.EVENT_POSITION_DISCONTINUITY) ||
                player.playbackState == Player.STATE_ENDED)
        ) {
            callbacks.onSavePositionRequested?.invoke()
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = inPlayerListener {
        if (!isInternalPlaylistMutation) {
            PlaybackDebugTrace.record("Media3") {
                "playWhenReadyChanged media=$activeMediaId pwr=$playWhenReady reason=$reason " +
                    "state=${player.playbackState} suppress=${player.playbackSuppressionReason} pos=${player.currentPosition}"
            }
        }
        if (!isInternalPlaylistMutation && playWhenReady && (source != null || player.mediaItemCount > 0) && !hasStartedPlayback) {
            hasStartedPlayback = true
            val startedId = activeMediaId
            val token = pendingTransitionToken
            publishState()
            appHandler.post {
                if (token == pendingTransitionToken && activeMediaId == startedId && hasStartedPlayback) {
                    callbacks.onPlaybackStarted?.invoke()
                }
            }
        }
    }

    override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) = inPlayerListener {
        PlaybackDebugTrace.record("Media3") {
            "suppressionChanged media=$activeMediaId reason=$playbackSuppressionReason " +
                "pwr=${player.playWhenReady} state=${player.playbackState} pos=${player.currentPosition}"
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) = inPlayerListener {
        if (playbackState == Player.STATE_READY) {
            rife.loaded()
            if (player.volume != desiredPlayerVolume) player.volume = desiredPlayerVolume
        }
        if (playbackState == Player.STATE_ENDED &&
            !isInternalPlaylistMutation && player.playWhenReady &&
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

    private fun ExoPlaybackException.isVideoDecoderError(): Boolean {
        if (!isDecoderFailure) return false
        rendererFormat?.sampleMimeType?.let { return MimeTypes.isVideo(it) }
        return rendererIndex in 0 until player.rendererCount && player.getRendererType(rendererIndex) == C.TRACK_TYPE_VIDEO
    }

    override fun onPlayerError(error: PlaybackException) = inPlayerListener {
        val builtMedia = sourceFactory
        val token = pendingTransitionToken
        val failingMediaId = activeMediaId
        fun scheduleReload(beforeReload: () -> Boolean = { true }) {
            if (builtMedia == null) return
            appHandler.post {
                if (token == pendingTransitionToken && activeMediaId == failingMediaId &&
                    sourceFactory === builtMedia && player.playerError === error && beforeReload()
                ) {
                    reloadCurrentSource(builtMedia)
                }
            }
        }
        if (rife.active) {
            val refresh = callbacks.onExpiredUrlRefresh
            if (error.isExpiredMediaUrlError && refresh != null &&
                streamRecoveryPolicy.tryConsumeAttempt(System.currentTimeMillis())
            ) {
                refresh()
                return@inPlayerListener
            }
            if (rife.usingDownload && builtMedia != null && hasRemoteAudioFallback()) {
                scheduleReload { rife.active && rife.rejectCurrentOriginal() }
                return@inPlayerListener
            }
            appHandler.post {
                if (token == pendingTransitionToken && rife.active && player.playerError === error) {
                    rife.selectRifeVersion(null)
                }
            }
            return@inPlayerListener
        }
        if (videoOutputRouter.isMemcActive && error is ExoPlaybackException && error.isVideoDecoderError()) {
            appHandler.post {
                if (token != pendingTransitionToken || player.playerError !== error) return@post
                memcDecoderFallback = true
                reconcileVideoSurfaceBinding()
                failure = null
                player.prepare()
            }
            return@inPlayerListener
        }
        if (rife.usingDownload && builtMedia != null && hasRemoteVideoFallback()) {
            scheduleReload(rife::rejectCurrentOriginal)
            return@inPlayerListener
        }
        val dash = source as? PlaybackSource.Dash
        val rendererFormat = (error as? ExoPlaybackException)?.rendererFormat
        val mime = rendererFormat?.sampleMimeType
        if (dash != null && builtMedia != null && error.isDecoderFailure && rendererFormat != null && mime != null) {
            if (MimeTypes.isVideo(mime)) {
                val failingDr = resolveFormatDynamicRange(rendererFormat)
                if (failingDr != VideoDynamicRange.SDR &&
                    excludedDynamicRanges.add(failingDr) &&
                    dash.video.any { it.videoMimeType !in excludedVideoCodecs && it.dynamicRange !in excludedDynamicRanges }
                ) {
                    scheduleReload()
                    return@inPlayerListener
                }
                if (excludedVideoCodecs.add(mime) &&
                    dash.video.any { it.videoMimeType !in excludedVideoCodecs }
                ) {
                    scheduleReload()
                    return@inPlayerListener
                }
            }
            if (MimeTypes.isAudio(mime) &&
                excludedAudioCodecs.add(mime) &&
                dash.audio.any { it.audioMimeType !in excludedAudioCodecs }
            ) {
                scheduleReload()
                return@inPlayerListener
            }
        }
        val refresh = callbacks.onExpiredUrlRefresh
        if (error.isRecoverableStreamError &&
            refresh != null &&
            streamRecoveryPolicy.tryConsumeAttempt(System.currentTimeMillis())
        ) {
            PlaybackDebugTrace.record("Media3") {
                "recoverableError media=$activeMediaId code=${error.errorCodeName}(${error.errorCode}) " +
                    "pos=${player.currentPosition} pwr=${player.playWhenReady} -> refresh"
            }
            refresh()
            return@inPlayerListener
        }
        failure = error.playbackMessage()
        PlaybackDebugTrace.record("Media3") {
            "onPlayerError media=$activeMediaId code=${error.errorCodeName}(${error.errorCode}) msg=${error.message}"
        }
        publishState()
    }

    override fun onTracksChanged(tracks: Tracks) = inPlayerListener {
        player.setSeekParameters(if (rife.active) SeekParameters.EXACT else SeekParameters.CLOSEST_SYNC)
        if (rife.active) {
            publishState()
            return@inPlayerListener
        }
        tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }?.let { group ->
            val index = (0 until group.length).first { group.isTrackSelected(it) }
            audioQualityId = parseTrackFormatMeta(group.getTrackFormat(index).id).qualityId.takeIf { it > 0 }
        }
        val video = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        if (!videoTrackDisabledForBackground && video.isNotEmpty() && video.none { it.isSupported(true) }) {
            failure = "当前设备无法解码此播放流"
            player.stop()
            publishState()
            return@inPlayerListener
        }
        if (isDirectDashMergeSource()) {
            qualities = directDashQualityLabels()
            if (preferredQuality !in qualities) preferredQuality = null
            publishState()
            return@inPlayerListener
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
        return rife.usingDownload || dash.video.isNotEmpty() && dash.video.all { it.index == null }
    }

    private fun rankedDashVideoTracks(): List<PlaybackTrack> = (source as? PlaybackSource.Dash)
        ?.rankedVideoTracks(deviceCapabilities, codecPreference, excludedVideoCodecs, excludedDynamicRanges)
        .orEmpty()

    private fun directDashQualityLabels() = rankedDashVideoTracks().map { it.qualityLabel }.distinct()

    private fun targetVideoTrack(): PlaybackTrack? =
        rankedDashVideoTracks().selectTargetVideoTrack(preferredQuality, deviceCapabilities, codecPreference)

    private fun hasRemoteVideoFallback(): Boolean = (source as? PlaybackSource.Dash)
        ?.video.orEmpty().any { track -> track.urls.any { !it.startsWith("file:", ignoreCase = true) } }

    private fun hasRemoteAudioFallback(): Boolean = (source as? PlaybackSource.Dash)
        ?.audio.orEmpty().any { track -> track.urls.any { !it.startsWith("file:", ignoreCase = true) } }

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

    private fun selectedMediaSource(factory: Media3SourceFactory): MediaSource {
        rife.prepared?.let {
            return factory.localVideo(it, currentMetadata, activeMediaId, audioQualityId, rife.downloadedFile())
        }
        val original = rife.downloadedFile(targetVideoTrack())
        return if (original != null) factory.download(original, currentMetadata, activeMediaId)
        else buildCurrentMediaSource(factory)
    }

    private fun prepareSingleSourceAt(builtMedia: Media3SourceFactory, position: Long) {
        isInternalPlaylistMutation = true
        try {
            player.setMediaSource(selectedMediaSource(builtMedia), position)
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
            val replacement = selectedMediaSource(builtMedia)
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
        if (options.isEmpty() || videoTrackDisabledForBackground || backgroundLightweightVideoActive) return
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
        val memcActive = videoOutputRouter.isMemcActive &&
            frameInterpolationEnabled &&
            !shouldPassthroughFrame(
                playbackSpeed = player.playbackParameters.speed,
                isPlaying = player.isPlaying,
                isBuffering = player.playbackState == Player.STATE_BUFFERING,
                hasValidPair = true,
            )
        val size = player.videoSize
        val (resolvedWidth, resolvedHeight, resolvedPar) = resolveEffectiveVideoDimensions(size, activeFormat)
        val resolvedAspect = computeDisplayAspectRatio(size).takeIf { it > 0f }
            ?: if (resolvedWidth > 0 && resolvedHeight > 0) {
                (resolvedWidth.toFloat() * resolvedPar) / resolvedHeight.toFloat()
            } else {
                0f
            }
        if (resolvedAspect > 0f && videoAspectRatio != resolvedAspect) {
            videoAspectRatio = resolvedAspect
        }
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
            preferredQuality = if (rife.active) rife.quality else preferredQuality,
            currentQualityLabel = if (rife.active) rife.quality else formatLabel,
            activeVideoCodecLabel = codecLabel,
            activeVideoDynamicRange = dynamicRange,
            activeVideoFrameRate = fps,
            outputFrameRate = if (memcActive) MEMC_TARGET_OUTPUT_FPS else fps,
            videoWidth = resolvedWidth,
            videoHeight = resolvedHeight,
            pixelWidthHeightRatio = resolvedPar,
            failure = failure,
        )
        mutableState.value = next
        callbacks.onStateChanged?.invoke(next)
        return next
    }

    private fun applyInitialVideoDimensions(dimensions: Pair<Int, Int>?) {
        if (dimensions == null) return
        val (w, h) = dimensions
        if (w <= 0 || h <= 0) return
        fallbackVideoWidth = w
        fallbackVideoHeight = h
        videoAspectRatio = w.toFloat() / h.toFloat()
    }

    @Suppress("DEPRECATION")
    private fun resolveEffectiveVideoDimensions(
        size: VideoSize,
        format: Format?,
    ): Triple<Int, Int, Float> {
        if (size.width > 0 && size.height > 0) {
            val par = size.pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
            return if (size.unappliedRotationDegrees % 180 != 0) {
                Triple(size.height, size.width, 1f / par)
            } else {
                Triple(size.width, size.height, par)
            }
        }
        if (format != null && format.width > 0 && format.height > 0) {
            val par = format.pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
            return if (format.rotationDegrees % 180 != 0) {
                Triple(format.height, format.width, 1f / par)
            } else {
                Triple(format.width, format.height, par)
            }
        }
        return Triple(fallbackVideoWidth, fallbackVideoHeight, 1f)
    }

    @Suppress("DEPRECATION")
    private fun computeDisplayAspectRatio(size: VideoSize): Float {
        if (size.width <= 0 || size.height <= 0) return 0f
        val par = size.pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
        val width = size.width.toFloat() * par
        val height = size.height.toFloat()
        return if (size.unappliedRotationDegrees % 180 != 0) height / width else width / height
    }

    /** 尾段缓冲放行代理：当队列后继项仍处于懒解析未缓冲状态，而当前视频尾段已基本缓冲完毕时，直接允许起播避免卡在 STATE_BUFFERING。 */
    private class TailAwareLoadControl(
        private val delegate: DefaultLoadControl,
    ) : LoadControl {
        private val period = Timeline.Period()

        override fun onPrepared(playerId: PlayerId) = delegate.onPrepared(playerId)

        override fun onTracksSelected(
            parameters: LoadControl.Parameters,
            trackGroups: TrackGroupArray,
            trackSelections: Array<out ExoTrackSelection?>,
        ) = delegate.onTracksSelected(parameters, trackGroups, trackSelections)

        override fun onStopped(playerId: PlayerId) = delegate.onStopped(playerId)

        override fun onReleased(playerId: PlayerId) = delegate.onReleased(playerId)

        override fun getAllocator(playerId: PlayerId): Allocator = delegate.getAllocator(playerId)

        override fun getBackBufferDurationUs(playerId: PlayerId): Long = delegate.getBackBufferDurationUs(playerId)

        override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean =
            delegate.retainBackBufferFromKeyframe(playerId)

        override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean =
            delegate.shouldContinueLoading(parameters)

        override fun shouldContinuePreloading(
            playerId: PlayerId,
            timeline: Timeline,
            mediaPeriodId: MediaSource.MediaPeriodId,
            bufferedDurationUs: Long,
        ): Boolean = delegate.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)

        override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
            if (delegate.shouldStartPlayback(parameters)) return true
            if (parameters.timeline.isEmpty) return false
            val periodIndex = parameters.timeline.getIndexOfPeriod(parameters.mediaPeriodId.periodUid)
            if (periodIndex == C.INDEX_UNSET) return false
            val periodDurationUs = parameters.timeline.getPeriod(periodIndex, period).durationUs
            if (periodDurationUs == C.TIME_UNSET || periodDurationUs <= 0L) return false
            val remainingUs = (periodDurationUs - parameters.playbackPositionUs).coerceAtLeast(0L)
            val baseMinUs = if (parameters.rebuffering) {
                BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS * 1_000L
            } else {
                BUFFER_FOR_PLAYBACK_MS * 1_000L
            }
            val minRequiredUs = (baseMinUs * parameters.playbackSpeed.coerceAtLeast(1f)).toLong()
            return remainingUs < minRequiredUs &&
                (parameters.bufferedDurationUs > 0L || remainingUs <= TAIL_BUFFER_TOLERANCE_US)
        }
    }

    companion object {
        private const val MAX_PLAYBACK_SPEED = 3f

        /** 倍速需要预留容量，但短片或队尾剩余的 PCM 可能永远填不满整条音轨。 */
        private fun playbackAudioOutput(context: Context): AudioOutputProvider {
            val tracks = AudioTrackAudioOutputProvider.Builder(context).setMaxPlaybackSpeed(MAX_PLAYBACK_SPEED).build()
            return object : ForwardingAudioOutputProvider(tracks) {
                override fun getAudioOutput(config: AudioOutputProvider.OutputConfig) = tracks.getAudioOutput(config).apply {
                    if (Util.isEncodingLinearPcm(config.encoding)) {
                        if (Build.VERSION.SDK_INT >= 31) audioTrack.setStartThresholdInFrames(1)
                        else audioTrack.setBufferSizeInFrames(config.sampleRate / 10)
                    }
                }
            }
        }

        private const val MIN_BUFFER_MS = 25_000
        private const val MAX_BUFFER_MS = 60_000
        private const val BUFFER_FOR_PLAYBACK_MS = 400
        private const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 1_000
        private const val BACK_BUFFER_MS = 20_000
        private const val END_SEEK_SKIP_THRESHOLD_MS = 500L
        private const val END_SEEK_CLAMP_MARGIN_MS = 150L
        private const val NEAR_END_PREFETCH_WINDOW_MS = 30_000L
        private const val TAIL_BUFFER_TOLERANCE_US = 150_000L
        private const val ADAPTIVE_MIN_DURATION_FOR_QUALITY_INCREASE_MS = 3_000
        private const val ADAPTIVE_MAX_DURATION_FOR_QUALITY_DECREASE_MS = 25_000
        private const val ADAPTIVE_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS = 25_000
        private const val ADAPTIVE_BANDWIDTH_FRACTION = 0.85f
        private const val BACKGROUND_LIGHTWEIGHT_MAX_WIDTH = 854
        private const val BACKGROUND_LIGHTWEIGHT_MAX_HEIGHT = 480
        private const val BACKGROUND_LIGHTWEIGHT_MAX_BITRATE_BPS = 1_500_000
        private const val MAX_DEFERRED_FACTORIES = 8
    }
}
