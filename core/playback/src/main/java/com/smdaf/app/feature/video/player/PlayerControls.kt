package com.smdaf.app.feature.video.player

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.smdaf.app.core.playback.R
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.theme.SmdafTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

@Composable
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun PlayerControls(
    player: ExoPlayer,
    fullscreen: Boolean,
    fullscreenPortrait: Boolean = false,
    onToggleFullscreen: () -> Unit,
    failed: Boolean,
    onBack: () -> Unit,
    onSetSpeed: (Float) -> Unit = player::setPlaybackSpeed,
    onSpeedBoostChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    minimizeOnBack: Boolean = false,
    panelVisible: Boolean = false,
    onOpenPlaybackQueue: () -> Unit = {},
    onOpenPlayerSettings: () -> Unit = {},
) {
    var playback by remember(player) { mutableStateOf(player.snapshot()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    DisposableEffect(view, playback.playWhenReady, playback.ended, failed) {
        val previous = view.keepScreenOn
        view.keepScreenOn = playback.playWhenReady && !playback.ended && !failed
        onDispose { view.keepScreenOn = previous }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                playback = player.snapshot()
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(player, lifecycleOwner, playback.isPlaying, playback.buffering) {
        if (!playback.isPlaying && !playback.buffering) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                playback = player.snapshot()
                delay(250)
            }
        }
    }
    key(player) {
        PlayerControlsContent(
            playback = playback,
            fullscreen = fullscreen,
            fullscreenPortrait = fullscreenPortrait,
            onToggleFullscreen = onToggleFullscreen,
            failed = failed,
            onBack = onBack,
            minimizeOnBack = minimizeOnBack,
            panelVisible = panelVisible,
            onOpenPlaybackQueue = onOpenPlaybackQueue,
            onOpenPlayerSettings = onOpenPlayerSettings,
            onTogglePlayback = {
                if (playback.ended) {
                    player.seekTo(0)
                    player.play()
                } else if (playback.playWhenReady) {
                    player.pause()
                } else {
                    player.play()
                }
            },
            onSeek = { target ->
                player.seekTo(target)
                playback = player.snapshot()
            },
            onSetSpeed = onSetSpeed,
            onSpeedBoostChange = onSpeedBoostChange,
            modifier = modifier,
        )
    }
}

@Composable
private fun PlayerControlsContent(
    playback: PlaybackSnapshot,
    failed: Boolean,
    onBack: () -> Unit,
    onTogglePlayback: () -> Unit,
    onSeek: (Long) -> Unit,
    onSetSpeed: (Float) -> Unit,
    modifier: Modifier = Modifier,
    fullscreen: Boolean = false,
    fullscreenPortrait: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    minimizeOnBack: Boolean = false,
    panelVisible: Boolean = false,
    onOpenPlaybackQueue: () -> Unit = {},
    onOpenPlayerSettings: () -> Unit = {},
    onSpeedBoostChange: (Boolean) -> Unit = {},
) {
    var controls by remember { mutableStateOf(PlayerControlsState()) }
    var speedMenuExpanded by remember { mutableStateOf(false) }
    var speedBoosting by remember { mutableStateOf(false) }
    var pillTimeMs by remember { mutableLongStateOf(0L) }
    var pillProgress by remember { mutableFloatStateOf(0f) }
    var pillVisible by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val accent = if (colors.background.luminance() < 0.5f) colors.primary else colors.primaryContainer
    val hideTimeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = 3_000,
        containsIcons = true,
        containsText = true,
        containsControls = true,
    ) ?: 3_000L

    LaunchedEffect(fullscreen, panelVisible) {
        if (fullscreen && panelVisible) {
            speedMenuExpanded = false
            controls = controls.copy(visible = false)
        }
    }
    LaunchedEffect(playback.playWhenReady, playback.ended) {
        if (!playback.playWhenReady || playback.ended) controls = controls.show()
    }
    LaunchedEffect(
        controls.visible,
        controls.interactionId,
        playback.isPlaying,
        speedMenuExpanded,
        hideTimeout,
    ) {
        if (controls.visible && playback.isPlaying && !speedMenuExpanded) {
            delay(hideTimeout)
            controls = controls.hideAfterTimeout(playback.isPlaying)
        }
    }
    LaunchedEffect(controls.seekPositionMs, playback.durationMs, speedBoosting) {
        val preview = controls.seekPositionMs
        when {
            speedBoosting -> pillVisible = false
            preview != null -> {
                pillTimeMs = preview
                pillProgress = if (playback.durationMs > 0L) {
                    (preview.toFloat() / playback.durationMs).coerceIn(0f, 1f)
                } else {
                    0f
                }
                pillVisible = true
            }
            pillVisible -> {
                delay(260)
                pillVisible = false
            }
        }
    }

    val positionMs = controls.seekPositionMs ?: playback.positionMs
    val progress = if (playback.durationMs > 0) {
        (positionMs.toFloat() / playback.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    val buffered = if (playback.durationMs > 0) {
        (playback.bufferedMs.toFloat() / playback.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }

    val hideForSidebar = fullscreen && panelVisible
    BoxWithConstraints(modifier) {
        val pillTopOffsetPx = (constraints.maxHeight * seekPillTopFraction(fullscreen, fullscreenPortrait)).roundToInt()

        PlayerGestures(
            controlsVisible = controls.visible,
            enabled = !failed && !hideForSidebar,
            seekable = playback.seekable,
            canBoostSpeed = !failed && !hideForSidebar && playback.playWhenReady && !playback.ended,
            positionMs = playback.positionMs,
            durationMs = playback.durationMs,
            onControls = { controls = controls.toggle() },
            onPlayback = onTogglePlayback,
            onPreview = { controls = controls.copy(seekPositionMs = it) },
            onSeek = onSeek,
            onSpeedBoostChange = { active ->
                speedBoosting = active
                onSpeedBoostChange(active)
            },
        )
        AnimatedVisibility(
            visible = (controls.visible || failed) && !hideForSidebar,
            enter = fadeIn(tween(160)) + slideInVertically(tween(190)) { -it / 8 },
            exit = fadeOut(tween(130)) + slideOutVertically(tween(150)) { -it / 8 },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Surface(
                color = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent))),
            ) {
                val topActionButtonSize = if (fullscreen) 46.dp else 44.dp
                val topActionIconSize = if (fullscreen) 24.dp else 22.dp
                val topActionGap = if (fullscreen) 8.dp else 6.dp
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = if (fullscreen) 10.dp else 8.dp, top = 2.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerBackButton(
                        onBack = onBack,
                        minimize = !fullscreen && minimizeOnBack,
                        fullscreen = fullscreen,
                    )
                    Spacer(Modifier.weight(1f))
                    if (!failed) {
                        IconButton(
                            onClick = {
                                controls = if (fullscreen) controls.copy(visible = false) else controls.show()
                                onOpenPlaybackQueue()
                            },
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
                            onClick = {
                                controls = if (fullscreen) controls.copy(visible = false) else controls.show()
                                onOpenPlayerSettings()
                            },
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
                }
            }
        }
        AnimatedVisibility(
            visible = controls.visible && !failed && !hideForSidebar,
            enter = fadeIn(tween(160)) + slideInVertically(tween(190)) { it / 8 },
            exit = fadeOut(tween(130)) + slideOutVertically(tween(150)) { it / 8 },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Surface(
                color = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f)))),
            ) {
                if (!fullscreen) {
                    // 缩小态底部控件：上方左侧时间药丸 + 底部单行（微左移播放键 + 居中对齐进度条 + 右侧线形全屏键，去除倍速键）
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 2.dp, end = 4.dp, top = 4.dp, bottom = 3.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(start = 8.dp, bottom = 1.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.50f))
                                .padding(horizontal = 8.dp, vertical = 2.5.dp),
                        ) {
                            Text(
                                text = "${playerTime(positionMs)} / ${playerTime(playback.durationMs)}",
                                color = Color.White,
                                fontSize = 11.sp,
                                lineHeight = 13.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(38.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            IconButton(
                                onClick = {
                                    onTogglePlayback()
                                    controls = controls.show()
                                },
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(
                                    imageVector = if (playback.playWhenReady && !playback.ended) SmdafIcons.Pause else SmdafIcons.Play,
                                    contentDescription = when {
                                        playback.ended -> "重新播放"
                                        playback.playWhenReady -> "暂停"
                                        else -> "播放"
                                    },
                                    tint = Color.White,
                                    modifier = Modifier.size(23.dp),
                                )
                            }
                            PlayerSeekBar(
                                progress = progress,
                                buffered = buffered,
                                positionMs = positionMs,
                                durationMs = playback.durationMs,
                                enabled = playback.seekable && playback.durationMs > 0,
                                accent = accent,
                                idleStrokeDp = 2.dp,
                                activeStrokeDp = 3.dp,
                                idleThumbDp = 4.dp,
                                activeThumbDp = 6.dp,
                                horizontalInsetDp = 4.dp,
                                onTouchDown = { controls = controls.show() },
                                onScrub = { targetMs ->
                                    controls = controls.scrub(targetMs, playback.durationMs)
                                },
                                onScrubFinish = { targetMs ->
                                    onSeek(targetMs)
                                    controls = controls.finishScrubbing()
                                },
                                onScrubCancel = {
                                    controls = controls.finishScrubbing()
                                },
                                onTapSeek = { targetMs ->
                                    onSeek(targetMs)
                                    controls = controls.show()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(24.dp),
                            )
                            IconButton(
                                onClick = {
                                    onToggleFullscreen()
                                    controls = controls.show()
                                },
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_fullscreen),
                                    contentDescription = "全屏",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                } else {
                    // 全屏态保留既有两段式结构，按键与图标尺寸同缩小态等比仿射放大
                    val buttonRowHeight = 44.dp
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                    ) {
                        PlayerSeekBar(
                            progress = progress,
                            buffered = buffered,
                            positionMs = positionMs,
                            durationMs = playback.durationMs,
                            enabled = playback.seekable && playback.durationMs > 0,
                            accent = accent,
                            idleStrokeDp = 2.5.dp,
                            activeStrokeDp = 4.dp,
                            idleThumbDp = 4.5.dp,
                            activeThumbDp = 6.5.dp,
                            horizontalInsetDp = 8.dp,
                            onTouchDown = { controls = controls.show() },
                            onScrub = { targetMs ->
                                controls = controls.scrub(targetMs, playback.durationMs)
                            },
                            onScrubFinish = { targetMs ->
                                onSeek(targetMs)
                                controls = controls.finishScrubbing()
                            },
                            onScrubCancel = {
                                controls = controls.finishScrubbing()
                            },
                            onTapSeek = { targetMs ->
                                onSeek(targetMs)
                                controls = controls.show()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(24.dp),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(buttonRowHeight),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            IconButton(
                                onClick = {
                                    onTogglePlayback()
                                    controls = controls.show()
                                },
                                modifier = Modifier.size(buttonRowHeight),
                            ) {
                                Icon(
                                    imageVector = if (playback.playWhenReady && !playback.ended) SmdafIcons.Pause else SmdafIcons.Play,
                                    contentDescription = when {
                                        playback.ended -> "重新播放"
                                        playback.playWhenReady -> "暂停"
                                        else -> "播放"
                                    },
                                    tint = Color.White,
                                    modifier = Modifier.size(25.dp),
                                )
                            }
                            Text(
                                text = "${playerTime(positionMs)} / ${playerTime(playback.durationMs)}",
                                color = Color.White,
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                            )
                            Spacer(Modifier.weight(1f))
                            Box {
                                TextButton(
                                    onClick = {
                                        speedMenuExpanded = true
                                        controls = controls.show()
                                    },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(buttonRowHeight),
                                ) {
                                    Text(
                                        text = "${playback.speed}×",
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        modifier = Modifier.semantics { contentDescription = "播放速度 ${playback.speed} 倍" },
                                    )
                                }
                                DropdownMenu(
                                    expanded = speedMenuExpanded,
                                    onDismissRequest = {
                                        speedMenuExpanded = false
                                        controls = controls.show()
                                    },
                                ) {
                                    PLAYBACK_SPEED_OPTIONS.forEach { speed ->
                                        DropdownMenuItem(
                                            text = { Text("${speed}×") },
                                            onClick = {
                                                onSetSpeed(speed)
                                                speedMenuExpanded = false
                                                controls = controls.show()
                                            },
                                        )
                                    }
                                }
                            }
                            IconButton(
                                onClick = {
                                    onToggleFullscreen()
                                    controls = controls.show()
                                },
                                modifier = Modifier.size(buttonRowHeight),
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_fullscreen_exit),
                                    contentDescription = "退出全屏",
                                    tint = Color.White,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = pillVisible && !failed && !hideForSidebar && !speedBoosting,
            enter = fadeIn(tween(120)) + scaleIn(
                initialScale = 0.90f,
                animationSpec = spring(dampingRatio = 0.72f, stiffness = 540f),
            ),
            exit = fadeOut(tween(170)) + scaleOut(
                targetScale = 0.94f,
                animationSpec = tween(170),
            ),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset { IntOffset(0, pillTopOffsetPx) },
        ) {
            LiquidGlassSeekPill(
                timeText = playerTime(pillTimeMs),
                scrubProgress = pillProgress,
                fullscreen = fullscreen,
            )
        }
        if (!controls.visible && !failed && !fullscreen) {
            PlayerProgress(
                progress = progress,
                buffered = buffered,
                accent = accent,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp),
            )
        }
        if (playback.buffering && playback.playWhenReady && !failed) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).size(24.dp),
                color = Color.White,
                strokeWidth = 2.dp,
            )
        }
    }
}

