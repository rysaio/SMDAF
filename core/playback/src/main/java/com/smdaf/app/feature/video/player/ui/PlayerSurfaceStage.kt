package com.smdaf.app.feature.video.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.platform.LocalDensity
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
    var dimOverlayAlpha by mutableFloatStateOf(0f)
    var readFrame: () -> PlayerSurfaceViewportFrame by mutableStateOf({ PlayerSurfaceViewportFrame() })
    var overlayContent: @Composable () -> Unit by mutableStateOf({})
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
 * 应用唯一常驻视频渲染舞台（Media3 与 libmpv 共用）：
 * - 在整个活跃播放会话期间只挂载一次 `activePlayback.RenderPlayerSurface(...)`，
 *   无论是详情页展开/收起、悬浮小窗拖动、还是小窗展开回详情页，底层 Surface/TextureView 始终停留在同一窗口节点内，
 *   从根源杜绝 AndroidView 跨容器迁移导致的 `surfaceDestroyed` / `vo=null` / 重新解码回跳与掉帧；
 * - 同舞台第二层紧贴承载详情页播控/侧边栏，保证 Z 序严格在视频画面之上、在全局弹窗 `SmdafSheetHost` 之下。
 */
@Composable
fun SharedPlayerSurfaceHost(
    activePlayback: ActivePlaybackHost,
    stage: PlayerSurfaceStageState,
    stageVisible: Boolean,
    modifier: Modifier = Modifier,
) {
    val snapshot by activePlayback.snapshot.collectAsStateWithLifecycle()
    val detail = if (stageVisible) stage.detailSlot else null
    val mini = if (stageVisible && detail == null) stage.miniSlot else null
    val shouldMountSurface = snapshot.active && (
        activePlayback.hasStartedVideo(snapshot.bvid) ||
            stage.detailSlot != null ||
            stage.miniSlot != null
        )
    if (!shouldMountSurface) return

    var latchedUseTextureView by remember { mutableStateOf(true) }
    val resolvedUseTextureView = when {
        detail != null -> detail.useTextureView.also { latchedUseTextureView = it }
        mini != null -> true.also { latchedUseTextureView = true }
        else -> latchedUseTextureView
    }
    val isFullscreen = detail?.isFullscreen == true
    val aspectMode = detail?.aspectMode ?: PlayerAspectMode.FIT
    val dimAlpha = detail?.dimOverlayAlpha ?: mini?.dimOverlayAlpha ?: 0f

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
        val surfaceContainerModifier = if (!resolvedUseTextureView && detail != null) {
            // Media3 HDR / 杜比视界在稳态/全屏使用 SurfaceView：避免非恒等 graphicsLayer 裁切干扰 HWC 10-bit 直出
            val frame = detail.readFrame()
            if (isFullscreen) {
                Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .brightnessDimOverlay(dimAlpha)
            } else {
                Modifier
                    .offset { IntOffset(frame.leftPx.roundToInt(), frame.topPx.roundToInt()) }
                    .width(baseWidthDp)
                    .height(baseHeightDp)
                    .background(Color.Black)
                    .brightnessDimOverlay(dimAlpha)
            }
        } else {
            Modifier
                .width(baseWidthDp)
                .height(baseHeightDp)
                .graphicsLayer {
                    val activeFrame = when {
                        detail != null -> detail.readFrame()
                        mini != null -> mini.readFrame()
                        else -> null
                    }
                    if (activeFrame == null ||
                        activeFrame.widthPx <= 0.5f ||
                        activeFrame.heightPx <= 0.5f ||
                        activeFrame.alpha <= 0.002f
                    ) {
                        alpha = 0f
                        translationX = 0f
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
                .brightnessDimOverlay(dimAlpha)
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

        // Layer 2: 详情页播控 / 封面 / 错误 / 全屏侧边栏（严格叠在视频画布上方）
        if (detail != null) {
            val overlayModifier = if (isFullscreen) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .width(baseWidthDp)
                    .height(baseHeightDp)
                    .graphicsLayer {
                        val frame = detail.readFrame()
                        val sx = (frame.widthPx / baseWidthPx).coerceAtLeast(0.01f)
                        val sy = (frame.heightPx / baseHeightPx).coerceAtLeast(0.01f)
                        transformOrigin = TransformOrigin(0f, 0f)
                        translationX = frame.leftPx
                        translationY = frame.topPx
                        scaleX = sx
                        scaleY = sy
                        alpha = frame.alpha
                    }
            }
            Box(modifier = overlayModifier) {
                detail.overlayContent()
            }
        }
    }
}
