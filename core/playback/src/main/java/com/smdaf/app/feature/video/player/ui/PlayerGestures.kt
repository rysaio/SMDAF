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
import androidx.compose.foundation.gestures.verticalDrag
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
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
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
internal const val LONG_PRESS_SPEED_TIMEOUT_MS = 150L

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

/** 共用竖屏上滑拉回详情跟踪逻辑，供播控手势层、封面覆盖层与错误覆盖层复用。 */
internal suspend fun AwaitPointerEventScope.trackVerticalSwipeUpDrag(
    down: PointerInputChange,
    start: PointerInputChange,
    initialDy: Float,
    shouldAbort: () -> Boolean = { false },
    onStart: () -> Unit,
    onDelta: (Float) -> Unit,
    onEnd: (Float) -> Unit,
    onCancel: () -> Unit,
) {
    val tracker = VelocityTracker()
    tracker.addPosition(down.uptimeMillis, down.position)
    tracker.addPosition(start.uptimeMillis, start.position)
    var settled = false
    try {
        onStart()
        if (initialDy != 0f) onDelta(initialDy)
        val finished = verticalDrag(start.id) { change ->
            if (shouldAbort()) return@verticalDrag
            val dy = change.positionChange().y
            tracker.addPosition(change.uptimeMillis, change.position)
            change.consume()
            if (dy != 0f) onDelta(dy)
        }
        settled = true
        if (finished && !shouldAbort()) onEnd(tracker.calculateVelocity().y) else onCancel()
    } finally {
        if (!settled) onCancel()
    }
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
    modifier: Modifier = Modifier,
    onSpeedBoostChange: (Boolean) -> Unit = {},
    zoomState: PlayerZoomState = PlayerZoomState.Identity,
    onZoomStateChange: (PlayerZoomState) -> Unit = {},
    onZoomGestureActiveChange: (Boolean) -> Unit = {},
    verticalSwipeUpEnabled: Boolean = false,
    onVerticalSwipeUpStart: () -> Unit = {},
    onVerticalSwipeUpDelta: (Float) -> Unit = {},
    onVerticalSwipeUpEnd: (Float) -> Unit = {},
    onVerticalSwipeUpCancel: () -> Unit = {},
    badgeInsetsModifier: Modifier = Modifier,
) {
    val toggleControls by rememberUpdatedState(onControls)
    val togglePlayback by rememberUpdatedState(onPlayback)
    val seek by rememberUpdatedState(onSeek)
    val preview by rememberUpdatedState(onPreview)
    val position by rememberUpdatedState(positionMs)
    val latestSeekable by rememberUpdatedState(seekable)
    val latestDurationMs by rememberUpdatedState(durationMs)
    val canBoost by rememberUpdatedState(canBoostSpeed)
    val speedBoostChange by rememberUpdatedState(onSpeedBoostChange)
    val latestZoomState by rememberUpdatedState(zoomState)
    val zoomStateChange by rememberUpdatedState(onZoomStateChange)
    val zoomGestureActiveChange by rememberUpdatedState(onZoomGestureActiveChange)
    val latestVerticalSwipeUpEnabled by rememberUpdatedState(verticalSwipeUpEnabled)
    val latestOnVerticalSwipeUpStart by rememberUpdatedState(onVerticalSwipeUpStart)
    val latestOnVerticalSwipeUpDelta by rememberUpdatedState(onVerticalSwipeUpDelta)
    val latestOnVerticalSwipeUpEnd by rememberUpdatedState(onVerticalSwipeUpEnd)
    val latestOnVerticalSwipeUpCancel by rememberUpdatedState(onVerticalSwipeUpCancel)
    val haptics = LocalHapticFeedback.current
    var feedbackMs by remember { mutableLongStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    var speedBoosting by remember { mutableStateOf(false) }
    var zooming by remember { mutableStateOf(false) }
    var verticalSwiping by remember { mutableStateOf(false) }

    fun stopSpeedBoost() {
        if (speedBoosting) {
            speedBoosting = false
            speedBoostChange(false)
        }
    }

    suspend fun AwaitPointerEventScope.holdSpeedBoostUntilRelease() {
        if (!enabled || !canBoost || dragging || zooming || verticalSwiping) return
        speedBoosting = true
        speedBoostChange(true)
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                if (zooming || verticalSwiping || event.changes.count { it.pressed } >= 3) break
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
        if (!enabled && zooming) {
            zooming = false
            zoomGestureActiveChange(false)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            stopSpeedBoost()
            if (zooming) {
                zooming = false
                zoomGestureActiveChange(false)
            }
        }
    }
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().semantics {
            contentDescription = if (controlsVisible) "播放画面，控制已显示" else "播放画面，控制已隐藏"
            role = Role.Button
            onClick(if (controlsVisible) "隐藏播放控制" else "显示播放控制") {
                toggleControls()
                true
            }
        }.pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                var activeZoom = false
                var workingZoom = latestZoomState
                var previousCluster: PointerClusterMetrics? = null
                var previousIds: Set<Long> = emptySet()
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.filter { it.pressed }
                        if (!activeZoom) {
                            if (pressed.isEmpty()) break
                            if (pressed.size >= 3) {
                                activeZoom = true
                                zooming = true
                                stopSpeedBoost()
                                zoomGestureActiveChange(true)
                                workingZoom = latestZoomState
                                val xs = FloatArray(pressed.size) { pressed[it].position.x }
                                val ys = FloatArray(pressed.size) { pressed[it].position.y }
                                previousCluster = computePointerCluster(xs, ys)
                                previousIds = pressed.mapTo(HashSet(pressed.size)) { it.id.value }
                                event.changes.forEach { it.consume() }
                            }
                            continue
                        }
                        event.changes.forEach { it.consume() }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 3) {
                            val xs = FloatArray(pressed.size) { pressed[it].position.x }
                            val ys = FloatArray(pressed.size) { pressed[it].position.y }
                            val currentCluster = computePointerCluster(xs, ys)
                            val currentIds = pressed.mapTo(HashSet(pressed.size)) { it.id.value }
                            val prev = previousCluster
                            if (prev != null && currentCluster != null && currentIds == previousIds) {
                                val nextZoom = applyThreeFingerZoomStep(
                                    current = workingZoom,
                                    previous = prev,
                                    next = currentCluster,
                                    containerWidthPx = size.width.toFloat(),
                                    containerHeightPx = size.height.toFloat(),
                                )
                                if (nextZoom != workingZoom) {
                                    workingZoom = nextZoom
                                    zoomStateChange(nextZoom)
                                }
                            }
                            previousCluster = currentCluster
                            previousIds = currentIds
                        } else {
                            previousCluster = null
                            previousIds = emptySet()
                        }
                    }
                } finally {
                    if (activeZoom) {
                        val settled = settleZoomOnGestureEnd(workingZoom)
                        if (settled != workingZoom) {
                            zoomStateChange(settled)
                        }
                        zooming = false
                        zoomGestureActiveChange(false)
                    }
                }
            }
        }.pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                if (zooming) return@awaitEachGesture
                when (awaitReleaseOrCancelBefore(down, LONG_PRESS_SPEED_TIMEOUT_MS)) {
                    PressOutcome.TIMEOUT -> if (!zooming) holdSpeedBoostUntilRelease()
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
                        if (zooming) return@awaitEachGesture
                        if (secondDown == null) {
                            toggleControls()
                        } else {
                            when (awaitReleaseOrCancelBefore(secondDown, LONG_PRESS_SPEED_TIMEOUT_MS)) {
                                PressOutcome.UP -> if (!zooming) {
                                    if (enabled) togglePlayback() else toggleControls()
                                }
                                PressOutcome.TIMEOUT -> if (!zooming) holdSpeedBoostUntilRelease()
                                PressOutcome.CANCELLED -> Unit
                            }
                        }
                    }
                }
            }
        }.pointerInput(enabled) {
            if (!enabled) return@pointerInput
            val horizontalEdge = 24.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (speedBoosting || zooming) return@awaitEachGesture
                val canHorizontalSeek = latestSeekable &&
                    latestDurationMs > 0L &&
                    down.position.x in horizontalEdge..(size.width - horizontalEdge) &&
                    down.position.y <= size.height - horizontalEdge
                val canVerticalSwipeUp = latestVerticalSwipeUpEnabled
                if (!canHorizontalSeek && !canVerticalSwipeUp) return@awaitEachGesture

                var axis: DragAxis? = null
                var initialDy = 0f
                val start = awaitTouchSlopOrCancellation(down.id) { change, _ ->
                    if (speedBoosting || zooming) return@awaitTouchSlopOrCancellation
                    val offset = change.position - down.position
                    val detected = classifyPlayerDragGesture(
                        dx = offset.x,
                        dy = offset.y,
                        allowHorizontalSeek = canHorizontalSeek,
                        allowVerticalSwipeUp = canVerticalSwipeUp,
                    )
                    if (detected != null) {
                        axis = detected
                        initialDy = offset.y
                        change.consume()
                    }
                } ?: return@awaitEachGesture
                if (speedBoosting || zooming) return@awaitEachGesture

                when (axis) {
                    DragAxis.Horizontal -> {
                        val dur = latestDurationMs
                        if (dur <= 0L) return@awaitEachGesture
                        val origin = position
                        var offset = start.position - down.position
                        fun updatePreview() {
                            val target = dragPosition(origin, dur, offset.x / size.width)
                            feedbackMs = target
                            preview(target)
                        }
                        dragging = true
                        try {
                            updatePreview()
                            val finished = drag(start.id) { change ->
                                if (zooming) return@drag
                                offset = change.position - down.position
                                change.consume()
                                updatePreview()
                            }
                            if (finished && !zooming) seek(feedbackMs)
                        } finally {
                            preview(null)
                            dragging = false
                        }
                    }
                    DragAxis.Vertical -> {
                        verticalSwiping = true
                        try {
                            trackVerticalSwipeUpDrag(
                                down = down,
                                start = start,
                                initialDy = initialDy,
                                shouldAbort = { zooming },
                                onStart = { latestOnVerticalSwipeUpStart() },
                                onDelta = { latestOnVerticalSwipeUpDelta(it) },
                                onEnd = { latestOnVerticalSwipeUpEnd(it) },
                                onCancel = { latestOnVerticalSwipeUpCancel() },
                            )
                        } finally {
                            verticalSwiping = false
                        }
                    }
                    null -> Unit
                }
            }
        })
        Box(
            Modifier
                .fillMaxSize()
                .then(badgeInsetsModifier),
        ) {
            Box(
                Modifier.align(Alignment.TopCenter).fillMaxWidth(0.62f).fillMaxHeight(0.24f)
                    .clipToBounds().padding(top = 6.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                AnimatedVisibility(speedBoosting && !zooming, enter = fadeIn(tween(35)), exit = fadeOut(tween(30))) {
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
}
