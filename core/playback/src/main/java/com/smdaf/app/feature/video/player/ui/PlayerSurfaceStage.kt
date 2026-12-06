package com.smdaf.app.feature.video.player.ui

import androidx.compose.foundation.background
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.feature.video.player.ActivePlaybackHost
import com.smdaf.app.ui.theme.brightnessDimOverlay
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

@Stable
internal class DetailPlayerStageSlot(
    val token: Any,
) {
    var isFullscreen by mutableStateOf(false)
    var aspectMode by mutableStateOf(PlayerAspectMode.FIT)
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
    internal var detailSlot: DetailPlayerStageSlot? by mutableStateOf(null)
    internal var miniSlot: MiniPlayerStageSlot? by mutableStateOf(null)
}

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
 * - 详情可见态遵循详情槽位设置（libmpv 与 Media3 SDR 走常驻 `TextureView`，Media3 HDR 稳态/全屏直出 `SurfaceView`）；
 * - 悬浮小窗态固定使用 `TextureView`。
 */
internal fun resolveStageUseTextureView(
    hasVisibleSurface: Boolean,
    detailUseTextureView: Boolean?,
): Boolean = when {
    !hasVisibleSurface -> true
    detailUseTextureView != null -> detailUseTextureView
    else -> true
}

/**
 * 在详情槽位与悬浮小窗槽位交接的 1 帧空档（新槽位 `DisposableEffect` 尚未提交）期间保留上一可见几何帧，
 * 消除「点击小窗展开」与「收起到小窗落位」瞬间的 1 帧闪黑；真隐藏或切换视频时立即作废。
 */
internal class StageHandoverFrameLatch {
    private var latchedBvid: String = ""
    private var latchedFrame: PlayerSurfaceViewportFrame? = null

    fun record(bvid: String, frame: PlayerSurfaceViewportFrame) {
        if (bvid.isNotBlank() && frame.widthPx > 0.5f && frame.heightPx > 0.5f && frame.alpha > 0.002f) {
            latchedBvid = bvid
            latchedFrame = frame
        }
    }

    fun fallbackFor(bvid: String, handoverEligible: Boolean): PlayerSurfaceViewportFrame? {
        if (!handoverEligible || bvid.isBlank() || latchedBvid != bvid) return null
        return latchedFrame
    }

    fun clear() {
        latchedBvid = ""
        latchedFrame = null
    }
}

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
    val detail = if (effectiveDetailVisible) stage.detailSlot else null
    val mini = if (effectiveMiniVisible && detail == null) stage.miniSlot else null
    val hasStartedCurrent = snapshot.active && activePlayback.hasStartedVideo(snapshot.bvid)

    var mountedOnce by remember { mutableStateOf(false) }
    val shouldMountSurface = shouldMountSharedPlayerSurface(
        snapshotActive = snapshot.active,
        hasStartedVideo = hasStartedCurrent,
        detailAllowsMount = stage.detailSlot?.allowSurfaceMount == true,
        hasMiniSlot = stage.miniSlot != null,
        keepMountedForDetailTransition = mountedOnce && stage.detailSlot != null && snapshot.playWhenReady,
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

    if (!shouldMountSurface && detail == null) return

    val hasVisibleSurface = surfaceVisibleForDetail ||
        mini != null ||
        handoverLatch.fallbackFor(snapshot.bvid, handoverEligible) != null
    val resolvedUseTextureView = resolveStageUseTextureView(
        hasVisibleSurface = hasVisibleSurface,
        detailUseTextureView = if (surfaceVisibleForDetail) detail.useTextureView else null,
    )
    val isFullscreen = detail?.isFullscreen == true
    val aspectMode = detail?.aspectMode ?: PlayerAspectMode.FIT
    val dimAlpha = detail?.dimOverlayAlpha ?: mini?.dimOverlayAlpha ?: 0f
    // 详情态由顶层 DetailStageOverlayLayer 统一承担单层亮度遮罩，避免 Layer 1 + Layer 2 双重压暗视频画面；小窗态无 Layer 2，由 Layer 1 承担
    val surfaceDimAlpha = if (detail != null) 0f else dimAlpha

    val density = LocalDensity.current
    val cornerShapeCache = remember { HashMap<Int, RoundedCornerShape>() }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val screenWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val screenHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val normalPlayerHeightDp = minOf(maxWidth * 9f / 16f, maxHeight * 0.40f)
        val normalPlayerHeightPx = with(density) { normalPlayerHeightDp.toPx() }.coerceAtLeast(1f)

        val baseWidthDp = maxWidth
        val baseHeightDp = if (isFullscreen) maxHeight else normalPlayerHeightDp
        val baseWidthPx = screenWidthPx
        val baseHeightPx = if (isFullscreen) screenHeightPx else normalPlayerHeightPx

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
            val surfaceContainerModifier = if (!resolvedUseTextureView && surfaceVisibleForDetail) {
                // Media3 HDR / 杜比视界在稳态/全屏使用 SurfaceView：避免非恒等 graphicsLayer 裁切干扰 HWC 10-bit 直出
                val frame = detail.readFrame()
                handoverLatch.record(snapshot.bvid, frame)
                if (isFullscreen) {
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .brightnessDimOverlay(surfaceDimAlpha)
                } else {
                    Modifier
                        .offset { IntOffset(frame.leftPx.roundToInt(), frame.topPx.roundToInt()) }
                        .width(baseWidthDp)
                        .height(baseHeightDp)
                        .background(Color.Black)
                        .brightnessDimOverlay(surfaceDimAlpha)
                }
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
                            handoverLatch.record(snapshot.bvid, rawFrame)
                            rawFrame
                        } else {
                            handoverLatch.fallbackFor(snapshot.bvid, handoverEligible)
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
                    .background(Color.Black)
                    .brightnessDimOverlay(surfaceDimAlpha)
            }

            BoxWithConstraints(
                modifier = surfaceContainerModifier,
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
                activePlayback.RenderPlayerSurface(
                    modifier = playerFrameModifier,
                    aspectMode = aspectMode,
                    useTextureView = resolvedUseTextureView,
                )
            }
        }

        // Layer 2: 独立重组域的详情页播控 / 封面 / 错误 / 全屏侧边栏（严格叠在视频画布上方，与视频同步圆角裁切与亮度）
        if (detail != null) {
            DetailStageOverlayLayer(
                detail = detail,
                isFullscreen = isFullscreen,
                baseWidthDp = baseWidthDp,
                baseHeightDp = baseHeightDp,
                baseWidthPx = baseWidthPx,
                baseHeightPx = baseHeightPx,
                dimAlpha = dimAlpha,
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
