package com.smdaf.app.ui.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.valentinilk.shimmer.ShimmerBounds
import com.valentinilk.shimmer.rememberShimmer
import com.valentinilk.shimmer.shimmer
import dev.chrisbanes.haze.HazeState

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
    val motion = LocalSmdafDesignTokens.current.motion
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
                animationSpec = motion.quickSpatialSpring(),
                label = "refresh-pill-scale",
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topIndicatorPadding + 8.dp),
            ) {
                AnimatedVisibility(
                    visible = visible,
                    enter = fadeIn(tween(motion.quickFadeMillis)),
                    exit = fadeOut(tween(motion.quickFadeMillis)),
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
