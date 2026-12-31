package com.smdaf.app.feature.video.player.engine.mpv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.media3.common.Player
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.PlaybackDebugTrace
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
import com.smdaf.app.feature.video.player.engine.PlaybackSelection
import com.smdaf.app.feature.video.player.engine.VideoFrameReading
import com.smdaf.app.feature.video.player.engine.VideoFrameSource
import com.smdaf.app.feature.video.player.engine.PlaybackProgress
import com.smdaf.app.feature.video.player.engine.PlaybackWakeLocks
import com.smdaf.app.feature.video.player.engine.StreamRecoveryPolicy
import com.smdaf.app.feature.video.player.engine.inferInitialVideoDimensions
import com.smdaf.app.feature.video.player.engine.isRecoverableStreamHttpStatus
import com.smdaf.app.feature.video.player.engine.resolveLongPressPlaybackSpeed
import com.smdaf.app.feature.video.player.engine.shouldSelfHealRenderedFirstFrame
import com.smdaf.app.feature.video.player.engine.rife.RifeSession
import com.smdaf.app.feature.video.player.stream.VideoDeviceCapabilities
import com.smdaf.app.feature.video.player.stream.audioMimeType
import com.smdaf.app.feature.video.player.stream.equalizerGainDb
import com.smdaf.app.feature.video.player.stream.LiveGain
import com.smdaf.app.feature.video.player.stream.MPV_GAIN
import com.smdaf.app.feature.video.player.stream.linearGain
import com.smdaf.app.feature.video.player.stream.measuredLufs
import com.smdaf.app.feature.video.player.stream.shortVideoCodecLabel
import dev.jdtech.mpv.MPVLib
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToLong

/**
 * 进阶高画质内核（mpv-android / libmpv 独立实现）：
 * - 懒加载原生 `libmpv.so`，仅当用户切换到 libmpv 内核并首次打开视频时初始化，默认 Media3 模式零开销；
 * - 独立优化高画质管线：`vo=gpu-next`（libplacebo）、`spline36`/`mitchell` 缩放、轻度 `deband`、
 *   `bt.2446a` HDR→SDR 色调映射，以及按 `VideoDeviceCapabilities` 自动生成的 `--hwdec-codecs`；
 * - 完整支持 B 站 DASH 分离音视频轨加载、主备 CDN 容错、实时画质/编码切换、长按 2x 保调倍速、
 *   音频焦点与耳机拔出自动暂停、后台熄屏切纯音频省电模式及系统媒体控制。
 */
