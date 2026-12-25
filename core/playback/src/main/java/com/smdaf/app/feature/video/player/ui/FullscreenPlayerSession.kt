package com.smdaf.app.feature.video.player.ui

import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.size.Scale
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.FrameInterpolationBackend
import com.smdaf.app.domain.FrameInterpolationMode
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.feature.video.player.ActivePlaybackHost
import com.smdaf.app.feature.video.player.engine.FrameInterpolationCapable
import com.smdaf.app.feature.video.player.engine.shouldShowPlayerControls
import com.smdaf.app.ui.applyPlaybackRefreshRate
import com.smdaf.app.ui.applyPreferredHighRefreshRate
import com.smdaf.app.ui.components.resolveVideoCoverSpec
import com.smdaf.app.ui.components.smdafImageRequest
import com.smdaf.app.ui.components.videoCoverContainerWidthPx
import com.smdaf.app.ui.theme.LocalAppBrightness
import com.smdaf.app.ui.theme.computeAppDimOverlayAlpha

/**
 * 独立于详情页与导航栈的根级全屏播放层：
 * - 直接绑定应用级 [ActivePlaybackHost] 与 [SharedPlayerSurfaceHost] 的 `fullscreenSlot`；
 * - 全屏内切集仅在播放层就地切换媒体源，不触发详情页/ViewModel/推荐流重建，也不卸载 `SurfaceView`；
 * - 进入或退出全屏默认隐藏单击悬浮控件；退出全屏时再由外层一次性将详情页路由追齐至当前播放视频。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FullscreenPlayerSession(
    activePlayback: ActivePlaybackHost,
    fullscreenPortrait: Boolean,
    singleLoop: Boolean,
    listLoop: Boolean,
    backgroundPlayback: Boolean,
    frameInterpolationMode: FrameInterpolationMode = FrameInterpolationMode.OFF,
    frameInterpolationBackend: FrameInterpolationBackend = FrameInterpolationBackend.OPTICAL_FLOW_GPU,
    frameInterpolationHudEnabled: Boolean = false,
    fallbackItem: PlaylistItem?,
    onExitFullscreen: () -> Unit,
    playerSettingsCallbacks: PlayerSettingsCallbacks,
    queueSidebarOverlay: @Composable BoxScope.(visible: Boolean, onDismiss: () -> Unit) -> Unit,
    queueSheetOverlay: @Composable (visible: Boolean, onDismiss: () -> Unit) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val stage = LocalPlayerSurfaceStage.current ?: return
    val snapshot by activePlayback.snapshot.collectAsStateWithLifecycle()
    val sleepTimerState by activePlayback.sleepTimer.collectAsStateWithLifecycle()
    val activeChapters by activePlayback.chapters.collectAsStateWithLifecycle()
    val activeSponsorBlock by activePlayback.sponsorBlockState.collectAsStateWithLifecycle()
    val engineVersion = activePlayback.engineVersion
    val engine = remember(activePlayback, engineVersion) { activePlayback.obtainEngine() }
    val engineState by engine.state.collectAsStateWithLifecycle()

    var playerSettingsVisible by remember { mutableStateOf(false) }
    var playbackQueueVisible by remember { mutableStateOf(false) }
    var pagesVisible by remember { mutableStateOf(false) }
    val activeBvid = snapshot.bvid.ifBlank { fallbackItem?.bvid.orEmpty() }
    val effectiveAspectMode = activePlayback.aspectModeFor(activeBvid)
    var zoomState by remember { mutableStateOf(PlayerZoomState.Identity) }
    var lastZoomResetKey by remember { mutableStateOf(Triple(activeBvid, fullscreenPortrait, effectiveAspectMode)) }
    val currentZoomResetKey = Triple(activeBvid, fullscreenPortrait, effectiveAspectMode)
    if (lastZoomResetKey != currentZoomResetKey) {
        lastZoomResetKey = currentZoomResetKey
        zoomState = PlayerZoomState.Identity
    }
    val latestActiveBvid by rememberUpdatedState(activeBvid)
    val latestSettingsCallbacks by rememberUpdatedState(playerSettingsCallbacks)
    val effectiveSettingsCallbacks = remember(activePlayback) {
        PlayerSettingsCallbacks(
            onAspectModeChange = { mode ->
                activePlayback.selectVideoAspectMode(latestActiveBvid, mode)
                zoomState = PlayerZoomState.Identity
                latestSettingsCallbacks.onAspectModeChange(mode)
            },
            onSingleLoopChange = { latestSettingsCallbacks.onSingleLoopChange(it) },
            onListLoopChange = { latestSettingsCallbacks.onListLoopChange(it) },
            onBackgroundPlaybackChange = { latestSettingsCallbacks.onBackgroundPlaybackChange(it) },
            onFrameInterpolationModeChange = { latestSettingsCallbacks.onFrameInterpolationModeChange(it) },
            onFrameInterpolationBackendChange = { latestSettingsCallbacks.onFrameInterpolationBackendChange(it) },
            onSetSleepTimerMinutes = activePlayback::setSleepTimerMinutes,
            onExtendSleepTimer = { activePlayback.extendSleepTimerMinutes() },
            onSetSleepTimerEndOfVideo = activePlayback::setSleepTimerEndOfVideo,
            onCancelSleepTimer = activePlayback::cancelSleepTimer,
            onOpenMorePlaybackSettings = { latestSettingsCallbacks.onOpenMorePlaybackSettings() },
        )
    }

    LaunchedEffect(fullscreenPortrait) {
        playerSettingsVisible = false
        playbackQueueVisible = false
        pagesVisible = false
    }

    // 注册在 SharedPlayerSurfaceHost（侧边栏）与 SmdafSheetHost（底部弹层）之前，确保返回键先关面板再退全屏
    BackHandler(enabled = true, onBack = onExitFullscreen)

    val ownsSource = activeBvid.isNotBlank() && activePlayback.ownsSource(activeBvid)
    val hasStartedCurrent = activeBvid.isNotBlank() && activePlayback.hasStartedVideo(activeBvid)
    val isSwitchingOrPlaying = snapshot.playWhenReady || engineState.isTransitioningMediaItem
    val displayPlayer = hasStartedCurrent || isSwitchingOrPlaying
    val effectiveSource = activePlayback.currentSourceFor(activeBvid)
    val hasError = (ownsSource && engineState.failure != null) || !snapshot.error.isNullOrBlank()
    val fallbackQualityLabel = when (effectiveSource) {
        is PlaybackSource.Dash -> "自动"
        is PlaybackSource.Progressive -> effectiveSource.qualityLabel
        null -> "自动"
    }

    // 全屏 SurfaceView 硬件直出时同步 HDR 色彩模式与高刷帧率
    val activity = LocalActivity.current
    val activeDynamicRange = engineState.activeVideoDynamicRange
    val activeFrameRate = engineState.effectiveOutputFrameRate.takeIf { it > 0f } ?: engineState.activeVideoFrameRate
    DisposableEffect(activity, displayPlayer, zoomState.isZoomed, activeDynamicRange) {
        val window = activity?.window
        if (window != null && displayPlayer && !zoomState.isZoomed && activeDynamicRange != VideoDynamicRange.SDR) {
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

    val appDimAlpha = computeAppDimOverlayAlpha(LocalAppBrightness.current)
    val useSidebarPanels = !fullscreenPortrait
    val safeControls = if (fullscreenPortrait) {
        Modifier.windowInsetsPadding(
            WindowInsets.displayCutout
                .union(WindowInsets.statusBarsIgnoringVisibility)
                .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                .union(WindowInsets.navigationBarsIgnoringVisibility.only(WindowInsetsSides.Bottom)),
        )
    } else {
        Modifier.windowInsetsPadding(
            WindowInsets.displayCutout.union(WindowInsets.navigationBars),
        )
    }

    val showVideoControls = shouldShowPlayerControls(
        displayPlayer = displayPlayer,
        hasRenderedFirstFrame = engineState.hasRenderedFirstFrame,
        hasSource = effectiveSource != null,
        isTransitioningMediaItem = engineState.isTransitioningMediaItem || isSwitchingOrPlaying,
        playWhenReady = engineState.playWhenReady || snapshot.playWhenReady,
    )

    val coverUrl = snapshot.coverUrl.ifBlank { fallbackItem?.coverUrl.orEmpty() }
    val containerWidthPx = videoCoverContainerWidthPx()
    val coverSpec = remember(coverUrl, containerWidthPx) {
        resolveVideoCoverSpec(url = coverUrl, containerWidthPx = containerWidthPx)
    }

    val renderOverlaysContent: @Composable BoxScope.() -> Unit = {
        if (!displayPlayer && coverSpec.url.isNotBlank()) {
            val coverRequest = remember(context, coverSpec) {
                smdafImageRequest(
                    context = context,
                    spec = coverSpec,
                    scale = Scale.FIT,
                )
            }
            AsyncImage(
                model = coverRequest,
                contentDescription = "视频封面",
                contentScale = ContentScale.Fit,
                filterQuality = FilterQuality.High,
                modifier = Modifier.fillMaxSize(),
            )
        }

        when {
            hasError -> PlayerErrorOverlay(
                message = snapshot.error ?: engineState.failure,
                onBack = onExitFullscreen,
                onRetry = { activePlayback.retryActiveVideo(fallbackItem) },
                fullscreen = true,
                minimizeOnBack = false,
                modifier = Modifier.fillMaxSize().then(safeControls),
            )
            showVideoControls -> PlayerControls(
                sessionKey = engine,
                engineState = engineState,
                fullscreen = true,
                fullscreenPortrait = fullscreenPortrait,
                initialControlsVisible = false,
                onToggleFullscreen = onExitFullscreen,
                failed = false,
                onBack = onExitFullscreen,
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
                videoTitle = run {
                    val baseTitle = snapshot.title.ifBlank { fallbackItem?.title.orEmpty() }
                    val activePageNum = snapshot.pages.getOrNull(snapshot.pageIndex)?.page ?: (snapshot.pageIndex + 1)
                    if (snapshot.hasMultiplePages && snapshot.pageTitle.isNotBlank()) {
                        "$baseTitle · P$activePageNum ${snapshot.pageTitle}"
                    } else {
                        baseTitle
                    }
                },
                chapters = activeChapters,
                sponsorBlockState = activeSponsorBlock,
                onSkipSponsorSegment = activePlayback::skipSponsorSegment,
                onDismissSponsorPrompt = activePlayback::dismissSponsorPrompt,
                onUndoSponsorSkip = activePlayback::undoSponsorSkip,
                onDismissSponsorUndo = activePlayback::dismissSponsorUndo,
                pageButtonLabel = if (snapshot.hasMultiplePages) {
                    val activePageNum = snapshot.pages.getOrNull(snapshot.pageIndex)?.page ?: (snapshot.pageIndex + 1)
                    "选集 P$activePageNum/${snapshot.pages.size}"
                } else null,
                onOpenPages = {
                    playerSettingsVisible = false
                    playbackQueueVisible = false
                    pagesVisible = true
                },
                minimizeOnBack = false,
                panelVisible = playerSettingsVisible || playbackQueueVisible || pagesVisible,
                modifier = Modifier.fillMaxSize().then(safeControls),
                onOpenPlaybackQueue = {
                    playerSettingsVisible = false
                    pagesVisible = false
                    playbackQueueVisible = true
                },
                onOpenPlayerSettings = {
                    playbackQueueVisible = false
                    pagesVisible = false
                    playerSettingsVisible = true
                },
            )
            else -> PlayerCoverOverlay(
                showPlayIcon = !displayPlayer,
                fullscreen = true,
                minimizeOnBack = false,
                onBack = onExitFullscreen,
                onPlay = { activePlayback.startOrLoadCurrent(fallbackItem) },
                onOpenPlaybackQueue = {
                    playerSettingsVisible = false
                    playbackQueueVisible = true
                },
                onOpenPlayerSettings = {
                    playbackQueueVisible = false
                    playerSettingsVisible = true
                },
                modifier = Modifier.fillMaxSize().then(safeControls),
            )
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
                    .padding(start = 12.dp, top = 12.dp),
            )
        }

        if (useSidebarPanels) {
            PlayerSettingsSidebar(
                visible = playerSettingsVisible,
                aspectMode = effectiveAspectMode,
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
                showSleepTimer = true,
                onSelectQuality = engine::selectQuality,
                callbacks = effectiveSettingsCallbacks,
                onDismiss = { playerSettingsVisible = false },
            )
            queueSidebarOverlay(playbackQueueVisible) { playbackQueueVisible = false }
            PlayerPagesSidebar(
                visible = pagesVisible,
                pages = snapshot.pages,
                currentCid = snapshot.cid,
                onSelectPage = { page -> activePlayback.switchPage(page.cid, autoPlay = true) },
                onDismiss = { pagesVisible = false },
            )
        }
    }

    val fullscreenToken = remember { Any() }
    val fullscreenFrameReader: () -> PlayerSurfaceViewportFrame = remember {
        { PlayerSurfaceViewportFrame(alpha = 1f) }
    }
    val slot = remember(fullscreenToken) {
        DetailPlayerStageSlot(fullscreenToken).apply {
            isFullscreen = true
            this.aspectMode = effectiveAspectMode
            this.zoomState = zoomState
            useTextureView = false
            showVideoSurface = displayPlayer
            allowSurfaceMount = true
            blockTouches = false
            dimOverlayAlpha = appDimAlpha
            readFrame = fullscreenFrameReader
            overlayContent = renderOverlaysContent
        }
    }
    SideEffect {
        slot.isFullscreen = true
        slot.aspectMode = effectiveAspectMode
        slot.zoomState = zoomState
        slot.useTextureView = false
        slot.showVideoSurface = displayPlayer
        slot.allowSurfaceMount = true
        slot.blockTouches = false
        slot.dimOverlayAlpha = appDimAlpha
        slot.readFrame = fullscreenFrameReader
        slot.overlayContent = renderOverlaysContent
    }
    DisposableEffect(stage, slot) {
        stage.fullscreenSlot = slot
        onDispose {
            if (stage.fullscreenSlot?.token === fullscreenToken) {
                stage.fullscreenSlot = null
            }
        }
    }

    if (!useSidebarPanels && playerSettingsVisible) {
        PlayerSettingsSheet(
            aspectMode = effectiveAspectMode,
            qualities = engineState.qualities,
            preferredQuality = engineState.preferredQuality,
            activeQualityLabel = engineState.currentQualityLabel,
            activeVideoFrameRate = engineState.activeVideoFrameRate,
            fallbackQualityLabel = fallbackQualityLabel,
            playbackSpeed = engineState.playbackSpeed,
            showAspectMode = true,
            showSpeed = false,
            darkSurface = true,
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
            callbacks = effectiveSettingsCallbacks,
            onDismiss = { playerSettingsVisible = false },
            anchorTopPx = null,
            heightFraction = 0.5f,
        )
    }
    if (!useSidebarPanels && playbackQueueVisible) {
        queueSheetOverlay(true) { playbackQueueVisible = false }
    }
    if (!useSidebarPanels && pagesVisible) {
        PlayerPagesSheet(
            pages = snapshot.pages,
            currentCid = snapshot.cid,
            darkSurface = true,
            heightFraction = 0.5f,
            onSelectPage = { page -> activePlayback.switchPage(page.cid, autoPlay = true) },
            onDismiss = { pagesVisible = false },
        )
    }
}
