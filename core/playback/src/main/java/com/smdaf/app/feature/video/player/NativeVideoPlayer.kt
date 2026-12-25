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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.unit.dp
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.size.Scale
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.FrameInterpolationBackend
import com.smdaf.app.domain.FrameInterpolationMode
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.feature.video.player.engine.FrameInterpolationCapable
import com.smdaf.app.feature.video.player.engine.PlaybackEngine
import com.smdaf.app.feature.video.player.engine.media3.Media3PlaybackEngine
import com.smdaf.app.feature.video.player.engine.mpv.MpvPlaybackEngine
import com.smdaf.app.feature.video.player.engine.playOnSourceLoad
import com.smdaf.app.feature.video.player.engine.shouldShowPlayerControls
import com.smdaf.app.feature.video.player.ui.DetailPlayerStageSlot
import com.smdaf.app.feature.video.player.ui.LocalPlayerSurfaceStage
import com.smdaf.app.feature.video.player.ui.LocalVideoViewportFrameReader
import com.smdaf.app.feature.video.player.ui.MemcTelemetryHud
import com.smdaf.app.feature.video.player.ui.PlayerControls
import com.smdaf.app.feature.video.player.ui.PlayerCoverOverlay
import com.smdaf.app.feature.video.player.ui.PlayerErrorOverlay
import com.smdaf.app.feature.video.player.ui.PlayerSettingsCallbacks
import com.smdaf.app.feature.video.player.ui.PlayerSettingsSheet
import com.smdaf.app.feature.video.player.ui.PlayerSettingsSidebar
import com.smdaf.app.feature.video.player.ui.PlayerZoomState
import com.smdaf.app.feature.video.player.ui.computePortraitTheaterVideoTopPx
import com.smdaf.app.feature.video.player.ui.portraitFullscreenButtonExits
import com.smdaf.app.ui.theme.LocalAppBrightness
import com.smdaf.app.ui.theme.computeAppDimOverlayAlpha
import com.smdaf.app.ui.applyPlaybackRefreshRate
import com.smdaf.app.ui.applyPreferredHighRefreshRate
import com.smdaf.app.ui.components.LocalIsTopRoute
import com.smdaf.app.ui.components.resolveVideoCoverSpec
import com.smdaf.app.ui.components.smdafImageRequest
import com.smdaf.app.ui.components.videoCoverContainerWidthPx

/**
 * 决策当前时机是否允许加载/预热播放流：
 * - Media3：展开动画期间即静默预热媒体源（`autoPlay = false`），待显现节点零延迟起播；
 * - libmpv：展开动画尚未落定时推迟原生初始化与 `loadfile`，避免主线程加载 `libmpv.so` 造成展开掉帧；
 *   未点击播放时亦不提前拉流，仅在用户实际起播或已开播续播时按需初始化。
 */
internal fun shouldLoadPlaybackSource(
    engineType: PlayerEngineType,
    playRequested: Boolean,
    hasStartedThis: Boolean,
    surfaceReady: Boolean,
): Boolean = when (engineType) {
    PlayerEngineType.MEDIA3 -> true
    PlayerEngineType.LIBMPV -> surfaceReady && (playRequested || hasStartedThis)
}

/**
 * 决策详情槽位底层渲染表面类型：
 * - 稳态详情页与全屏统一走 `SurfaceView`（HWC 硬件合成直出，保留原始色彩、10-bit/HDR 链路与系统画质增强）；
 * - 仅在小窗往返过渡动画期间（`useTextureSurface == true`）使用 `TextureView` 承接缩放与圆角动画。
 */
