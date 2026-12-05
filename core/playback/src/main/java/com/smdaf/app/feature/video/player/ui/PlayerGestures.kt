package com.smdaf.app.feature.video.player.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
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
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.ui.designsystem.SmdafIcons

/** 长按 2.0x 倍速的触发阈值（短于系统默认 400~500ms 长按延迟，按住即刻响应）。 */
internal const val LONG_PRESS_SPEED_TIMEOUT_MS = 200L

private enum class PressOutcome {
    UP,
    CANCELLED,
    TIMEOUT,
}

private suspend fun AwaitPointerEventScope.awaitReleaseOrCancelBefore(
    down: PointerInputChange,
    timeoutMillis: Long,
): PressOutcome {
    val touchSlop = viewConfiguration.touchSlop
    return withTimeoutOrNull(timeoutMillis) {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val change = event.changes.firstOrNull { it.id == down.id }
                ?: return@withTimeoutOrNull PressOutcome.CANCELLED
            if (change.isConsumed) return@withTimeoutOrNull PressOutcome.CANCELLED
            if (change.changedToUpIgnoreConsumed()) {
                change.consume()
                return@withTimeoutOrNull PressOutcome.UP
            }
            if ((change.position - down.position).getDistance() > touchSlop) {
                return@withTimeoutOrNull PressOutcome.CANCELLED
            }
            if (event.changes.count { it.pressed } > 1) {
                return@withTimeoutOrNull PressOutcome.CANCELLED
            }
        }
        @Suppress("UNREACHABLE_CODE")
        PressOutcome.CANCELLED
    } ?: PressOutcome.TIMEOUT
}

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
    var dragging by remember { mutableStateOf(false) }
    var speedBoosting by remember { mutableStateOf(false) }

    fun stopSpeedBoost() {
        if (speedBoosting) {
            speedBoosting = false
            speedBoostChange(false)
        }
    }

    suspend fun AwaitPointerEventScope.holdSpeedBoostUntilRelease() {
        if (!enabled || !canBoost || dragging) return
        speedBoosting = true
        speedBoostChange(true)
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                event.changes.forEach { it.consume() }
                if (event.changes.none { it.pressed }) break
            }
        } finally {
            stopSpeedBoost()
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
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().semantics {
            contentDescription = if (controlsVisible) "播放画面，控制已显示" else "播放画面，控制已隐藏"
            role = Role.Button
            onClick(if (controlsVisible) "隐藏播放控制" else "显示播放控制") {
                toggleControls()
                true
            }
        }.pointerInput(enabled) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                when (awaitReleaseOrCancelBefore(down, LONG_PRESS_SPEED_TIMEOUT_MS)) {
                    PressOutcome.TIMEOUT -> holdSpeedBoostUntilRelease()
                    PressOutcome.CANCELLED -> Unit
                    PressOutcome.UP -> {
                        val secondDown = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) {
                            val minTime = down.uptimeMillis + viewConfiguration.doubleTapMinTimeMillis
                            var candidate: PointerInputChange
                            do {
                                candidate = awaitFirstDown(requireUnconsumed = true)
                            } while (candidate.uptimeMillis < minTime)
                            candidate
                        }
                        if (secondDown == null) {
                            toggleControls()
                        } else {
                            when (awaitReleaseOrCancelBefore(secondDown, LONG_PRESS_SPEED_TIMEOUT_MS)) {
                                PressOutcome.UP -> if (enabled) togglePlayback() else toggleControls()
                                PressOutcome.TIMEOUT -> holdSpeedBoostUntilRelease()
                                PressOutcome.CANCELLED -> Unit
                            }
                        }
                    }
                }
            }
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
                    feedbackMs = target
                    preview(target)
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
                }
            }
        })
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth(0.62f).fillMaxHeight(0.24f)
                .clipToBounds().padding(top = 6.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            AnimatedVisibility(speedBoosting, enter = fadeIn(tween(65)), exit = fadeOut(tween(110))) {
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
            }
        }
    }
}