internal class MpvPlaybackEngine(
    context: Context,
    private val runtime: PlaybackRuntime? = null,
) : PlaybackEngine, MPVLib.EventObserver, MPVLib.LogObserver, VideoFrameSource {

    override val engineType: PlayerEngineType = PlayerEngineType.LIBMPV
    override val callbacks = EngineCallbacks()
    override var allowBackgroundPlayback: Boolean = false
    override var backgroundKeepVideoStream: Boolean = false

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val deviceCapabilities: VideoDeviceCapabilities =
        runtime?.deviceCapabilities ?: VideoDeviceCapabilities.detect(appContext)
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val wakeLocks = PlaybackWakeLocks(appContext, "smdaf:mpv_playback")

    private val mutableState = MutableStateFlow(EnginePlaybackState(engineType = PlayerEngineType.LIBMPV))
    override val state: StateFlow<EnginePlaybackState> = mutableState.asStateFlow()

    private var mpv: MPVLib? = null

    override fun readVideoFrames(): VideoFrameReading? {
        val engine = mpv ?: return null
        val fps = engine.getPropertyDouble("estimated-vf-fps")?.takeIf { it.isFinite() && it > 0 } ?: return null
        return VideoFrameReading(counter = engine, estimatedFps = fps * state.value.playbackSpeed)
    }

    private var released = false
    private var activeVo: String = MpvConfig.PRIMARY_VO
    private var videoOutputDisabledForBackground = false
    private var videoTrackDisabledForBackground = false

    private var codecPreference: VideoCodecPreference = VideoCodecPreference.AUTO
    private var aspectMode: PlayerAspectMode = PlayerAspectMode.FIT
    private var defaultPlaybackSpeed: Float = 1f
    private var preferredPlaybackSpeed: Float = 1f
    private var isLongPressBoosting: Boolean = false
    private var playerVolume: Float = 1f
    private var volumeEqualizerEnabled: Boolean = false
    private var liveGain: LiveGain? = null
    private var lastMeterMs = -100L
    private var singleLoop: Boolean = false
    private var listLoop: Boolean = false

    private var source: PlaybackSource? = null
    private var planner: MpvTrackPlanner? = null
    private var activePlan: MpvPlaybackPlan? = null
    private var activeMediaId: String = ""
    private var currentMetadata: EngineMediaMetadata = EngineMediaMetadata.EMPTY
    private var queueItems: List<PlaylistItem> = emptyList()

    override val selection get() = PlaybackSelection(preferredQuality, planner?.activeAudioTrack?.qualityId, rife.playingKey)
    override val rife = RifeSession(appContext, runtime, { currentMetadata }, ::reloadCurrentPlanIfChanged)

    private var positionMs: Long = 0L
    private var durationMs: Long = 0L
    private var bufferedMs: Long = 0L
    private var playWhenReady: Boolean = false
    private var pausedByMpv: Boolean = true
    private var isBuffering: Boolean = false
    private var isEnded: Boolean = false
    private var isSeekable: Boolean = false
    private var hasRenderedFirstFrame: Boolean = false
    private var surfaceRenderEpoch: Int = 0
    private var awaitingSurfaceFrame: Boolean = false
    private var hasStartedPlayback: Boolean = false
    private var fileLoadedForCurrentPlan: Boolean = false
    private var playbackRestarted = false
    private val progress = PlaybackProgress()
    private var resumeOnStart: Boolean = false
    private val streamRecoveryPolicy = StreamRecoveryPolicy()
    private var endedNotified: Boolean = false
    private var videoWidth: Int = 0
    private var videoHeight: Int = 0
    private var pixelAspect: Float = 1f
    private var detectedFps: Float = 0f
    private var detectedCodecLabel: String? = null
    private var qualities: List<String> = emptyList()
    private var preferredQuality: String? = null
    private var failure: String? = null
    private var lastErrorLog: String = ""
    private var lastHttpErrorCode: Int? = null
    @Volatile private var pendingLoadToken: Long = 0L
    private var eventLoadToken: Long = 0L
    private var refreshingAudio = false
    private var audioOutputTimeout: Runnable? = null
    private var pendingSeekMs: Long? = null

    private var hasAudioFocus = false
    private var ducked = false
    private var pausedForTransientAudioFocus = false
    private var noisyReceiverRegistered = false
    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        mainHandler.post {
            if (!hasAudioFocus || released) return@post
            PlaybackDebugTrace.record("MPV") { "focus=$change pwr=$playWhenReady transient=$pausedForTransientAudioFocus" }
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> { pausedForTransientAudioFocus = false; if (playWhenReady) pause() }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (playWhenReady && !isEnded) {
                    pausedForTransientAudioFocus = true
                    mpv?.setPropertyBoolean("pause", true)
                    publishState()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> { ducked = true; applyPlayerVolume() }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    ducked = false
                    applyPlayerVolume()
                    if (pausedForTransientAudioFocus) {
                        pausedForTransientAudioFocus = false
                        resumeIfReady()
                        publishState()
                    }
                }
            }
        }
    }
    private val audioFocusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build(),
        )
        .setOnAudioFocusChangeListener(audioFocusListener)
        .build()

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && playWhenReady) {
                PlaybackDebugTrace.record("MPV") { "audioBecomingNoisy -> pause" }
                pause()
            }
        }
    }

    private val surfaceHost = MpvSurfaceHost(
        onSurfaceAttached = ::handleSurfaceAttached,
        onSurfaceResized = ::handleSurfaceResized,
        onSurfaceDetached = ::handleSurfaceDetached,
    )

    private val sessionPlayer: MpvMediaSessionPlayer by lazy {
        MpvMediaSessionPlayer(
            looper = Looper.getMainLooper(),
            readState = { mutableState.value },
            readMetadata = { currentMetadata },
            readCurrentMediaId = { activeMediaId },
            readQueue = { queueItems },
            readRepeatMode = {
                when {
                    singleLoop -> Player.REPEAT_MODE_ONE
                    listLoop -> Player.REPEAT_MODE_ALL
                    else -> Player.REPEAT_MODE_OFF
                }
            },
            onPlay = ::play,
            onPause = ::pause,
            onSeekTo = ::seekTo,
            onJumpToQueueItem = { targetBvid ->
                callbacks.onMediaItemTransitioned?.invoke(targetBvid, EngineTransitionReason.SEEK)
            },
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
        SideEffect {
            if (this.aspectMode != aspectMode) {
                this.aspectMode = aspectMode
                applyAspectMode()
            }
        }
        surfaceHost.Render(modifier = modifier, useTextureView = useTextureView)
    }

    override fun captureCurrentFrame(): ImageBitmap? =
        surfaceHost.captureCurrentFrame(hasRenderedFirstFrame)

    override fun mediaSessionPlayer(): Player = sessionPlayer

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
            setLongPressBoost(false)
            selectPlaybackSpeed(defaultPlaybackSpeed)
            resumeOnStart = false
            streamRecoveryPolicy.reset()
            qualities = emptyList()
            preferredQuality = null
            hasStartedPlayback = false
            durationMs = 0L
            inferInitialVideoDimensions(source)?.let { (w, h) ->
                videoWidth = w
                videoHeight = h
                pixelAspect = 1f
            }
            detectedFps = 0f
            detectedCodecLabel = null
        }
        val wasStarted = hasStartedPlayback
        this.source = source
        activeMediaId = mediaId
        currentMetadata = metadata
        if (selection != null) preferredQuality = selection.quality
        rife.bind(source, mediaId, preferredQuality, selection?.rifeKey)
        planner = MpvTrackPlanner(
            source = source,
            capabilities = deviceCapabilities,
            preferredAudioId = selection?.audioQualityId ?: if (resetForNewVideo) null else planner?.activeAudioTrack?.qualityId,
            onHostFailed = { host, status -> runtime?.cdnHealth?.recordFailure(host, status) },
        )
        failure = null
        lastErrorLog = ""
        lastHttpErrorCode = null
        endedNotified = false
        isEnded = false
        hasRenderedFirstFrame = false
        fileLoadedForCurrentPlan = false
        positionMs = startPositionMs.coerceAtLeast(0L)
        bufferedMs = positionMs
        playWhenReady = autoPlay && (resetForNewVideo || !refreshingAudio || playWhenReady)
        hasStartedPlayback = hasStartedPlayback || playWhenReady

        val engine = ensureInitialized()
        if (engine == null) {
            failure = "libmpv 原生库初始化失败，可在播放设置中切回 Media3 内核"
            publishState()
            return
        }
        val plan = planner?.plan(preferredQuality, codecPreference)
        if (plan == null) {
            failure = "当前视频没有可用的播放流"
            publishState()
            return
        }
        loadPlan(engine, localPlan(plan), positionMs)
        if (!wasStarted && hasStartedPlayback) {
            callbacks.onPlaybackStarted?.invoke()
        }
    }

    override fun attachResolvedSource(mediaId: String, source: PlaybackSource) {
        if (activeMediaId.isNotEmpty() && activeMediaId != mediaId) return
        activeMediaId = mediaId
        this.source = source
        rife.bind(source, mediaId, preferredQuality)
        planner = MpvTrackPlanner(
            source = source,
            capabilities = deviceCapabilities,
            onHostFailed = { host, status -> runtime?.cdnHealth?.recordFailure(host, status) },
        )
        applyVolumeEqualizerGain()
    }

    override fun updateMediaMetadata(metadata: EngineMediaMetadata, mediaId: String) {
        if (mediaId.isNotBlank() && activeMediaId.isNotBlank() && mediaId != activeMediaId) return
        currentMetadata = metadata
        sessionPlayer.notifyStateUpdated()
    }

    override fun syncQueue(
        items: List<PlaylistItem>,
        resolveMedia: suspend (String) -> Pair<VideoDetail, PlaybackSource>,
        onDeferredResolved: (String, VideoDetail, PlaybackSource) -> Unit,
    ) {
        queueItems = items
        sessionPlayer.notifyStateUpdated()
    }

    override fun canReuseDeferredItem(mediaId: String): Boolean = false

    override fun play() {
        val engine = mpv ?: return
        val wasStarted = hasStartedPlayback
        if (isEnded) {
            isEnded = false
            endedNotified = false
            positionMs = 0L
            engine.command(arrayOf("seek", "0", "absolute"))
        }
        playWhenReady = true
        hasStartedPlayback = true
        pausedForTransientAudioFocus = false
        requestAudioFocus()
        resumeIfReady()
        publishState()
        if (!wasStarted) {
            callbacks.onPlaybackStarted?.invoke()
        }
    }

    private fun resumeIfReady() {
        if (playWhenReady && playbackRestarted && !pausedForTransientAudioFocus &&
            !refreshingAudio && !isEnded && failure == null
        ) {
            mpv?.setPropertyBoolean("pause", false)
        }
    }

    override fun pause() {
        playWhenReady = false
        pausedForTransientAudioFocus = false
        progress.observe(0L, playing = false)
        mpv?.setPropertyBoolean("pause", true)
        syncLivePositionFromMpv()
        abandonAudioFocus()
        publishState()
        callbacks.onSavePositionRequested?.invoke()
    }

    override fun seekTo(positionMs: Long) {
        progress.observe(0L, playing = false)
        val clamped = if (durationMs > 0L) positionMs.coerceIn(0L, durationMs) else positionMs.coerceAtLeast(0L)
        if (durationMs > 0L && (durationMs - clamped) <= 30_000L) {
            callbacks.onNearEndSeek?.invoke()
        }
        val nearEnd = durationMs > 0L && clamped >= (durationMs - 500L).coerceAtLeast(0L)
        if (nearEnd && playWhenReady && singleLoop) {
            this.positionMs = 0L
            isEnded = false
            endedNotified = false
            mpv?.setPropertyBoolean("eof-reached", false)
            mpv?.command(arrayOf("seek", "0", "absolute+keyframes"))
            publishState()
            callbacks.onSavePositionRequested?.invoke()
            return
        }
        val effectiveTarget = if (durationMs > 150L && clamped >= durationMs) {
            durationMs - 150L
        } else {
            clamped
        }
        this.positionMs = effectiveTarget
        if (!fileLoadedForCurrentPlan && activePlan != null) {
            pendingSeekMs = effectiveTarget
            publishState()
            return
        }
        if (isEnded && effectiveTarget < durationMs) {
            isEnded = false
            endedNotified = false
            mpv?.setPropertyBoolean("eof-reached", false)
        }
        val seconds = effectiveTarget / 1_000.0
        playbackRestarted = false
        val mode = if (activePlan?.localVideo == true) "absolute+exact" else "absolute+keyframes"
        mpv?.command(arrayOf("seek", seconds.toString(), mode))
        publishState()
        callbacks.onSavePositionRequested?.invoke()
    }

    override fun refreshPositionSnapshot(): EnginePlaybackState {
        syncLivePositionFromMpv()
        return publishState()
    }

    private fun syncLivePositionFromMpv() {
        val engine = mpv ?: return
        if (!fileLoadedForCurrentPlan || !playbackRestarted || refreshingAudio) return
        engine.getPropertyDouble("time-pos")?.takeIf { it.isFinite() && it >= 0.0 }?.let { sec ->
            positionMs = (sec * 1_000.0).roundToLong()
        }
        engine.getPropertyDouble("demuxer-cache-time")?.takeIf { it.isFinite() && it >= 0.0 }?.let { sec ->
            bufferedMs = maxOf(positionMs, (sec * 1_000.0).roundToLong())
        }
    }

    override fun selectQuality(label: String?) {
        if (preferredQuality == label && !rife.active) return
        preferredQuality = label
        rife.bind(source, activeMediaId, label)
        if (rife.active) rife.selectRifeVersion(null) else reloadCurrentPlanIfChanged()
    }

    override fun setVideoCodecPreference(preference: VideoCodecPreference) {
        if (codecPreference == preference) return
        codecPreference = preference
        if (!rife.active) reloadCurrentPlanIfChanged()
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
        mpv?.setPropertyDouble("speed", clamped.toDouble())
        publishState()
    }

    override fun setLongPressBoost(active: Boolean) {
        if (isLongPressBoosting == active) return
        isLongPressBoosting = active
        val target = resolveLongPressPlaybackSpeed(preferredPlaybackSpeed, active)
        mpv?.setPropertyDouble("speed", target.toDouble())
        publishState()
    }

    override fun setLoopMode(singleLoop: Boolean, listLoop: Boolean) {
        this.singleLoop = singleLoop
        this.listLoop = listLoop
        mpv?.setPropertyString("loop-file", if (singleLoop) "inf" else "no")
        sessionPlayer.notifyStateUpdated()
    }

    override fun setPlayerVolume(volume: Float) {
        playerVolume = volume.coerceIn(0f, 1f)
        applyPlayerVolume()
    }

    private fun applyPlayerVolume() {
        val gain = if (ducked) playerVolume * 0.25f else playerVolume
        mpv?.setPropertyDouble("volume", MpvConfig.volumeForGain(gain))
    }

    override fun setVolumeEqualizerEnabled(enabled: Boolean) {
        if (enabled == volumeEqualizerEnabled) return
        volumeEqualizerEnabled = enabled
        applyVolumeEqualizerGain()
    }

    private fun applyVolumeEqualizerGain() {
        val loudness = source?.loudness
        val gain = if (volumeEqualizerEnabled) linearGain(equalizerGainDb(loudness, MPV_GAIN)) else MPV_GAIN.toFloat()
        liveGain = if (volumeEqualizerEnabled && loudness.measuredLufs == null) LiveGain(MPV_GAIN) else null
        lastMeterMs = -100L
        mpv?.setPropertyString("af", MpvConfig.audioFilters(gain, liveGain != null))
    }

    private fun updateLiveGain() {
        val meter = liveGain ?: return
        if (positionMs - lastMeterMs in 0L..99L) return
        lastMeterMs = positionMs
        val engine = mpv ?: return
        val lufs = engine.getPropertyString("af-metadata/meter/by-key/lavfi.r128.M")?.toDoubleOrNull() ?: return
        engine.command(arrayOf("af-command", "ceiling", "level_in", meter.update(lufs).toString()))
    }

    override fun background() {
        setLongPressBoost(false)
        if (allowBackgroundPlayback) {
            resumeOnStart = false
            // 后台释放视频窗口输出避免 Surface 销毁异常；默认关闭视频轨仅播音频，开启「后台维持视频流」时保留 vid=auto 以便回前台零加载无缝出画
            videoOutputDisabledForBackground = true
            val disableVideoTrack = !backgroundKeepVideoStream
            videoTrackDisabledForBackground = disableVideoTrack
            mpv?.let { engine ->
                engine.setPropertyString("vo", "null")
                engine.setPropertyString("vid", if (disableVideoTrack) "no" else "auto")
            }
            return
        }
        resumeOnStart = playWhenReady && !isEnded
        if (playWhenReady) pause()
    }

    override fun foreground() {
        val restoreTrack = videoTrackDisabledForBackground
        val restoreOutput = videoOutputDisabledForBackground
        videoTrackDisabledForBackground = false
        videoOutputDisabledForBackground = false
        if (restoreTrack || restoreOutput) {
            mpv?.let { engine ->
                if (restoreTrack) {
                    engine.setPropertyString("vid", "auto")
                }
                if (restoreOutput && surfaceHost.hasAttachedSurface) {
                    engine.setPropertyString("vo", activeVo)
                    applyAspectMode()
                }
            }
        }
        if (resumeOnStart) play()
        resumeOnStart = false
    }

    override fun pauseForCover() {
        setLongPressBoost(false)
        resumeOnStart = false
        if (playWhenReady) pause()
    }

    override fun pauseAwaitingManualStart() {
        setLongPressBoost(false)
        resumeOnStart = false
        if (playWhenReady) pause()
        hasStartedPlayback = false
        publishState()
    }

    override fun stopAndReset() {
        cancelAudioOutputWait()
        setLongPressBoost(false)
        selectPlaybackSpeed(defaultPlaybackSpeed)
        resumeOnStart = false
        streamRecoveryPolicy.reset()
        endedNotified = false
        source = null
        planner = null
        activePlan = null
        activeMediaId = ""
        currentMetadata = EngineMediaMetadata.EMPTY
        qualities = emptyList()
        preferredQuality = null
        positionMs = 0L
        durationMs = 0L
        bufferedMs = 0L
        playWhenReady = false
        pausedByMpv = true
        isBuffering = false
        isEnded = false
        isSeekable = false
        hasRenderedFirstFrame = false
        hasStartedPlayback = false
        fileLoadedForCurrentPlan = false
        playbackRestarted = false
        refreshingAudio = false
        videoWidth = 0
        videoHeight = 0
        detectedFps = 0f
        detectedCodecLabel = null
        failure = null
        lastErrorLog = ""
        lastHttpErrorCode = null
        pendingLoadToken += 1
        pausedForTransientAudioFocus = false
        abandonAudioFocus()
        releaseWakeLock()
        mpv?.let { engine ->
            runCatching { engine.command(arrayOf("stop")) }
            runCatching { engine.command(arrayOf("change-list", "audio-files", "clr", "")) }
        }
        rife.clear()
        publishState()
    }

    override fun release() {
        if (released) return
        released = true
        pendingLoadToken += 1
        mainHandler.removeCallbacksAndMessages(null)
        abandonAudioFocus()
        releaseWakeLock()
        unregisterNoisyReceiver()
        surfaceHost.detachAll()
        mpv?.let { engine ->
            runCatching { engine.removeObserver(this) }
            runCatching { engine.removeLogObserver(this) }
            runCatching { engine.destroy() }
        }
        mpv = null
        rife.release()
    }

    private fun ensureInitialized(): MPVLib? {
        if (released) return null
        mpv?.let { return it }
        return runCatching {
            val instance = MPVLib.create(appContext) ?: return@runCatching null
            MpvConfig.buildInitOptions(deviceCapabilities, playerVolume).forEach { (key, value) ->
                instance.setOptionString(key, value)
            }
            instance.init()
            instance.addObserver(this)
            instance.addLogObserver(this)
            observeMpvProperties(instance)
            instance.setPropertyBoolean("mute", false)
            instance.setPropertyString("loop-file", if (singleLoop) "inf" else "no")
            instance.setPropertyDouble("speed", preferredPlaybackSpeed.toDouble())
            mpv = instance
            applyAspectMode()
            registerNoisyReceiver()
            instance
        }.getOrNull()
    }

    private fun observeMpvProperties(instance: MPVLib) {
        instance.observeProperty("time-pos", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
        instance.observeProperty("duration", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
        instance.observeProperty("demuxer-cache-time", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
        instance.observeProperty("pause", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
        instance.observeProperty("paused-for-cache", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
        instance.observeProperty("eof-reached", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
        instance.observeProperty("seekable", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
        instance.observeProperty("speed", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
        instance.observeProperty("video-params/w", MPVLib.MpvFormat.MPV_FORMAT_INT64)
        instance.observeProperty("video-params/h", MPVLib.MpvFormat.MPV_FORMAT_INT64)
        instance.observeProperty("video-params/aspect", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
        instance.observeProperty("container-fps", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
        instance.observeProperty("video-codec", MPVLib.MpvFormat.MPV_FORMAT_STRING)
        instance.observeProperty("vo-configured", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
    }

    private fun localPlan(plan: MpvPlaybackPlan): MpvPlaybackPlan {
        val selected = planner?.withLocalVideo(plan, rife.prepared, rife.quality, rife::cachedOriginal) ?: plan
        if (rife.active) {
            val original = rife.downloadedFile() ?: return selected
            return selected.copy(audioUrl = original.absolutePath)
        }
        return if (rife.usingDownload) selected.copy(audioUrl = null) else selected
    }

    private fun loadPlan(
        engine: MPVLib,
        plan: MpvPlaybackPlan,
        startPositionMs: Long,
    ) {
        cancelAudioOutputWait()
        activePlan = plan
        pendingSeekMs = null
        refreshingAudio = false
        positionMs = startPositionMs
        bufferedMs = startPositionMs
        qualities = plan.qualities
        durationMs = plan.durationMs.coerceAtLeast(0L)
        detectedFps = plan.selectedFrameRate
        detectedCodecLabel = plan.selectedVideoCodecLabel
        fileLoadedForCurrentPlan = false
        hasRenderedFirstFrame = false
        isBuffering = true
        isEnded = false
        endedNotified = false
        failure = null
        lastErrorLog = ""
        lastHttpErrorCode = null
        pendingLoadToken += 1
        playbackRestarted = false
        progress.reset()

        // keep-open 会在上一集结束时写回暂停。新文件的音视频就绪后才应用当前播放意图。
        engine.setPropertyBoolean("pause", true)
        pausedByMpv = true
        if (playWhenReady) requestAudioFocus() else abandonAudioFocus()

        val headerProps = MpvConfig.buildHeaderProperties(plan.headers)
        headerProps.userAgent?.let { engine.setPropertyString("user-agent", it) }
        headerProps.referrer?.let { engine.setPropertyString("referrer", it) }
        MpvConfig.buildExtraHeaderCommands(headerProps.extraHeaderLines).forEach { cmd ->
            engine.command(cmd.toTypedArray())
        }

        engine.setPropertyString("start", if (startPositionMs > 0L) "+${startPositionMs / 1_000.0}" else "none")
        engine.setPropertyString("aid", "auto")
        engine.setPropertyBoolean("mute", false)
        applyPlayerVolume()
        applyVolumeEqualizerGain()
        MpvConfig.buildAudioFilesCommands(plan.audioUrl).forEach { cmd ->
            engine.command(cmd.toTypedArray())
        }
        engine.command(arrayOf("loadfile", plan.videoUrl, "replace"))
        plan.extraPartUrls.forEach { extraUrl ->
            engine.command(arrayOf("loadfile", extraUrl, "append"))
        }
        publishState()
    }

    private fun reloadCurrentPlanIfChanged() {
        val engine = mpv ?: return
        val currentPlanner = planner ?: return
        val nextPlan = currentPlanner.plan(preferredQuality, codecPreference) ?: return
        val current = activePlan
        if (!rife.active && current != null &&
            current.videoUrl == nextPlan.videoUrl &&
            current.audioUrl == nextPlan.audioUrl
        ) {
            qualities = nextPlan.qualities
            publishState()
            return
        }
        val resumeMs = refreshPositionSnapshot().positionMs
        loadPlan(engine, localPlan(nextPlan), resumeMs)
    }

    private fun handleSurfaceAttached(surface: Surface, width: Int, height: Int) {
        val engine = ensureInitialized() ?: return
        awaitingSurfaceFrame = true
        engine.attachSurface(surface)
        if (!videoOutputDisabledForBackground) {
            engine.setPropertyString("force-window", "yes")
            engine.setPropertyString("vo", activeVo)
            if (width > 0 && height > 0) {
                engine.setPropertyString("android-surface-size", "${width}x${height}")
            }
            applyAspectMode()
        }
    }

    private fun handleSurfaceResized(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        mpv?.setPropertyString("android-surface-size", "${width}x${height}")
        applyAspectMode()
    }

    private fun handleSurfaceDetached() {
        mpv?.let { engine ->
            engine.setPropertyString("vo", "null")
            engine.setPropertyString("force-window", "no")
            engine.detachSurface()
        }
    }

    private fun applyAspectMode() {
        val engine = mpv ?: return
        val props = MpvConfig.aspectProperties(aspectMode)
        engine.setPropertyString("keepaspect", props.keepAspect)
        engine.setPropertyDouble("panscan", props.panscan)
        engine.setPropertyString("video-aspect-override", props.videoAspectOverride)
    }

    private fun postForLoad(action: () -> Unit) {
        val token = eventLoadToken
        mainHandler.post {
            if (!released && token == pendingLoadToken) action()
        }
    }

    override fun eventProperty(property: String) = Unit

    override fun eventProperty(property: String, value: Long) {
        postForLoad {
            when (property) {
                "video-params/w" -> if (value > 0L) videoWidth = value.toInt()
                "video-params/h" -> if (value > 0L) videoHeight = value.toInt()
                else -> return@postForLoad
            }
            selfHealFirstFrameIfNeeded()
            publishState()
        }
    }

    override fun eventProperty(property: String, value: Double) {
        postForLoad {
            if (!value.isFinite()) return@postForLoad
            when (property) {
                "time-pos" -> {
                    if (!fileLoadedForCurrentPlan || !playbackRestarted || refreshingAudio) return@postForLoad
                    if (value >= 0.0) {
                        positionMs = (value * 1_000.0).roundToLong()
                        updateLiveGain()
                        selfHealFirstFrameIfNeeded()
                        if (awaitingSurfaceFrame && hasRenderedFirstFrame) {
                            awaitingSurfaceFrame = false
                            surfaceRenderEpoch += 1
                        }
                    }
                }
                "duration" -> if (value > 0.0) durationMs = (value * 1_000.0).roundToLong()
                "demuxer-cache-time" -> if (value >= 0.0) {
                    bufferedMs = maxOf(positionMs, (value * 1_000.0).roundToLong())
                }
                "speed" -> if (!isLongPressBoosting && value > 0.0) {
                    preferredPlaybackSpeed = value.toFloat()
                }
                "container-fps" -> if (value > 0.0) detectedFps = value.toFloat()
                "video-params/aspect" -> {
                    if (value > 0.0 && videoWidth > 0 && videoHeight > 0) {
                        val rawRatio = videoWidth.toDouble() / videoHeight.toDouble()
                        pixelAspect = (value / rawRatio).toFloat().takeIf { it.isFinite() && it > 0f } ?: 1f
                    }
                }
                else -> return@postForLoad
            }
            val state = publishState()
            if (property == "time-pos" && progress.observe(positionMs, state.isPlaying)) {
                callbacks.onPlaybackConfirmed?.invoke()
            }
        }
    }

    override fun eventProperty(property: String, value: Boolean) {
        postForLoad {
            when (property) {
                "pause" -> {
                    pausedByMpv = value
                }
                "paused-for-cache" -> if (playbackRestarted) isBuffering = value
                "seekable" -> isSeekable = value
                "vo-configured" -> {
                    if (value && fileLoadedForCurrentPlan) {
                        hasRenderedFirstFrame = true
                        if (awaitingSurfaceFrame) {
                            awaitingSurfaceFrame = false
                            surfaceRenderEpoch += 1
                        }
                    }
                }
                "eof-reached" -> {
                    if (value && fileLoadedForCurrentPlan && playWhenReady && !singleLoop &&
                        !endedNotified && failure == null && mpv?.getPropertyBoolean("eof-reached") == true
                    ) {
                        syncLivePositionFromMpv()
                        if (MpvConfig.isPrematureEof(positionMs, durationMs, lastHttpErrorCode) && activePlan != null) {
                            PlaybackDebugTrace.record("MPV") {
                                "prematureEof pos=$positionMs/$durationMs http=$lastHttpErrorCode -> recover"
                            }
                            handleLoadFailure()
                            return@postForLoad
                        }
                        cancelAudioOutputWait()
                        isEnded = true
                        endedNotified = true
                        isBuffering = false
                        playWhenReady = false
                        pausedForTransientAudioFocus = false
                        abandonAudioFocus()
                        releaseWakeLock()
                        publishState()
                        callbacks.onSavePositionRequested?.invoke()
                        callbacks.onPlaybackEnded?.invoke()
                        return@postForLoad
                    }
                }
                else -> return@postForLoad
            }
            selfHealFirstFrameIfNeeded()
            publishState()
        }
    }

    override fun eventProperty(property: String, value: String) {
        postForLoad {
            if (property == "video-codec" && value.isNotBlank()) {
                val parsed = shortVideoCodecLabel(null, value.substringBefore(' '))
                if (parsed != null) detectedCodecLabel = parsed
                publishState()
            }
        }
    }

    override fun event(eventId: Int) {
        if (eventId == MPVLib.MpvEvent.MPV_EVENT_START_FILE) eventLoadToken = pendingLoadToken
        postForLoad {
            when (eventId) {
                MPVLib.MpvEvent.MPV_EVENT_START_FILE -> {
                    fileLoadedForCurrentPlan = false
                    playbackRestarted = false
                    isBuffering = true
                    publishState()
                }
                MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> {
                    val plan = activePlan ?: return@postForLoad
                    val path = mpv?.getPropertyString("path")
                    if (path != plan.videoUrl && path !in plan.extraPartUrls) return@postForLoad
                    fileLoadedForCurrentPlan = true
                    rife.loaded()
                    selectPlanAudio()
                    isSeekable = mpv?.getPropertyBoolean("seekable") ?: true
                    mpv?.getPropertyDouble("duration")?.takeIf { it.isFinite() && it > 0.0 }?.let { sec ->
                        durationMs = (sec * 1_000.0).roundToLong()
                    }
                    applyAspectMode()
                    pendingSeekMs?.let {
                        pendingSeekMs = null
                        mpv?.command(arrayOf("seek", (it / 1_000.0).toString(), "absolute+exact"))
                    }
                    publishState()
                }
                MPVLib.MpvEvent.MPV_EVENT_SEEK -> {
                    if (liveGain != null) liveGain = LiveGain(MPV_GAIN)
                    lastMeterMs = -100L
                    cancelAudioOutputWait()
                    playbackRestarted = false
                    progress.observe(0L, playing = false)
                }
                MPVLib.MpvEvent.MPV_EVENT_AUDIO_RECONFIG -> {
                    if (!fileLoadedForCurrentPlan || activePlan?.audioUrl == null ||
                        isEnded || refreshingAudio || failure != null
                    ) return@postForLoad
                    if (audioOutputTimeout != null) {
                        if (!audioOutputReady()) return@postForLoad
                        finishRestart()
                    } else {
                        if (!playbackRestarted || audioOutputReady()) return@postForLoad
                        selectPlanAudio()
                        if (!audioOutputReady()) waitForAudioOutput()
                    }
                    publishState()
                }
                MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART,
                MPVLib.MpvEvent.MPV_EVENT_VIDEO_RECONFIG,
                -> {
                    if (fileLoadedForCurrentPlan && !refreshingAudio && failure == null) {
                        if (eventId == MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART) {
                            progress.observe(0L, playing = false)
                            if (activePlan?.localVideo == true && !videoTrackDisabledForBackground &&
                                mpv?.getPropertyString("current-tracks/video/type") != "video" &&
                                mpv?.getPropertyString("video-codec").isNullOrBlank()
                            ) {
                                handleLoadFailure()
                                return@postForLoad
                            }
                            if (!selectPlanAudio()) {
                                recoverExternalAudio()
                                return@postForLoad
                            }
                            if (audioOutputReady()) finishRestart() else waitForAudioOutput()
                        }
                        syncLivePositionFromMpv()
                        hasRenderedFirstFrame = true
                        applyAspectMode()
                    }
                    publishState()
                }
                MPVLib.MpvEvent.MPV_EVENT_END_FILE -> {
                    val prematureEnd = fileLoadedForCurrentPlan &&
                        !isEnded &&
                        playWhenReady &&
                        (lastHttpErrorCode != null || (durationMs > 0L && positionMs < durationMs - 3_000L))
                    if ((!fileLoadedForCurrentPlan || prematureEnd) && activePlan != null) {
                        handleLoadFailure()
                    }
                }
            }
        }
    }

    override fun logMessage(prefix: String, level: Int, text: String) {
        if (level > MPVLib.MpvLogLevel.MPV_LOG_LEVEL_ERROR && !text.contains("HTTP error ")) return
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        postForLoad {
            Log.w(TAG, "$prefix: $cleaned")
            lastErrorLog = "$prefix: $cleaned"
            HTTP_STATUS_REGEX.find(cleaned)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { code ->
                lastHttpErrorCode = code
                if (fileLoadedForCurrentPlan && activePlan?.localVideo == true && activePlan?.audioUrl != null) {
                    recoverExternalAudio()
                }
            }
            if (prefix.contains("vo", ignoreCase = true) && activeVo == MpvConfig.PRIMARY_VO) {
                activeVo = MpvConfig.FALLBACK_VO
                if (surfaceHost.hasAttachedSurface && !videoOutputDisabledForBackground) {
                    mpv?.setPropertyString("vo", activeVo)
                }
            }
        }
    }

    /** 文件已挂载的 DASH 音轨可能尚未选中。只接管本次请求的原音轨。 */
    private fun selectPlanAudio(): Boolean {
        val url = activePlan?.audioUrl ?: return true
        val engine = mpv ?: return false
        if (engine.getPropertyString("current-tracks/audio/external-filename") == url) return true
        val count = engine.getPropertyInt("track-list/count") ?: 0
        for (i in 0 until count) {
            val track = "track-list/$i"
            if (engine.getPropertyString("$track/type") != "audio" ||
                engine.getPropertyString("$track/external-filename") != url
            ) continue
            val id = engine.getPropertyInt("$track/id") ?: continue
            engine.setPropertyInt("aid", id)
            return true
        }
        return false
    }

    private fun audioOutputReady(): Boolean {
        val url = activePlan?.audioUrl ?: return true
        return mpv?.getPropertyString("current-tracks/audio/external-filename") == url &&
            !mpv?.getPropertyString("current-ao").isNullOrBlank()
    }

    private fun finishRestart() {
        cancelAudioOutputWait()
        playbackRestarted = true
        isBuffering = false
        pausedByMpv = mpv?.getPropertyBoolean("pause") ?: !playWhenReady
        if (pausedByMpv) resumeIfReady()
    }

    private fun waitForAudioOutput() {
        if (audioOutputTimeout != null) return
        playbackRestarted = false
        isBuffering = true
        mpv?.setPropertyBoolean("pause", true)
        audioOutputTimeout = Runnable {
            audioOutputTimeout = null
            if (audioOutputReady()) finishRestart() else failAudio("音频输出初始化失败，请重试")
            publishState()
        }.also { mainHandler.postDelayed(it, AUDIO_OUTPUT_TIMEOUT_MS) }
    }

    private fun cancelAudioOutputWait() {
        audioOutputTimeout?.let(mainHandler::removeCallbacks)
        audioOutputTimeout = null
    }

    private fun recoverExternalAudio() {
        if (refreshingAudio || failure != null) return
        cancelAudioOutputWait()
        val engine = mpv ?: return
        val plan = activePlan ?: return
        syncLivePositionFromMpv()
        if (rife.active && rife.usingDownload) {
            val remoteAudio = planner?.plan(preferredQuality, codecPreference)?.audioUrl
            if (remoteAudio != null && rife.rejectCurrentOriginal()) {
                val retry = plan.copy(
                    audioUrl = remoteAudio,
                    selectedAudioMimeType = planner?.activeAudioTrack?.audioMimeType,
                )
                loadPlan(engine, retry, positionMs)
                return
            }
        }
        val next = planner?.advanceAudioOnMissingOrFailedTrack(lastHttpErrorCode)
        if (next != null) {
            val retry = plan.copy(audioUrl = next, selectedAudioMimeType = planner?.activeAudioTrack?.audioMimeType)
            loadPlan(engine, retry, positionMs)
            return
        }
        engine.setPropertyBoolean("pause", true)
        val refresh = callbacks.onExpiredUrlRefresh
        val expired = lastHttpErrorCode in EXPIRED_HTTP_STATUSES
        if (expired && refresh != null && streamRecoveryPolicy.tryConsumeAttempt(System.currentTimeMillis())) {
            refreshingAudio = true
            publishState()
            refresh()
            return
        }
        failAudio("音频加载失败，请重试")
        publishState()
    }

    private fun failAudio(message: String) {
        isBuffering = false
        failure = message
        abandonAudioFocus()
    }

    private fun handleLoadFailure() {
        cancelAudioOutputWait()
        val engine = mpv ?: return
        val currentPlanner = planner
        val statusCode = lastHttpErrorCode
        if (activePlan?.localVideo == true) {
            if (statusCode != null && activePlan?.audioUrl != null) return recoverExternalAudio()
            if (rife.active) return rife.selectRifeVersion(null)
            val remote = currentPlanner?.plan(preferredQuality, codecPreference)
            if (remote != null && !remote.videoUrl.startsWith("file:", ignoreCase = true)) {
                rife.rejectCurrentOriginal()
                loadPlan(engine, remote, positionMs)
                return
            }
        }
        val fallbackByCdn = currentPlanner?.advanceCdnOnLoadFailure(
            statusCode = statusCode,
            preferredQuality = preferredQuality,
            codecPreference = codecPreference,
        )
        if (fallbackByCdn != null) {
            loadPlan(engine, fallbackByCdn, positionMs)
            return
        }
        val fallbackByTrack = currentPlanner?.fallbackAfterDecodeOrTrackError(
            preferredQuality = preferredQuality,
            codecPreference = codecPreference,
        )
        if (fallbackByTrack != null) {
            loadPlan(engine, fallbackByTrack, positionMs)
            return
        }
        val refresh = callbacks.onExpiredUrlRefresh
        val recoverable = isRecoverableStreamHttpStatus(statusCode) ||
            (fileLoadedForCurrentPlan && playWhenReady)
        if (recoverable &&
            refresh != null &&
            streamRecoveryPolicy.tryConsumeAttempt(System.currentTimeMillis())
        ) {
            refresh()
            return
        }
        isBuffering = false
        failure = MpvConfig.formatFailureMessage(statusCode, lastErrorLog)
        publishState()
    }

    private fun selfHealFirstFrameIfNeeded() {
        val isPlayingNow = playWhenReady && !pausedByMpv && !isBuffering && !isEnded
        if (shouldSelfHealRenderedFirstFrame(
                hasRenderedFirstFrame = hasRenderedFirstFrame,
                isReady = fileLoadedForCurrentPlan,
                isPlaying = isPlayingNow,
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                currentPositionMs = positionMs,
            )
        ) {
            hasRenderedFirstFrame = true
        }
    }

    private fun requestAudioFocus() {
        if (hasAudioFocus) return
        val granted = runCatching {
            audioManager?.requestAudioFocus(audioFocusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }.getOrDefault(true)
        hasAudioFocus = granted
    }

    private fun abandonAudioFocus() {
        if (!hasAudioFocus) return
        hasAudioFocus = false
        if (ducked) {
            ducked = false
            applyPlayerVolume()
        }
        runCatching { audioManager?.abandonAudioFocusRequest(audioFocusRequest) }
    }

    private fun registerNoisyReceiver() {
        if (noisyReceiverRegistered) return
        runCatching {
            appContext.registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            noisyReceiverRegistered = true
        }
    }

    private fun unregisterNoisyReceiver() {
        if (!noisyReceiverRegistered) return
        noisyReceiverRegistered = false
        runCatching { appContext.unregisterReceiver(noisyReceiver) }
    }

    private fun updateWakeLock(keepAwake: Boolean) =
        wakeLocks.setHeld(keepAwake, WAKE_LOCK_TIMEOUT_MS, WAKE_LOCK_RENEW_INTERVAL_MS)

    private fun releaseWakeLock() = wakeLocks.releaseNow()

    private fun publishState(): EnginePlaybackState {
        val plan = activePlan
        val isPlayingNow = playWhenReady && !pausedByMpv && !isBuffering && !refreshingAudio && !isEnded && failure == null
        if (isPlayingNow) {
            streamRecoveryPolicy.onPlaybackHealthy(System.currentTimeMillis())
        }
        updateWakeLock(playWhenReady && !isEnded && failure == null && !released)
        val next = EnginePlaybackState(
            engineType = PlayerEngineType.LIBMPV,
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            bufferedMs = bufferedMs.coerceAtLeast(positionMs),
            isPlaying = isPlayingNow,
            playWhenReady = playWhenReady && !isEnded,
            isBuffering = isBuffering || refreshingAudio,
            isEnded = isEnded,
            isSeekable = isSeekable,
            playbackSpeed = preferredPlaybackSpeed,
            isLongPressBoosting = isLongPressBoosting,
            hasRenderedFirstFrame = hasRenderedFirstFrame,
            surfaceRenderEpoch = surfaceRenderEpoch,
            isTransitioningMediaItem = false,
            hasStartedPlayback = hasStartedPlayback,
            qualities = qualities,
            preferredQuality = if (rife.active) rife.quality else preferredQuality,
            currentQualityLabel = plan?.selectedQualityLabel,
            activeVideoCodecLabel = detectedCodecLabel ?: plan?.selectedVideoCodecLabel,
            activeVideoDynamicRange = plan?.selectedDynamicRange ?: VideoDynamicRange.SDR,
            activeVideoFrameRate = detectedFps.takeIf { it > 0f } ?: plan?.selectedFrameRate ?: 0f,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            pixelWidthHeightRatio = pixelAspect,
            failure = failure,
        )
        mutableState.value = next
        callbacks.onStateChanged?.invoke(next)
        sessionPlayer.notifyStateUpdated()
        return next
    }

    companion object {
        private const val TAG = "MpvPlaybackEngine"
        private const val AUDIO_OUTPUT_TIMEOUT_MS = 3_000L
        private const val WAKE_LOCK_TIMEOUT_MS = 4 * 60 * 60 * 1_000L
        private const val WAKE_LOCK_RENEW_INTERVAL_MS = 2 * 60 * 60 * 1_000L
        private val EXPIRED_HTTP_STATUSES = setOf(401, 403, 404, 410)
        private val HTTP_STATUS_REGEX = Regex("\\b(401|403|404|410|429|50[0-4])\\b")
    }
}
