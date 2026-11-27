package com.smdaf.app.ui.designsystem

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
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
    TopBar,
    BottomBarFollowing,
    BottomBarDense,
}

/**
 * 为浮层容器施加基于 Haze 的硬件加速毛玻璃效果（保留渐进模糊与微粒质感），
 * 在绘制阶段读取 alphaProvider 避免滚动触发整栏重组。
 */
@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
fun Modifier.smdafGlassSurface(
    hazeState: HazeState,
    style: SmdafGlassStyle = SmdafGlassStyle.Thin,
    alpha: Float = 1f,
): Modifier = smdafGlassSurface(
    hazeState = hazeState,
    style = style,
    alphaProvider = { alpha },
)

@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
fun Modifier.smdafGlassSurface(
    hazeState: HazeState,
    style: SmdafGlassStyle = SmdafGlassStyle.Thin,
    alphaProvider: () -> Float,
): Modifier {
    val containerColor = MaterialTheme.colorScheme.surface
    val isDark = containerColor.luminance() < 0.5f
    val regularBase = HazeMaterials.regular(containerColor)
    val thinBase = HazeMaterials.thin(containerColor)
    val baseStyle = remember(containerColor, isDark, style, regularBase, thinBase) {
        when (style) {
            SmdafGlassStyle.Regular,
            SmdafGlassStyle.TopBar,
            -> regularBase
            SmdafGlassStyle.Thin -> thinBase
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
    }
    val progressiveBrush = remember(style) {
        when (style) {
            SmdafGlassStyle.TopBar -> HazeProgressive.verticalGradient(
                startIntensity = 1f,
                endIntensity = 0.18f,
            )
            SmdafGlassStyle.BottomBarFollowing -> HazeProgressive.verticalGradient(
                startIntensity = 0.72f,
                endIntensity = 1f,
            )
            SmdafGlassStyle.Regular,
            SmdafGlassStyle.Thin,
            SmdafGlassStyle.BottomBarDense,
            -> null
        }
    }
    return this.hazeEffect(state = hazeState, style = baseStyle) {
        this.alpha = alphaProvider().coerceIn(0f, 1f)
        if (progressiveBrush != null) {
            progressive = progressiveBrush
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

/** 通用渐进毛玻璃悬浮顶栏：基于标准 Material 3 `Surface` 隔离背景命中，不手写触控拦截循环。 */
@Composable
fun SmdafFrostedTopBar(
    hazeState: HazeState,
    frostedFraction: Float,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    SmdafFrostedTopBar(
        hazeState = hazeState,
        frostedFractionProvider = { frostedFraction },
        modifier = modifier,
        content = content,
    )
}

@Composable
fun SmdafFrostedTopBar(
    hazeState: HazeState,
    frostedFractionProvider: () -> Float,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val outlineColor = MaterialTheme.colorScheme.outline
    Surface(
        color = Color.Transparent,
        modifier = modifier
            .fillMaxWidth()
            .smdafGlassSurface(
                hazeState = hazeState,
                style = SmdafGlassStyle.TopBar,
                alphaProvider = frostedFractionProvider,
            )
            .drawBehind {
                val alpha = (frostedFractionProvider().coerceIn(0f, 1f)) * 0.32f
                if (alpha > 0.001f) {
                    val strokePx = 0.5.dp.toPx()
                    val y = size.height - strokePx / 2f
                    drawLine(
                        color = outlineColor.copy(alpha = alpha),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = strokePx,
                    )
                }
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ),
            content = content,
        )
    }
}
