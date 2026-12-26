package com.smdaf.app.feature.video.player.ui

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.smdaf.app.core.playback.R
import com.smdaf.app.domain.SponsorSegment
import com.smdaf.app.domain.VideoChapter
import com.smdaf.app.feature.video.player.SponsorBlockUiState
import com.smdaf.app.feature.video.player.engine.EnginePlaybackState
import com.smdaf.app.feature.video.player.engine.PlaybackEngine
import com.smdaf.app.feature.video.player.engine.VideoFrameSource
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.theme.SmdafTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.roundToLong

@Composable
internal fun PlayerControls(
    engine: PlaybackEngine,
    engineState: EnginePlaybackState,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    failed: Boolean,
    onBack: () -> Unit,
    onTogglePlayback: () -> Unit,
    onSeek: (Long) -> Unit,
    onRefreshPosition: () -> Unit,
    onSetSpeed: (Float) -> Unit,
    modifier: Modifier = Modifier,
    controlsInsetsModifier: Modifier = Modifier,
    fullscreenPortrait: Boolean = false,
    fullscreenButtonExits: Boolean = fullscreen,
    initialControlsVisible: Boolean = !fullscreen,
    fullscreenExitNonce: Int = 0,
    suppressOverlay: Boolean = false,
    verticalSwipeUpEnabled: Boolean = false,
    onVerticalSwipeUpStart: () -> Unit = {},
    onVerticalSwipeUpDelta: (Float) -> Unit = {},
    onVerticalSwipeUpEnd: (Float) -> Unit = {},
    onVerticalSwipeUpCancel: () -> Unit = {},
    onSpeedBoostChange: (Boolean) -> Unit = {},
    zoomState: PlayerZoomState = PlayerZoomState.Identity,
    onZoomStateChange: (PlayerZoomState) -> Unit = {},
    onResetZoom: () -> Unit = {},
    videoTitle: String = "",
    chapters: List<VideoChapter> = emptyList(),
    sponsorBlockState: SponsorBlockUiState = SponsorBlockUiState(),
    onSkipSponsorSegment: (SponsorSegment) -> Unit = {},
    onDismissSponsorPrompt: (String) -> Unit = {},
    onUndoSponsorSkip: () -> Unit = {},
    onDismissSponsorUndo: () -> Unit = {},
    pageButtonLabel: String? = null,
    onOpenPages: () -> Unit = {},
    minimizeOnBack: Boolean = false,
    panelVisible: Boolean = false,
    onOpenPlaybackQueue: () -> Unit = {},
    onOpenPlayerSettings: () -> Unit = {},
) {
    val playback = engineState.toControlSnapshot()
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    DisposableEffect(view, playback.playWhenReady, playback.ended, failed) {
        val previous = view.keepScreenOn
        view.keepScreenOn = playback.playWhenReady && !playback.ended && !failed
        onDispose { view.keepScreenOn = previous }
    }

    LaunchedEffect(engine, lifecycleOwner, playback.isPlaying, playback.buffering) {
        if (!playback.isPlaying && !playback.buffering) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                onRefreshPosition()
                delay(POSITION_POLL_INTERVAL_MS)
            }
        }
    }
    key(engine) {
        PlayerControlsContent(
            playback = playback,
            frameRateOverlay = { position ->
                if (LocalShowVideoFps.current && engine is VideoFrameSource &&
                    engineState.isPlaying && engineState.hasRenderedFirstFrame && !engineState.isTransitioningMediaItem
                ) {
                    VideoFpsOverlay(engine, engineState.activeVideoFrameRate, engine.currentMediaId, position)
                }
            },
            fullscreen = fullscreen,
            fullscreenPortrait = fullscreenPortrait,
            fullscreenButtonExits = fullscreenButtonExits,
            initialControlsVisible = initialControlsVisible,
            fullscreenExitNonce = fullscreenExitNonce,
            suppressOverlay = suppressOverlay,
            verticalSwipeUpEnabled = verticalSwipeUpEnabled,
            onVerticalSwipeUpStart = onVerticalSwipeUpStart,
            onVerticalSwipeUpDelta = onVerticalSwipeUpDelta,
            onVerticalSwipeUpEnd = onVerticalSwipeUpEnd,
            onVerticalSwipeUpCancel = onVerticalSwipeUpCancel,
            onToggleFullscreen = onToggleFullscreen,
            failed = failed,
            onBack = onBack,
            videoTitle = videoTitle,
            chapters = chapters,
            sponsorBlockState = sponsorBlockState,
            onSkipSponsorSegment = onSkipSponsorSegment,
            onDismissSponsorPrompt = onDismissSponsorPrompt,
            onUndoSponsorSkip = onUndoSponsorSkip,
            onDismissSponsorUndo = onDismissSponsorUndo,
            pageButtonLabel = pageButtonLabel,
            onOpenPages = onOpenPages,
            minimizeOnBack = minimizeOnBack,
            panelVisible = panelVisible,
            onOpenPlaybackQueue = onOpenPlaybackQueue,
            onOpenPlayerSettings = onOpenPlayerSettings,
            onTogglePlayback = onTogglePlayback,
            onSeek = onSeek,
            onRefreshPosition = onRefreshPosition,
            onSetSpeed = onSetSpeed,
            onSpeedBoostChange = onSpeedBoostChange,
            zoomState = zoomState,
            onZoomStateChange = onZoomStateChange,
            onResetZoom = onResetZoom,
            modifier = modifier,
            controlsInsetsModifier = controlsInsetsModifier,
        )
    }
}

