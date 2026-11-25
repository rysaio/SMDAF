package com.smdaf.app.ui.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.valentinilk.shimmer.ShimmerBounds
import com.valentinilk.shimmer.rememberShimmer
import com.valentinilk.shimmer.shimmer
import dev.chrisbanes.haze.HazeState
import kotlin.math.min

/**
 * 贝塞尔连续曲率圆角（iOS continuous squircle 近似）：消除常规圆弧与直边连接处的曲率突变。
 */
class SmdafSquircleShape(
    private val cornerRadius: Dp,
    private val smoothing: Float = 0.6f,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val width = size.width
        val height = size.height
        val baseRadius = with(density) { cornerRadius.toPx() }
        val maxRadius = min(width, height) / 2f
        val r = baseRadius.coerceIn(0f, maxRadius)
        if (r <= 0.5f || width <= 0f || height <= 0f) {
            return Outline.Rectangle(androidx.compose.ui.geometry.Rect(0f, 0f, width, height))
        }
        val smooth = smoothing.coerceIn(0f, 1f)
        val ext = min(r * (1f + 0.42f * smooth), maxRadius)
        val handle = r * (0.447715f + 0.12f * smooth)
        val path = Path().apply {
            moveTo(ext, 0f)
            lineTo(width - ext, 0f)
            cubicTo(width - ext + handle, 0f, width, ext - handle, width, ext)
            lineTo(width, height - ext)
            cubicTo(width, height - ext + handle, width - ext + handle, height, width - ext, height)
            lineTo(ext, height)
            cubicTo(ext - handle, height, 0f, height - ext + handle, 0f, height - ext)
            lineTo(0f, ext)
            cubicTo(0f, ext - handle, ext - handle, 0f, ext, 0f)
            close()
        }
        return Outline.Generic(path)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SmdafSquircleShape) return false
        return cornerRadius == other.cornerRadius && smoothing == other.smoothing
    }

    override fun hashCode(): Int = 31 * cornerRadius.hashCode() + smoothing.hashCode()
}

/**
 * 轻拟物 Apple Wallet 卡片容器：贝塞尔曲率圆角、柔和环境阴影、珍珠/钛金微渐变底面与极细微光边框。
 */
@Composable
fun SmdafWalletCardSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = LocalSmdafDesignTokens.current.radius.walletCard,
    elevation: Dp = 18.dp,
    accentTint: Color = Color.Unspecified,
    shape: Shape = remember(cornerRadius) { SmdafSquircleShape(cornerRadius) },
    content: @Composable ColumnScope.() -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val cardBrush = remember(isDark, accentTint) {
        val baseTop = if (isDark) Color(0xFF20232A) else Color(0xFFFFFFFF)
        val baseBottom = if (isDark) Color(0xFF17191E) else Color(0xFFF7F8FA)
        val tintedTop = if (accentTint != Color.Unspecified) {
            lerp(baseTop, accentTint, if (isDark) 0.12f else 0.06f)
        } else {
            baseTop
        }
        val tintedBottom = if (accentTint != Color.Unspecified) {
            lerp(baseBottom, accentTint, if (isDark) 0.06f else 0.025f)
        } else {
            baseBottom
        }
        Brush.verticalGradient(colors = listOf(tintedTop, tintedBottom))
    }
    val borderBrush = remember(isDark) {
        if (isDark) {
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.14f),
                    Color.White.copy(alpha = 0.05f),
                ),
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.92f),
                    Color(0xFFDCE0E6).copy(alpha = 0.72f),
                ),
            )
        }
    }
    val shadowColor = if (isDark) Color.Black.copy(alpha = 0.62f) else Color(0xFF0E1320).copy(alpha = 0.18f)

    Box(
        modifier = modifier
            .shadow(
                elevation = elevation.coerceAtLeast(0.dp),
                shape = shape,
                clip = false,
                ambientColor = shadowColor,
                spotColor = shadowColor,
            )
            .clip(shape)
            .background(brush = cardBrush)
            .border(BorderStroke(0.75.dp, borderBrush), shape = shape),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            content = content,
        )
    }
}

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

/** 基于 Compose Shimmer 的柔和骨架占位块，避免加载前后产生高度跳变与灰底闪烁。 */
@Composable
fun SmdafShimmerBox(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(LocalSmdafDesignTokens.current.radius.media),
) {
    val shimmer = rememberShimmer(shimmerBounds = ShimmerBounds.Window)
    Box(
        modifier = modifier
            .clip(shape)
            .shimmer(shimmer)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)),
    )
}

/**
 * 定制下拉刷新容器：毛玻璃浮动胶囊 + 跟随拉动弧形进度 + 阈值轻触觉 + 柔和阻尼内容位移。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmdafPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    hazeState: HazeState,
    topIndicatorPadding: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val pullState = rememberPullToRefreshState()
    val haptic = LocalHapticFeedback.current
    var thresholdHapticFired by remember { mutableStateOf(false) }

    LaunchedEffect(pullState.distanceFraction >= 1f, isRefreshing) {
        val reached = pullState.distanceFraction >= 1f
        if (reached && !isRefreshing && !thresholdHapticFired) {
            thresholdHapticFired = true
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        } else if (!reached) {
            thresholdHapticFired = false
        }
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        state = pullState,
        modifier = modifier,
        indicator = {
            val fraction = pullState.distanceFraction
            val visible = isRefreshing || fraction > 0.05f
            val indicatorScale by animateFloatAsState(
                targetValue = when {
                    isRefreshing -> 1f
                    fraction >= 1f -> 1f
                    else -> (0.85f + 0.15f * fraction.coerceIn(0f, 1f))
                },
                animationSpec = SmdafMotion.quickSpatialSpring(),
                label = "refresh-pill-scale",
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topIndicatorPadding + 8.dp),
            ) {
                AnimatedVisibility(
                    visible = visible,
                    enter = fadeIn(tween(SmdafMotion.QuickFadeMillis)),
                    exit = fadeOut(tween(SmdafMotion.QuickFadeMillis)),
                ) {
                    val label = when {
                        isRefreshing -> "正在同步…"
                        fraction >= 1f -> "松手更新"
                        else -> "下拉同步"
                    }
                    Row(
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = indicatorScale
                                scaleY = indicatorScale
                                val pullOffset = if (isRefreshing) 0f else (fraction.coerceIn(0f, 1.2f) - 1f) * 10.dp.toPx()
                                translationY = pullOffset
                            }
                            .clip(CircleShape)
                            .smdafGlassSurface(
                                hazeState = hazeState,
                                style = SmdafGlassStyle.Regular,
                            )
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            CircularProgressIndicator(
                                progress = { fraction.coerceIn(0f, 1f) },
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                            )
                        }
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val dragFraction = pullState.distanceFraction.coerceIn(0f, 1.4f)
                    translationY = (dragFraction * 22.dp.toPx()).coerceAtMost(28.dp.toPx())
                },
        ) {
            content()
        }
    }
}
