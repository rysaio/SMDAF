package com.smdaf.app.ui.designsystem

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/** 顶层根内容区共享的 Haze 状态，供底栏采样背后滑过的视频色彩。 */
val LocalFeedHazeState = staticCompositionLocalOf<HazeState?> { null }

/** 托管于路由宿主之上的关注页顶栏 Haze 状态，避免视频页返回时重建 HazeState 触发顶栏重刷闪烁。 */
val LocalTopBarHazeState = staticCompositionLocalOf<HazeState?> { null }

private val DarkTranslucentBase = Color(0xFF0A0A0C)
private val LightTranslucentBase = Color(0xFFFAFAFC)

/**
 * 统一上下栏微透模糊材质：
 * - 深色模式下为基本纯黑（`#0A0A0C`），透过轻微高斯模糊隐约透出底层视频封面的色彩；
 * - 浅色模式下为高透纯白微模糊；
 * - 无 Haze 宿主（如 Preview）时优雅降级为高不透明度微透纯色。
 */
@Composable
fun Modifier.smdafTranslucentBar(
    hazeState: HazeState? = LocalFeedHazeState.current,
    blurRadius: Dp = 22.dp,
    mask: Brush? = null,
): Modifier {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val baseColor = if (isDark) DarkTranslucentBase else LightTranslucentBase
    if (hazeState == null) {
        return this.background(baseColor.copy(alpha = if (isDark) 0.92f else 0.94f))
    }
    val style = remember(baseColor, isDark, blurRadius) {
        HazeStyle(
            backgroundColor = baseColor,
            tint = HazeTint(color = baseColor.copy(alpha = if (isDark) 0.78f else 0.78f)),
            blurRadius = blurRadius,
            noiseFactor = if (isDark) 0.02f else 0.015f,
            fallbackTint = HazeTint(color = baseColor.copy(alpha = if (isDark) 0.92f else 0.94f)),
        )
    }
    return this.hazeEffect(state = hazeState, style = style) { this.mask = mask }
}
