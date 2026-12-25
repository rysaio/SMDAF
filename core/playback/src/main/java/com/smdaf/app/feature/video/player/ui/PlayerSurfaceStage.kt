package com.smdaf.app.feature.video.player.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.feature.video.player.ActivePlaybackHost
import com.smdaf.app.feature.video.player.engine.computeVideoSurfaceSize
import com.smdaf.app.ui.theme.brightnessDimOverlay
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 统一视频画布几何帧（根舞台 `SharedPlayerSurfaceHost` 直接在 Draw/Layer 阶段读取，零重组动画）：
 * 详情页（展开 / 稳态 / 收起 / 全屏）与悬浮小窗共用同一底层 Surface/TextureView，彻底消除切换时的视图重建、卡顿与 libmpv 回跳。
 */
@Immutable
data class PlayerSurfaceViewportFrame(
    val leftPx: Float = 0f,
    val topPx: Float = 0f,
    val widthPx: Float = 0f,
    val heightPx: Float = 0f,
    val cornerRadiusDp: Float = 0f,
    val alpha: Float = 1f,
)

@Immutable
internal data class PortraitVideoExpandTransform(
    val uniformScale: Float,
    val startScale: Float,
    val translationYPx: Float,
    val clipTopPx: Float,
    val clipBottomPx: Float,
)

/**
 * 竖屏视频在详情态（`progress = 0`）与竖屏全屏（`progress = 1`）之间过渡的纯 GPU 等比缩放几何：
 * - 底层 `TextureView` 保持全屏尺寸零重建，仅按等比缩放 + 纵向平移对齐当前可视窗口中心；
 * - 外层严格裁切在 `[clipTopPx, clipBottomPx]` 内，与下滑详情页顶边齐平且永不压盖详情内容。
 */
internal fun computePortraitVideoExpandTransform(
    progress: Float,
    screenWidthPx: Float,
    screenHeightPx: Float,
    statusBarPx: Float,
    normalPlayerHeightPx: Float,
    videoAspectRatio: Float,
    fullscreenAspectMode: PlayerAspectMode,
): PortraitVideoExpandTransform {
    val p = progress.coerceIn(0f, 1f)
    val safeW = screenWidthPx.coerceAtLeast(1f)
    val safeH = screenHeightPx.coerceAtLeast(1f)
    val safeNormalH = normalPlayerHeightPx.coerceAtLeast(1f)
    val clipTop = lerp(statusBarPx.coerceAtLeast(0f), 0f, p)
    val clipBottom = lerp(statusBarPx.coerceAtLeast(0f) + safeNormalH, safeH, p)
    val detailFitted = computeVideoSurfaceSize(
        containerWidthPx = safeW,
        containerHeightPx = safeNormalH,
        videoAspectRatio = videoAspectRatio,
        aspectMode = PlayerAspectMode.FIT,
    )
    val fullFitted = computeVideoSurfaceSize(
        containerWidthPx = safeW,
        containerHeightPx = safeH,
        videoAspectRatio = videoAspectRatio,
        aspectMode = fullscreenAspectMode,
    )
    val startScale = (detailFitted.heightPx / fullFitted.heightPx.coerceAtLeast(1f))
        .coerceIn(0.05f, 2f)
    val scale = lerp(startScale, 1f, p)
    val startCenterY = statusBarPx.coerceAtLeast(0f) + safeNormalH * 0.5f
    val endCenterY = safeH * 0.5f
    val currentCenterY = lerp(startCenterY, endCenterY, p)
    return PortraitVideoExpandTransform(
        uniformScale = scale,
        startScale = startScale,
        translationYPx = currentCenterY - endCenterY,
        clipTopPx = clipTop,
        clipBottomPx = clipBottom,
    )
}

