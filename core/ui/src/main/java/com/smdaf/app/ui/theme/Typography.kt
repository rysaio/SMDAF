package com.smdaf.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.core.ui.R

/**
 * 视频详情页主标题英文/数字专用字体（OFL，Barlow Semi Condensed SemiBold）：
 * 约 90% 微收窄比例 + 方圆字怀 + 高 x-height，600 字重竖干/横杠墨量对齐参考图（并避免 700 过粗失衡），中文字符仍走系统无衬线字体。
 */
val VideoDetailLatinTitleFontFamily = FontFamily(
    Font(resId = R.font.barlow_semi_condensed_semibold, weight = FontWeight.SemiBold),
)

/** 系统字号放大时的温和阻尼系数（仅作用于 > 1.0 的系统字体缩放，不影响默认 1.0 字号）。 */
const val APP_FONT_SCALE_UP_DAMPING = 0.35f

/** 应用内字体缩放上限，防止系统「超大/特大」字号把卡片与标题撑破。 */
const val APP_FONT_SCALE_MAX = 1.14f

/**
 * 全局系统大字号阻尼换算：
 * - `systemFontScale <= 1.0f`（默认或更小）原样透传，严格不改变默认字体大小；
 * - `systemFontScale > 1.0f`（系统调大字体）仅保留温和增幅并封顶，兼顾可读性与版面稳定。
 */
fun computeDampedAppFontScale(
    systemFontScale: Float,
    upDamping: Float = APP_FONT_SCALE_UP_DAMPING,
    maxScale: Float = APP_FONT_SCALE_MAX,
): Float {
    if (!systemFontScale.isFinite() || systemFontScale <= 0f) return 1f
    if (systemFontScale <= 1f) return systemFontScale
    return (1f + (systemFontScale - 1f) * upDamping).coerceAtMost(maxScale)
}

/**
 * 控件内部固定视觉字号（忽略系统 `fontScale`，按 `dp` 等效换算为 `sp`）：
 * 适用于固定高度关注胶囊与紧凑按键，避免随系统字号调大裁切或调小发虚。
 */
@Composable
fun fixedControlSp(dpSize: Float): TextUnit = with(LocalDensity.current) { dpSize.dp.toSp() }

/** 纯函数计算受限缩放后的等效 `dp` 字号，供单测校验边界钳制。 */
fun computeClampedControlDp(
    baseSp: Float,
    fontScale: Float,
    minScale: Float = 0.95f,
    maxScale: Float = 1.05f,
): Float = baseSp * fontScale.coerceIn(minScale, maxScale)

/**
 * 顶栏药丸、筛选芯片与紧凑标签的受限字号：
 * 保留极克制的系统字号响应（默认钳制在 `[0.95f, 1.05f]`），防止「发现」「关注」等胶囊或按钮剧烈变形。
 */
@Composable
fun clampedControlSp(
    baseSp: Float,
    minScale: Float = 0.95f,
    maxScale: Float = 1.05f,
): TextUnit {
    val density = LocalDensity.current
    val effectiveDp = computeClampedControlDp(baseSp, density.fontScale, minScale, maxScale)
    return with(density) { effectiveDp.dp.toSp() }
}

private val SmdafPlatformTextStyle = PlatformTextStyle(includeFontPadding = false)
private val SmdafLineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.Both,
)

private val BaseTypography = Typography()

/**
 * YouTube 风格信息密度排版体系：
 * 基于系统默认 `FontFamily.SansSerif`（中文自动映射 Noto Sans CJK / Roboto），
 * 关闭默认字体额外留白并收紧标题行距，实现清晰紧凑的媒体阅读层次。
 */
val SmdafTypography = Typography(
    displayLarge = BaseTypography.displayLarge.copy(
        fontFamily = FontFamily.SansSerif,
        platformStyle = SmdafPlatformTextStyle,
        lineHeightStyle = SmdafLineHeightStyle,
    ),
    displayMedium = BaseTypography.displayMedium.copy(
        fontFamily = FontFamily.SansSerif,
        platformStyle = SmdafPlatformTextStyle,
        lineHeightStyle = SmdafLineHeightStyle,
    ),
    displaySmall = BaseTypography.displaySmall.copy(
        fontFamily = FontFamily.SansSerif,
        platformStyle = SmdafPlatformTextStyle,
        lineHeightStyle = SmdafLineHeightStyle,
    ),
    headlineLarge = BaseTypography.headlineLarge.copy(
        fontFamily = FontFamily.SansSerif,
        platformStyle = SmdafPlatformTextStyle,
        lineHeightStyle = SmdafLineHeightStyle,
    ),
    headlineMedium = BaseTypography.headlineMedium.copy(
        fontFamily = FontFamily.SansSerif,
        platformStyle = SmdafPlatformTextStyle,
        lineHeightStyle = SmdafLineHeightStyle,
    ),
    headlineSmall = BaseTypography.headlineSmall.copy(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        platformStyle = SmdafPlatformTextStyle,
        lineHeightStyle = SmdafLineHeightStyle,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 17.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.15).sp,
        platformStyle = SmdafPlatformTextStyle,
        lineHeightStyle = SmdafLineHeightStyle,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 19.sp,
        letterSpacing = 0.35.sp,
        platformStyle = SmdafPlatformTextStyle,
        lineHeightStyle = SmdafLineHeightStyle,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 18.5.sp,
        letterSpacing = 0.sp,
        platformStyle = SmdafPlatformTextStyle,
        lineHeightStyle = SmdafLineHeightStyle,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        letterSpacing = 0.sp,
        platformStyle = SmdafPlatformTextStyle,
        lineHeightStyle = SmdafLineHeightStyle,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 18.5.sp,
        letterSpacing = 0.sp,
        platformStyle = SmdafPlatformTextStyle,
        lineHeightStyle = SmdafLineHeightStyle,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.sp,
        platformStyle = SmdafPlatformTextStyle,
        lineHeightStyle = SmdafLineHeightStyle,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.5.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.sp,
        platformStyle = SmdafPlatformTextStyle,
        lineHeightStyle = SmdafLineHeightStyle,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.sp,
        platformStyle = SmdafPlatformTextStyle,
        lineHeightStyle = SmdafLineHeightStyle,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 13.sp,
        letterSpacing = 0.sp,
        platformStyle = SmdafPlatformTextStyle,
        lineHeightStyle = SmdafLineHeightStyle,
    ),
)
