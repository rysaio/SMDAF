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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.smdaf.app.feature.video.player.engine.ComparisonFrame
import com.smdaf.app.feature.video.player.engine.ComparisonSession
import com.smdaf.app.feature.video.player.engine.RifeCapable
import com.smdaf.app.ui.designsystem.SmdafIcons
import kotlinx.coroutines.delay

internal class RifeComparisonState(private val engine: RifeCapable?) {
    var session by mutableStateOf<ComparisonSession?>(null)
        private set

    fun open(key: String, onDismissSettings: () -> Unit) {
        if (session != null) return
        session = engine?.beginRifeComparison(key) ?: return
        onDismissSettings()
    }

    fun close() {
        if (session == null) return
        session = null
        engine?.endRifeComparison()
    }
}

@Composable
internal fun rememberRifeComparison(
    engine: RifeCapable?,
    bvid: String,
    cid: Long,
): RifeComparisonState {
    val state = remember(engine, bvid, cid) { RifeComparisonState(engine) }
    DisposableEffect(state) { onDispose(state::close) }
    return state
}

@Composable
internal fun RifeComparison(state: RifeComparisonState) {
    val session = state.session ?: return
    Dialog(
        onDismissRequest = state::close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        RifeComparisonContent(session, state::close)
    }
}

@Composable
private fun RifeComparisonContent(session: ComparisonSession, onClose: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var active by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var playing by remember { mutableStateOf(true) }
    var frame by remember(session) { mutableStateOf(ComparisonFrame()) }
    var scrubbing by remember { mutableStateOf<Float?>(null) }

    DisposableEffect(session, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> active = true
                Lifecycle.Event.ON_PAUSE -> {
                    active = false
                    session.pause()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(session) {
        while (true) {
            frame = session.sync(active && playing && scrubbing == null)
            delay(60)
        }
    }
    val (position, duration, aspect, buffering, ended, failed) = frame

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        val landscape = maxWidth > maxHeight
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                if (landscape) {
                    Row(Modifier.fillMaxSize()) {
                        ComparisonPane("原片", aspect, Modifier.weight(1f)) { session.attach(it, false) }
                        ComparisonPane("补帧", aspect, Modifier.weight(1f)) { session.attach(it, true) }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        ComparisonPane("原片", aspect, Modifier.weight(1f)) { session.attach(it, false) }
                        ComparisonPane("补帧", aspect, Modifier.weight(1f)) { session.attach(it, true) }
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
                            session.seek(0)
                            playing = true
                        }
                        playing -> {
                            playing = false
                            session.pause()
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
                        session.pause()
                    },
                    onValueChangeFinished = {
                        scrubbing?.let { session.seek((it * duration).toLong()) }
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
private fun ComparisonPane(label: String, aspect: Float, modifier: Modifier, attach: (SurfaceView) -> Unit) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { context -> SurfaceView(context).also(attach) },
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