/**
 * 标准播放器手势进度条：
 * - 单击任意位置：直接跳转到点击坐标对应时间点；
 * - 拖动任意位置（即使触控点不在当前滑块处）：按拖动方向与距离从当前进度等量平移，不先跳变到按压点。
 */
@Composable
private fun PlayerSeekBar(
    progress: Float,
    buffered: Float,
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    accent: Color,
    idleStrokeDp: Dp,
    activeStrokeDp: Dp,
    idleThumbDp: Dp,
    activeThumbDp: Dp,
    horizontalInsetDp: Dp = 0.dp,
    onTouchDown: () -> Unit,
    onScrub: (Long) -> Unit,
    onScrubFinish: (Long) -> Unit,
    onScrubCancel: () -> Unit,
    onTapSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestPositionMs by rememberUpdatedState(positionMs)
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestOnTouchDown by rememberUpdatedState(onTouchDown)
    val latestOnScrub by rememberUpdatedState(onScrub)
    val latestOnScrubFinish by rememberUpdatedState(onScrubFinish)
    val latestOnScrubCancel by rememberUpdatedState(onScrubCancel)
    val latestOnTapSeek by rememberUpdatedState(onTapSeek)
    var dragging by remember { mutableStateOf(false) }

    val strokeDp by animateDpAsState(
        targetValue = if (dragging) activeStrokeDp else idleStrokeDp,
        animationSpec = spring(stiffness = 520f),
        label = "seekbar-stroke",
    )
    val thumbDp by animateDpAsState(
        targetValue = if (dragging) activeThumbDp else idleThumbDp,
        animationSpec = spring(stiffness = 520f),
        label = "seekbar-thumb",
    )

    val totalInsetDp = activeThumbDp + horizontalInsetDp

    Box(
        modifier = modifier
            .progressSemantics(value = progress, valueRange = 0f..1f)
            .semantics {
                contentDescription = "播放进度"
                stateDescription = "${playerTime(positionMs)} / ${playerTime(durationMs)}"
                if (enabled && durationMs > 0L) {
                    setProgress { targetFraction ->
                        val clamped = targetFraction.coerceIn(0f, 1f)
                        latestOnTapSeek((clamped * latestDurationMs).roundToLong())
                        true
                    }
                }
            }
            .pointerInput(enabled, totalInsetDp) {
                if (!enabled) return@pointerInput
                val thumbPadPx = totalInsetDp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val dur = latestDurationMs
                    if (dur <= 0L || size.width <= 0) return@awaitEachGesture
                    latestOnTouchDown()
                    val trackWidth = (size.width.toFloat() - thumbPadPx * 2f).coerceAtLeast(1f)
                    val originFraction = (latestPositionMs.toFloat() / dur).coerceIn(0f, 1f)
                    var initialDeltaX = 0f
                    val dragStart = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                        initialDeltaX = change.position.x - down.position.x
                        change.consume()
                    }
                    if (dragStart == null) {
                        val up = currentEvent.changes.firstOrNull { it.id == down.id }
                        val maxTapDrift = viewConfiguration.touchSlop * 1.5f
                        if (up != null && up.changedToUp() && (up.position - down.position).getDistance() <= maxTapDrift) {
                            up.consume()
                            val tapTargetMs = seekBarTapPositionMs(
                                tapX = down.position.x,
                                widthPx = size.width.toFloat(),
                                thumbRadiusPx = thumbPadPx,
                                durationMs = dur,
                            )
                            latestOnTapSeek(tapTargetMs)
                        }
                        return@awaitEachGesture
                    }
                    var currentFraction = seekBarRelativeDragFraction(originFraction, initialDeltaX, trackWidth)
                    var targetMs = (currentFraction * dur).roundToLong().coerceIn(0L, dur)
                    dragging = true
                    var committed = false
                    try {
                        latestOnScrub(targetMs)
                        val finished = horizontalDrag(dragStart.id) { change ->
                            val dx = change.positionChange().x
                            if (dx != 0f) {
                                change.consume()
                                currentFraction = seekBarRelativeDragFraction(currentFraction, dx, trackWidth)
                                targetMs = (currentFraction * dur).roundToLong().coerceIn(0L, dur)
                                latestOnScrub(targetMs)
                            }
                        }
                        if (finished) {
                            committed = true
                            latestOnScrubFinish(targetMs)
                        }
                    } finally {
                        dragging = false
                        if (!committed) latestOnScrubCancel()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        PlayerProgress(
            progress = progress,
            buffered = buffered,
            accent = accent,
            modifier = Modifier.fillMaxSize(),
            showThumb = true,
            strokeDp = strokeDp,
            thumbRadiusDp = thumbDp,
            trackInsetDp = totalInsetDp,
            dragging = dragging,
        )
    }
}

/** 仿液态玻璃透润动态时间药丸：随拖动进度与微光相位实时呈现折射高光与液面反光。 */
@Composable
private fun LiquidGlassSeekPill(
    timeText: String,
    scrubProgress: Float,
    fullscreen: Boolean,
    modifier: Modifier = Modifier,
) {
    val smoothProgress by animateFloatAsState(
        targetValue = scrubProgress.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
        label = "seek-pill-progress",
    )
    val infinite = rememberInfiniteTransition(label = "liquid-glass-sheen")
    val ambientPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "liquid-glass-phase",
    )
    val horizontalPad = if (fullscreen) 14.dp else 10.dp
    val verticalPad = if (fullscreen) 3.5.dp else 2.dp
    val textSize = if (fullscreen) 14.sp else 11.sp
    val lineHeight = if (fullscreen) 16.sp else 13.sp

    Box(
        modifier = modifier
            .clip(CircleShape)
            .drawWithCache {
                val corner = CornerRadius(size.height / 2f, size.height / 2f)
                val strokeWidthPx = (if (fullscreen) 1.dp else 0.85.dp).toPx()
                val baseBrush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF202832).copy(alpha = 0.44f),
                        Color(0xFF0C1016).copy(alpha = 0.56f),
                    ),
                )
                val meniscusBrush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.White.copy(alpha = 0.24f),
                        0.42f to Color.White.copy(alpha = 0.05f),
                        1.0f to Color.Transparent,
                    ),
                )
                onDrawBehind {
                    drawRoundRect(brush = baseBrush, cornerRadius = corner)

                    val wave = sin(ambientPhase * (2.0 * Math.PI)).toFloat() * 0.5f + 0.5f
                    val focusX = size.width * (0.14f + 0.72f * (smoothProgress * 0.78f + wave * 0.22f))
                    drawRoundRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFFD8ECFF).copy(alpha = 0.20f),
                                Color(0xFF9AC8FF).copy(alpha = 0.06f),
                                Color.Transparent,
                            ),
                            center = Offset(focusX, size.height * 0.18f),
                            radius = (size.width * 0.62f).coerceAtLeast(1f),
                        ),
                        cornerRadius = corner,
                    )

                    val sheenSpan = size.width * 0.42f
                    val sheenX = size.width * (-0.15f + 1.30f * ((smoothProgress * 0.68f + ambientPhase * 0.32f) % 1f))
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = 0.22f),
                                Color.Transparent,
                            ),
                            start = Offset(sheenX - sheenSpan * 0.5f, 0f),
                            end = Offset(sheenX + sheenSpan * 0.5f, size.height),
                        ),
                        cornerRadius = corner,
                    )

                    drawRoundRect(brush = meniscusBrush, cornerRadius = corner)

                    val tiltShift = (smoothProgress - 0.5f) * size.width * 0.28f
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colorStops = arrayOf(
                                0.0f to Color.White.copy(alpha = 0.56f),
                                0.45f to Color.White.copy(alpha = 0.16f),
                                0.85f to Color(0xFFD6EAFF).copy(alpha = 0.26f),
                                1.0f to Color.White.copy(alpha = 0.40f),
                            ),
                            start = Offset(size.width * 0.5f + tiltShift, 0f),
                            end = Offset(size.width * 0.5f - tiltShift, size.height),
                        ),
                        topLeft = Offset(strokeWidthPx / 2f, strokeWidthPx / 2f),
                        size = Size(
                            (size.width - strokeWidthPx).coerceAtLeast(0f),
                            (size.height - strokeWidthPx).coerceAtLeast(0f),
                        ),
                        cornerRadius = corner,
                        style = Stroke(width = strokeWidthPx),
                    )
                }
            }
            .padding(horizontal = horizontalPad, vertical = verticalPad),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = timeText,
            color = Color.White,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            fontSize = textSize,
            lineHeight = lineHeight,
            maxLines = 1,
            style = TextStyle(
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.42f),
                    offset = Offset(0f, 1f),
                    blurRadius = 3f,
                ),
            ),
        )
    }
}