@Stable
internal class DetailPlayerStageSlot(
    val token: Any,
) {
    var isFullscreen by mutableStateOf(false)
    var videoFillsFullscreen by mutableStateOf(true)
    var portraitTransitionActive by mutableStateOf(false)
    var portraitVideoExpanding by mutableStateOf(false)
    var videoAspectRatio by mutableFloatStateOf(0f)
    var portraitStatusBarPx by mutableFloatStateOf(0f)
    var portraitCollapseProgressReader: () -> Float by mutableStateOf({ 0f })
    var aspectMode by mutableStateOf(PlayerAspectMode.FIT)
    var zoomState by mutableStateOf(PlayerZoomState.Identity)
    var useTextureView by mutableStateOf(true)
    var showVideoSurface by mutableStateOf(false)
    var allowSurfaceMount by mutableStateOf(false)
    var blockTouches by mutableStateOf(false)
    var dimOverlayAlpha by mutableFloatStateOf(0f)
    var readFrame: () -> PlayerSurfaceViewportFrame by mutableStateOf({ PlayerSurfaceViewportFrame() })
    var overlayContent: @Composable BoxScope.() -> Unit by mutableStateOf({})
}

@Stable
internal class MiniPlayerStageSlot(
    val token: Any,
) {
    var dimOverlayAlpha by mutableFloatStateOf(0f)
    var readFrame: () -> PlayerSurfaceViewportFrame by mutableStateOf({ PlayerSurfaceViewportFrame() })
}

/** 应用级单一视频渲染舞台协调器：由 `SmdafApp` 创建并通过 [LocalPlayerSurfaceStage] 下发。 */
@Stable
class PlayerSurfaceStageState {
    /** 独立全屏播放层槽位（优先级高于详情槽位，全屏切集期间常驻不销毁，与详情 UI 解耦）。 */
    internal var fullscreenSlot: DetailPlayerStageSlot? by mutableStateOf(null)
    internal var detailSlot: DetailPlayerStageSlot? by mutableStateOf(null)
    internal var miniSlot: MiniPlayerStageSlot? by mutableStateOf(null)
}

internal const val SURFACE_BRIDGE_MAX_HOLD_MS = 260L

/** 判定同视频可见态下发生 TextureView <-> SurfaceView 切换时，是否应抓取冻结桥接帧消除黑闪。 */
internal fun shouldCaptureSurfaceSwitchBridge(
    visible: Boolean,
    previousUseTextureView: Boolean?,
    nextUseTextureView: Boolean,
    previousBvid: String,
    currentBvid: String,
): Boolean = visible &&
    previousUseTextureView != null &&
    previousUseTextureView != nextUseTextureView &&
    previousBvid.isNotBlank() &&
    previousBvid == currentBvid

val LocalPlayerSurfaceStage = staticCompositionLocalOf<PlayerSurfaceStageState?> { null }

/** 由 `VideoTransitionHost` 提供给内层 `NativeVideoPlayer` 的逐帧几何读取器。 */
val LocalVideoViewportFrameReader = staticCompositionLocalOf<(() -> PlayerSurfaceViewportFrame)?> { null }

/**
 * 决策根舞台是否应挂载底层视频表面：
 * - 已开播、小窗可见、当前详情槽位显式允许挂载，或已在活跃详情切集续播中保活时挂载；
 * - 未起播且不允许预挂载时（如非自动播放或 libmpv 展开动画期）零挂载，避免动画期阻塞主线程。
 */
internal fun shouldMountSharedPlayerSurface(
    snapshotActive: Boolean,
    hasStartedVideo: Boolean,
    detailAllowsMount: Boolean,
    hasMiniSlot: Boolean,
    keepMountedForDetailTransition: Boolean,
): Boolean = snapshotActive && (
    hasStartedVideo ||
        detailAllowsMount ||
        hasMiniSlot ||
        keepMountedForDetailTransition
    )

/**
 * 决策根舞台底层渲染表面类型：
 * - 当表面处于隐藏态（设置/登录/UP主页覆盖、展开动画前未显现、或视频跳视频 handoff 期间）强制走 `TextureView`，
 *   杜绝 `SurfaceView` 在独立 SurfaceFlinger 图层上无视 `graphicsLayer { alpha = 0f }` 而打洞穿帮；
 * - 详情可见态遵循详情槽位设置（稳态详情页与全屏直出 `SurfaceView`，过渡动画走 `TextureView`）；
 * - 悬浮小窗态固定使用 `TextureView`。
 */
