package com.smdaf.app.feature.video.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
internal fun PlayerGestures(
    controlsVisible: Boolean,
    fullscreen: Boolean,
    enabled: Boolean,
    seekable: Boolean,
    positionMs: Long,
    durationMs: Long,
    onControls: () -> Unit,
    onPlayback: () -> Unit,
    onPreview: (Long?) -> Unit,
    onSeek: (Long) -> Unit,
    onFullscreen: () -> Unit,
) {
    val toggleControls by rememberUpdatedState(onControls)
    val togglePlayback by rememberUpdatedState(onPlayback)
    val toggleFullscreen by rememberUpdatedState(onFullscreen)
    val seek by rememberUpdatedState(onSeek)
    val preview by rememberUpdatedState(onPreview)
    val position by rememberUpdatedState(positionMs)
    var feedbackMs by remember { mutableLongStateOf(0) }
    var visible by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var interaction by remember { mutableIntStateOf(0) }

    fun showTime(time: Long) {
        feedbackMs = time
        visible = true
    }
    LaunchedEffect(interaction, dragging) {
        if (!dragging && visible) {
            delay(650)
            visible = false
        }
    }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().semantics {
            contentDescription = if (controlsVisible) "播放画面，控制已显示" else "播放画面，控制已隐藏"
            role = Role.Button
            onClick(if (controlsVisible) "隐藏播放控制" else "显示播放控制") {
                toggleControls()
                true
            }
        }.pointerInput(enabled) {
            detectTapGestures(
                onTap = { toggleControls() },
                onDoubleTap = {
                    if (enabled) togglePlayback()
                },
            )
        }.pointerInput(enabled, seekable, durationMs, fullscreen) {
            if (!enabled) return@pointerInput
            val edge = 24.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.position.x !in edge..(size.width - edge) || down.position.y > size.height - edge) {
                    return@awaitEachGesture
                }
                var axis: DragAxis? = null
                val start = awaitTouchSlopOrCancellation(down.id) { change, _ ->
                    val offset = change.position - down.position
                    axis = dragAxis(offset.x, offset.y)
                    if (axis != null || offset.getDistance() >= 2 * viewConfiguration.touchSlop) change.consume()
                } ?: return@awaitEachGesture
                val origin = position
                var offset = start.position - down.position
                val scrubbing = axis == DragAxis.Horizontal && seekable && durationMs > 0
                fun updatePreview() {
                    if (scrubbing) {
                        val target = dragPosition(origin, durationMs, offset.x / size.width)
                        preview(target)
                        showTime(target)
                    }
                }
                dragging = scrubbing
                try {
                    updatePreview()
                    val finished = drag(start.id) { change ->
                        offset = change.position - down.position
                        change.consume()
                        updatePreview()
                    }
                    if (finished && scrubbing) seek(feedbackMs)
                    if (finished && axis == DragAxis.Vertical) {
                        val distance = minOf(56.dp.toPx(), size.height * 0.35f)
                        if (shouldToggleFullscreenOnVerticalDrag(fullscreen, offset.y, distance)) {
                            toggleFullscreen()
                        }
                    }
                } finally {
                    if (scrubbing) {
                        preview(null)
                        dragging = false
                        interaction++
                    }
                }
            }
        })
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth(0.36f).fillMaxHeight(0.20f)
                .clipToBounds().padding(top = 4.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            AnimatedVisibility(visible, enter = fadeIn(tween(110)), exit = fadeOut(tween(180))) {
                Text(
                    playerTime(feedbackMs),
                    modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 10.dp, vertical = 2.dp),
                    color = Color.White,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
        }
    }
}
