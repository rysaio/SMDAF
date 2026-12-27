package com.smdaf.app.feature.video.player.ui

import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.smdaf.app.feature.video.player.engine.media3.Media3PlaybackEngine
import com.smdaf.app.feature.video.player.engine.media3.RifeComparisonSources
import com.smdaf.app.ui.designsystem.SmdafIcons
import kotlinx.coroutines.delay
import kotlin.math.abs

@androidx.annotation.OptIn(UnstableApi::class)
internal class RifeComparisonState(private val engine: Media3PlaybackEngine?) {
    var sources by mutableStateOf<RifeComparisonSources?>(null)
        private set

    fun open(onDismissSettings: () -> Unit) {
        if (sources != null) return
        sources = engine?.beginRifeComparison() ?: return
        onDismissSettings()
    }

    fun close() {
        if (sources == null) return
        sources = null
        engine?.endRifeComparison()
    }
}

@Composable
internal fun rememberRifeComparison(
    engine: Media3PlaybackEngine?,
    bvid: String,
    cid: Long,
): RifeComparisonState {
    val state = remember(engine, bvid, cid) { RifeComparisonState(engine) }
    DisposableEffect(state) { onDispose(state::close) }
    return state
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun RifeComparison(state: RifeComparisonState) {
    val sources = state.sources ?: return
    Dialog(
        onDismissRequest = state::close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        RifeComparisonContent(sources, state::close)
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun RifeComparisonContent(sources: RifeComparisonSources, onClose: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val original = remember(sources) { ExoPlayer.Builder(context).build() }
    val interpolated = remember(sources) {
        ExoPlayer.Builder(context).build().apply {
            volume = 0f
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .build()
        }
    }
    var active by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var playing by remember { mutableStateOf(true) }
    var buffering by remember { mutableStateOf(true) }
    var ended by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(sources.positionMs) }
    var duration by remember { mutableLongStateOf(0L) }
    var scrubbing by remember { mutableStateOf<Float?>(null) }

    fun pausePlayers() {
        original.pause()
        interpolated.pause()
    }

    fun seek(positionMs: Long) {
        pausePlayers()
        original.seekTo(positionMs)
        interpolated.seekTo(positionMs)
        position = positionMs
        ended = false
    }

    DisposableEffect(original, interpolated, lifecycle) {
        original.setMediaSource(sources.original, sources.positionMs)
        interpolated.setMediaSource(sources.interpolated, sources.positionMs)
        original.prepare()
        interpolated.prepare()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> active = true
                Lifecycle.Event.ON_PAUSE -> {
                    active = false
                    pausePlayers()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            original.release()
            interpolated.release()
        }
    }

    LaunchedEffect(original, interpolated) {
        while (true) {
            position = original.currentPosition
            val originalDuration = original.duration
            val interpolatedDuration = interpolated.duration
            duration = if (originalDuration > 0 && interpolatedDuration > 0) {
                minOf(originalDuration, interpolatedDuration)
            } else {
                0L
            }
            ended = original.playbackState == Player.STATE_ENDED ||
                interpolated.playbackState == Player.STATE_ENDED
            failed = original.playerError != null || interpolated.playerError != null
            val ready = original.playbackState == Player.STATE_READY &&
                interpolated.playbackState == Player.STATE_READY
            buffering = !ready && !ended && !failed
            when {
                !active || !playing || !ready || scrubbing != null -> {
                    if (original.playWhenReady || interpolated.playWhenReady) pausePlayers()
                }
                abs(position - interpolated.currentPosition) > 100 -> {
                    pausePlayers()
                    interpolated.seekTo(position)
                }
                !original.playWhenReady || !interpolated.playWhenReady -> {
                    original.play()
                    interpolated.play()
                }
            }
            delay(60)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        val landscape = maxWidth > maxHeight
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                if (landscape) {
                    Row(Modifier.fillMaxSize()) {
                        ComparisonPane(original, "原片", Modifier.weight(1f))
                        ComparisonPane(interpolated, "补帧", Modifier.weight(1f))
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        ComparisonPane(original, "原片", Modifier.weight(1f))
                        ComparisonPane(interpolated, "补帧", Modifier.weight(1f))
                    }
                }
                if (buffering) CircularProgressIndicator(Modifier.align(Alignment.Center))
                if (failed) Text("无法播放对比视频", Modifier.align(Alignment.Center), color = Color.White)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val pauseShown = playing && !ended
                IconButton(enabled = !failed, onClick = {
                    when {
                        ended -> {
                            seek(0)
                            playing = true
                        }
                        playing -> {
                            playing = false
                            pausePlayers()
                        }
                        else -> playing = true
                    }
                }) {
                    Icon(
                        if (pauseShown) SmdafIcons.Pause else SmdafIcons.Play,
                        if (ended) "重播" else if (pauseShown) "暂停" else "播放",
                        tint = Color.White,
                    )
                }
                Slider(
                    value = scrubbing ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                    onValueChange = {
                        scrubbing = it
                        pausePlayers()
                    },
                    onValueChangeFinished = {
                        scrubbing?.let { seek((it * duration).toLong()) }
                        scrubbing = null
                    },
                    enabled = duration > 0 && !failed,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose) {
                    Icon(SmdafIcons.Close, "关闭对比", tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun ComparisonPane(player: ExoPlayer, label: String, modifier: Modifier) {
    var size by remember(player) { mutableStateOf(player.videoSize) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) { size = videoSize }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    val aspect = if (size.height > 0 && size.width > 0) {
        size.width * size.pixelWidthHeightRatio / size.height
    } else {
        16f / 9f
    }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { context -> SurfaceView(context).also { player.setVideoSurfaceView(it) } },
            modifier = Modifier.aspectRatio(aspect),
        )
        Text(
            label,
            Modifier.align(Alignment.TopStart).padding(8.dp)
                .background(Color.Black.copy(alpha = 0.65f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            color = Color.White,
        )
    }
}