internal fun resolveStageUseTextureView(
    hasVisibleSurface: Boolean,
    detailUseTextureView: Boolean?,
    handoverUseTextureView: Boolean? = null,
    zoomActive: Boolean = false,
): Boolean = when {
    !hasVisibleSurface -> true
    zoomActive -> true
    detailUseTextureView != null -> detailUseTextureView
    handoverUseTextureView != null -> handoverUseTextureView
    else -> true
}

/**
 * 在详情槽位与悬浮小窗槽位交接的 1 帧空档（新槽位 `DisposableEffect` 尚未提交）期间保留上一可见几何帧与表面类型，
 * 消除「点击小窗展开」「收起到小窗落位」以及「全屏退回详情」瞬间的 1 帧闪黑或表面反转；真隐藏或切换视频时立即作废。
 */
internal class StageHandoverFrameLatch {
    private var latchedBvid: String = ""
    private var latchedFrame: PlayerSurfaceViewportFrame? = null
    private var latchedUseTextureView: Boolean = true

    fun record(bvid: String, frame: PlayerSurfaceViewportFrame, useTextureView: Boolean = true) {
        if (bvid.isNotBlank() && frame.widthPx > 0.5f && frame.heightPx > 0.5f && frame.alpha > 0.002f) {
            latchedBvid = bvid
            latchedFrame = frame
            latchedUseTextureView = useTextureView
        }
    }

    fun fallbackFor(bvid: String, handoverEligible: Boolean): PlayerSurfaceViewportFrame? {
        if (!handoverEligible || bvid.isBlank() || latchedBvid != bvid) return null
        return latchedFrame
    }

    fun fallbackUseTextureViewFor(bvid: String, handoverEligible: Boolean): Boolean? {
        if (!handoverEligible || bvid.isBlank() || latchedBvid != bvid || latchedFrame == null) return null
        return latchedUseTextureView
    }

    fun clear() {
        latchedBvid = ""
        latchedFrame = null
        latchedUseTextureView = true
    }
}

private class SurfaceBridgeTracker(
    var lastUseTextureView: Boolean? = null,
    var lastBvid: String = "",
)

