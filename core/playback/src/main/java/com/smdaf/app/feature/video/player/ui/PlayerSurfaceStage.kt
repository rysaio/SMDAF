package com.smdaf.app.feature.video.player.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.feature.video.player.ActivePlaybackHost
import com.smdaf.app.ui.theme.brightnessDimOverlay
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** 统一视频画布几何帧：根舞台与转场容器在 Draw/Layer 阶段零重组读取。 */
@Immutable
data class PlayerSurfaceViewportFrame(
    val leftPx: Float = 0f,
    val topPx: Float = 0f,
    val widthPx: Float = 0f,
    val heightPx: Float = 0f,
    val cornerRadiusDp: Float = 0f,
    val alpha: Float = 1f,
) {
    val isVisible: Boolean get() = widthPx > 0.5f && heightPx > 0.5f && alpha > 0.002f
}

@Stable
internal class DetailPlayerStageSlot(val token: Any) {
    var isFullscreen by mutableStateOf(false)
    var dimVideoOnly by mutableStateOf(false)
    var aspectMode by mutableStateOf(PlayerAspectMode.FIT)
    var zoomState by mutableStateOf(PlayerZoomState.Identity)
    var useTextureView by mutableStateOf(true)
    var showVideoSurface by mutableStateOf(false)
    var allowSurfaceMount by mutableStateOf(false)
    var blockTouches by mutableStateOf(false)
    var dimOverlayAlpha by mutableFloatStateOf(0f)
    var readFrame: () -> PlayerSurfaceViewportFrame by mutableStateOf({ PlayerSurfaceViewportFrame() })
    var overlayContent: @Composable BoxScope.() -> Unit by mutableStateOf({})

    fun resolveFrame(maxWidthPx: Float, maxHeightPx: Float): PlayerSurfaceViewportFrame {
        val raw = readFrame()
        return if (raw.widthPx > 0.5f && raw.heightPx > 0.5f) raw
        else if (isFullscreen) PlayerSurfaceViewportFrame(0f, 0f, maxWidthPx, maxHeightPx, alpha = raw.alpha)
        else raw
    }
}

@Stable
internal class MiniPlayerStageSlot(
    val size: DpSize,
    val dimOverlayAlpha: Float,
    val readFrame: () -> PlayerSurfaceViewportFrame,
)

/** 投影连同留边一起移动，让旧位置的重绘区域覆盖整个阴影。 */
@Composable
internal fun MiniPlayerDropShadow(slot: MiniPlayerStageSlot) {
    val inset = 12.dp
    Spacer(
        Modifier.graphicsLayer {
            val frame = slot.readFrame()
            translationX = frame.leftPx - inset.roundToPx()
            translationY = frame.topPx - inset.roundToPx()
            clip = true
        }.padding(inset).size(slot.size).dropShadow(
            RoundedCornerShape(12.dp),
            Shadow(radius = 8.dp, offset = DpOffset(0.dp, 3.dp), color = Color(0x42000000)),
        ),
    )
}

@Stable
class PlayerSurfaceStageState {
    internal var fullscreenSlot: DetailPlayerStageSlot? by mutableStateOf(null)
    internal var detailSlot: DetailPlayerStageSlot? by mutableStateOf(null)
    internal var miniSlot: MiniPlayerStageSlot? by mutableStateOf(null)
}

internal const val SURFACE_BRIDGE_MAX_HOLD_MS = 260L
val LocalPlayerSurfaceStage = staticCompositionLocalOf<PlayerSurfaceStageState?> { null }
val LocalVideoViewportFrameReader = staticCompositionLocalOf<(() -> PlayerSurfaceViewportFrame)?> { null }

internal fun shouldCaptureSurfaceSwitchBridge(
    visible: Boolean,
    previousUseTextureView: Boolean?,
    nextUseTextureView: Boolean,
    previousBvid: String,
    currentBvid: String,
): Boolean = visible && previousUseTextureView != null && previousUseTextureView != nextUseTextureView &&
    previousBvid.isNotBlank() && previousBvid == currentBvid

internal fun shouldMountSharedPlayerSurface(
    snapshotActive: Boolean,
    hasStartedVideo: Boolean,
    detailAllowsMount: Boolean,
    hasMiniSlot: Boolean,
    keepMountedForDetailTransition: Boolean,
): Boolean = snapshotActive && (hasStartedVideo || detailAllowsMount || hasMiniSlot || keepMountedForDetailTransition)

