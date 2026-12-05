package com.smdaf.app.feature.video.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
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
import com.smdaf.app.data.bilibili.PlaybackSource

internal const val LONG_PRESS_BOOST_SPEED = 2f

internal fun resolveLongPressPlaybackSpeed(baseSpeed: Float, boosting: Boolean): Float =
    if (boosting) LONG_PRESS_BOOST_SPEED else baseSpeed.coerceIn(0.25f, 3f)

internal fun playOnSourceLoad(sameVideo: Boolean, playWhenReady: Boolean, autoPlay: Boolean): Boolean =
    if (sameVideo) playWhenReady else autoPlay

/**
 * 判断同一 `(bvid, cid)` 是否可直接复用当前健康播放流：
 * - MiniPlayer 展开新建 ViewModel（`revision <= 1`）或 CDN 优选重排 URL 时，只要当前流无错误，一律零中断复用；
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

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setRenderersFactory(
            object : DefaultRenderersFactory(context) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean,
                ): AudioSink = DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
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
    var playbackSpeed by mutableStateOf(1f)
        private set
    var isLongPressBoosting by mutableStateOf(false)
        private set
    var hasRenderedFirstFrame by mutableStateOf(false)
        private set
    var hasStartedPlayback by mutableStateOf(false)
        private set
    var allowBackgroundPlayback: Boolean = false
    var onExpiredUrlRefresh: (() -> Unit)? = null
    var onPlaybackStarted: (() -> Unit)? = null
    var onPlaybackEnded: (() -> Unit)? = null

    private var defaultPlaybackSpeed: Float = 1f
    private var preferredPlaybackSpeed: Float = 1f
    private var source: PlaybackSource? = null
    private var currentMetadata: MediaMetadata = MediaMetadata.EMPTY
    private lateinit var media: PlaybackMediaSource
    private val excludedCodecs = mutableSetOf<String>()
    private var resumeOnStart = false
    private var expiredRefreshAttempted = false
    private var endedNotified = false

    val currentSource: PlaybackSource?
        get() = source

    fun open(
        source: PlaybackSource,
        startPositionMs: Long = player.currentPosition,
        autoPlay: Boolean = false,
        mediaMetadata: MediaMetadata = MediaMetadata.EMPTY,
        resetForNewVideo: Boolean = false,
    ) {
        if (resetForNewVideo) {
            setLongPressBoost(false)
            selectPlaybackSpeed(defaultPlaybackSpeed)
            resumeOnStart = false
            expiredRefreshAttempted = false
            qualities = emptyList()
            preferredQuality = null
            currentQualityLabel = null
            hasStartedPlayback = false
            volumeEqualizer.resetForNewVideo()
        }
        val wasStarted = hasStartedPlayback
        this.source = source
        currentMetadata = mediaMetadata
        media = PlaybackMediaSource(source, runtime)
        excludedCodecs.clear()
        failure = null
        hasRenderedFirstFrame = false
        hasStartedPlayback = hasStartedPlayback || autoPlay
        endedNotified = false
        if (player.playlistMetadata != mediaMetadata) {
            player.playlistMetadata = mediaMetadata
        }
        player.playWhenReady = autoPlay
        prepareAtCurrentPosition(startPositionMs)
        if (!wasStarted && hasStartedPlayback) {
            onPlaybackStarted?.invoke()
        }
    }

    fun updateMediaMetadata(metadata: MediaMetadata) {
        if (currentMetadata == metadata) return
        currentMetadata = metadata
        if (player.mediaItemCount == 0) return
        // 始终通过 playlistMetadata 更新媒体会话元信息，避免 replaceMediaItem 对无 URI 的 DASH 源触发重建与清缓冲
        if (player.playlistMetadata != metadata) {
            player.playlistMetadata = metadata
        }
    }

    override fun onRenderedFirstFrame() {
        hasRenderedFirstFrame = true
        expiredRefreshAttempted = false
    }

    override fun onEvents(player: Player, events: Player.Events) {
        val formatLabel = this.player.videoFormat?.let { format ->
            format.label ?: format.height.takeIf { it > 0 }?.let { "${it}p" }
        }
        if (formatLabel != currentQualityLabel) {
            currentQualityLabel = formatLabel
        }
        val speed = this.player.playbackParameters.speed
        if (!isLongPressBoosting && speed != playbackSpeed) {
            preferredPlaybackSpeed = speed
            playbackSpeed = speed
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
        if (playWhenReady && source != null && !hasStartedPlayback) {
            hasStartedPlayback = true
            onPlaybackStarted?.invoke()
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED &&
            player.repeatMode != Player.REPEAT_MODE_ONE &&
            !endedNotified
        ) {
            endedNotified = true
            onPlaybackEnded?.invoke()
        } else if (playbackState != Player.STATE_ENDED) {
            endedNotified = false
        }
    }

    fun setSingleLoop(enabled: Boolean) {
        val target = if (enabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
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

    private fun prepareAtCurrentPosition(position: Long = player.currentPosition) {
        player.setMediaSource(media.create(excludedCodecs, currentMetadata), position)
        player.prepare()
    }

    override fun onPlayerError(error: PlaybackException) {
        val dash = source as? PlaybackSource.Dash
        val mime = (error as? ExoPlaybackException)?.rendererFormat?.sampleMimeType
        if (dash != null && error.isDecoderFailure && mime != null && MimeTypes.isVideo(mime) &&
            excludedCodecs.add(mime) && dash.video.any { it.videoMimeType !in excludedCodecs }
        ) {
            prepareAtCurrentPosition()
            return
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

    private fun applyQuality(options: List<VideoOption>) {
        val parameters = player.trackSelectionParameters
        val option = options.firstOrNull { it.label == preferredQuality }
        val updated = parameters.buildUpon().apply {
            if (option == null) clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            else setOverrideForType(TrackSelectionOverride(option.group.mediaTrackGroup, option.index))
        }.build()
        if (updated != parameters) player.trackSelectionParameters = updated
    }

    private data class VideoOption(val label: String, val group: Tracks.Group, val index: Int)

    private fun Tracks.videoOptions(): List<VideoOption> =
        groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { group ->
            (0 until group.length).filter(group::isTrackSupported).mapNotNull { index ->
                val format = group.getTrackFormat(index)
                format.label?.let { VideoOption(it, group, index) }
            }
        }.sortedWith(compareByDescending<VideoOption> { it.group.getTrackFormat(it.index).height }
            .thenByDescending { it.group.isTrackSelected(it.index) })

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

    fun stopAndReset() {
        setLongPressBoost(false)
        selectPlaybackSpeed(defaultPlaybackSpeed)
        resumeOnStart = false
        expiredRefreshAttempted = false
        endedNotified = false
        source = null
        currentMetadata = MediaMetadata.EMPTY
        excludedCodecs.clear()
        failure = null
        qualities = emptyList()
        preferredQuality = null
        currentQualityLabel = null
        hasRenderedFirstFrame = false
        hasStartedPlayback = false
        volumeEqualizer.resetForNewVideo()
        player.stop()
        player.clearMediaItems()
        player.playlistMetadata = MediaMetadata.EMPTY
    }

    fun release() {
        player.removeListener(this)
        player.release()
    }

    companion object {
        private const val MIN_BUFFER_MS = 20_000
        private const val MAX_BUFFER_MS = 50_000
        private const val BUFFER_FOR_PLAYBACK_MS = 500
        private const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 1_500
        private const val BACK_BUFFER_MS = 15_000
    }
}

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
