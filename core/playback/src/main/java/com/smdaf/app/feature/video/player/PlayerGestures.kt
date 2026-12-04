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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.ui.designsystem.SmdafIcons
import kotlinx.coroutines.delay

@Composable
internal fun PlayerGestures(
    controlsVisible: Boolean,
    enabled: Boolean,
    seekable: Boolean,
    canBoostSpeed: Boolean,
    positionMs: Long,
    durationMs: Long,
    onControls: () -> Unit,
    onPlayback: () -> Unit,
    onPreview: (Long?) -> Unit,
    onSeek: (Long) -> Unit,
    onSpeedBoostChange: (Boolean) -> Unit = {},
) {
    val toggleControls by rememberUpdatedState(onControls)
    val togglePlayback by rememberUpdatedState(onPlayback)
    val seek by rememberUpdatedState(onSeek)
    val preview by rememberUpdatedState(onPreview)
    val position by rememberUpdatedState(positionMs)
    val canBoost by rememberUpdatedState(canBoostSpeed)
    val speedBoostChange by rememberUpdatedState(onSpeedBoostChange)
    val haptics = LocalHapticFeedback.current
    var feedbackMs by remember { mutableLongStateOf(0) }
    var visible by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var speedBoosting by remember { mutableStateOf(false) }
    var showBoostBadge by remember { mutableStateOf(false) }
    var interaction by remember { mutableIntStateOf(0) }

    fun showTime(time: Long) {
        feedbackMs = time
        visible = true
    }

    fun stopSpeedBoost() {
        if (speedBoosting) {
            speedBoosting = false
            speedBoostChange(false)
        }
    }

    LaunchedEffect(enabled, canBoostSpeed) {
        if (!enabled || !canBoostSpeed) {
            stopSpeedBoost()
        }
    }
    DisposableEffect(Unit) {
        onDispose { stopSpeedBoost() }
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
                onPress = {
                    try {
                        tryAwaitRelease()
                    } finally {
                        stopSpeedBoost()
                    }
                },
                onLongPress = {
                    if (enabled && canBoost && !dragging) {
                        speedBoosting = true
                        speedBoostChange(true)
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                },
                onTap = { toggleControls() },
                onDoubleTap = {
                    if (enabled) togglePlayback()
                },
            )
        }.pointerInput(enabled, seekable, durationMs) {
            if (!enabled || !seekable || durationMs <= 0L) return@pointerInput
            val edge = 24.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (speedBoosting || down.position.x !in edge..(size.width - edge) || down.position.y > size.height - edge) {
                    return@awaitEachGesture
                }
                var axis: DragAxis? = null
                val start = awaitTouchSlopOrCancellation(down.id) { change, _ ->
                    if (speedBoosting) return@awaitTouchSlopOrCancellation
                    val offset = change.position - down.position
                    axis = dragAxis(offset.x, offset.y)
                    if (axis == DragAxis.Horizontal) change.consume()
                } ?: return@awaitEachGesture
                if (axis != DragAxis.Horizontal || speedBoosting) return@awaitEachGesture
                val origin = position
                var offset = start.position - down.position
                fun updatePreview() {
                    val target = dragPosition(origin, durationMs, offset.x / size.width)
                    preview(target)
                    showTime(target)
                }
                dragging = true
                try {
                    updatePreview()
                    val finished = drag(start.id) { change ->
                        offset = change.position - down.position
                        change.consume()
                        updatePreview()
                    }
                    if (finished) seek(feedbackMs)
                } finally {
                    preview(null)
                    dragging = false
                    interaction++
                }
            }
        })
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth(0.62f).fillMaxHeight(0.24f)
                .clipToBounds().padding(top = 6.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            val badgeVisible = speedBoosting || visible
            if (speedBoosting) showBoostBadge = true else if (visible) showBoostBadge = false
            AnimatedVisibility(badgeVisible, enter = fadeIn(tween(110)), exit = fadeOut(tween(180))) {
                if (showBoostBadge) {
                    Row(
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "2.0x",
                            color = Color.White,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            maxLines = 1,
                        )
                        Icon(
                            imageVector = SmdafIcons.ChevronsRight,
                            contentDescription = "2.0 倍速播放中",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                } else {
                    Text(
                        playerTime(feedbackMs),
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                        color = Color.White,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
