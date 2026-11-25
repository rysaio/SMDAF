package com.smdaf.app.ui.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** SMDAF 间距设计令牌。 */
@Immutable
data class SmdafSpacing(
    val pageHorizontal: Dp = 12.dp,
    val cardInnerHorizontal: Dp = 10.dp,
    val cardOverlap: Dp = 20.dp,
    val gridGap: Dp = 10.dp,
)

/** SMDAF 圆角设计令牌。 */
@Immutable
data class SmdafRadius(
    val card: Dp = 18.dp,
    val media: Dp = 12.dp,
    val pill: Dp = 999.dp,
    val badge: Dp = 5.dp,
    val walletCard: Dp = 26.dp,
    val walletMedia: Dp = 16.dp,
    val walletSheetCard: Dp = 20.dp,
)

/** 扁平书签叠卡顶部柔和阴影令牌：替代硬边框与高海拔投影。 */
@Immutable
data class SmdafFlatShadowTokens(
    val shadowHeight: Dp = 12.dp,
    val lightShadowAlpha: Float = 0.055f,
    val darkShadowAlpha: Float = 0.22f,
    val lightHighlightAlpha: Float = 0.72f,
    val darkHighlightAlpha: Float = 0.08f,
)

/** 应用级统一前端设计令牌集合。 */
@Immutable
data class SmdafDesignTokens(
    val spacing: SmdafSpacing = SmdafSpacing(),
    val radius: SmdafRadius = SmdafRadius(),
    val flatShadow: SmdafFlatShadowTokens = SmdafFlatShadowTokens(),
)

val LocalSmdafDesignTokens = staticCompositionLocalOf { SmdafDesignTokens() }
