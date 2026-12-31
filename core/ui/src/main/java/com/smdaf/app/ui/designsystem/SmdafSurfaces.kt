package com.smdaf.app.ui.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.valentinilk.shimmer.Shimmer
import com.valentinilk.shimmer.ShimmerBounds
import com.valentinilk.shimmer.rememberShimmer
import com.valentinilk.shimmer.shimmer

/**
 * 扁平无框卡片容器：零外框线与硬投影，以画布微色差、可选顶部柔和阴影与内部暗化幕布表达层次。
 */
@Composable
fun SmdafFlatCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(LocalSmdafDesignTokens.current.radius.card),
    cornerRadius: Dp = LocalSmdafDesignTokens.current.radius.card,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    showSoftTopShadow: Boolean = false,
    dimOverlayAlpha: () -> Float = { 0f },
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .smdafSoftTopShadow(cornerRadius = cornerRadius, enabled = showSoftTopShadow),
    ) {
        Surface(
            shape = shape,
            color = containerColor,
            shadowElevation = 0.dp,
            tonalElevation = 0.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawWithContent {
                        drawContent()
                        val dim = dimOverlayAlpha().coerceIn(0f, 0.25f)
                        if (dim > 0.001f) {
                            drawRect(Color.Black.copy(alpha = dim))
                        }
                    },
                content = content,
            )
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

/** 骨架屏父容器可向下共享单个 Shimmer 动画源，避免同屏多个占位块各自启动独立无限动画。 */
val LocalSmdafShimmer = compositionLocalOf<Shimmer?> { null }

/** 为当前列表或页面区域提供统一的窗口级 Shimmer 动画源，保证同屏骨架块扫光相位完全一致。 */
@Composable
fun SmdafShimmerHost(content: @Composable () -> Unit) {
    val shared = LocalSmdafShimmer.current ?: rememberShimmer(shimmerBounds = ShimmerBounds.Window)
    androidx.compose.runtime.CompositionLocalProvider(LocalSmdafShimmer provides shared, content = content)
}

/** 基于 Compose Shimmer 的柔和骨架占位块，避免加载前后产生高度跳变与灰底闪烁。 */
@Composable
fun SmdafShimmerBox(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(LocalSmdafDesignTokens.current.radius.media),
    shimmer: Shimmer? = LocalSmdafShimmer.current,
) {
    val activeShimmer = shimmer ?: rememberShimmer(shimmerBounds = ShimmerBounds.Window)
    Box(
        modifier = modifier
            .clip(shape)
            .shimmer(activeShimmer)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)),
    )
}
