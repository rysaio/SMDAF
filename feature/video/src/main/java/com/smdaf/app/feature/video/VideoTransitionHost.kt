package com.smdaf.app.feature.video

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import com.smdaf.app.domain.VideoTransitionStyle
import com.smdaf.app.feature.video.player.ui.LocalVideoViewportFrameReader
import com.smdaf.app.feature.video.player.ui.PlayerSurfaceViewportFrame
import com.smdaf.app.feature.video.player.ui.computeDefaultMiniPlayerRect
import com.smdaf.app.feature.video.player.ui.viewportGraphicsLayer
import com.smdaf.app.navigation.VideoLaunchRect
import com.smdaf.app.ui.components.ROOT_BOTTOM_BAR_HEIGHT
import com.smdaf.app.ui.theme.LocalAppBrightness
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight
import com.smdaf.app.ui.theme.brightnessDimOverlay
import com.smdaf.app.ui.theme.computeAppDimOverlayAlpha
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 竖屏详情下拉隐藏 / 竖屏全屏连续手势控制器：集中托管进度、阻尼动画与全屏态同步。 */
@Stable
internal class PortraitCollapseController(
    initialCollapsed: Boolean,
    private val scope: CoroutineScope,
    private val flingThresholdPxPerSec: Float,
    private val onEnterPortraitFullscreen: () -> Unit,
    private val onExitPortraitFullscreen: () -> Unit,
    private val onBeforeCollapse: () -> Unit,
) {
    private val anim = Animatable(if (initialCollapsed) 1f else 0f)
    private var animJob: Job? = null
    private var dragging by mutableStateOf(false)
    var isPortraitFullscreen by mutableStateOf(initialCollapsed)
    var detailTravelPx by mutableFloatStateOf(1f)

    val progress: Float get() = anim.value
    val isActive: Boolean by derivedStateOf { dragging || isPortraitFullscreen || anim.value > 0.001f }
    val isTransitioning: Boolean by derivedStateOf { isPortraitCollapseTransitioning(anim.value, isPortraitFullscreen, dragging) }

    fun startDrag(clearSheets: Boolean = false) {
        animJob?.cancel()
        if (clearSheets) onBeforeCollapse()
        dragging = true
    }

    fun dragBy(deltaY: Float) {
        val next = (anim.value + deltaY / detailTravelPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { anim.snapTo(next) }
    }

    fun finishDrag(velocityY: Float, fromCollapsed: Boolean) =
        settle(shouldSettlePortraitCollapsed(anim.value, velocityY, flingThresholdPxPerSec, fromCollapsed))

    fun settle(targetCollapsed: Boolean) {
        animJob?.cancel()
        dragging = false
        if (targetCollapsed) onBeforeCollapse()
        animJob = scope.launch {
            try {
                anim.animateTo(if (targetCollapsed) 1f else 0f, portraitCollapseAnimSpec())
                if (targetCollapsed && !isPortraitFullscreen) onEnterPortraitFullscreen()
                else if (!targetCollapsed && isPortraitFullscreen) onExitPortraitFullscreen()
            } catch (_: CancellationException) {
            }
        }
    }

    fun snapExpanded() {
        animJob?.cancel()
        dragging = false
        scope.launch { anim.snapTo(0f) }
    }

    suspend fun syncExternalFullscreen(fullscreenPortrait: Boolean?) {
        if (fullscreenPortrait == false) {
            animJob?.cancel()
            dragging = false
            anim.snapTo(0f)
        } else if (!dragging) {
            val target = if (fullscreenPortrait == true) 1f else 0f
            if (kotlin.math.abs(anim.value - target) > 0.001f) {
                animJob?.cancel()
                anim.animateTo(target, portraitCollapseAnimSpec())
            }
        }
    }
}

@Composable
internal fun rememberPortraitCollapseController(
    key: Any,
    fullscreenPortrait: Boolean?,
    onEnterPortraitFullscreen: () -> Unit,
    onExitPortraitFullscreen: () -> Unit,
    onBeforeCollapse: () -> Unit,
): PortraitCollapseController {
    val scope = rememberCoroutineScope()
    val flingThreshold = with(LocalDensity.current) { 300.dp.toPx() }
    val latestEnter by rememberUpdatedState(onEnterPortraitFullscreen)
    val latestExit by rememberUpdatedState(onExitPortraitFullscreen)
    val latestBefore by rememberUpdatedState(onBeforeCollapse)
    val controller = remember(key) {
        PortraitCollapseController(fullscreenPortrait == true, scope, flingThreshold, { latestEnter() }, { latestExit() }, { latestBefore() })
    }
    controller.isPortraitFullscreen = fullscreenPortrait == true
    LaunchedEffect(controller, fullscreenPortrait) { controller.syncExternalFullscreen(fullscreenPortrait) }
    return controller
}

internal class VideoOverlayController(private val triggerClose: (Boolean) -> Unit) {
    fun close(keepMiniPlayer: Boolean) = triggerClose(keepMiniPlayer)
}

/** 独立视频页开合动画容器：纯 GPU `graphicsLayer` 驱动展开/关闭/竖屏下拉，与根舞台共享同一几何帧。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VideoTransitionHost(
    bvid: String,
    launchRect: VideoLaunchRect,
    isFromMiniPlayer: Boolean,
    preferBottomReveal: Boolean = false,
    transitionStyle: VideoTransitionStyle = VideoTransitionStyle.DEFAULT,
    skipExpandAnimation: Boolean = false,
    fullscreen: Boolean,
    portraitFullscreen: Boolean = false,
    portraitCollapseActive: Boolean = false,
    readPortraitCollapseProgress: () -> Float = { 0f },
    isPortraitVideo: Boolean = false,
    bottomBarRestoredVisible: Boolean,
    onDetailTravelPxChanged: (Float) -> Unit = {},
    onPhaseSettledChanged: (Boolean) -> Unit = {},
    onExpandSettled: () -> Unit = {},
    onCloseComplete: (keepMiniPlayer: Boolean) -> Unit,
    videoCanvas: @Composable (Modifier, Boolean, Boolean, Boolean, Boolean, Boolean) -> Unit,
    detailContent: @Composable (Modifier) -> Unit,
    contentController: @Composable (VideoOverlayController) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val latestStyle by rememberUpdatedState(transitionStyle)
    val latestOnTravel by rememberUpdatedState(onDetailTravelPxChanged)
    val latestOnSettledChanged by rememberUpdatedState(onPhaseSettledChanged)
    val latestOnExpandSettled by rememberUpdatedState(onExpandSettled)
    val latestOnCloseComplete by rememberUpdatedState(onCloseComplete)

    val statusBarPx = with(density) {
        maxOf(WindowInsets.statusBars.asPaddingValues().calculateTopPadding(), WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()).toPx()
    }
    val navBottomPx = with(density) {
        maxOf(
            WindowInsets.navigationBars.only(WindowInsetsSides.Bottom).asPaddingValues().calculateBottomPadding(),
            WindowInsets.navigationBarsIgnoringVisibility.only(WindowInsetsSides.Bottom).asPaddingValues().calculateBottomPadding(),
        ).toPx()
    }
    val bottomBarPx = with(density) { ROOT_BOTTOM_BAR_HEIGHT.toPx() }
    val miniMarginPx = with(density) { 12.dp.toPx() }
    val miniMinWidthPx = with(density) { 176.dp.toPx() }
    val miniMaxWidthPx = with(density) { 228.dp.toPx() }

    var hasExpandedOnce by rememberSaveable(bvid) { mutableStateOf(skipExpandAnimation || fullscreen) }
    val progress = remember(bvid) { Animatable(if (hasExpandedOnce) 1f else 0f) }
    var phase by remember(bvid) { mutableStateOf(if (hasExpandedOnce) VideoOverlayPhase.SETTLED else VideoOverlayPhase.EXPANDING) }
    var expandRevealReached by remember(bvid) { mutableStateOf(hasExpandedOnce) }
    var closingKeepMiniPlayer by remember(bvid) { mutableStateOf(false) }
    var closeStartRect by remember(bvid) { mutableStateOf<VideoLaunchRect?>(null) }
    var closeStartCornerDp by remember(bvid) { mutableFloatStateOf(0f) }
    val liveFrameRef = remember(bvid) { arrayOf<(() -> VideoOverlayFrame)?>(null) }

    LaunchedEffect(phase) { latestOnSettledChanged(phase == VideoOverlayPhase.SETTLED) }
    LaunchedEffect(bvid, fullscreen) {
        if (hasExpandedOnce || fullscreen) {
            hasExpandedOnce = true
            phase = VideoOverlayPhase.SETTLED
            expandRevealReached = true
            progress.snapTo(1f)
            latestOnExpandSettled()
            return@LaunchedEffect
        }
        phase = VideoOverlayPhase.EXPANDING
        expandRevealReached = false
        progress.snapTo(0f)
        val useBottomReveal = transitionStyle == VideoTransitionStyle.DEFAULT && !isFromMiniPlayer && (preferBottomReveal || !launchRect.isValid)
        val revealDelayMs = when {
            transitionStyle == VideoTransitionStyle.CUPERTINO -> CUPERTINO_VIDEO_REVEAL_DELAY_MS
            useBottomReveal -> VIDEO_BOTTOM_REVEAL_DELAY_MS
            else -> VIDEO_EXPAND_REVEAL_DELAY_MS
        }
        val expandSpec = when {
            transitionStyle == VideoTransitionStyle.CUPERTINO -> cupertinoVideoExpandSpec()
            useBottomReveal -> videoBottomRevealExpandSpec()
            else -> tween(if (isFromMiniPlayer) VIDEO_MINI_EXPAND_DURATION_MS else VIDEO_EXPAND_DURATION_MS, easing = VideoExpandEasing)
        }
        val revealJob = launch {
            delay(revealDelayMs.toLong())
            if (phase == VideoOverlayPhase.EXPANDING) expandRevealReached = true
        }
        try {
            progress.animateTo(1f, expandSpec)
        } finally {
            revealJob.cancel()
        }
        hasExpandedOnce = true
        expandRevealReached = true
        if (phase == VideoOverlayPhase.EXPANDING) {
            phase = VideoOverlayPhase.SETTLED
            latestOnExpandSettled()
        }
    }

    val controller = remember(bvid) {
        VideoOverlayController { keepMini ->
            if (phase == VideoOverlayPhase.CLOSING) return@VideoOverlayController
            val snap = if (phase == VideoOverlayPhase.EXPANDING) liveFrameRef[0]?.invoke() else null
            closeStartRect = snap?.takeIf { it.videoWidthPx > 0.5f && it.videoHeightPx > 0.5f }
                ?.let { VideoLaunchRect(it.videoLeftPx, it.videoTopPx, it.videoWidthPx, it.videoHeightPx) }
            closeStartCornerDp = snap?.videoCornerRadiusDp ?: 0f
            closingKeepMiniPlayer = keepMini
            phase = VideoOverlayPhase.CLOSING
            scope.launch {
                progress.snapTo(0f)
                progress.animateTo(1f, if (latestStyle == VideoTransitionStyle.CUPERTINO) cupertinoVideoCloseSpec() else tween(VIDEO_CLOSE_DURATION_MS, easing = VideoCloseEasing))
                latestOnCloseComplete(keepMini)
            }
        }
    }
    contentController(controller)

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val backgroundColor = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val veilColor = if (phase == VideoOverlayPhase.EXPANDING) backgroundColor else if (isDark) Color(0xFF282828) else Color(0xFFECECEC)
    val appDimAlpha = computeAppDimOverlayAlpha(LocalAppBrightness.current)
    val revealReady = resolveVideoRevealReady(phase, expandRevealReached, isFromMiniPlayer)
    val isSettledOrFullscreen = fullscreen || phase == VideoOverlayPhase.SETTLED
    val surfaceRevealReady = isSettledOrFullscreen || isFromMiniPlayer || (phase == VideoOverlayPhase.CLOSING && closingKeepMiniPlayer)
    val useTextureSurface = !isSettledOrFullscreen && (isFromMiniPlayer || closingKeepMiniPlayer)
    val touchMode by remember(fullscreen, phase, progress) {
        derivedStateOf { if (fullscreen) VideoOverlayTouchMode.INTERACTIVE else resolveVideoOverlayTouchMode(phase, progress.value) }
    }
    val touchModifier = when (touchMode) {
        VideoOverlayTouchMode.BLOCK_ALL -> Modifier.pointerInput(bvid) {
            awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
        }
        VideoOverlayTouchMode.INTERACTIVE -> Modifier.pointerInput(bvid) {}
        VideoOverlayTouchMode.PASS_THROUGH_UNDERLYING -> Modifier
    }

    BoxWithConstraints(Modifier.fillMaxSize().then(touchModifier)) {
        val screenW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val screenH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val normalPlayerH = minOf(maxWidth * 9f / 16f, maxHeight * 0.40f)
        val playerHPx = with(density) { normalPlayerH.toPx() }.coerceAtLeast(1f)
        val detailHDp = (maxHeight - with(density) { statusBarPx.toDp() } - normalPlayerH).coerceAtLeast(0.dp)
        LaunchedEffect(screenH, statusBarPx, playerHPx) { latestOnTravel((screenH - statusBarPx - playerHPx).coerceAtLeast(1f)) }

        val isLandscapeFullscreen = fullscreen && !portraitFullscreen
        val effectivePortraitCollapse = !isLandscapeFullscreen && phase == VideoOverlayPhase.SETTLED && portraitCollapseActive
        val targetMiniRect = remember(screenW, screenH, statusBarPx, navBottomPx, bottomBarRestoredVisible) {
            computeDefaultMiniPlayerRect(screenW, screenH, statusBarPx, navBottomPx + if (bottomBarRestoredVisible) bottomBarPx else 0f, miniMarginPx, miniMinWidthPx, miniMaxWidthPx)
        }
        val settledFrame = remember(screenW, screenH, statusBarPx, playerHPx) {
            VideoOverlayFrame(0f, statusBarPx, screenW, playerHPx, statusBarPx + playerHPx, (screenH - statusBarPx - playerHPx).coerceAtLeast(0f), statusBarPx)
        }
        val cornerCache = remember { HashMap<Int, RoundedCornerShape>() }

        val resolveFrame: () -> VideoOverlayFrame = {
            when (phase) {
                VideoOverlayPhase.EXPANDING -> if (transitionStyle == VideoTransitionStyle.CUPERTINO) {
                    computeCupertinoVideoExpandFrame(progress.value, launchRect, isFromMiniPlayer, screenW, screenH, statusBarPx, playerHPx)
                } else {
                    computeVideoExpandFrame(progress.value, launchRect, isFromMiniPlayer, screenW, screenH, statusBarPx, playerHPx, preferBottomReveal)
                }
                VideoOverlayPhase.SETTLED -> if (effectivePortraitCollapse) {
                    computePortraitCollapseFrame(readPortraitCollapseProgress(), screenW, screenH, statusBarPx, playerHPx, isPortraitVideo)
                } else {
                    settledFrame
                }
                VideoOverlayPhase.CLOSING -> if (transitionStyle == VideoTransitionStyle.CUPERTINO) {
                    computeCupertinoVideoCloseFrame(progress.value, screenW, screenH, statusBarPx, playerHPx, targetMiniRect, closingKeepMiniPlayer, closeStartRect, closeStartCornerDp)
                } else {
                    computeVideoCloseFrame(progress.value, screenW, screenH, statusBarPx, playerHPx, targetMiniRect, closingKeepMiniPlayer, closeStartRect, closeStartCornerDp)
                }
            }
        }
        liveFrameRef[0] = resolveFrame

        if (isLandscapeFullscreen) {
            Box(Modifier.fillMaxSize().background(Color.Black))
        } else {
            val backdropMod = if (phase == VideoOverlayPhase.SETTLED) {
                Modifier.fillMaxSize().brightnessDimOverlay(appDimAlpha).background(if (effectivePortraitCollapse) Color.Black else backgroundColor)
            } else {
                Modifier.fillMaxSize().graphicsLayer { alpha = resolveFrame().veilAlpha }.brightnessDimOverlay(appDimAlpha).background(veilColor)
            }
            Box(backdropMod)
            if (statusBarPx > 0.5f) {
                Box(Modifier.width(maxWidth).height(with(density) { statusBarPx.toDp() }).graphicsLayer { alpha = resolveFrame().topBackdropAlpha }.background(Color.Black))
            }
            Box(
                Modifier
                    .width(maxWidth)
                    .height(detailHDp)
                    .graphicsLayer {
                        val f = resolveFrame()
                        translationY = f.detailTopPx
                        alpha = f.detailAlpha
                    }
                    .drawWithContent {
                        val f = resolveFrame()
                        if (f.detailAlpha <= 0.002f) return@drawWithContent
                        if (phase == VideoOverlayPhase.EXPANDING && f.detailVisibleHeightPx < size.height - 0.5f) {
                            clipRect(bottom = f.detailVisibleHeightPx.coerceAtLeast(0f)) { this@drawWithContent.drawContent() }
                        } else {
                            drawContent()
                        }
                    }
                    .brightnessDimOverlay(appDimAlpha)
                    .background(backgroundColor),
            ) {
                detailContent(Modifier.fillMaxSize())
            }
        }

        val readViewportFrame: () -> PlayerSurfaceViewportFrame = {
            if (isLandscapeFullscreen) PlayerSurfaceViewportFrame(0f, 0f, screenW, screenH)
            else resolveFrame().let { PlayerSurfaceViewportFrame(it.videoLeftPx, it.videoTopPx, it.videoWidthPx, it.videoHeightPx, it.videoCornerRadiusDp, it.videoAlpha) }
        }
        val canvasMod = when {
            isLandscapeFullscreen -> Modifier.fillMaxSize()
            phase == VideoOverlayPhase.SETTLED -> Modifier.offset { IntOffset(0, statusBarPx.roundToInt()) }.width(maxWidth).height(normalPlayerH)
            else -> Modifier.viewportGraphicsLayer(maxWidth, normalPlayerH, screenW, playerHPx, forceClip = true, cornerShapeCache = cornerCache, readFrame = readViewportFrame)
        }
        CompositionLocalProvider(LocalVideoViewportFrameReader provides readViewportFrame) {
            Box(if (effectivePortraitCollapse) canvasMod else canvasMod.background(Color.Black).brightnessDimOverlay(appDimAlpha)) {
                videoCanvas(
                    Modifier.fillMaxSize(),
                    !fullscreen && phase == VideoOverlayPhase.CLOSING,
                    fullscreen || revealReady,
                    surfaceRevealReady,
                    useTextureSurface,
                    !fullscreen && touchMode == VideoOverlayTouchMode.BLOCK_ALL,
                )
            }
        }
    }
}
