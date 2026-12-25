package com.smdaf.app.feature.video.player.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.ui.designsystem.SmdafIcons

private fun Modifier.portraitSwipeUpGesture(
    enabled: Boolean,
    onStart: () -> Unit,
    onDelta: (Float) -> Unit,
    onEnd: (Float) -> Unit,
    onCancel: () -> Unit,
): Modifier = if (!enabled) {
    this
} else {
    this.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var axis: DragAxis? = null
            var initialDy = 0f
            val start = awaitTouchSlopOrCancellation(down.id) { change, _ ->
                val offset = change.position - down.position
                val detected = classifyPlayerDragGesture(
                    dx = offset.x,
                    dy = offset.y,
                    allowHorizontalSeek = false,
                    allowVerticalSwipeUp = true,
                )
                if (detected == DragAxis.Vertical) {
                    axis = detected
                    initialDy = offset.y
                    change.consume()
                }
            } ?: return@awaitEachGesture
            if (axis != DragAxis.Vertical) return@awaitEachGesture
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            tracker.addPosition(start.uptimeMillis, start.position)
            var settled = false
            try {
                onStart()
                if (initialDy != 0f) onDelta(initialDy)
                val finished = verticalDrag(start.id) { change ->
                    val dy = change.positionChange().y
                    tracker.addPosition(change.uptimeMillis, change.position)
                    change.consume()
                    if (dy != 0f) onDelta(dy)
                }
                settled = true
                if (finished) onEnd(tracker.calculateVelocity().y) else onCancel()
            } finally {
                if (!settled) onCancel()
            }
        }
    }
}

/** 播前稳态封面与首帧加载覆盖层：单击除顶部操作键外的任意区域直接起播。 */
@Composable
internal fun PlayerCoverOverlay(
    showPlayIcon: Boolean,
    fullscreen: Boolean,
    minimizeOnBack: Boolean,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onOpenPlaybackQueue: () -> Unit,
    onOpenPlayerSettings: () -> Unit,
    modifier: Modifier = Modifier,
    controlsInsetsModifier: Modifier = Modifier,
    fullscreenPortrait: Boolean = false,
    portraitTheaterLandscapeVideo: Boolean = false,
    videoTitle: String = "",
    suppressOverlay: Boolean = false,
    verticalSwipeUpEnabled: Boolean = false,
    onVerticalSwipeUpStart: () -> Unit = {},
    onVerticalSwipeUpDelta: (Float) -> Unit = {},
    onVerticalSwipeUpEnd: (Float) -> Unit = {},
    onVerticalSwipeUpCancel: () -> Unit = {},
) {
    val latestOnStart by rememberUpdatedState(onVerticalSwipeUpStart)
    val latestOnDelta by rememberUpdatedState(onVerticalSwipeUpDelta)
    val latestOnEnd by rememberUpdatedState(onVerticalSwipeUpEnd)
    val latestOnCancel by rememberUpdatedState(onVerticalSwipeUpCancel)
    BoxWithConstraints(
        modifier = modifier
            .portraitSwipeUpGesture(
                enabled = verticalSwipeUpEnabled,
                onStart = { latestOnStart() },
                onDelta = { latestOnDelta(it) },
                onEnd = { latestOnEnd(it) },
                onCancel = { latestOnCancel() },
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { if (!suppressOverlay) onPlay() },
            ),
    ) {
        if (!suppressOverlay) {
            val topActionButtonSize = if (fullscreen) 46.dp else 44.dp
            val topActionIconSize = if (fullscreen) 24.dp else 22.dp
            val topActionGap = if (fullscreen) 8.dp else 6.dp
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .then(controlsInsetsModifier)
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Black.copy(alpha = 0.45f),
                                0.65f to Color.Black.copy(alpha = 0.12f),
                                1.0f to Color.Transparent,
                            ),
                        ),
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .padding(start = 4.dp, end = if (fullscreen) 10.dp else 8.dp, top = 0.dp, bottom = 2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerBackButton(
                        onBack = onBack,
                        minimize = !fullscreen && minimizeOnBack,
                        fullscreen = fullscreen,
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(
                        onClick = onOpenPlaybackQueue,
                        modifier = Modifier.size(topActionButtonSize),
                    ) {
                        Icon(
                            imageVector = SmdafIcons.ListVideo,
                            contentDescription = "播放队列",
                            tint = Color.White,
                            modifier = Modifier.size(topActionIconSize),
                        )
                    }
                    Spacer(Modifier.width(topActionGap))
                    IconButton(
                        onClick = onOpenPlayerSettings,
                        modifier = Modifier.size(topActionButtonSize),
                    ) {
                        Icon(
                            imageVector = SmdafIcons.Settings,
                            contentDescription = "播放器设置",
                            tint = Color.White,
                            modifier = Modifier.size(topActionIconSize),
                        )
                    }
                }
                if (fullscreen && fullscreenPortrait && videoTitle.isNotBlank()) {
                    Text(
                        text = videoTitle,
                        color = Color.White,
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 8.dp, top = 2.dp, bottom = 6.dp),
                    )
                }
            }

            val playIconModifier = if (portraitTheaterLandscapeVideo) {
                Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (maxHeight * PORTRAIT_THEATER_CENTER_Y_FRACTION - 28.dp).coerceAtLeast(64.dp))
            } else {
                Modifier.align(Alignment.Center)
            }
            AnimatedVisibility(
                visible = showPlayIcon,
                enter = fadeIn(tween(140)),
                exit = fadeOut(tween(140)),
                modifier = playIconModifier,
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.56f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = SmdafIcons.Play,
                        contentDescription = "播放视频",
                        tint = Color.White,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun PlayerErrorOverlay(
    message: String?,
    onBack: () -> Unit,
    onRetry: (() -> Unit)?,
    fullscreen: Boolean,
    minimizeOnBack: Boolean,
    modifier: Modifier = Modifier,
    controlsInsetsModifier: Modifier = Modifier,
    verticalSwipeUpEnabled: Boolean = false,
    onVerticalSwipeUpStart: () -> Unit = {},
    onVerticalSwipeUpDelta: (Float) -> Unit = {},
    onVerticalSwipeUpEnd: (Float) -> Unit = {},
    onVerticalSwipeUpCancel: () -> Unit = {},
) {
    val latestOnStart by rememberUpdatedState(onVerticalSwipeUpStart)
    val latestOnDelta by rememberUpdatedState(onVerticalSwipeUpDelta)
    val latestOnEnd by rememberUpdatedState(onVerticalSwipeUpEnd)
    val latestOnCancel by rememberUpdatedState(onVerticalSwipeUpCancel)
    Box(
        modifier = modifier.portraitSwipeUpGesture(
            enabled = verticalSwipeUpEnabled,
            onStart = { latestOnStart() },
            onDelta = { latestOnDelta(it) },
            onEnd = { latestOnEnd(it) },
            onCancel = { latestOnCancel() },
        ),
    ) {
        PlayerBackButton(
            onBack = onBack,
            minimize = !fullscreen && minimizeOnBack,
            fullscreen = fullscreen,
            modifier = Modifier.align(Alignment.TopStart).then(controlsInsetsModifier).padding(4.dp),
        )
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            message?.let { text ->
                Text(text, color = Color.White, style = MaterialTheme.typography.bodySmall)
            }
            onRetry?.let { retry ->
                TextButton(onClick = retry) { Text("重试播放", color = Color.White) }
            }
        }
    }
}
