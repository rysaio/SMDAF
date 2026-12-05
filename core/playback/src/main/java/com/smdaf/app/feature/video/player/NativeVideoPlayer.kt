package com.smdaf.app.feature.video.player

import android.content.pm.ActivityInfo
import android.view.LayoutInflater
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.smdaf.app.core.playback.R
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.ui.applyPlaybackRefreshRate
import com.smdaf.app.ui.applyPreferredHighRefreshRate
import com.smdaf.app.ui.biliFitThumbnailUrl
import com.smdaf.app.ui.components.LocalIsTopRoute
import com.smdaf.app.ui.computeHighResThumbnailSizePx
import com.smdaf.app.ui.designsystem.SmdafIcons
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
@Composable
fun NativeVideoPlayer(
    source: PlaybackSource?,
    revision: Int,
    fallbackMessage: String?,
    onBack: () -> Unit,
    fullscreen: Boolean,
    fullscreenPortrait: Boolean = false,
    onToggleFullscreen: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    videoBvid: String = "",
    coverUrl: String = "",
    coverPlaceholderKey: String = "",
    revealReady: Boolean = true,
    surfaceReady: Boolean = revealReady,
    useTextureSurface: Boolean = false,
    deferPlaybackTakeover: Boolean = false,
    autoPlay: Boolean = false,
    ownsDisplay: Boolean = true,
    blockedByMiniPlayer: Boolean = false,
    onRequestManualTakeover: () -> Unit = {},
    exitFrame: ImageBitmap? = null,
    videoCid: Long = 0L,
    interactive: Boolean = true,
    minimizeOnBack: Boolean = false,
    singleLoop: Boolean = false,
    listLoop: Boolean = false,
    aspectMode: PlayerAspectMode = PlayerAspectMode.FIT,
    defaultPlaybackSpeed: Float = 1f,
    backgroundPlayback: Boolean = false,
    playerVolume: Float = 1f,
    volumeEqualizerEnabled: Boolean = false,
    playStartSignal: Int = 0,
    playerSettingsVisible: Boolean = false,
    onPlayerSettingsVisibleChange: (Boolean) -> Unit = {},
    externalPanelVisible: Boolean = false,
    onOpenPlaybackQueue: () -> Unit = {},
    fullscreenSidebarOverlay: (@Composable BoxScope.() -> Unit)? = null,
    settingsAnchorTopPx: Int? = null,
    playerSettingsCallbacks: PlayerSettingsCallbacks = PlayerSettingsCallbacks(),
    isLoading: Boolean = false,
    onRetry: (() -> Unit)? = null,
    playbackRuntime: PlaybackRuntime? = null,
    activePlayback: ActivePlaybackHost? = null,
    resetPositionKey: Any = Unit,
    onPlaybackEnded: (() -> Unit)? = null,
) {
    val context = LocalContext.current.applicationContext
    val isTopRoute = LocalIsTopRoute.current

    // 生产路径优先复用顶层 ActivePlaybackHost 中的单一 ExoPlayer，消除进播放页首帧构造耗时并支撑 MiniPlayer 不断播
    val ownedSession = if (activePlayback == null) {
        remember(context, playbackRuntime) { PlaybackSession(context, playbackRuntime) }
    } else {
        null
    }
    val session = activePlayback?.obtainSession() ?: checkNotNull(ownedSession)
    val player = session.player

    val hasStartedThis = activePlayback != null &&
        videoBvid.isNotBlank() &&
        activePlayback.hasStartedVideo(videoBvid)
    var playRequested by rememberSaveable(videoBvid, resetPositionKey) {
        mutableStateOf((autoPlay && !blockedByMiniPlayer) || hasStartedThis)
    }

    LaunchedEffect(autoPlay, hasStartedThis, blockedByMiniPlayer, resetPositionKey) {
        if (blockedByMiniPlayer && !hasStartedThis) {
            playRequested = false
        } else if ((autoPlay && !blockedByMiniPlayer) || hasStartedThis) {
            playRequested = true
        }
    }

    if (ownedSession != null) {
        val latestOnEnded by rememberUpdatedState(onPlaybackEnded)
        DisposableEffect(ownedSession, isTopRoute) {
            if (isTopRoute) ownedSession.onPlaybackEnded = { latestOnEnded?.invoke() }
            onDispose { ownedSession.onPlaybackEnded = null }
        }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(ownedSession) { onDispose(ownedSession::release) }
        LaunchedEffect(ownedSession, isTopRoute) {
            if (!isTopRoute) ownedSession.pauseForCover()
        }
        DisposableEffect(ownedSession, lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_STOP -> ownedSession.background()
                    Lifecycle.Event.ON_START -> ownedSession.foreground()
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
    }

    val canControlSession = isTopRoute && !blockedByMiniPlayer && !deferPlaybackTakeover
    LaunchedEffect(session, singleLoop, listLoop, canControlSession) {
        if (canControlSession && activePlayback == null) {
            session.setLoopMode(singleLoop = singleLoop, listLoop = listLoop)
        }
    }
    LaunchedEffect(session, playerVolume, volumeEqualizerEnabled, defaultPlaybackSpeed, canControlSession) {
        if (canControlSession && activePlayback == null) {
            session.setPlayerVolume(playerVolume)
            session.setVolumeEqualizerEnabled(volumeEqualizerEnabled)
            session.setDefaultPlaybackSpeed(defaultPlaybackSpeed, applyImmediately = true)
        }
    }
    LaunchedEffect(session, backgroundPlayback, canControlSession) {
        if (!canControlSession) return@LaunchedEffect
        if (activePlayback != null) {
            activePlayback.setBackgroundPlayback(backgroundPlayback)
        } else {
            session.allowBackgroundPlayback = backgroundPlayback
        }
    }
    DisposableEffect(session, onRetry, canControlSession) {
        if (canControlSession) session.onExpiredUrlRefresh = onRetry
        onDispose {
            if (canControlSession && session.onExpiredUrlRefresh === onRetry) {
                session.onExpiredUrlRefresh = null
            }
        }
    }
    val resumePosition by key(videoBvid, videoCid, isTopRoute) {
        produceState<Long?>(null, activePlayback) {
            if (isTopRoute && (activePlayback == null || videoCid > 0L)) {
                value = activePlayback?.resumePosition(videoBvid, videoCid) ?: 0L
            }
        }
    }
    var loadedLocalVideo by remember(session) { mutableStateOf<Any?>(null) }
    var localRevision by remember(session) { mutableStateOf<Int?>(null) }
    LaunchedEffect(
        session,
        activePlayback,
        videoBvid,
        videoCid,
        source,
        revision,
        resetPositionKey,
        canControlSession,
        playRequested,
        revealReady,
        resumePosition,
    ) {
        val positionMs = resumePosition ?: return@LaunchedEffect
        if (source != null && canControlSession) {
            val effectiveAutoPlay = playRequested && revealReady
            if (activePlayback != null && videoBvid.isNotBlank()) {
                activePlayback.ensureSourceLoaded(
                    bvid = videoBvid,
                    cid = videoCid,
                    resumePositionMs = positionMs,
                    source = source,
                    revision = revision,
                    autoPlay = effectiveAutoPlay,
                )
            } else {
                val sameVideo = loadedLocalVideo == resetPositionKey
                if (sameVideo && localRevision == revision && session.currentSource == source && session.failure == null) {
                    if (effectiveAutoPlay && !session.hasStartedPlayback) {
                        player.play()
                    }
                    return@LaunchedEffect
                }
                if (!sameVideo && loadedLocalVideo != null) session.stopAndReset()
                loadedLocalVideo = resetPositionKey
                localRevision = revision
                session.open(
                    source = source,
                    startPositionMs = if (sameVideo) player.currentPosition else 0L,
                    autoPlay = playOnSourceLoad(sameVideo, player.playWhenReady, effectiveAutoPlay),
                )
            }
        }
    }

    val resizeMode = when (aspectMode) {
        PlayerAspectMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        PlayerAspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        PlayerAspectMode.RATIO_16_9,
        PlayerAspectMode.RATIO_4_3,
        PlayerAspectMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    }
    val effectiveSource = source ?: activePlayback?.currentSourceFor(videoBvid)
    val ownsSource = activePlayback?.ownsSource(videoBvid) ?: (loadedLocalVideo == resetPositionKey)
    val displayPlayer = playRequested && ownsSource && ownsDisplay && !blockedByMiniPlayer && surfaceReady

    // 仅在 SurfaceView 实际播放 HDR / 杜比视界流时动态开启窗口 HDR 色彩模式，SDR 内容保持默认避免压暗界面
    val activity = LocalActivity.current
    val activeDynamicRange = session.activeVideoDynamicRange
    val activeFrameRate = session.activeVideoFrameRate
    DisposableEffect(activity, displayPlayer, useTextureSurface, activeDynamicRange) {
        val window = activity?.window
        if (window != null && displayPlayer && !useTextureSurface && activeDynamicRange != VideoDynamicRange.SDR) {
            val config = activity.resources.configuration
            val desiredMode = when {
                config.isScreenHdr -> ActivityInfo.COLOR_MODE_HDR
                config.isScreenWideColorGamut -> ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
                else -> ActivityInfo.COLOR_MODE_DEFAULT
            }
            if (window.colorMode != desiredMode) {
                window.colorMode = desiredMode
            }
        } else if (window != null && window.colorMode != ActivityInfo.COLOR_MODE_DEFAULT) {
            window.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
        }
        onDispose {
            val w = activity?.window ?: return@onDispose
            if (w.colorMode != ActivityInfo.COLOR_MODE_DEFAULT) {
                w.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
            }
        }
    }
    DisposableEffect(activity, displayPlayer, activeFrameRate) {
        if (activity != null && displayPlayer && activeFrameRate >= 48f) {
            activity.applyPlaybackRefreshRate(activeFrameRate)
        }
        onDispose {
            activity?.applyPreferredHighRefreshRate()
        }
    }
    val hasError = (ownsSource && session.failure != null) || (effectiveSource == null && !isLoading && !fallbackMessage.isNullOrBlank())
    val startPlayback: () -> Unit = {
        if (blockedByMiniPlayer) {
            onRequestManualTakeover()
        }
        playRequested = true
        if (activePlayback?.ownsSource(videoBvid) ?: ownsSource) {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.play()
        }
    }
    val latestStartPlayback by rememberUpdatedState(startPlayback)
    var lastHandledPlayStartSignal by remember(videoBvid, resetPositionKey) { mutableIntStateOf(playStartSignal) }
    LaunchedEffect(playStartSignal, videoBvid, resetPositionKey) {
        if (playStartSignal != lastHandledPlayStartSignal) {
            lastHandledPlayStartSignal = playStartSignal
            if (!playRequested && !hasStartedThis) {
                latestStartPlayback()
            }
        }
    }

    Box(modifier.background(Color.Black)) {
        val safeControls = if (fullscreen) Modifier.windowInsetsPadding(
            WindowInsets.displayCutout.union(WindowInsets.navigationBars),
        ) else Modifier

        if (exitFrame != null || displayPlayer) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                val fixedRatio = when (aspectMode) {
                    PlayerAspectMode.RATIO_16_9 -> 16f / 9f
                    PlayerAspectMode.RATIO_4_3 -> 4f / 3f
                    else -> null
                }
                val playerFrameModifier = if (fixedRatio != null && maxWidth > 0.dp && maxHeight > 0.dp) {
                    val containerRatio = maxWidth.value / maxHeight.value
                    if (containerRatio > fixedRatio) {
                        Modifier.size(width = maxHeight * fixedRatio, height = maxHeight)
                    } else {
                        Modifier.size(width = maxWidth, height = maxWidth / fixedRatio)
                    }
                } else {
                    Modifier.fillMaxSize()
                }

                if (exitFrame != null) {
                    val contentScale = when (resizeMode) {
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> ContentScale.Crop
                        AspectRatioFrameLayout.RESIZE_MODE_FILL -> ContentScale.FillBounds
                        else -> ContentScale.Fit
                    }
                    Image(exitFrame, null, modifier = playerFrameModifier, contentScale = contentScale)
                } else if (activePlayback != null) {
                    activePlayback.RenderPlayerSurface(
                        modifier = playerFrameModifier,
                        resizeMode = resizeMode,
                        useTextureView = useTextureSurface,
                    )
                } else {
                    val layoutId = if (useTextureSurface) {
                        R.layout.view_exo_texture_player
                    } else {
                        R.layout.view_exo_surface_player
                    }
                    key(layoutId) {
                        AndroidView(
                            factory = { ctx ->
                                val inflated = LayoutInflater.from(ctx)
                                    .inflate(layoutId, null, false) as PlayerView
                                inflated.apply {
                                    useController = false
                                    artworkDisplayMode = PlayerView.ARTWORK_DISPLAY_MODE_OFF
                                    setKeepContentOnPlayerReset(false)
                                    this.resizeMode = resizeMode
                                    this.player = player
                                }
                            },
                            update = { view ->
                                if (view.resizeMode != resizeMode) view.resizeMode = resizeMode
                            },
                            onRelease = { it.player = null },
                            modifier = playerFrameModifier,
                        )
                    }
                }
            }
        }

        val coverRevealAlpha by animateFloatAsState(
            targetValue = if (revealReady) 1f else 0f,
            animationSpec = tween(durationMillis = 160),
            label = "player-cover-reveal",
        )

        if (!playRequested && exitFrame == null) {
            val density = LocalDensity.current
            val containerWidthPx = LocalWindowInfo.current.containerSize.width
                .coerceAtLeast(with(density) { 360.dp.toPx() }.roundToInt())
            val resolvedCoverUrl = remember(coverUrl, coverPlaceholderKey, containerWidthPx) {
                when {
                    coverUrl.isBlank() -> ""
                    coverPlaceholderKey.startsWith(coverUrl) && coverPlaceholderKey.endsWith(".webp") ->
                        coverPlaceholderKey
                    else -> {
                        val (w, _) = computeHighResThumbnailSizePx(
                            widthPx = containerWidthPx,
                            heightPx = (containerWidthPx * 9f / 16f).roundToInt(),
                            resolutionMultiplier = 1.15f,
                            minEdgePx = 720,
                        )
                        biliFitThumbnailUrl(coverUrl, w)
                    }
                }
            }
            val coverRequest = remember(context, resolvedCoverUrl, coverPlaceholderKey) {
                ImageRequest.Builder(context).data(resolvedCoverUrl)
                    .apply {
                        if (coverPlaceholderKey.isNotBlank()) placeholderMemoryCacheKey(coverPlaceholderKey)
                        crossfade(false)
                    }.build()
            }
            // 展开期间先挂载加载封面但不显示，待画布位置到位后直接自黑底显现
            AsyncImage(
                model = coverRequest,
                contentDescription = "视频封面",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = coverRevealAlpha }
                    .background(Color.Black),
            )
        }
        val showVideoControls = shouldShowPlayerControls(
            displayPlayer = displayPlayer,
            hasRenderedFirstFrame = session.hasRenderedFirstFrame,
            hasSource = effectiveSource != null,
            isTransitioningMediaItem = session.isTransitioningMediaItem,
            playWhenReady = player.playWhenReady,
        )
        val fallbackQualityLabel = when (effectiveSource) {
            is PlaybackSource.Dash -> "自动"
            is PlaybackSource.Progressive -> effectiveSource.qualityLabel
            null -> "自动"
        }

        if (interactive && revealReady) {
            when {
                hasError -> PlayerErrorOverlay(
                    message = if (effectiveSource == null) fallbackMessage else session.failure,
                    onBack = onBack,
                    onRetry = onRetry,
                    fullscreen = fullscreen,
                    minimizeOnBack = minimizeOnBack,
                    modifier = Modifier.fillMaxSize().then(safeControls),
                )
                showVideoControls -> PlayerControls(
                    player = player,
                    fullscreen = fullscreen,
                    fullscreenPortrait = fullscreenPortrait,
                    onToggleFullscreen = {
                        val size = player.videoSize
                        onToggleFullscreen(size.height > size.width * size.pixelWidthHeightRatio)
                    },
                    failed = false,
                    onBack = onBack,
                    onSetSpeed = session::selectPlaybackSpeed,
                    onSpeedBoostChange = session::setLongPressBoost,
                    minimizeOnBack = minimizeOnBack,
                    panelVisible = playerSettingsVisible || externalPanelVisible,
                    modifier = Modifier.fillMaxSize().then(safeControls),
                    onOpenPlaybackQueue = {
                        onPlayerSettingsVisibleChange(false)
                        onOpenPlaybackQueue()
                    },
                    onOpenPlayerSettings = { onPlayerSettingsVisibleChange(true) },
                )
                else -> PlayerCoverOverlay(
                    showPlayIcon = !playRequested || blockedByMiniPlayer,
                    fullscreen = fullscreen,
                    minimizeOnBack = minimizeOnBack,
                    onBack = onBack,
                    onPlay = startPlayback,
                    onOpenPlaybackQueue = {
                        onPlayerSettingsVisibleChange(false)
                        onOpenPlaybackQueue()
                    },
                    onOpenPlayerSettings = { onPlayerSettingsVisibleChange(true) },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = coverRevealAlpha }
                        .then(safeControls),
                )
            }
        }

        val useSidebarSettings = fullscreen && !fullscreenPortrait
        val useBottomSheetSettings = !useSidebarSettings

        // 仅在横屏全屏态挂载侧边栏，避免普通竖屏播放/加载期订阅 qualities/speed 引起播放器重组
        if (useSidebarSettings && interactive) {
            PlayerSettingsSidebar(
                visible = playerSettingsVisible,
                aspectMode = aspectMode,
                qualities = session.qualities,
                preferredQuality = session.preferredQuality,
                activeQualityLabel = session.currentQualityLabel,
                fallbackQualityLabel = fallbackQualityLabel,
                singleLoop = singleLoop,
                listLoop = listLoop,
                backgroundPlayback = backgroundPlayback,
                onSelectQuality = session::selectQuality,
                callbacks = playerSettingsCallbacks,
                onDismiss = { onPlayerSettingsVisibleChange(false) },
            )
            fullscreenSidebarOverlay?.invoke(this)
        }

        if (useBottomSheetSettings && playerSettingsVisible && interactive) {
            val isPortraitFullscreen = fullscreen && fullscreenPortrait
            PlayerSettingsSheet(
                aspectMode = aspectMode,
                qualities = session.qualities,
                preferredQuality = session.preferredQuality,
                activeQualityLabel = session.currentQualityLabel,
                fallbackQualityLabel = fallbackQualityLabel,
                playbackSpeed = session.playbackSpeed,
                showAspectMode = fullscreen,
                showSpeed = !fullscreen,
                darkSurface = isPortraitFullscreen,
                floating = true,
                singleLoop = singleLoop,
                listLoop = listLoop,
                backgroundPlayback = backgroundPlayback,
                onSelectQuality = session::selectQuality,
                onSelectSpeed = session::selectPlaybackSpeed,
                callbacks = playerSettingsCallbacks,
                onDismiss = { onPlayerSettingsVisibleChange(false) },
                anchorTopPx = if (isPortraitFullscreen) null else settingsAnchorTopPx,
                heightFraction = if (isPortraitFullscreen) 0.5f else null,
            )
        }
    }
}