@Composable
internal fun PlayerBackButton(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    minimize: Boolean = false,
    fullscreen: Boolean = false,
) {
    IconButton(
        onClick = onBack,
        modifier = modifier.size(if (fullscreen) 48.dp else 46.dp),
    ) {
        Icon(
            imageVector = if (minimize) SmdafIcons.Minimize else SmdafIcons.Back,
            contentDescription = if (minimize) "收起播放器" else "返回",
            tint = Color.White,
            modifier = Modifier.size(if (fullscreen) 27.dp else 25.dp),
        )
    }
}

@Composable
private fun PlayerProgress(
    progress: Float,
    buffered: Float,
    accent: Color,
    modifier: Modifier,
    showThumb: Boolean = false,
    strokeDp: Dp = 3.dp,
    thumbRadiusDp: Dp = 5.dp,
    trackInsetDp: Dp = thumbRadiusDp,
    dragging: Boolean = false,
) {
    Canvas(modifier) {
        val trackInset = if (showThumb) trackInsetDp.toPx() else 0f
        val thumbRadius = if (showThumb) thumbRadiusDp.toPx() else 0f
        val start = Offset(trackInset, size.height / 2)
        val end = Offset(size.width - trackInset, size.height / 2)
        val trackWidth = (end.x - start.x).coerceAtLeast(0f)
        val strokeWidth = strokeDp.toPx().coerceAtMost(size.height)
        val progressEnd = start.copy(x = start.x + trackWidth * progress)
        drawLine(Color.White.copy(alpha = 0.2f), start, end, strokeWidth, StrokeCap.Round)
        drawLine(Color.White.copy(alpha = 0.4f), start, start.copy(x = start.x + trackWidth * buffered), strokeWidth, StrokeCap.Round)
        drawLine(accent, start, progressEnd, strokeWidth, StrokeCap.Round)
        if (showThumb) {
            if (dragging) {
                drawCircle(Color.White.copy(alpha = 0.24f), thumbRadius * 1.45f, progressEnd)
            }
            drawCircle(accent, thumbRadius, progressEnd)
        }
    }
}

