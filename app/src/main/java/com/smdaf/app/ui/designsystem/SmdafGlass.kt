package com.smdaf.app.ui.designsystem

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials

/** SMDAF 统一毛玻璃材质档位。 */
enum class SmdafGlassStyle {
    Regular,
    Thin,
    ProgressiveTop,
    ProgressiveBottom,
    BottomBarFollowing,
    BottomBarDense,
}

/** 为浮层容器施加基于 Haze 的硬件加速毛玻璃效果（低版本自动回退柔和半透明表面）。 */
@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
fun Modifier.smdafGlassSurface(
    hazeState: HazeState,
    style: SmdafGlassStyle = SmdafGlassStyle.Thin,
    alpha: Float = 1f,
): Modifier {
    val containerColor = MaterialTheme.colorScheme.surface
    val isDark = containerColor.luminance() < 0.5f
    val regularBase = HazeMaterials.regular(containerColor)
    val baseStyle = when (style) {
        SmdafGlassStyle.Regular,
        SmdafGlassStyle.ProgressiveTop,
        SmdafGlassStyle.ProgressiveBottom,
        -> regularBase
        SmdafGlassStyle.Thin -> HazeMaterials.thin(containerColor)
        SmdafGlassStyle.BottomBarFollowing -> regularBase.copy(
            tints = listOf(
                HazeTint(color = containerColor.copy(alpha = if (isDark) 0.74f else 0.78f)),
            ),
            blurRadius = 24.dp,
            noiseFactor = 0.04f,
            fallbackTint = HazeTint(color = containerColor.copy(alpha = if (isDark) 0.88f else 0.90f)),
        )
        SmdafGlassStyle.BottomBarDense -> regularBase.copy(
            tints = listOf(
                HazeTint(color = containerColor.copy(alpha = if (isDark) 0.87f else 0.89f)),
            ),
            blurRadius = 22.dp,
            noiseFactor = 0.03f,
            fallbackTint = HazeTint(color = containerColor.copy(alpha = if (isDark) 0.95f else 0.96f)),
        )
    }
    val clampedAlpha = alpha.coerceIn(0f, 1f)
    return this.hazeEffect(state = hazeState, style = baseStyle) {
        this.alpha = clampedAlpha
        when (style) {
            SmdafGlassStyle.ProgressiveTop -> {
                progressive = HazeProgressive.verticalGradient(
                    startIntensity = 1f,
                    endIntensity = 0.18f,
                )
            }
            SmdafGlassStyle.ProgressiveBottom -> {
                progressive = HazeProgressive.verticalGradient(
                    startIntensity = 0.18f,
                    endIntensity = 1f,
                )
            }
            SmdafGlassStyle.BottomBarFollowing -> {
                progressive = HazeProgressive.verticalGradient(
                    startIntensity = 0.72f,
                    endIntensity = 1f,
                )
            }
            SmdafGlassStyle.Regular,
            SmdafGlassStyle.Thin,
            SmdafGlassStyle.BottomBarDense,
            -> Unit
        }
    }
}

/**
 * 为扁平叠卡顶部边缘绘制极浅半透明环境阴影与微光沿线，替代生硬边框与厚重 3D 投影。
 */
@Composable
fun Modifier.smdafSoftTopShadow(
    cornerRadius: Dp = LocalSmdafDesignTokens.current.radius.card,
    enabled: Boolean = true,
): Modifier {
    if (!enabled) return this
    val shadowTokens = LocalSmdafDesignTokens.current.flatShadow
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val shadowAlpha = if (isDark) shadowTokens.darkShadowAlpha else shadowTokens.lightShadowAlpha
    val highlightAlpha = if (isDark) shadowTokens.darkHighlightAlpha else shadowTokens.lightHighlightAlpha

    return this.drawWithCache {
        val radiusPx = cornerRadius.toPx()
        val shadowHeightPx = shadowTokens.shadowHeight.toPx()
        val shadowBrush = Brush.verticalGradient(
            0f to Color.Transparent,
            1f to Color.Black.copy(alpha = shadowAlpha),
            startY = -shadowHeightPx,
            endY = radiusPx * 0.45f,
        )
        val highlightStroke = Stroke(width = 0.5.dp.toPx())
        val highlightColor = Color.White.copy(alpha = highlightAlpha)
        val topHighlightPath = Path().apply {
            val half = 0.25.dp.toPx()
            moveTo(half, radiusPx)
            arcTo(
                rect = Rect(half, half, 2f * radiusPx - half, 2f * radiusPx - half),
                startAngleDegrees = 180f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false,
            )
            lineTo(size.width - radiusPx, half)
            arcTo(
                rect = Rect(size.width - 2f * radiusPx + half, half, size.width - half, 2f * radiusPx - half),
                startAngleDegrees = 270f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false,
            )
        }
        onDrawBehind {
            drawRoundRect(
                brush = shadowBrush,
                topLeft = Offset(0f, -shadowHeightPx),
                size = Size(size.width, shadowHeightPx + radiusPx * 1.45f),
                cornerRadius = CornerRadius(radiusPx, radiusPx),
            )
            drawPath(
                path = topHighlightPath,
                color = highlightColor,
                style = highlightStroke,
            )
        }
    }
}

/** 通用渐进毛玻璃悬浮顶栏：随滚动平滑显现，避免切换瞬间闪烁。 */
@Composable
fun SmdafFrostedTopBar(
    hazeState: HazeState,
    frostedFraction: Float,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val clamped = frostedFraction.coerceIn(0f, 1f)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .smdafGlassSurface(
                hazeState = hazeState,
                style = SmdafGlassStyle.ProgressiveTop,
                alpha = clamped,
            )
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            ),
    ) {
        content()
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.32f * clamped),
        )
    }
}