/**
 * mpv 在小窗往返和设置页切核时沿用同一 SurfaceView，隐藏时移出屏幕，手势缩放使用 TextureView。
 * 同视频暂停态已在 TextureView（如暂停时从小窗展开回详情页）时延迟回切 SurfaceView 直至恢复播放，避免暂停多推 1 帧。
 */
internal fun resolveStageUseTextureView(
    hasVisibleSurface: Boolean,
    detailUseTextureView: Boolean?,
    handoverUseTextureView: Boolean? = null,
    zoomActive: Boolean = false,
    previousUseTextureView: Boolean? = null,
    keepTextureWhilePaused: Boolean = false,
    keepSurfaceView: Boolean = false,
): Boolean = when {
    zoomActive -> true
    keepTextureWhilePaused && previousUseTextureView == true -> true
    keepSurfaceView -> false
    !hasVisibleSurface -> true
    detailUseTextureView != null -> detailUseTextureView
    handoverUseTextureView != null -> handoverUseTextureView
    else -> true
}

internal class StageHandoverFrameLatch {
    private var bvid = ""
    private var frame: PlayerSurfaceViewportFrame? = null
    private var useTextureView = true

    fun record(bvid: String, frame: PlayerSurfaceViewportFrame, useTextureView: Boolean = true) {
        if (bvid.isNotBlank() && frame.isVisible) {
            this.bvid = bvid
            this.frame = frame
            this.useTextureView = useTextureView
        }
    }

    fun fallbackFor(bvid: String, handoverEligible: Boolean): PlayerSurfaceViewportFrame? =
        if (handoverEligible && bvid.isNotBlank() && this.bvid == bvid) frame else null

    fun fallbackUseTextureViewFor(bvid: String, handoverEligible: Boolean): Boolean? =
        if (fallbackFor(bvid, handoverEligible) != null) useTextureView else null

    fun clear() {
        bvid = ""
        frame = null
        useTextureView = true
    }
}

private class SurfaceBridgeTracker(var lastUseTextureView: Boolean? = null, var lastBvid: String = "")

