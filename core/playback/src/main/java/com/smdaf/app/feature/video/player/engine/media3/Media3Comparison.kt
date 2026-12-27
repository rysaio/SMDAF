package com.smdaf.app.feature.video.player.engine.media3

import android.content.Context
import android.view.SurfaceView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import com.smdaf.app.feature.video.player.engine.ComparisonFrame
import com.smdaf.app.feature.video.player.engine.ComparisonSession
import kotlin.math.abs

/** 原片负责声音和播放时钟，补帧画面跟随原片。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class Media3Comparison(
    context: Context,
    source: MediaSource,
    prepared: MediaSource,
    positionMs: Long,
) : ComparisonSession {
    private val original = ExoPlayer.Builder(context).build()
    private val result = ExoPlayer.Builder(context).build()

    init {
        original.setMediaSource(source, positionMs)
        result.volume = 0f
        result.setMediaSource(prepared, positionMs)
        original.prepare()
        result.prepare()
    }

    override fun attach(surface: SurfaceView, interpolated: Boolean) {
        (if (interpolated) result else original).setVideoSurfaceView(surface)
    }

    override fun sync(playing: Boolean): ComparisonFrame {
        val position = original.currentPosition
        val ended = original.playbackState == Player.STATE_ENDED || result.playbackState == Player.STATE_ENDED
        val failed = original.playerError != null || result.playerError != null
        val ready = original.playbackState == Player.STATE_READY && result.playbackState == Player.STATE_READY
        when {
            !playing || !ready -> pause()
            abs(position - result.currentPosition) > 100 -> {
                pause()
                result.seekTo(position)
            }
            !original.playWhenReady || !result.playWhenReady -> {
                original.play()
                result.play()
            }
        }
        val size = original.videoSize
        return ComparisonFrame(
            positionMs = position,
            durationMs = minOf(original.duration, result.duration).coerceAtLeast(0),
            aspect = if (size.width > 0 && size.height > 0)
                size.width * size.pixelWidthHeightRatio / size.height else 16f / 9f,
            buffering = !ready && !ended && !failed,
            ended = ended,
            failed = failed,
        )
    }

    override fun pause() {
        if (original.playWhenReady) original.pause()
        if (result.playWhenReady) result.pause()
    }

    override fun seek(positionMs: Long) {
        pause()
        original.seekTo(positionMs)
        result.seekTo(positionMs)
    }

    override fun release() {
        original.release()
        result.release()
    }
}