internal fun resolveDetailUseTextureView(
    useTextureSurface: Boolean,
): Boolean = useTextureSurface

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NativeVideoPlayer(
    source: PlaybackSource?,
    revision: Int,
    fallbackMessage: String?,
    onBack: () -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    fullscreenPortrait: Boolean = false,
    fullscreenExitNonce: Int = 0,
    portraitTransitioning: Boolean = false,
    portraitCollapseProgressReader: () -> Float = { 0f },
    onVerticalSwipeUpStart: () -> Unit = {},
    onVerticalSwipeUpDelta: (Float) -> Unit = {},
    onVerticalSwipeUpEnd: (Float) -> Unit = {},
    onVerticalSwipeUpCancel: () -> Unit = {},
    onFullscreenButtonClick: ((Boolean) -> Unit)? = null,
    onVideoPortraitStateChanged: ((Boolean) -> Unit)? = null,
    pageButtonLabel: String? = null,
    onOpenPages: () -> Unit = {},
    videoBvid: String = "",
    videoTitle: String = "",
    coverUrl: String = "",
    coverPlaceholderKey: String = "",
    revealReady: Boolean = true,
    surfaceReady: Boolean = revealReady,
    useTextureSurface: Boolean = false,
    blockStageTouches: Boolean = false,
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
    volumeEqualizerEnabled: Boolean = true,
    videoCodecPreference: VideoCodecPreference = VideoCodecPreference.AUTO,
    playerEngine: PlayerEngineType = PlayerEngineType.MEDIA3,
    frameInterpolationMode: FrameInterpolationMode = FrameInterpolationMode.OFF,
    frameInterpolationBackend: FrameInterpolationBackend = FrameInterpolationBackend.OPTICAL_FLOW_GPU,
    frameInterpolationHudEnabled: Boolean = false,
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
    val sleepTimerState = activePlayback?.sleepTimer?.collectAsStateWithLifecycle()?.value ?: SleepTimerState.Off
    val activeChapters = activePlayback?.chapters?.collectAsStateWithLifecycle()?.value.orEmpty()
    val activeSponsorBlock = activePlayback?.sponsorBlockState?.collectAsStateWithLifecycle()?.value ?: SponsorBlockUiState()
    val latestPlayerSettingsCallbacks by rememberUpdatedState(playerSettingsCallbacks)
    val effectivePlayerSettingsCallbacks = remember(activePlayback) {
        if (activePlayback == null) {
            null
        } else {
            PlayerSettingsCallbacks(
                onAspectModeChange = { latestPlayerSettingsCallbacks.onAspectModeChange(it) },
                onSingleLoopChange = { latestPlayerSettingsCallbacks.onSingleLoopChange(it) },
                onListLoopChange = { latestPlayerSettingsCallbacks.onListLoopChange(it) },
                onBackgroundPlaybackChange = { latestPlayerSettingsCallbacks.onBackgroundPlaybackChange(it) },
                onFrameInterpolationModeChange = { latestPlayerSettingsCallbacks.onFrameInterpolationModeChange(it) },
                onFrameInterpolationBackendChange = { latestPlayerSettingsCallbacks.onFrameInterpolationBackendChange(it) },
                onSetSleepTimerMinutes = activePlayback::setSleepTimerMinutes,
                onExtendSleepTimer = { activePlayback.extendSleepTimerMinutes() },
                onSetSleepTimerEndOfVideo = activePlayback::setSleepTimerEndOfVideo,
                onCancelSleepTimer = activePlayback::cancelSleepTimer,
                onOpenMorePlaybackSettings = { latestPlayerSettingsCallbacks.onOpenMorePlaybackSettings() },
            )
        }
    } ?: playerSettingsCallbacks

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
        frameInterpolationMode,
        frameInterpolationBackend,
        frameInterpolationHudEnabled,
        canControlSession,
    ) {
        if (canControlSession && activePlayback == null) {
            engine.setPlayerVolume(playerVolume)
            engine.setVolumeEqualizerEnabled(volumeEqualizerEnabled)
            engine.setDefaultPlaybackSpeed(defaultPlaybackSpeed, applyImmediately = true)
            engine.setVideoCodecPreference(videoCodecPreference)
            (engine as? FrameInterpolationCapable)?.apply {
                setFrameInterpolationBackend(frameInterpolationBackend)
                setFrameInterpolationHudEnabled(frameInterpolationHudEnabled)
                setFrameInterpolationMode(frameInterpolationMode)
            }
        }
    }
    LaunchedEffect(engine, backgroundPlayback, canControlSession) {
        if (!canControlSession) return@LaunchedEffect
        if (activePlayback == null) {
            engine.allowBackgroundPlayback = backgroundPlayback
        }
    }
    DisposableEffect(engine, activePlayback, onRetry, canControlSession) {
        if (activePlayback == null && canControlSession) {
            engine.callbacks.onExpiredUrlRefresh = onRetry
        }
        onDispose {
            if (activePlayback == null && canControlSession && engine.callbacks.onExpiredUrlRefresh === onRetry) {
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
        hasStartedThis,
        revealReady,
        surfaceReady,
        resumePosition,
    ) {
        val positionMs = resumePosition ?: return@LaunchedEffect
        val allowLoad = shouldLoadPlaybackSource(
            engineType = engine.engineType,
            playRequested = playRequested,
            hasStartedThis = hasStartedThis,
            surfaceReady = surfaceReady,
        )
        // Media3 展开期间先静默预热媒体源（autoPlay=false），待显现节点零延迟起播；libmpv 待动画落定且实际起播后再初始化防掉帧
        if (source != null && canControlSession && allowLoad) {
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

    val ownsSource = activePlayback?.ownsSource(videoBvid) ?: (loadedLocalVideo == resetPositionKey)
    val ownsCurrentPart = activePlayback?.ownsSource(videoBvid, videoCid) ?: ownsSource
    val effectiveSource = source ?: if (ownsCurrentPart) activePlayback?.currentSourceFor(videoBvid) else null
    val displayPlayer = playRequested && ownsSource && ownsDisplay && !blockedByMiniPlayer && surfaceReady

    val latestOnVideoPortraitStateChanged by rememberUpdatedState(onVideoPortraitStateChanged)
    LaunchedEffect(engineState.isPortraitVideo) {
        latestOnVideoPortraitStateChanged?.invoke(engineState.isPortraitVideo)
    }

    val effectiveAspectMode = if (fullscreen || (portraitTransitioning && engineState.isPortraitVideo)) {
        aspectMode
    } else {
        PlayerAspectMode.FIT
    }
    var zoomState by remember { mutableStateOf(PlayerZoomState.Identity) }
    var lastZoomResetKey by remember { mutableStateOf(listOf<Any>(videoBvid, fullscreen, fullscreenPortrait, effectiveAspectMode)) }
    val currentZoomResetKey = listOf<Any>(videoBvid, fullscreen, fullscreenPortrait, effectiveAspectMode)
    if (lastZoomResetKey != currentZoomResetKey) {
        lastZoomResetKey = currentZoomResetKey
        zoomState = PlayerZoomState.Identity
    }

    // 稳态详情页与全屏统一使用 SurfaceView 硬件直出；仅过渡动画期间或三指放大态切 TextureView
    val effectiveUseTextureSurface = resolveDetailUseTextureView(useTextureSurface) || zoomState.isZoomed || portraitTransitioning

    // 仅在 SurfaceView 实际播放 HDR / 杜比视界流时动态开启窗口 HDR 色彩模式，SDR 内容保持默认避免压暗界面
    val activity = LocalActivity.current
    val activeDynamicRange = engineState.activeVideoDynamicRange
    val activeFrameRate = engineState.effectiveOutputFrameRate.takeIf { it > 0f } ?: engineState.activeVideoFrameRate
    DisposableEffect(activity, displayPlayer, effectiveUseTextureSurface, activeDynamicRange) {
        val window = activity?.window
        if (window != null && displayPlayer && !effectiveUseTextureSurface && activeDynamicRange != VideoDynamicRange.SDR) {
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
    val hasError = (ownsCurrentPart && engineState.failure != null) || (effectiveSource == null && !isLoading && !fallbackMessage.isNullOrBlank())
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
    // 详情槽位在未起播封面、加载流、起播与播控全周期内稳定驻留于根舞台，消除本地树 <-> 根舞台迁移导致的 1 帧闪烁
    val useSharedStage = activePlayback != null &&
        stage != null &&
        readViewportFrame != null &&
        ownsDisplay &&
        !blockedByMiniPlayer &&
        exitFrame == null
    // Media3 在展开尾段 50ms 提前起播时预先在屏外挂载隐藏 TextureView，待落定瞬间 0ms 亮出首帧；libmpv 仅在实际显示时挂载
    val allowSurfaceMount = displayPlayer ||
        (playRequested && engine.engineType == PlayerEngineType.MEDIA3 && revealReady && ownsSource)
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

    // 保留为 State<Float> 并在 graphicsLayer 内延迟读取，160ms 淡入过程纯 GPU 驱动、零 NativeVideoPlayer 重组
    val overlayRevealAlphaState = animateFloatAsState(
        targetValue = if (revealReady) 1f else 0f,
        animationSpec = tween(durationMillis = 160),
        label = "player-overlay-reveal",
    )

    // 封面在展开期即在后台命中内存缓存加载，保持透明直至显现时机且图像就绪后再单次平稳淡入，杜绝非直接播放封面闪烁
    val containerWidthPx = videoCoverContainerWidthPx()
    val coverSpec = remember(coverUrl, containerWidthPx) {
        resolveVideoCoverSpec(url = coverUrl, containerWidthPx = containerWidthPx)
    }
    var coverImageLoaded by remember(coverSpec.url) { mutableStateOf(false) }
    val coverImageReady = if (coverSpec.url.isBlank()) !isLoading else coverImageLoaded
    val coverRevealAlphaState = animateFloatAsState(
        targetValue = if (revealReady && coverImageReady) 1f else 0f,
        animationSpec = tween(durationMillis = 160),
        label = "player-cover-reveal",
    )

    val density = LocalDensity.current
    val visibleStatusBarPx = with(density) {
        WindowInsets.statusBars.asPaddingValues().calculateTopPadding().toPx()
    }
    val stableStatusBarPx = maxOf(
        visibleStatusBarPx,
        with(density) {
            WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding().toPx()
        },
    )
    val safeControls = when {
        fullscreen && fullscreenPortrait -> Modifier.windowInsetsPadding(
            WindowInsets.displayCutout
                .union(WindowInsets.statusBarsIgnoringVisibility)
                .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                .union(WindowInsets.navigationBarsIgnoringVisibility.only(WindowInsetsSides.Bottom)),
        )
        fullscreen -> Modifier.windowInsetsPadding(
            WindowInsets.displayCutout.union(WindowInsets.navigationBars),
        )
        else -> Modifier
    }
    val verticalSwipeUpEnabled = fullscreen && fullscreenPortrait
    val fullscreenButtonExits = portraitFullscreenButtonExits(
        fullscreen = fullscreen,
        fullscreenPortrait = fullscreenPortrait,
        isPortraitVideo = engineState.isPortraitVideo,
    )

    val renderOverlaysContent: @Composable BoxScope.() -> Unit = {
        if (!playRequested && exitFrame == null && coverSpec.url.isNotBlank()) {
            // 仅复用同构图（非 _1c 裁切）的占位缓存键，避免裁切缩略图切换到 FIT 高清图产生跳闪
            val compatiblePlaceholderKey = remember(coverSpec.url, coverPlaceholderKey) {
                when {
                    coverPlaceholderKey.isBlank() -> ""
                    coverPlaceholderKey == coverSpec.url -> coverPlaceholderKey
                    "_1c." !in coverPlaceholderKey -> coverPlaceholderKey
                    else -> ""
                }
            }
            val coverRequest = remember(context, coverSpec, compatiblePlaceholderKey) {
                smdafImageRequest(
                    context = context,
                    spec = coverSpec,
                    scale = Scale.FIT,
                    placeholderMemoryCacheKey = compatiblePlaceholderKey,
                )
            }
            if (fullscreen && fullscreenPortrait && !engineState.isPortraitVideo) {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val screenH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                    val normalPlayerH = minOf(maxWidth * 9f / 16f, maxHeight * 0.40f)
                    val normalPlayerHPx = with(density) { normalPlayerH.toPx() }.coerceAtLeast(1f)
                    val coverTopPx = computePortraitTheaterVideoTopPx(
                        screenHeightPx = screenH,
                        statusBarPx = stableStatusBarPx,
                        playerHeightPx = normalPlayerHPx,
                    )
                    AsyncImage(
                        model = coverRequest,
                        contentDescription = "视频封面",
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.High,
                        onSuccess = { coverImageLoaded = true },
                        onError = { coverImageLoaded = true },
                        modifier = Modifier
                            .offset { IntOffset(0, coverTopPx.roundToInt()) }
                            .width(maxWidth)
                            .height(normalPlayerH)
                            .graphicsLayer { alpha = coverRevealAlphaState.value },
                    )
                }
            } else {
                AsyncImage(
                    model = coverRequest,
                    contentDescription = "视频封面",
                    contentScale = ContentScale.Fit,
                    filterQuality = FilterQuality.High,
                    onSuccess = { coverImageLoaded = true },
                    onError = { coverImageLoaded = true },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = coverRevealAlphaState.value },
                )
            }
        }

        if (interactive && revealReady) {
            when {
                hasError -> PlayerErrorOverlay(
                    message = if (effectiveSource == null) fallbackMessage else engineState.failure,
                    onBack = onBack,
                    onRetry = onRetry,
                    fullscreen = fullscreen,
                    minimizeOnBack = minimizeOnBack,
                    verticalSwipeUpEnabled = verticalSwipeUpEnabled,
                    onVerticalSwipeUpStart = onVerticalSwipeUpStart,
                    onVerticalSwipeUpDelta = onVerticalSwipeUpDelta,
                    onVerticalSwipeUpEnd = onVerticalSwipeUpEnd,
                    onVerticalSwipeUpCancel = onVerticalSwipeUpCancel,
                    modifier = Modifier.fillMaxSize().then(safeControls),
                )
                showVideoControls -> PlayerControls(
                    sessionKey = engine,
                    engineState = engineState,
                    fullscreen = fullscreen,
                    fullscreenPortrait = fullscreenPortrait,
                    fullscreenButtonExits = fullscreenButtonExits,
                    initialControlsVisible = !fullscreen && fullscreenExitNonce == 0,
                    fullscreenExitNonce = fullscreenExitNonce,
                    suppressOverlay = portraitTransitioning,
                    verticalSwipeUpEnabled = verticalSwipeUpEnabled,
                    onVerticalSwipeUpStart = onVerticalSwipeUpStart,
                    onVerticalSwipeUpDelta = onVerticalSwipeUpDelta,
                    onVerticalSwipeUpEnd = onVerticalSwipeUpEnd,
                    onVerticalSwipeUpCancel = onVerticalSwipeUpCancel,
                    onToggleFullscreen = {
                        if (onFullscreenButtonClick != null) {
                            onFullscreenButtonClick(engineState.isPortraitVideo)
                        } else {
                            onToggleFullscreen(engineState.isPortraitVideo)
                        }
                    },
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
                    zoomState = zoomState,
                    onZoomStateChange = { zoomState = it },
                    onResetZoom = { zoomState = PlayerZoomState.Identity },
                    videoTitle = videoTitle,
                    chapters = if (ownsSource) activeChapters else emptyList(),
                    sponsorBlockState = if (ownsSource) activeSponsorBlock else SponsorBlockUiState(),
                    onSkipSponsorSegment = { seg -> activePlayback?.skipSponsorSegment(seg) },
                    onDismissSponsorPrompt = { uuid -> activePlayback?.dismissSponsorPrompt(uuid) },
                    onUndoSponsorSkip = { activePlayback?.undoSponsorSkip() },
                    onDismissSponsorUndo = { activePlayback?.dismissSponsorUndo() },
                    pageButtonLabel = pageButtonLabel,
                    onOpenPages = {
                        onPlayerSettingsVisibleChange(false)
                        onOpenPages()
                    },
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
                    fullscreenPortrait = fullscreenPortrait,
                    portraitTheaterLandscapeVideo = fullscreen && fullscreenPortrait && !engineState.isPortraitVideo,
                    videoTitle = videoTitle,
                    suppressOverlay = portraitTransitioning,
                    verticalSwipeUpEnabled = verticalSwipeUpEnabled,
                    onVerticalSwipeUpStart = onVerticalSwipeUpStart,
                    onVerticalSwipeUpDelta = onVerticalSwipeUpDelta,
                    onVerticalSwipeUpEnd = onVerticalSwipeUpEnd,
                    onVerticalSwipeUpCancel = onVerticalSwipeUpCancel,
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
                        .graphicsLayer { alpha = overlayRevealAlphaState.value }
                        .then(safeControls),
                )
            }
        }

        val memcCapable = engine as? FrameInterpolationCapable
        if (frameInterpolationHudEnabled &&
            frameInterpolationMode != FrameInterpolationMode.OFF &&
            memcCapable != null &&
            displayPlayer
        ) {
            val memcTelemetry by memcCapable.frameInterpolationTelemetry.collectAsStateWithLifecycle()
            MemcTelemetryHud(
                telemetry = memcTelemetry,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .then(safeControls)
                    .padding(start = 10.dp, top = 10.dp),
            )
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
                frameInterpolationMode = frameInterpolationMode,
                frameInterpolationBackend = frameInterpolationBackend,
                showFrameInterpolation = memcCapable != null,
                sleepTimerState = sleepTimerState,
                showSleepTimer = activePlayback != null,
                onSelectQuality = engine::selectQuality,
                callbacks = effectivePlayerSettingsCallbacks,
                onDismiss = { onPlayerSettingsVisibleChange(false) },
            )
            fullscreenSidebarOverlay?.invoke(this)
        }
    }

    val videoFillsFullscreen = !fullscreenPortrait || engineState.isPortraitVideo
    val portraitVideoExpanding = portraitTransitioning && engineState.isPortraitVideo
    val detailSlotToken = remember { Any() }
    val detailSlot = remember(detailSlotToken) {
        DetailPlayerStageSlot(detailSlotToken).apply {
            if (useSharedStage) {
                isFullscreen = fullscreen
                this.videoFillsFullscreen = videoFillsFullscreen
                portraitTransitionActive = portraitTransitioning
                this.portraitVideoExpanding = portraitVideoExpanding
                videoAspectRatio = engineState.displayAspectRatio
                portraitStatusBarPx = stableStatusBarPx
                this.portraitCollapseProgressReader = portraitCollapseProgressReader
                this.aspectMode = effectiveAspectMode
                this.zoomState = zoomState
                useTextureView = effectiveUseTextureSurface
                showVideoSurface = displayPlayer
                this.allowSurfaceMount = allowSurfaceMount
                blockTouches = blockStageTouches
                dimOverlayAlpha = appDimAlpha
                readFrame = checkNotNull(readViewportFrame)
                overlayContent = renderOverlaysContent
            }
        }
    }
    SideEffect {
        if (useSharedStage) {
            detailSlot.isFullscreen = fullscreen
            detailSlot.videoFillsFullscreen = videoFillsFullscreen
            detailSlot.portraitTransitionActive = portraitTransitioning
            detailSlot.portraitVideoExpanding = portraitVideoExpanding
            detailSlot.videoAspectRatio = engineState.displayAspectRatio
            detailSlot.portraitStatusBarPx = stableStatusBarPx
            detailSlot.portraitCollapseProgressReader = portraitCollapseProgressReader
            detailSlot.aspectMode = effectiveAspectMode
            detailSlot.zoomState = zoomState
            detailSlot.useTextureView = effectiveUseTextureSurface
            detailSlot.showVideoSurface = displayPlayer
            detailSlot.allowSurfaceMount = allowSurfaceMount
            detailSlot.blockTouches = blockStageTouches
            detailSlot.dimOverlayAlpha = appDimAlpha
            detailSlot.readFrame = checkNotNull(readViewportFrame)
            detailSlot.overlayContent = renderOverlaysContent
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
        // 渲染表面与播控已由应用根舞台 SharedPlayerSurfaceHost 承接；保留纯黑底兜底防止挂载首帧透出上级页面
        Box(modifier = modifier.background(Color.Black)) {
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
                    frameInterpolationMode = frameInterpolationMode,
                    frameInterpolationBackend = frameInterpolationBackend,
                    showFrameInterpolation = engine is FrameInterpolationCapable,
                    sleepTimerState = sleepTimerState,
                    showSleepTimer = true,
                    onSelectQuality = engine::selectQuality,
                    onSelectSpeed = engine::selectPlaybackSpeed,
                    callbacks = effectivePlayerSettingsCallbacks,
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
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (zoomState.isZoomed) Modifier.clipToBounds() else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                val zoomLayerModifier = if (zoomState.isZoomed) {
                    Modifier.graphicsLayer {
                        scaleX = zoomState.scale
                        scaleY = zoomState.scale
                        translationX = zoomState.offsetX
                        translationY = zoomState.offsetY
                    }
                } else {
                    Modifier
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(zoomLayerModifier),
                    contentAlignment = Alignment.Center,
                ) {
                    if (exitFrame != null) {
                        val contentScale = if (effectiveAspectMode == PlayerAspectMode.FILL) {
                            ContentScale.Crop
                        } else {
                            ContentScale.Fit
                        }
                        Image(exitFrame, null, modifier = Modifier.fillMaxSize(), contentScale = contentScale)
                    } else if (activePlayback != null) {
                        activePlayback.RenderPlayerSurface(
                            modifier = Modifier.fillMaxSize(),
                            aspectMode = effectiveAspectMode,
                            useTextureView = effectiveUseTextureSurface,
                        )
                    } else {
                        engine.RenderSurface(
                            modifier = Modifier.fillMaxSize(),
                            aspectMode = effectiveAspectMode,
                            useTextureView = effectiveUseTextureSurface,
                        )
                    }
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
                frameInterpolationMode = frameInterpolationMode,
                frameInterpolationBackend = frameInterpolationBackend,
                showFrameInterpolation = engine is FrameInterpolationCapable,
                sleepTimerState = sleepTimerState,
                showSleepTimer = activePlayback != null,
                onSelectQuality = engine::selectQuality,
                onSelectSpeed = engine::selectPlaybackSpeed,
                callbacks = effectivePlayerSettingsCallbacks,
                onDismiss = { onPlayerSettingsVisibleChange(false) },
                anchorTopPx = if (isPortraitFullscreen) null else settingsAnchorTopPx,
                heightFraction = if (isPortraitFullscreen) 0.5f else null,
            )
        }
    }
}