/** 播前稳态封面覆盖层：单击除进度条/收起键外的任意区域直接起播。 */
@Composable
private fun PlayerCoverOverlay(
    showPlayIcon: Boolean,
    fullscreen: Boolean,
    minimizeOnBack: Boolean,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onOpenPlaybackQueue: () -> Unit,
    onOpenPlayerSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onPlay,
        ),
    ) {
        val topActionButtonSize = if (fullscreen) 46.dp else 44.dp
        val topActionIconSize = if (fullscreen) 24.dp else 22.dp
        val topActionGap = if (fullscreen) 8.dp else 6.dp
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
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

        AnimatedVisibility(
            visible = showPlayIcon,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.Center),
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

        if (!fullscreen) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(22.dp)
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Transparent,
                                0.40f to Color.Transparent,
                                1.0f to Color.Black.copy(alpha = 0.44f),
                            ),
                        ),
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .padding(horizontal = 16.dp, vertical = 7.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.28f)),
                )
            }
        }
    }
}

@Composable
private fun PlayerErrorOverlay(
    message: String?,
    onBack: () -> Unit,
    onRetry: (() -> Unit)?,
    fullscreen: Boolean,
    minimizeOnBack: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        PlayerBackButton(
            onBack = onBack,
            minimize = !fullscreen && minimizeOnBack,
            fullscreen = fullscreen,
            modifier = Modifier.align(Alignment.TopStart).padding(4.dp),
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
