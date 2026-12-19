package com.smdaf.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import com.smdaf.app.core.ui.R

/**
 * 视频详情页主标题英文/数字专用字体（Apache 2.0，Roboto Condensed Bold，~110KB）：
 * 对齐参考图中 YouTube Sans 紧凑修长、偏重且锐利的拉丁字形，中文字符仍回退系统无衬线字体避免过重发糊。
 */
val VideoDetailLatinTitleFontFamily = FontFamily(
    Font(resId = R.font.roboto_condensed_bold, weight = FontWeight.Bold),
)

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