private data class PlaybackSnapshot(
    val positionMs: Long,
    val durationMs: Long,
    val bufferedMs: Long,
    val playWhenReady: Boolean,
    val isPlaying: Boolean,
    val buffering: Boolean,
    val ended: Boolean,
    val seekable: Boolean,
    val speed: Float,
)

private fun Player.snapshot() = PlaybackSnapshot(
    positionMs = currentPosition.coerceAtLeast(0),
    durationMs = duration.coerceAtLeast(0),
    bufferedMs = bufferedPosition.coerceAtLeast(0),
    playWhenReady = playWhenReady,
    isPlaying = isPlaying,
    buffering = playbackState == Player.STATE_BUFFERING,
    ended = playbackState == Player.STATE_ENDED,
    seekable = isCurrentMediaItemSeekable,
    speed = playbackParameters.speed,
)

fun playerTime(positionMs: Long): String {
    val seconds = positionMs / 1_000
    return if (seconds >= 3_600) {
        String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
    }
}

@Preview(name = "FlatPlayerLight", widthDp = 412, heightDp = 232, showBackground = true, backgroundColor = 0xFF202623)
@Composable
private fun FlatPlayerPreview() {
    PlayerControlsPreviewContent(PreviewPlayback, darkTheme = false)
}

@Preview(name = "FlatPlayerDark", widthDp = 412, heightDp = 232, showBackground = true, backgroundColor = 0xFF202623, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun DarkPlayerPreview() {
    PlayerControlsPreviewContent(PreviewPlayback, darkTheme = true)
}

@Preview(name = "FlatPlayerBuffering", widthDp = 412, heightDp = 232, showBackground = true, backgroundColor = 0xFF202623)
@Composable
private fun BufferingPlayerPreview() {
    PlayerControlsPreviewContent(PreviewPlayback.copy(playWhenReady = true, buffering = true))
}

@Composable
private fun PlayerControlsPreviewContent(playback: PlaybackSnapshot, darkTheme: Boolean = false) {
    SmdafTheme(darkTheme = darkTheme) {
        Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color(0xFF202623))) {
                PlayerControlsContent(
                    playback = playback,
                    failed = false,
                    onBack = {},
                    onTogglePlayback = {},
                    onSeek = {},
                    onSetSpeed = {},
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

private val PreviewPlayback = PlaybackSnapshot(
    positionMs = 83_000,
    durationMs = 304_000,
    bufferedMs = 124_000,
    playWhenReady = false,
    isPlaying = false,
    buffering = false,
    ended = false,
    seekable = true,
    speed = 1f,
)
