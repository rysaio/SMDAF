package com.smdaf.app.feature.video.player

import android.content.pm.ActivityInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.feature.video.player.engine.PlaybackEngine
import com.smdaf.app.feature.video.player.engine.media3.Media3PlaybackEngine
import com.smdaf.app.feature.video.player.engine.mpv.MpvPlaybackEngine
import com.smdaf.app.feature.video.player.engine.playOnSourceLoad
import com.smdaf.app.feature.video.player.engine.shouldShowPlayerControls
import com.smdaf.app.feature.video.player.ui.DetailPlayerStageSlot
import com.smdaf.app.feature.video.player.ui.LocalPlayerSurfaceStage
import com.smdaf.app.feature.video.player.ui.LocalVideoViewportFrameReader
import com.smdaf.app.feature.video.player.ui.PlayerControls
import com.smdaf.app.feature.video.player.ui.PlayerCoverOverlay
import com.smdaf.app.feature.video.player.ui.PlayerErrorOverlay
import com.smdaf.app.feature.video.player.ui.PlayerSettingsCallbacks
import com.smdaf.app.feature.video.player.ui.PlayerSettingsSheet
import com.smdaf.app.feature.video.player.ui.PlayerSettingsSidebar
import com.smdaf.app.ui.theme.LocalAppBrightness
import com.smdaf.app.ui.theme.computeAppDimOverlayAlpha
import com.smdaf.app.ui.applyPlaybackRefreshRate
import com.smdaf.app.ui.applyPreferredHighRefreshRate
import com.smdaf.app.ui.biliFitThumbnailUrl
import com.smdaf.app.ui.components.LocalIsTopRoute
import com.smdaf.app.ui.computeHighResThumbnailSizePx
import kotlin.math.roundToInt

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
    videoCodecPreference: VideoCodecPreference = VideoCodecPreference.AUTO,
    playerEngine: PlayerEngineType = PlayerEngineType.MEDIA3,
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

    // 生产路径优先复用顶层 ActivePlaybackHost 中的当前活跃内核实例，消除进播放页首帧构造耗时并支撑 MiniPlayer 不断播
    val ownedEngine: PlaybackEngine? = if (activePlayback == null) {
        remember(context, playbackRuntime, playerEngine) {
            when (playerEngine) {
                PlayerEngineType.MEDIA3 -> Media3PlaybackEngine(context, playbackRuntime)
                PlayerEngineType.LIBMPV -> MpvPlaybackEngine(context, playbackRuntime)
            }
        }
    } else {
        null
    }
    // 订阅 engineVersion 以便在设置页热切换内核时自动重新绑定新引擎
    val activeEngineVersion = activePlayback?.engineVersion ?: 0
    val engine: PlaybackEngine = remember(activePlayback, activeEngineVersion, ownedEngine) {
        activePlayback?.obtainEngine() ?: checkNotNull(ownedEngine)
    }
    val engineState by engine.state.collectAsStateWithLifecycle()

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

    if (ownedEngine != null) {
        val latestOnEnded by rememberUpdatedState(onPlaybackEnded)
        DisposableEffect(ownedEngine, isTopRoute) {
            if (isTopRoute) ownedEngine.callbacks.onPlaybackEnded = { latestOnEnded?.invoke() }
            onDispose { ownedEngine.callbacks.onPlaybackEnded = null }
        }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(ownedEngine) { onDispose(ownedEngine::release) }
        LaunchedEffect(ownedEngine, isTopRoute) {
            if (!isTopRoute) ownedEngine.pauseForCover()
        }
        DisposableEffect(ownedEngine, lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_STOP -> ownedEngine.background()
                    Lifecycle.Event.ON_START -> ownedEngine.foreground()
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
    }

    val canControlSession = isTopRoute && !blockedByMiniPlayer && !deferPlaybackTakeover
    LaunchedEffect(engine, singleLoop, listLoop, canControlSession) {
        if (canControlSession && activePlayback == null) {
            engine.setLoopMode(singleLoop = singleLoop, listLoop = listLoop)
        }
    }
    LaunchedEffect(
        engine,
        playerVolume,
        volumeEqualizerEnabled,
        defaultPlaybackSpeed,
        videoCodecPreference,
        canControlSession,
    ) {
        if (canControlSession && activePlayback == null) {
            engine.setPlayerVolume(playerVolume)
            engine.setVolumeEqualizerEnabled(volumeEqualizerEnabled)
            engine.setDefaultPlaybackSpeed(defaultPlaybackSpeed, applyImmediately = true)
            engine.setVideoCodecPreference(videoCodecPreference)
        }
    }
    LaunchedEffect(engine, backgroundPlayback, canControlSession) {
        if (!canControlSession) return@LaunchedEffect
        if (activePlayback != null) {
            activePlayback.setBackgroundPlayback(backgroundPlayback)
        } else {
            engine.allowBackgroundPlayback = backgroundPlayback
        }
    }
    DisposableEffect(engine, onRetry, canControlSession) {
        if (canControlSession) engine.callbacks.onExpiredUrlRefresh = onRetry
        onDispose {
            if (canControlSession && engine.callbacks.onExpiredUrlRefresh === onRetry) {
                engine.callbacks.onExpiredUrlRefresh = null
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
    var loadedLocalVideo by remember(engine) { mutableStateOf<Any?>(null) }
    var localRevision by remember(engine) { mutableStateOf<Int?>(null) }
    LaunchedEffect(
        engine,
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
                if (sameVideo && localRevision == revision && engine.currentSource == source && engine.state.value.failure == null) {
                    if (effectiveAutoPlay && !engine.state.value.hasStartedPlayback) {
                        engine.play()
                    }
                    return@LaunchedEffect
                }
                if (!sameVideo && loadedLocalVideo != null) engine.stopAndReset()
                loadedLocalVideo = resetPositionKey
                localRevision = revision
                val startPos = if (sameVideo) engine.refreshPositionSnapshot().positionMs else 0L
                engine.open(
                    source = source,
                    startPositionMs = startPos,
                    autoPlay = playOnSourceLoad(sameVideo, engine.state.value.playWhenReady, effectiveAutoPlay),
                )
            }
        }
    }

    val effectiveSource = source ?: activePlayback?.currentSourceFor(videoBvid)
    val ownsSource = activePlayback?.ownsSource(videoBvid) ?: (loadedLocalVideo == resetPositionKey)
    val displayPlayer = playRequested && ownsSource && ownsDisplay && !blockedByMiniPlayer && surfaceReady

    // 仅在 SurfaceView 实际播放 HDR / 杜比视界流时动态开启窗口 HDR 色彩模式，SDR 内容保持默认避免压暗界面
    val activity = LocalActivity.current
    val activeDynamicRange = engineState.activeVideoDynamicRange
    val activeFrameRate = engineState.activeVideoFrameRate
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
    val hasError = (ownsSource && engineState.failure != null) || (effectiveSource == null && !isLoading && !fallbackMessage.isNullOrBlank())
    val startPlayback: () -> Unit = {
        if (blockedByMiniPlayer) {
            onRequestManualTakeover()
        }
        playRequested = true
        if (activePlayback?.ownsSource(videoBvid) ?: ownsSource) {
            if (engine.state.value.isEnded) engine.seekTo(0L)
            engine.play()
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

    val stage = LocalPlayerSurfaceStage.current
    val readViewportFrame = LocalVideoViewportFrameReader.current
    val useSharedStage = activePlayback != null &&
        stage != null &&
        readViewportFrame != null &&
        displayPlayer &&
        exitFrame == null
    // libmpv 全程使用常驻 TextureView；Media3 在 SDR 与过渡/小窗态也保持同一 TextureView，仅在 HDR/杜比视界稳态/全屏切 SurfaceView
    val effectiveUseTextureSurface = useTextureSurface ||
        engine.engineType == PlayerEngineType.LIBMPV ||
        activeDynamicRange == VideoDynamicRange.SDR
    val appDimAlpha = computeAppDimOverlayAlpha(LocalAppBrightness.current)

    val showVideoControls = shouldShowPlayerControls(
        displayPlayer = displayPlayer,
        hasRenderedFirstFrame = engineState.hasRenderedFirstFrame,
        hasSource = effectiveSource != null,
        isTransitioningMediaItem = engineState.isTransitioningMediaItem,
        playWhenReady = engineState.playWhenReady,
    )
    val fallbackQualityLabel = when (effectiveSource) {
        is PlaybackSource.Dash -> "自动"
        is PlaybackSource.Progressive -> effectiveSource.qualityLabel
        null -> "自动"
    }
    val useSidebarSettings = fullscreen && !fullscreenPortrait
    val useBottomSheetSettings = !useSidebarSettings

    val coverRevealAlpha by animateFloatAsState(
        targetValue = if (revealReady) 1f else 0f,
        animationSpec = tween(durationMillis = 160),
        label = "player-cover-reveal",
    )

    val safeControls = if (fullscreen) Modifier.windowInsetsPadding(
        WindowInsets.displayCutout.union(WindowInsets.navigationBars),
    ) else Modifier

    val renderOverlaysContent: @Composable BoxScope.() -> Unit = {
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

        if (interactive && revealReady) {
            when {
                hasError -> PlayerErrorOverlay(
                    message = if (effectiveSource == null) fallbackMessage else engineState.failure,
                    onBack = onBack,
                    onRetry = onRetry,
                    fullscreen = fullscreen,
                    minimizeOnBack = minimizeOnBack,
                    modifier = Modifier.fillMaxSize().then(safeControls),
                )
                showVideoControls -> PlayerControls(
                    sessionKey = engine,
                    engineState = engineState,
                    fullscreen = fullscreen,
                    fullscreenPortrait = fullscreenPortrait,
                    onToggleFullscreen = { onToggleFullscreen(engineState.isPortraitVideo) },
                    failed = false,
                    onBack = onBack,
                    onTogglePlayback = {
                        if (engine.state.value.isEnded) {
                            engine.seekTo(0L)
                            engine.play()
                        } else if (engine.state.value.playWhenReady) {
                            engine.pause()
                        } else {
                            engine.play()
                        }
                    },
                    onSeek = engine::seekTo,
                    onRefreshPosition = { engine.refreshPositionSnapshot() },
                    onSetSpeed = engine::selectPlaybackSpeed,
                    onSpeedBoostChange = engine::setLongPressBoost,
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

        // 仅在横屏全屏态挂载侧边栏，避免普通竖屏播放/加载期订阅 qualities/speed 引起播放器重组
        if (useSidebarSettings && interactive) {
            PlayerSettingsSidebar(
                visible = playerSettingsVisible,
                aspectMode = aspectMode,
                qualities = engineState.qualities,
                preferredQuality = engineState.preferredQuality,
                activeQualityLabel = engineState.currentQualityLabel,
                activeVideoFrameRate = engineState.activeVideoFrameRate,
                fallbackQualityLabel = fallbackQualityLabel,
                singleLoop = singleLoop,
                listLoop = listLoop,
                backgroundPlayback = backgroundPlayback,
                onSelectQuality = engine::selectQuality,
                callbacks = playerSettingsCallbacks,
                onDismiss = { onPlayerSettingsVisibleChange(false) },
            )
            fullscreenSidebarOverlay?.invoke(this)
        }
    }

    val detailSlotToken = remember { Any() }
    val detailSlot = remember(detailSlotToken) { DetailPlayerStageSlot(detailSlotToken) }
    SideEffect {
        val frameReader = readViewportFrame
        if (useSharedStage && frameReader != null) {
            detailSlot.isFullscreen = fullscreen
            detailSlot.aspectMode = aspectMode
            detailSlot.useTextureView = effectiveUseTextureSurface
            detailSlot.dimOverlayAlpha = appDimAlpha
            detailSlot.readFrame = frameReader
            detailSlot.overlayContent = {
                Box(modifier = Modifier.fillMaxSize()) {
                    renderOverlaysContent()
                }
            }
        }
    }
    DisposableEffect(stage, useSharedStage) {
        if (stage != null && useSharedStage) {
            stage.detailSlot = detailSlot
        }
        onDispose {
            if (stage != null && stage.detailSlot?.token === detailSlotToken) {
                stage.detailSlot = null
            }
        }
    }

    if (useSharedStage) {
        // 渲染表面与播控已由应用根舞台 SharedPlayerSurfaceHost 承接，此处仅挂载底部弹窗（经 LocalSmdafSheetHost 出屏）
        Box(modifier = modifier) {
            if (useBottomSheetSettings && playerSettingsVisible && interactive) {
                val isPortraitFullscreen = fullscreen && fullscreenPortrait
                PlayerSettingsSheet(
                    aspectMode = aspectMode,
                    qualities = engineState.qualities,
                    preferredQuality = engineState.preferredQuality,
                    activeQualityLabel = engineState.currentQualityLabel,
                    activeVideoFrameRate = engineState.activeVideoFrameRate,
                    fallbackQualityLabel = fallbackQualityLabel,
                    playbackSpeed = engineState.playbackSpeed,
                    showAspectMode = fullscreen,
                    showSpeed = !fullscreen,
                    darkSurface = isPortraitFullscreen,
                    floating = true,
                    singleLoop = singleLoop,
                    listLoop = listLoop,
                    backgroundPlayback = backgroundPlayback,
                    onSelectQuality = engine::selectQuality,
                    onSelectSpeed = engine::selectPlaybackSpeed,
                    callbacks = playerSettingsCallbacks,
                    onDismiss = { onPlayerSettingsVisibleChange(false) },
                    anchorTopPx = if (isPortraitFullscreen) null else settingsAnchorTopPx,
                    heightFraction = if (isPortraitFullscreen) 0.5f else null,
                )
            }
        }
        return
    }

    Box(modifier.background(Color.Black)) {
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
                    val contentScale = when (aspectMode) {
                        PlayerAspectMode.FILL -> ContentScale.Crop
                        PlayerAspectMode.RATIO_16_9,
                        PlayerAspectMode.RATIO_4_3,
                        PlayerAspectMode.STRETCH -> ContentScale.FillBounds
                        PlayerAspectMode.FIT -> ContentScale.Fit
                    }
                    Image(exitFrame, null, modifier = playerFrameModifier, contentScale = contentScale)
                } else if (activePlayback != null) {
                    activePlayback.RenderPlayerSurface(
                        modifier = playerFrameModifier,
                        aspectMode = aspectMode,
                        useTextureView = effectiveUseTextureSurface,
                    )
                } else {
                    engine.RenderSurface(
                        modifier = playerFrameModifier,
                        aspectMode = aspectMode,
                        useTextureView = effectiveUseTextureSurface,
                    )
                }
            }
        }

        renderOverlaysContent()

        if (useBottomSheetSettings && playerSettingsVisible && interactive) {
            val isPortraitFullscreen = fullscreen && fullscreenPortrait
            PlayerSettingsSheet(
                aspectMode = aspectMode,
                qualities = engineState.qualities,
                preferredQuality = engineState.preferredQuality,
                activeQualityLabel = engineState.currentQualityLabel,
                activeVideoFrameRate = engineState.activeVideoFrameRate,
                fallbackQualityLabel = fallbackQualityLabel,
                playbackSpeed = engineState.playbackSpeed,
                showAspectMode = fullscreen,
                showSpeed = !fullscreen,
                darkSurface = isPortraitFullscreen,
                floating = true,
                singleLoop = singleLoop,
                listLoop = listLoop,
                backgroundPlayback = backgroundPlayback,
                onSelectQuality = engine::selectQuality,
                onSelectSpeed = engine::selectPlaybackSpeed,
                callbacks = playerSettingsCallbacks,
                onDismiss = { onPlayerSettingsVisibleChange(false) },
                anchorTopPx = if (isPortraitFullscreen) null else settingsAnchorTopPx,
                heightFraction = if (isPortraitFullscreen) 0.5f else null,
            )
        }
    }
}