/** 应用唯一常驻视频渲染舞台：Media3 与 libmpv 在详情、小窗、全屏间共用同一底层表面。 */
@Composable
fun SharedPlayerSurfaceHost(
    activePlayback: ActivePlaybackHost,
    stage: PlayerSurfaceStageState,
    stageVisible: Boolean,
    modifier: Modifier = Modifier,
    detailStageVisible: Boolean = stageVisible,
    miniStageVisible: Boolean = stageVisible,
) {
    val snapshot by activePlayback.snapshot.collectAsStateWithLifecycle()
    val effectiveDetailVisible = stageVisible && detailStageVisible
    val effectiveMiniVisible = stageVisible && miniStageVisible
    val activeDetailSlot = stage.fullscreenSlot ?: stage.detailSlot
    val detail = if (effectiveDetailVisible) activeDetailSlot else null
    val mini = if (effectiveMiniVisible && detail == null) stage.miniSlot else null
    val hasStartedCurrent = snapshot.active && activePlayback.hasStartedVideo(snapshot.activeMediaKey)
    val engineType = activePlayback.selectedEngineType
    val isMpv = engineType == PlayerEngineType.LIBMPV

    var mountedOnce by remember { mutableStateOf(false) }
    // 续播解析期间小窗和详情槽可能同时为空，沿用屏外视口承接原表面。
    val keepForSwitch = mountedOnce && snapshot.playWhenReady &&
        (activeDetailSlot != null || (isMpv && activePlayback.canShowMini(snapshot.activeMediaKey)))
    val shouldMountSurface = shouldMountSharedPlayerSurface(
        snapshot.active, hasStartedCurrent, activeDetailSlot?.allowSurfaceMount == true,
        stage.miniSlot != null, keepForSwitch,
    )
    mountedOnce = shouldMountSurface || (mountedOnce && snapshot.active)

    val handoverLatch = remember { StageHandoverFrameLatch() }
    val surfaceVisibleForDetail = detail != null && detail.showVideoSurface
    if (!hasStartedCurrent || (!effectiveDetailVisible && !effectiveMiniVisible) || (detail != null && !detail.showVideoSurface)) {
        handoverLatch.clear()
    }
    val handoverEligible = hasStartedCurrent && detail == null && mini == null && (effectiveDetailVisible || effectiveMiniVisible)
    val bridgeTracker = remember(engineType) { SurfaceBridgeTracker() }
    var bridgeFrame by remember(engineType) { mutableStateOf<ImageBitmap?>(null) }
    var bridgeStartEpoch by remember { mutableIntStateOf(0) }
    val currentSurfaceEpoch = activePlayback.surfaceRenderEpoch

    if (!shouldMountSurface && detail == null) {
        bridgeTracker.lastUseTextureView = null
        bridgeTracker.lastBvid = ""
        if (bridgeFrame != null) bridgeFrame = null
        return
    }

    val handoverFallbackFrame = handoverLatch.fallbackFor(snapshot.activeMediaKey, handoverEligible)
    val hasVisibleSurface = surfaceVisibleForDetail || mini != null || handoverFallbackFrame != null
    val zoomState = if (surfaceVisibleForDetail) detail.zoomState else PlayerZoomState.Identity
    val keepTextureWhilePaused = !snapshot.playWhenReady && snapshot.activeMediaKey.isNotBlank() && bridgeTracker.lastBvid == snapshot.activeMediaKey
    val resolvedUseTextureView = resolveStageUseTextureView(
        hasVisibleSurface = hasVisibleSurface,
        detailUseTextureView = if (surfaceVisibleForDetail) detail.useTextureView else null,
        handoverUseTextureView = if (mini == null) handoverLatch.fallbackUseTextureViewFor(snapshot.activeMediaKey, handoverEligible) else null,
        zoomActive = zoomState.isZoomed,
        previousUseTextureView = bridgeTracker.lastUseTextureView,
        keepTextureWhilePaused = keepTextureWhilePaused,
        keepSurfaceView = isMpv,
    )

    if (!isMpv && shouldCaptureSurfaceSwitchBridge(
            shouldMountSurface && hasVisibleSurface, bridgeTracker.lastUseTextureView,
            resolvedUseTextureView, bridgeTracker.lastBvid, snapshot.activeMediaKey,
        )
    ) {
        activePlayback.captureCurrentFrame(snapshot.activeMediaKey)?.let {
            bridgeFrame = it
            bridgeStartEpoch = currentSurfaceEpoch
        }
    } else if (!shouldMountSurface || !hasVisibleSurface || (bridgeTracker.lastBvid.isNotEmpty() && bridgeTracker.lastBvid != snapshot.activeMediaKey)) {
        if (bridgeFrame != null) bridgeFrame = null
    }
    bridgeTracker.lastUseTextureView = if (shouldMountSurface && hasVisibleSurface) resolvedUseTextureView else null
    bridgeTracker.lastBvid = if (shouldMountSurface && hasVisibleSurface) snapshot.activeMediaKey else ""

    LaunchedEffect(bridgeFrame, currentSurfaceEpoch) {
        if (bridgeFrame == null) return@LaunchedEffect
        if (currentSurfaceEpoch > bridgeStartEpoch) {
            withFrameNanos { }
            withFrameNanos { }
        } else {
            delay(SURFACE_BRIDGE_MAX_HOLD_MS)
        }
        bridgeFrame = null
    }

    val isFullscreen = detail?.isFullscreen == true
    val dimVideoOnly = surfaceVisibleForDetail && detail.dimVideoOnly
    val aspectMode = if (isFullscreen) detail.aspectMode else PlayerAspectMode.FIT
    val dimAlpha = detail?.dimOverlayAlpha ?: mini?.dimOverlayAlpha ?: 0f
    val overlayDimAlpha = if (dimVideoOnly) 0f else dimAlpha
    val surfaceDimAlpha = if (detail == null || dimVideoOnly) dimAlpha else 0f
    val density = LocalDensity.current
    val cornerCache = remember { HashMap<Int, RoundedCornerShape>() }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        if (stage.fullscreenSlot != null && detail === stage.fullscreenSlot) {
            Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {})
        }
        val screenW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val screenH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val normalPlayerH = minOf(maxWidth * 9f / 16f, maxHeight * 0.40f)
        val normalPlayerHPx = with(density) { normalPlayerH.toPx() }.coerceAtLeast(1f)
        val useFullStageH = isFullscreen && detail.resolveFrame(screenW, screenH).heightPx >= screenH - 1f
        val baseHDp = if (useFullStageH) maxHeight else normalPlayerH
        val baseHPx = if (useFullStageH) screenH else normalPlayerHPx

        if (mini != null) MiniPlayerDropShadow(mini)

        if (shouldMountSurface) {
            // 小窗往返只变换视口，避免动画每帧重设输出尺寸。
            val useDirectLayout = surfaceVisibleForDetail &&
                ((!detail.useTextureView && !resolvedUseTextureView) || isFullscreen || dimVideoOnly)
            val surfaceMod = if (useDirectLayout) {
                Modifier
                    .layout { measurable, c ->
                        val f = detail.resolveFrame(c.maxWidth.toFloat().coerceAtLeast(1f), c.maxHeight.toFloat().coerceAtLeast(1f))
                        handoverLatch.record(snapshot.activeMediaKey, f, useTextureView = resolvedUseTextureView)
                        val p = measurable.measure(Constraints.fixed(f.widthPx.roundToInt().coerceIn(1, c.maxWidth), f.heightPx.roundToInt().coerceIn(1, c.maxHeight)))
                        layout(c.maxWidth, c.maxHeight) { p.place(f.leftPx.roundToInt(), f.topPx.roundToInt()) }
                    }
                    .then(if (zoomState.isZoomed) Modifier.clipToBounds() else Modifier)
            } else {
                Modifier.viewportGraphicsLayer(maxWidth, baseHDp, screenW, baseHPx, screenW * 2f, zoomState.isZoomed, cornerCache) {
                    val raw = if (surfaceVisibleForDetail) detail.resolveFrame(screenW, screenH) else mini?.readFrame()
                    if (raw != null && raw.isVisible) raw.also { handoverLatch.record(snapshot.activeMediaKey, it, resolvedUseTextureView) }
                    else handoverFallbackFrame
                }
            }
            Box(surfaceMod.background(Color.Black).brightnessDimOverlay(surfaceDimAlpha), Alignment.Center) {
                val zoomMod = if (!zoomState.isZoomed) Modifier else Modifier.graphicsLayer {
                    scaleX = zoomState.scale
                    scaleY = zoomState.scale
                    translationX = zoomState.offsetX
                    translationY = zoomState.offsetY
                }
                Box(Modifier.fillMaxSize().then(zoomMod), Alignment.Center) {
                    activePlayback.RenderPlayerSurface(Modifier.fillMaxSize(), aspectMode, resolvedUseTextureView)
                    bridgeFrame?.let {
                        Image(it, null, Modifier.fillMaxSize(), contentScale = if (aspectMode == PlayerAspectMode.FILL) ContentScale.Crop else ContentScale.Fit)
                    }
                }
            }
        }

        if (detail != null) {
            val touchShield = if (!detail.blockTouches) Modifier else Modifier.pointerInput(detail.token) {
                awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
            }
            val overlayMod = if (isFullscreen) {
                Modifier.fillMaxSize()
            } else {
                Modifier.viewportGraphicsLayer(maxWidth, normalPlayerH, screenW, normalPlayerHPx, 0f, false, cornerCache, detail.readFrame)
            }
            Box(overlayMod.then(touchShield).brightnessDimOverlay(overlayDimAlpha)) { detail.overlayContent(this) }
        }
    }
}