/**
 * 应用唯一常驻视频渲染舞台（Media3 与 libmpv 共用）：
 * - 在整个活跃播放会话期间只挂载一次 `activePlayback.RenderPlayerSurface(...)`，
 *   无论是详情页展开/收起、悬浮小窗拖动、还是小窗展开回详情页，底层 Surface/TextureView 始终停留在同一窗口节点内，
 *   从根源杜绝 AndroidView 跨容器迁移导致的 `surfaceDestroyed` / `vo=null` / 重新解码回跳与掉帧；
 * - 详情槽位在未起播封面、加载流、起播切播控全周期内稳定驻留于同舞台第二层（独立重组域，零跨树迁移与零 Layer 1 重组），
 *   并在被 UP 主页或新视频展开覆层遮挡时自动隐藏不穿帮、同时保活底层表面。
 */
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
    val hasStartedCurrent = snapshot.active && activePlayback.hasStartedVideo(snapshot.bvid)

    var mountedOnce by remember { mutableStateOf(false) }
    val shouldMountSurface = shouldMountSharedPlayerSurface(
        snapshotActive = snapshot.active,
        hasStartedVideo = hasStartedCurrent,
        detailAllowsMount = activeDetailSlot?.allowSurfaceMount == true,
        hasMiniSlot = stage.miniSlot != null,
        keepMountedForDetailTransition = mountedOnce && activeDetailSlot != null && snapshot.playWhenReady,
    )
    if (shouldMountSurface) {
        mountedOnce = true
    } else if (!snapshot.active) {
        mountedOnce = false
    }

    val handoverLatch = remember { StageHandoverFrameLatch() }
    val surfaceVisibleForDetail = detail != null && detail.showVideoSurface
    val shouldClearHandover = !hasStartedCurrent ||
        (!effectiveDetailVisible && !effectiveMiniVisible) ||
        (detail != null && !detail.showVideoSurface)
    if (shouldClearHandover) {
        handoverLatch.clear()
    }
    val handoverEligible = hasStartedCurrent &&
        detail == null &&
        mini == null &&
        (effectiveDetailVisible || effectiveMiniVisible)

    val bridgeTracker = remember { SurfaceBridgeTracker() }
    var bridgeFrame by remember { mutableStateOf<ImageBitmap?>(null) }
    var bridgeStartEpoch by remember { mutableIntStateOf(0) }
    val currentSurfaceEpoch = activePlayback.surfaceRenderEpoch

    if (!shouldMountSurface && detail == null) {
        bridgeTracker.lastUseTextureView = null
        bridgeTracker.lastBvid = ""
        if (bridgeFrame != null) bridgeFrame = null
        return
    }

    val handoverFallbackFrame = handoverLatch.fallbackFor(snapshot.bvid, handoverEligible)
    val handoverFallbackUseTexture = handoverLatch.fallbackUseTextureViewFor(snapshot.bvid, handoverEligible)
    val hasVisibleSurface = surfaceVisibleForDetail ||
        mini != null ||
        handoverFallbackFrame != null
    val zoomState = if (surfaceVisibleForDetail) detail.zoomState else PlayerZoomState.Identity
    val resolvedUseTextureView = resolveStageUseTextureView(
        hasVisibleSurface = hasVisibleSurface,
        detailUseTextureView = if (surfaceVisibleForDetail) detail.useTextureView else null,
        handoverUseTextureView = if (mini == null) handoverFallbackUseTexture else null,
        zoomActive = zoomState.isZoomed,
    )
    if (shouldCaptureSurfaceSwitchBridge(
            visible = shouldMountSurface && hasVisibleSurface,
            previousUseTextureView = bridgeTracker.lastUseTextureView,
            nextUseTextureView = resolvedUseTextureView,
            previousBvid = bridgeTracker.lastBvid,
            currentBvid = snapshot.bvid,
        )
    ) {
        val captured = activePlayback.captureCurrentFrame(snapshot.bvid)
        if (captured != null) {
            bridgeFrame = captured
            bridgeStartEpoch = currentSurfaceEpoch
        }
    } else if (!shouldMountSurface || !hasVisibleSurface || (bridgeTracker.lastBvid.isNotEmpty() && bridgeTracker.lastBvid != snapshot.bvid)) {
        if (bridgeFrame != null) bridgeFrame = null
    }
    if (shouldMountSurface && hasVisibleSurface) {
        bridgeTracker.lastUseTextureView = resolvedUseTextureView
        bridgeTracker.lastBvid = snapshot.bvid
    } else {
        bridgeTracker.lastUseTextureView = null
        bridgeTracker.lastBvid = ""
    }

    LaunchedEffect(bridgeFrame, bridgeStartEpoch, currentSurfaceEpoch) {
        if (bridgeFrame != null && currentSurfaceEpoch > bridgeStartEpoch) {
            // 等待 2 个 vsync 确保新 SurfaceView 帧已由 SurfaceFlinger 合成上屏再撤掉桥接冻结帧
            withFrameNanos { }
            withFrameNanos { }
            bridgeFrame = null
        }
    }
    LaunchedEffect(bridgeFrame) {
        if (bridgeFrame != null) {
            delay(SURFACE_BRIDGE_MAX_HOLD_MS)
            bridgeFrame = null
        }
    }

    val isFullscreen = detail?.isFullscreen == true
    val portraitTransitionActive = detail?.portraitTransitionActive == true
    val portraitVideoExpanding = surfaceVisibleForDetail && detail.portraitVideoExpanding
    val videoFillsFullscreen = detail?.videoFillsFullscreen != false
    val aspectMode = if (isFullscreen || portraitVideoExpanding) detail.aspectMode else PlayerAspectMode.FIT
    val dimAlpha = detail?.dimOverlayAlpha ?: mini?.dimOverlayAlpha ?: 0f
    // 详情态与稳态全屏由顶层 DetailStageOverlayLayer 承担单层亮度遮罩；竖屏下拉/上滑过渡期由 Layer 1 仅压暗视频区域避免对底部滑出详情双重压暗
    val overlayDimAlpha = if (portraitTransitionActive && surfaceVisibleForDetail) 0f else dimAlpha
    val surfaceDimAlpha = when {
        detail == null -> dimAlpha
        portraitTransitionActive && surfaceVisibleForDetail -> dimAlpha
        else -> 0f
    }

    val density = LocalDensity.current
    val cornerShapeCache = remember { HashMap<Int, RoundedCornerShape>() }

    // 切勿在根 BoxWithConstraints 上按 portraitTransitionActive 动态增删 clickable：
    // 否则上滑拖动第 1 帧移除祖先 PointerInputModifierNode 会触发 HitPathTracker 级联取消子层 PlayerGestures 的 verticalDrag。
    // 全屏纯黑兜底与触控拦截改由位于 Layer 1/2 之下的独立兄弟 Box 承担。
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        if (isFullscreen && !portraitTransitionActive) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            )
        }
        val screenWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val screenHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val normalPlayerHeightDp = minOf(maxWidth * 9f / 16f, maxHeight * 0.40f)
        val normalPlayerHeightPx = with(density) { normalPlayerHeightDp.toPx() }.coerceAtLeast(1f)

        val useFullStageHeight = (isFullscreen && videoFillsFullscreen && !portraitTransitionActive) || portraitVideoExpanding
        val baseWidthDp = maxWidth
        val baseHeightDp = if (useFullStageHeight) maxHeight else normalPlayerHeightDp
        val baseWidthPx = screenWidthPx
        val baseHeightPx = if (useFullStageHeight) screenHeightPx else normalPlayerHeightPx

        // 悬浮小窗态底阴影（位于视频层之下，避免覆盖视频画面）
        if (mini != null) {
            val miniFrame = mini.readFrame()
            if (miniFrame.widthPx > 0.5f && miniFrame.heightPx > 0.5f) {
                val miniW = with(density) { miniFrame.widthPx.toDp() }
                val miniH = with(density) { miniFrame.heightPx.toDp() }
                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            val live = mini.readFrame()
                            translationX = live.leftPx
                            translationY = live.topPx
                            alpha = live.alpha
                        }
                        .size(width = miniW, height = miniH)
                        .shadow(elevation = 10.dp, shape = RoundedCornerShape(12.dp), clip = false),
                )
            }
        }

        // Layer 1: 全应用唯一常驻视频画布容器
        if (shouldMountSurface) {
            val readPortraitTransform: () -> PortraitVideoExpandTransform = {
                computePortraitVideoExpandTransform(
                    progress = detail?.portraitCollapseProgressReader?.invoke() ?: 0f,
                    screenWidthPx = screenWidthPx,
                    screenHeightPx = screenHeightPx,
                    statusBarPx = detail?.portraitStatusBarPx ?: 0f,
                    normalPlayerHeightPx = normalPlayerHeightPx,
                    videoAspectRatio = detail?.videoAspectRatio ?: 0f,
                    fullscreenAspectMode = aspectMode,
                )
            }
            val surfaceContainerModifier = if (surfaceVisibleForDetail && isFullscreen && videoFillsFullscreen && !portraitTransitionActive) {
                val fullscreenFrame = PlayerSurfaceViewportFrame(
                    leftPx = 0f,
                    topPx = 0f,
                    widthPx = screenWidthPx,
                    heightPx = screenHeightPx,
                    cornerRadiusDp = 0f,
                    alpha = 1f,
                )
                handoverLatch.record(snapshot.bvid, fullscreenFrame, useTextureView = resolvedUseTextureView)
                Modifier
                    .fillMaxSize()
                    .then(if (zoomState.isZoomed) Modifier.clipToBounds() else Modifier)
                    .background(Color.Black)
                    .brightnessDimOverlay(surfaceDimAlpha)
            } else if (portraitVideoExpanding) {
                Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        val t = readPortraitTransform()
                        val clipTop = t.clipTopPx.coerceIn(0f, size.height)
                        val clipBottom = t.clipBottomPx.coerceIn(clipTop, size.height)
                        handoverLatch.record(
                            snapshot.bvid,
                            PlayerSurfaceViewportFrame(
                                leftPx = 0f,
                                topPx = clipTop,
                                widthPx = screenWidthPx,
                                heightPx = (clipBottom - clipTop).coerceAtLeast(1f),
                                cornerRadiusDp = 0f,
                                alpha = 1f,
                            ),
                            useTextureView = true,
                        )
                        clipRect(left = 0f, top = clipTop, right = size.width, bottom = clipBottom) {
                            this@drawWithContent.drawContent()
                        }
                    }
                    .brightnessDimOverlay(surfaceDimAlpha)
            } else if (!resolvedUseTextureView && surfaceVisibleForDetail) {
                // 稳态详情页与竖屏下拉影院态使用 SurfaceView 硬件直出：避免非恒等 graphicsLayer 裁切干扰 HWC 色彩与 10-bit/HDR 管线
                val frame = detail.readFrame()
                handoverLatch.record(snapshot.bvid, frame, useTextureView = false)
                Modifier
                    .offset { IntOffset(frame.leftPx.roundToInt(), frame.topPx.roundToInt()) }
                    .width(baseWidthDp)
                    .height(baseHeightDp)
                    .background(Color.Black)
                    .brightnessDimOverlay(surfaceDimAlpha)
            } else {
                Modifier
                    .width(baseWidthDp)
                    .height(baseHeightDp)
                    .graphicsLayer {
                        val rawFrame = when {
                            surfaceVisibleForDetail -> detail.readFrame()
                            mini != null -> mini.readFrame()
                            else -> null
                        }
                        val activeFrame = if (rawFrame != null &&
                            rawFrame.widthPx > 0.5f &&
                            rawFrame.heightPx > 0.5f &&
                            rawFrame.alpha > 0.002f
                        ) {
                            handoverLatch.record(snapshot.bvid, rawFrame, useTextureView = true)
                            rawFrame
                        } else {
                            handoverFallbackFrame
                        }
                        if (activeFrame == null ||
                            activeFrame.widthPx <= 0.5f ||
                            activeFrame.heightPx <= 0.5f ||
                            activeFrame.alpha <= 0.002f
                        ) {
                            alpha = 0f
                            // 隐藏态以 GPU 矩阵平移至屏外，保留原布局尺寸防 TextureView 销毁重建，同时避免截获点击或焦点
                            translationX = screenWidthPx * 2f
                            translationY = 0f
                            scaleX = 1f
                            scaleY = 1f
                            clip = false
                            shape = RectangleShape
                        } else {
                            val sx = (activeFrame.widthPx / baseWidthPx).coerceAtLeast(0.01f)
                            val sy = (activeFrame.heightPx / baseHeightPx).coerceAtLeast(0.01f)
                            val compensatedCornerDp = if (activeFrame.cornerRadiusDp > 0f) {
                                activeFrame.cornerRadiusDp / minOf(sx, sy)
                            } else {
                                0f
                            }
                            transformOrigin = TransformOrigin(0f, 0f)
                            translationX = activeFrame.leftPx
                            translationY = activeFrame.topPx
                            scaleX = sx
                            scaleY = sy
                            alpha = activeFrame.alpha
                            val needsClip = zoomState.isZoomed ||
                                compensatedCornerDp > 0.25f ||
                                abs(sx - 1f) > 0.001f ||
                                abs(sy - 1f) > 0.001f
                            shape = if (compensatedCornerDp > 0.25f) {
                                val halfDpBucket = (compensatedCornerDp * 2f).roundToInt().coerceAtLeast(1)
                                cornerShapeCache.getOrPut(halfDpBucket) { RoundedCornerShape((halfDpBucket / 2f).dp) }
                            } else {
                                RectangleShape
                            }
                            clip = needsClip
                        }
                    }
                    .background(Color.Black)
                    .brightnessDimOverlay(surfaceDimAlpha)
            }

            Box(
                modifier = surfaceContainerModifier,
                contentAlignment = Alignment.Center,
            ) {
                val contentTransformModifier = if (portraitVideoExpanding) {
                    Modifier.graphicsLayer {
                        val t = readPortraitTransform()
                        transformOrigin = TransformOrigin.Center
                        scaleX = t.uniformScale
                        scaleY = t.uniformScale
                        translationY = t.translationYPx
                    }
                } else if (zoomState.isZoomed) {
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
                        .then(contentTransformModifier),
                    contentAlignment = Alignment.Center,
                ) {
                    activePlayback.RenderPlayerSurface(
                        modifier = Modifier.fillMaxSize(),
                        aspectMode = aspectMode,
                        useTextureView = resolvedUseTextureView,
                    )
                    bridgeFrame?.let { frame ->
                        val bridgeScale = if (aspectMode == PlayerAspectMode.FILL) {
                            ContentScale.Crop
                        } else {
                            ContentScale.Fit
                        }
                        val bridgeCounterScale = if (portraitVideoExpanding && frame.width > frame.height) {
                            Modifier.graphicsLayer {
                                val inv = (1f / readPortraitTransform().startScale).coerceIn(1f, 8f)
                                scaleX = inv
                                scaleY = inv
                            }
                        } else {
                            Modifier
                        }
                        Image(
                            bitmap = frame,
                            contentDescription = null,
                            contentScale = bridgeScale,
                            modifier = Modifier
                                .fillMaxSize()
                                .then(bridgeCounterScale),
                        )
                    }
                }
            }
        }

        // Layer 2: 独立重组域的详情页播控 / 封面 / 错误 / 全屏侧边栏（严格叠在视频画布上方，与视频同步圆角裁切与亮度）
        if (detail != null) {
            DetailStageOverlayLayer(
                detail = detail,
                isFullscreen = isFullscreen,
                baseWidthDp = maxWidth,
                baseHeightDp = normalPlayerHeightDp,
                baseWidthPx = screenWidthPx,
                baseHeightPx = normalPlayerHeightPx,
                dimAlpha = overlayDimAlpha,
                cornerShapeCache = cornerShapeCache,
            )
        }
    }
}