@Composable
private fun PlayerControlsContent(
    playback: PlaybackSnapshot,
    frameRateOverlay: @Composable (Modifier) -> Unit = {},
    failed: Boolean,
    onBack: () -> Unit,
    onTogglePlayback: () -> Unit,
    onSeek: (Long) -> Unit,
    onSetSpeed: (Float) -> Unit,
    modifier: Modifier = Modifier,
    controlsInsetsModifier: Modifier = Modifier,
    videoTitle: String = "",
    chapters: List<VideoChapter> = emptyList(),
    sponsorBlockState: SponsorBlockUiState = SponsorBlockUiState(),
    onSkipSponsorSegment: (SponsorSegment) -> Unit = {},
    onDismissSponsorPrompt: (String) -> Unit = {},
    onUndoSponsorSkip: () -> Unit = {},
    onDismissSponsorUndo: () -> Unit = {},
    pageButtonLabel: String? = null,
    onOpenPages: () -> Unit = {},
    onRefreshPosition: () -> Unit = {},
    fullscreen: Boolean = false,
    fullscreenPortrait: Boolean = false,
    fullscreenButtonExits: Boolean = fullscreen,
    initialControlsVisible: Boolean = !fullscreen,
    fullscreenExitNonce: Int = 0,
    suppressOverlay: Boolean = false,
    verticalSwipeUpEnabled: Boolean = false,
    onVerticalSwipeUpStart: () -> Unit = {},
    onVerticalSwipeUpDelta: (Float) -> Unit = {},
    onVerticalSwipeUpEnd: (Float) -> Unit = {},
    onVerticalSwipeUpCancel: () -> Unit = {},
    onToggleFullscreen: () -> Unit = {},
    minimizeOnBack: Boolean = false,
    panelVisible: Boolean = false,
    onOpenPlaybackQueue: () -> Unit = {},
    onOpenPlayerSettings: () -> Unit = {},
    onSpeedBoostChange: (Boolean) -> Unit = {},
    zoomState: PlayerZoomState = PlayerZoomState.Identity,
    onZoomStateChange: (PlayerZoomState) -> Unit = {},
    onResetZoom: () -> Unit = {},
) {
    val configuration = LocalConfiguration.current
    val isConfigLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    var controls by remember { mutableStateOf(PlayerControlsState(visible = initialControlsVisible)) }
    var speedMenuExpanded by remember { mutableStateOf(false) }
    var speedBoosting by remember { mutableStateOf(false) }
    var zooming by remember { mutableStateOf(false) }
    var screenLocked by remember { mutableStateOf(false) }
    var lockHintVisible by remember { mutableStateOf(false) }
    var lockHintInteractionId by remember { mutableIntStateOf(0) }
    var showRemainingTime by remember { mutableStateOf(false) }
    var hideControlsInstantly by remember { mutableStateOf(!initialControlsVisible) }
    var compactProgressReady by remember {
        mutableStateOf(!fullscreen && fullscreenExitNonce == 0 && !isConfigLandscape)
    }
    var lastHandledExitNonce by remember { mutableIntStateOf(fullscreenExitNonce) }
    var lastFullscreen by remember { mutableStateOf(fullscreen) }
    val playbackTracker = remember { PlaybackVisibilityTracker(playback.playWhenReady, playback.ended) }
    var pillTimeMs by remember { mutableLongStateOf(0L) }
    var pillVisible by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    val hideTimeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = 3_000,
        containsIcons = true,
        containsText = true,
        containsControls = true,
    ) ?: 3_000L

    if (controls.visible && hideControlsInstantly) {
        hideControlsInstantly = false
    }

    // 进入/退出全屏或收到退全屏序号变更时立刻隐藏悬浮控件，并在退全屏期间暂缓显示底部小进度条
    if (fullscreen != lastFullscreen) {
        val exited = lastFullscreen && !fullscreen
        lastFullscreen = fullscreen
        speedMenuExpanded = false
        screenLocked = false
        lockHintVisible = false
        hideControlsInstantly = true
        controls = controls.copy(visible = false)
        if (fullscreen || exited) {
            compactProgressReady = false
        }
    }
    if (fullscreenExitNonce != lastHandledExitNonce) {
        lastHandledExitNonce = fullscreenExitNonce
        speedMenuExpanded = false
        screenLocked = false
        lockHintVisible = false
        hideControlsInstantly = true
        controls = controls.copy(visible = false)
        if (!fullscreen) {
            compactProgressReady = false
        }
    }
    LaunchedEffect(fullscreen, failed) {
        if (shouldResetTouchLock(fullscreen, failed)) {
            screenLocked = false
            lockHintVisible = false
        }
    }

    LaunchedEffect(fullscreen, compactProgressReady, isConfigLandscape) {
        if (fullscreen) {
            compactProgressReady = false
        } else if (!compactProgressReady) {
            if (!isConfigLandscape) {
                delay(COMPACT_PROGRESS_REVEAL_DELAY_MS)
                compactProgressReady = true
            } else {
                // 极端分屏/横屏窗口兜底，避免永久不显示
                delay(650L)
                compactProgressReady = true
            }
        }
    }

    LaunchedEffect(fullscreen, panelVisible) {
        if (fullscreen && panelVisible) {
            speedMenuExpanded = false
            controls = controls.copy(visible = false)
        }
    }
    LaunchedEffect(controls.visible) {
        if (controls.visible) onRefreshPosition()
    }
    LaunchedEffect(playback.playWhenReady, playback.ended) {
        val justPaused = playbackTracker.wasPlayWhenReady && !playback.playWhenReady
        val justEnded = !playbackTracker.wasEnded && playback.ended
        playbackTracker.wasPlayWhenReady = playback.playWhenReady
        playbackTracker.wasEnded = playback.ended
        if (justPaused || justEnded) {
            hideControlsInstantly = false
            controls = controls.show()
        }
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
    LaunchedEffect(controls.seekPositionMs, speedBoosting) {
        val preview = controls.seekPositionMs
        when {
            speedBoosting -> pillVisible = false
            preview != null -> {
                pillTimeMs = preview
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

    if (suppressOverlay && (controls.visible || speedMenuExpanded)) {
        speedMenuExpanded = false
        hideControlsInstantly = true
        controls = controls.copy(visible = false)
    }

    val hideForSidebar = fullscreen && panelVisible
    val hideOverlays = hideForSidebar || suppressOverlay
    val portraitFullscreenLayout = shouldUsePortraitFullscreenLayout(fullscreen, fullscreenPortrait)
    val lockActive = isPlayerTouchLockActive(
        fullscreen = fullscreen,
        screenLocked = screenLocked,
        failed = failed,
        hideForSidebar = hideForSidebar,
    )
    BackHandler(enabled = lockActive) {
        lockHintVisible = true
        lockHintInteractionId += 1
    }
    LaunchedEffect(lockActive, lockHintVisible, lockHintInteractionId) {
        if (lockActive && lockHintVisible) {
            delay(LOCK_HINT_AUTO_HIDE_MS)
            lockHintVisible = false
        }
    }
    Box(modifier) {
        // 全屏边缘到边缘手势层（不受 safeControls 裁切，屏幕内任意区域上滑都能顺畅拉回详情页）
        PlayerGestures(
            controlsVisible = controls.visible,
            enabled = !failed && !hideForSidebar && !lockActive,
            seekable = playback.seekable,
            canBoostSpeed = !failed && !hideOverlays && !lockActive && playback.playWhenReady && !playback.ended,
            positionMs = playback.positionMs,
            durationMs = playback.durationMs,
            onControls = {
                if (!suppressOverlay) {
                    hideControlsInstantly = false
                    controls = controls.toggle()
                }
            },
            onPlayback = {
                if (!suppressOverlay) onTogglePlayback()
            },
            onPreview = { controls = controls.copy(seekPositionMs = it) },
            onSeek = onSeek,
            onSpeedBoostChange = { active ->
                speedBoosting = active
                onSpeedBoostChange(active)
            },
            zoomState = zoomState,
            onZoomStateChange = onZoomStateChange,
            onZoomGestureActiveChange = { active ->
                zooming = active
                if (active && controls.visible) {
                    speedMenuExpanded = false
                    controls = controls.copy(visible = false)
                }
            },
            verticalSwipeUpEnabled = verticalSwipeUpEnabled && !failed && !hideForSidebar && !lockActive,
            onVerticalSwipeUpStart = {
                speedMenuExpanded = false
                hideControlsInstantly = true
                controls = controls.copy(visible = false)
                onVerticalSwipeUpStart()
            },
            onVerticalSwipeUpDelta = onVerticalSwipeUpDelta,
            onVerticalSwipeUpEnd = onVerticalSwipeUpEnd,
            onVerticalSwipeUpCancel = onVerticalSwipeUpCancel,
            badgeInsetsModifier = controlsInsetsModifier,
        )
        BoxWithConstraints(Modifier.fillMaxSize().then(controlsInsetsModifier)) {
            val containerHeightPx = constraints.maxHeight
            if (!failed && !hideOverlays) {
                val fpsTop = when {
                    !controls.visible || lockActive -> 10.dp
                    portraitFullscreenLayout && videoTitle.isNotBlank() -> 100.dp
                    else -> 56.dp
                }
                frameRateOverlay(Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = fpsTop))
            }
        if (!hideControlsInstantly || failed) {
            AnimatedVisibility(
                visible = (controls.visible || failed) && !hideOverlays && !lockActive,
                enter = fadeIn(tween(160)) + slideInVertically(tween(190)) { -it / 8 },
                exit = fadeOut(tween(130)) + slideOutVertically(tween(150)) { -it / 8 },
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Surface(
                    color = Color.Transparent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Black.copy(alpha = 0.48f),
                                    0.65f to Color.Black.copy(alpha = 0.14f),
                                    1.0f to Color.Transparent,
                                ),
                            ),
                        ),
                ) {
                    val topActionButtonSize = if (fullscreen) 46.dp else 44.dp
                    val topActionIconSize = if (fullscreen) 24.dp else 22.dp
                    val topActionGap = if (fullscreen) 8.dp else 6.dp
                    if (portraitFullscreenLayout) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp, end = 10.dp, top = 2.dp, bottom = 10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PlayerBackButton(
                                    onBack = {
                                        speedMenuExpanded = false
                                        hideControlsInstantly = true
                                        controls = controls.copy(visible = false)
                                        onBack()
                                    },
                                    minimize = false,
                                    fullscreen = true,
                                )
                                Spacer(Modifier.weight(1f))
                                if (!failed) {
                                    IconButton(
                                        onClick = {
                                            speedMenuExpanded = false
                                            controls = controls.copy(visible = false)
                                            screenLocked = true
                                            lockHintVisible = true
                                            lockHintInteractionId += 1
                                        },
                                        modifier = Modifier.size(topActionButtonSize),
                                    ) {
                                        Icon(
                                            imageVector = SmdafIcons.Lock,
                                            contentDescription = "锁定屏幕",
                                            tint = Color.White,
                                            modifier = Modifier.size(topActionIconSize - 2.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(topActionGap))
                                    IconButton(
                                        onClick = {
                                            controls = controls.copy(visible = false)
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
                                            controls = controls.copy(visible = false)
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
                            if (shouldShowFullscreenTitle(fullscreen, videoTitle)) {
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
                                        .padding(start = 10.dp, end = 8.dp, top = 2.dp),
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp, end = if (fullscreen) 10.dp else 8.dp, top = 0.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PlayerBackButton(
                                onBack = {
                                    if (fullscreen) {
                                        speedMenuExpanded = false
                                        hideControlsInstantly = true
                                        controls = controls.copy(visible = false)
                                    }
                                    onBack()
                                },
                                minimize = !fullscreen && minimizeOnBack,
                                fullscreen = fullscreen,
                            )
                            if (shouldShowFullscreenTitle(fullscreen, videoTitle)) {
                                Text(
                                    text = videoTitle,
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 2.dp, end = 10.dp),
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            if (!failed) {
                                if (fullscreen) {
                                    IconButton(
                                        onClick = {
                                            speedMenuExpanded = false
                                            controls = controls.copy(visible = false)
                                            screenLocked = true
                                            lockHintVisible = true
                                            lockHintInteractionId += 1
                                        },
                                        modifier = Modifier.size(topActionButtonSize),
                                    ) {
                                        Icon(
                                            imageVector = SmdafIcons.Lock,
                                            contentDescription = "锁定屏幕",
                                            tint = Color.White,
                                            modifier = Modifier.size(topActionIconSize - 2.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(topActionGap))
                                }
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
            }
        }
        if (!hideControlsInstantly) {
            AnimatedVisibility(
                visible = controls.visible && !failed && !hideOverlays && !lockActive,
                enter = fadeIn(tween(160)) + slideInVertically(tween(190)) { it / 8 },
                exit = fadeOut(tween(130)) + slideOutVertically(tween(150)) { it / 8 },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
            Surface(
                color = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colorStops = if (fullscreen) {
                                arrayOf(
                                    0.0f to Color.Transparent,
                                    0.32f to Color.Transparent,
                                    0.72f to Color.Black.copy(alpha = 0.28f),
                                    1.0f to Color.Black.copy(alpha = 0.58f),
                                )
                            } else {
                                arrayOf(
                                    0.0f to Color.Transparent,
                                    0.38f to Color.Transparent,
                                    0.74f to Color.Black.copy(alpha = 0.26f),
                                    1.0f to Color.Black.copy(alpha = 0.54f),
                                )
                            },
                        ),
                    ),
            ) {
                if (!fullscreen) {
                    // 缩小态底部控件：上方左侧时间药丸 + 底部单行（微左移播放键 + 居中对齐进度条 + 右侧线形全屏键，去除倍速键）
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 2.dp, end = 4.dp, top = 0.dp, bottom = 1.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(start = 8.dp, bottom = 1.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.50f))
                                .clickable(
                                    onClickLabel = if (showRemainingTime) "切换为已播时间" else "切换为剩余时间",
                                ) {
                                    showRemainingTime = !showRemainingTime
                                    controls = controls.show()
                                }
                                .padding(horizontal = 8.dp, vertical = 2.5.dp),
                        ) {
                            Text(
                                text = formatPlayerTimeLabel(positionMs, playback.durationMs, showRemainingTime),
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
                                .height(42.dp),
                            verticalAlignment = Alignment.CenterVertically,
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
                            Spacer(Modifier.width(8.dp))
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
                                horizontalInsetDp = 2.dp,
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
                                chapters = chapters,
                                sponsorSegments = sponsorBlockState.segments,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(24.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            IconButton(
                                onClick = {
                                    speedMenuExpanded = false
                                    hideControlsInstantly = true
                                    controls = controls.copy(visible = false)
                                    onToggleFullscreen()
                                },
                                modifier = Modifier.size(42.dp),
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_fullscreen),
                                    contentDescription = "全屏",
                                    tint = Color.White,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                    }
                } else if (portraitFullscreenLayout) {
                    // 竖屏全屏 / 竖屏下拉影院态：进度条贴近底部，播放暂停/时间/选集/倍速/全屏键位于进度条上方
                    val buttonRowHeight = 44.dp
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 10.dp),
                    ) {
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
                                text = formatPlayerTimeLabel(positionMs, playback.durationMs, showRemainingTime),
                                color = Color.White,
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(
                                        onClickLabel = if (showRemainingTime) "切换为已播时间" else "切换为剩余时间",
                                    ) {
                                        showRemainingTime = !showRemainingTime
                                        controls = controls.show()
                                    }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                            )
                            val activeChapter = remember(chapters, positionMs) {
                                findChapterAtPosition(chapters, positionMs)
                            }
                            if (activeChapter != null) {
                                Text(
                                    text = "· ${activeChapter.title}",
                                    color = Color.White.copy(alpha = 0.84f),
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 6.dp, end = 4.dp),
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            if (!pageButtonLabel.isNullOrBlank()) {
                                TextButton(
                                    onClick = {
                                        speedMenuExpanded = false
                                        controls = controls.copy(visible = false)
                                        onOpenPages()
                                    },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    modifier = Modifier.height(buttonRowHeight),
                                ) {
                                    Text(
                                        text = pageButtonLabel,
                                        color = Color.White,
                                        fontSize = 13.5.sp,
                                        maxLines = 1,
                                    )
                                }
                            }
                            Box {
                                val speedButtonLabel = formatPlaybackSpeedLabel(playback.speed, normalLabel = null)
                                TextButton(
                                    onClick = {
                                        speedMenuExpanded = true
                                        controls = controls.show()
                                    },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    modifier = Modifier.height(buttonRowHeight),
                                ) {
                                    Text(
                                        text = speedButtonLabel,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        modifier = Modifier.semantics { contentDescription = "播放速度 $speedButtonLabel" },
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
                                            text = { Text(formatPlaybackSpeedLabel(speed)) },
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
                                    speedMenuExpanded = false
                                    hideControlsInstantly = true
                                    controls = controls.copy(visible = false)
                                    onToggleFullscreen()
                                },
                                modifier = Modifier.size(46.dp),
                            ) {
                                Icon(
                                    painterResource(
                                        if (fullscreenButtonExits) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen,
                                    ),
                                    contentDescription = if (fullscreenButtonExits) "退出全屏" else "全屏",
                                    tint = Color.White,
                                    modifier = Modifier.size(25.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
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
                            chapters = chapters,
                            sponsorSegments = sponsorBlockState.segments,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(28.dp),
                        )
                    }
                } else {
                    // 横向全屏态保留既有两段式结构，按键与图标尺寸同缩小态等比仿射放大
                    val buttonRowHeight = 44.dp
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp, end = 8.dp, top = 0.dp, bottom = 2.dp),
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
                            chapters = chapters,
                            sponsorSegments = sponsorBlockState.segments,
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
                                text = formatPlayerTimeLabel(positionMs, playback.durationMs, showRemainingTime),
                                color = Color.White,
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(
                                        onClickLabel = if (showRemainingTime) "切换为已播时间" else "切换为剩余时间",
                                    ) {
                                        showRemainingTime = !showRemainingTime
                                        controls = controls.show()
                                    }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                            )
                            val activeChapter = remember(chapters, positionMs) {
                                findChapterAtPosition(chapters, positionMs)
                            }
                            if (activeChapter != null) {
                                Text(
                                    text = "· ${activeChapter.title}",
                                    color = Color.White.copy(alpha = 0.84f),
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 6.dp, end = 8.dp),
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            if (!pageButtonLabel.isNullOrBlank()) {
                                TextButton(
                                    onClick = {
                                        speedMenuExpanded = false
                                        controls = controls.copy(visible = false)
                                        onOpenPages()
                                    },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(buttonRowHeight),
                                ) {
                                    Text(
                                        text = pageButtonLabel,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                    )
                                }
                            }
                            Box {
                                val speedButtonLabel = formatPlaybackSpeedLabel(playback.speed, normalLabel = null)
                                TextButton(
                                    onClick = {
                                        speedMenuExpanded = true
                                        controls = controls.show()
                                    },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(buttonRowHeight),
                                ) {
                                    Text(
                                        text = speedButtonLabel,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        modifier = Modifier.semantics { contentDescription = "播放速度 $speedButtonLabel" },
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
                                            text = { Text(formatPlaybackSpeedLabel(speed)) },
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
                                    speedMenuExpanded = false
                                    hideControlsInstantly = true
                                    controls = controls.copy(visible = false)
                                    onToggleFullscreen()
                                },
                                modifier = Modifier.size(46.dp),
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_fullscreen_exit),
                                    contentDescription = "退出全屏",
                                    tint = Color.White,
                                    modifier = Modifier.size(25.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        }
        val showResetZoom = !hideControlsInstantly && !lockActive && shouldShowResetZoomButton(
            isZoomed = zoomState.isZoomed,
            controlsVisible = controls.visible,
            failed = failed,
            hideForSidebar = hideOverlays,
            zooming = zooming,
        )
        AnimatedVisibility(
            visible = showResetZoom,
            enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.94f, animationSpec = tween(150)),
            exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.96f, animationSpec = tween(120)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = when {
                    portraitFullscreenLayout -> 96.dp
                    fullscreen -> 84.dp
                    else -> 66.dp
                }),
        ) {
            Surface(
                onClick = {
                    onResetZoom()
                    controls = controls.show()
                },
                shape = RoundedCornerShape(6.dp),
                color = Color.Black.copy(alpha = 0.58f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.78f)),
            ) {
                Text(
                    text = "还原大小",
                    color = Color.White,
                    fontSize = if (fullscreen) 13.5.sp else 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.padding(
                        horizontal = if (fullscreen) 16.dp else 12.dp,
                        vertical = if (fullscreen) 7.dp else 5.dp,
                    ),
                )
            }
        }
        AnimatedVisibility(
            visible = pillVisible && !failed && !hideOverlays && !speedBoosting,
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
                .layout { measurable, itemConstraints ->
                    val placeable = measurable.measure(itemConstraints)
                    val topY = computeSeekPillTopOffsetPx(
                        containerHeightPx = containerHeightPx,
                        pillHeightPx = placeable.height,
                        fullscreen = fullscreen,
                        fullscreenPortrait = fullscreenPortrait,
                    )
                    layout(placeable.width, placeable.height) {
                        placeable.placeRelative(0, topY)
                    }
                },
        ) {
            val previewChapter = remember(chapters, pillTimeMs) {
                findChapterAtPosition(chapters, pillTimeMs)
            }
            LiquidGlassSeekPill(
                timeText = playerTime(pillTimeMs),
                fullscreen = fullscreen,
                chapterTitle = previewChapter?.title,
            )
        }
        if (lockActive) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClickLabel = if (lockHintVisible) "隐藏解锁提示" else "显示解锁提示",
                    ) {
                        lockHintVisible = !lockHintVisible
                        lockHintInteractionId += 1
                    },
            )
            AnimatedVisibility(
                visible = lockHintVisible,
                enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.94f, animationSpec = tween(150)),
                exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.96f, animationSpec = tween(140)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 26.dp),
            ) {
                Surface(
                    onClick = {
                        screenLocked = false
                        lockHintVisible = false
                        hideControlsInstantly = false
                        controls = controls.show()
                    },
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.68f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = SmdafIcons.Unlock,
                            contentDescription = "解锁屏幕",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "屏幕已锁定 · 点按解锁",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        val showSponsorManual = sponsorBlockState.activeManualSegment != null && !failed && !hideOverlays && !lockActive
        val showSponsorUndo = sponsorBlockState.undoPrompt != null && !showSponsorManual && !failed && !hideOverlays && !lockActive
        var lastManualSegment by remember { mutableStateOf(sponsorBlockState.activeManualSegment) }
        var lastUndoPrompt by remember { mutableStateOf(sponsorBlockState.undoPrompt) }
        var lastShownWasManual by remember { mutableStateOf(showSponsorManual) }
        LaunchedEffect(showSponsorManual, showSponsorUndo, sponsorBlockState.activeManualSegment, sponsorBlockState.undoPrompt) {
            if (showSponsorManual) {
                lastManualSegment = sponsorBlockState.activeManualSegment
                lastShownWasManual = true
            } else if (showSponsorUndo) {
                lastUndoPrompt = sponsorBlockState.undoPrompt
                lastShownWasManual = false
            }
        }
        val sponsorPillBottomPad = when {
            controls.visible && portraitFullscreenLayout -> 96.dp
            controls.visible && fullscreen -> 84.dp
            controls.visible -> 64.dp
            fullscreen -> 24.dp
            else -> 14.dp
        }
        AnimatedVisibility(
            visible = showSponsorManual || showSponsorUndo,
            enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.94f, animationSpec = tween(150)),
            exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.96f, animationSpec = tween(140)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = if (fullscreen) 18.dp else 10.dp, bottom = sponsorPillBottomPad),
        ) {
            val renderManual = showSponsorManual || (!showSponsorUndo && lastShownWasManual)
            val manualSegment = sponsorBlockState.activeManualSegment ?: lastManualSegment
            val undoPrompt = sponsorBlockState.undoPrompt ?: lastUndoPrompt
            if (renderManual && manualSegment != null) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.32f)),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "跳过${manualSegment.category.label}",
                            color = Color.White,
                            fontSize = if (fullscreen) 13.sp else 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSkipSponsorSegment(manualSegment) }
                                .padding(horizontal = 2.dp, vertical = 2.dp),
                        )
                        Text(
                            text = "×",
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 15.sp,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { onDismissSponsorPrompt(manualSegment.uuid) }
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
            } else if (undoPrompt != null) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "已跳过${undoPrompt.segment.category.label}",
                            color = Color.White.copy(alpha = 0.90f),
                            fontSize = if (fullscreen) 12.5.sp else 11.5.sp,
                            maxLines = 1,
                        )
                        Text(
                            text = "撤销",
                            color = accent,
                            fontSize = if (fullscreen) 13.sp else 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onUndoSponsorSkip() }
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                        Text(
                            text = "×",
                            color = Color.White.copy(alpha = 0.65f),
                            fontSize = 14.sp,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { onDismissSponsorUndo() }
                                .padding(horizontal = 3.dp),
                        )
                    }
                }
            }
        }
        val showCompactProgress = !suppressOverlay && shouldShowCompactBottomProgress(
            controlsVisible = controls.visible,
            failed = failed,
            fullscreen = fullscreen,
            compactProgressReady = compactProgressReady,
            isConfigLandscape = isConfigLandscape,
            hasRenderedFirstFrame = playback.hasRenderedFirstFrame,
        )
        AnimatedVisibility(
            visible = showCompactProgress,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(80)),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp),
        ) {
            PlayerProgress(
                progress = progress,
                buffered = buffered,
                accent = accent,
                modifier = Modifier.fillMaxSize(),
            )
        }
        }
    }
}

private class PlaybackVisibilityTracker(
    var wasPlayWhenReady: Boolean,
    var wasEnded: Boolean,
)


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
    val hasRenderedFirstFrame: Boolean = true,
)

private fun EnginePlaybackState.toControlSnapshot() = PlaybackSnapshot(
    positionMs = positionMs.coerceAtLeast(0L),
    durationMs = durationMs.coerceAtLeast(0L),
    bufferedMs = bufferedMs.coerceAtLeast(0L),
    playWhenReady = playWhenReady,
    isPlaying = isPlaying,
    buffering = isBuffering,
    ended = isEnded,
    seekable = isSeekable,
    speed = playbackSpeed,
    hasRenderedFirstFrame = hasRenderedFirstFrame,
)

private const val POSITION_POLL_INTERVAL_MS = 100L

fun playerTime(positionMs: Long): String = formatClockTimeMs(positionMs)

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
