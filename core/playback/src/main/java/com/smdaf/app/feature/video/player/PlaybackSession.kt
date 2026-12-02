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

internal fun playOnSourceLoad(sameVideo: Boolean, playWhenReady: Boolean, autoPlay: Boolean): Boolean =
    if (sameVideo) playWhenReady else autoPlay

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
    var hasRenderedFirstFrame by mutableStateOf(false)
        private set
    var hasStartedPlayback by mutableStateOf(false)
        private set
    var allowBackgroundPlayback: Boolean = false
    var onExpiredUrlRefresh: (() -> Unit)? = null
    var onPlaybackStarted: (() -> Unit)? = null
    var onPlaybackEnded: (() -> Unit)? = null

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
    ) {
        val wasStarted = hasStartedPlayback
        this.source = source
        currentMetadata = mediaMetadata
        media = PlaybackMediaSource(source, runtime)
        excludedCodecs.clear()
        failure = null
        hasRenderedFirstFrame = false
        hasStartedPlayback = hasStartedPlayback || autoPlay
        endedNotified = false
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
        val index = player.currentMediaItemIndex
        val current = player.getMediaItemAt(index)
        val updated = current.buildUpon().setMediaMetadata(metadata).build()
        if (updated != current) {
            player.replaceMediaItem(index, updated)
        }
    }

    override fun onRenderedFirstFrame() {
        hasRenderedFirstFrame = true
        expiredRefreshAttempted = false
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
        volumeEqualizer.enabled = enabled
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
        resumeOnStart = false
        if (player.playWhenReady) {
            player.pause()
        }
    }

    fun stopAndReset() {
        resumeOnStart = false
        expiredRefreshAttempted = false
        endedNotified = false
        source = null
        currentMetadata = MediaMetadata.EMPTY
        excludedCodecs.clear()
        failure = null
        qualities = emptyList()
        preferredQuality = null
        hasRenderedFirstFrame = false
        hasStartedPlayback = false
        player.stop()
        player.clearMediaItems()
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
