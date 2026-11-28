package com.smdaf.app.feature.video.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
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
import com.smdaf.app.data.bilibili.PlaybackSource

@OptIn(UnstableApi::class)
internal class PlaybackSession(
    context: Context,
    private val runtime: PlaybackRuntime? = null,
) : Player.Listener {
    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setRenderersFactory(DefaultRenderersFactory(context).setEnableDecoderFallback(true))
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
        .setAudioAttributes(AudioAttributes.DEFAULT, true)
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(10_000)
        .setHandleAudioBecomingNoisy(true)
        .build().also { it.addListener(this) }

    var failure by mutableStateOf<String?>(null)
        private set
    var qualities by mutableStateOf(emptyList<String>())
        private set
    var preferredQuality by mutableStateOf<String?>(null)
        private set
    var hasRenderedFirstFrame by mutableStateOf(false)
        private set
    var isActivelyShowingVideo by mutableStateOf(false)
        private set
    var isPlayingState by mutableStateOf(false)
        private set
    var playWhenReadyState by mutableStateOf(false)
        private set
    var allowBackgroundPlayback: Boolean = false
    var onExpiredUrlRefresh: (() -> Unit)? = null
    var onPlaybackEnded: (() -> Unit)? = null

    private var source: PlaybackSource? = null
    private lateinit var media: PlaybackMediaSource
    private val excludedCodecs = mutableSetOf<String>()
    private var resumeOnStart = false
    private var expiredRefreshAttempted = false
    private var endedNotified = false

    val currentSource: PlaybackSource?
        get() = source

    fun open(
        source: PlaybackSource,
        resetPosition: Boolean = false,
        autoPlay: Boolean = false,
    ) {
        this.source = source
        media = PlaybackMediaSource(source, runtime)
        excludedCodecs.clear()
        failure = null
        hasRenderedFirstFrame = false
        isActivelyShowingVideo = false
        endedNotified = false
        player.playWhenReady = autoPlay
        playWhenReadyState = autoPlay
        prepareAtCurrentPosition(resetPosition = resetPosition)
    }

    override fun onRenderedFirstFrame() {
        hasRenderedFirstFrame = true
        expiredRefreshAttempted = false
        refreshShowingVideoState()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        isPlayingState = isPlaying
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        playWhenReadyState = playWhenReady
        refreshShowingVideoState()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        refreshShowingVideoState()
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

    private fun refreshShowingVideoState() {
        val isEnded = player.playbackState == Player.STATE_ENDED
        isActivelyShowingVideo = hasRenderedFirstFrame &&
            !isEnded &&
            (player.playWhenReady || isActivelyShowingVideo)
    }

    fun setSingleLoop(enabled: Boolean) {
        val target = if (enabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        if (player.repeatMode != target) {
            player.repeatMode = target
        }
    }

    private fun prepareAtCurrentPosition(resetPosition: Boolean = false) {
        val position = if (resetPosition) 0L else player.currentPosition
        player.setMediaSource(media.create(excludedCodecs), position)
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
        excludedCodecs.clear()
        failure = null
        qualities = emptyList()
        preferredQuality = null
        hasRenderedFirstFrame = false
        isActivelyShowingVideo = false
        isPlayingState = false
        playWhenReadyState = false
        onExpiredUrlRefresh = null
        onPlaybackEnded = null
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