@Composable
private fun DetailStageOverlayLayer(
    detail: DetailPlayerStageSlot,
    isFullscreen: Boolean,
    baseWidthDp: Dp,
    baseHeightDp: Dp,
    baseWidthPx: Float,
    baseHeightPx: Float,
    dimAlpha: Float,
    cornerShapeCache: HashMap<Int, RoundedCornerShape>,
) {
    val touchShield = if (detail.blockTouches) {
        Modifier.pointerInput(detail.token) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                }
            }
        }
    } else {
        Modifier
    }
    val overlayModifier = if (isFullscreen) {
        Modifier
            .fillMaxSize()
            .then(touchShield)
            .brightnessDimOverlay(dimAlpha)
    } else {
        Modifier
            .width(baseWidthDp)
            .height(baseHeightDp)
            .graphicsLayer {
                val frame = detail.readFrame()
                if (frame.widthPx <= 0.5f || frame.heightPx <= 0.5f || frame.alpha <= 0.002f) {
                    alpha = 0f
                    translationX = 0f
                    translationY = 0f
                    scaleX = 1f
                    scaleY = 1f
                    clip = false
                    shape = RectangleShape
                } else {
                    val sx = (frame.widthPx / baseWidthPx).coerceAtLeast(0.01f)
                    val sy = (frame.heightPx / baseHeightPx).coerceAtLeast(0.01f)
                    val compensatedCornerDp = if (frame.cornerRadiusDp > 0f) {
                        frame.cornerRadiusDp / minOf(sx, sy)
                    } else {
                        0f
                    }
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = frame.leftPx
                    translationY = frame.topPx
                    scaleX = sx
                    scaleY = sy
                    alpha = frame.alpha
                    val needsClip = compensatedCornerDp > 0.25f ||
                        abs(sx - 1f) > 0.001f ||
                        abs(sy - 1f) > 0.001f
                    shape = if (compensatedCornerDp > 0.25f) {
                        val halfDpBucket = (compensatedCornerDp * 2f).roundToInt().coerceAtLeast(1)
                        cornerShapeCache.getOrPut(halfDpBucket) { RoundedCornerShape((halfDpBucket / 2f).dp) }
                    } else {
                        RectangleShape
                    }
                    clip = needsClip
                }
            }
            .then(touchShield)
            .brightnessDimOverlay(dimAlpha)
    }
    Box(modifier = overlayModifier) {
        detail.overlayContent(this)
    }
}