/** 共享 GPU 视口变换：将 [PlayerSurfaceViewportFrame] 映射到平移、缩放与按缩放补偿的圆角裁切。 */
fun Modifier.viewportGraphicsLayer(
    baseWidthDp: Dp,
    baseHeightDp: Dp,
    baseWidthPx: Float,
    baseHeightPx: Float,
    hideOffscreenX: Float = 0f,
    forceClip: Boolean = false,
    cornerShapeCache: HashMap<Int, RoundedCornerShape>,
    readFrame: () -> PlayerSurfaceViewportFrame?,
): Modifier = width(baseWidthDp).height(baseHeightDp).graphicsLayer {
    val frame = readFrame()
    if (frame == null || !frame.isVisible) {
        alpha = 0f
        translationX = hideOffscreenX
        translationY = 0f
        scaleX = 1f
        scaleY = 1f
        clip = false
        shape = RectangleShape
        return@graphicsLayer
    }
    val sx = (frame.widthPx / baseWidthPx).coerceAtLeast(0.01f)
    val sy = (frame.heightPx / baseHeightPx).coerceAtLeast(0.01f)
    val cornerDp = if (frame.cornerRadiusDp > 0f) frame.cornerRadiusDp / minOf(sx, sy) else 0f
    transformOrigin = TransformOrigin(0f, 0f)
    translationX = frame.leftPx
    translationY = frame.topPx
    scaleX = sx
    scaleY = sy
    alpha = frame.alpha
    shape = if (cornerDp > 0.25f) {
        val bucket = (cornerDp * 2f).roundToInt().coerceAtLeast(1)
        cornerShapeCache.getOrPut(bucket) { RoundedCornerShape((bucket / 2f).dp) }
    } else {
        RectangleShape
    }
    clip = forceClip || cornerDp > 0.25f || abs(sx - 1f) > 0.001f || abs(sy - 1f) > 0.001f
}
