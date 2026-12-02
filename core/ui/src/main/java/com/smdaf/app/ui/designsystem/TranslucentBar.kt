package com.smdaf.app.ui.designsystem

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials

/** 根页面共享的磨砂背景采样。 */
val LocalFeedHazeState = staticCompositionLocalOf<HazeState?> { null }

object FollowingFeedHazeKey

private val DarkTranslucentBase = Color(0xFF080808)
private val LightTranslucentBase = Color(0xFFFAFAFA)

/**
 * 底栏微透模糊材质：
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

/** 顶栏共用薄磨砂背景，仅底部 2dp 调整透明度，主体保持均匀模糊。 */
@OptIn(ExperimentalHazeMaterialsApi::class, ExperimentalHazeApi::class)
@Composable
fun Modifier.smdafFrostedTopBar(hazeState: HazeState?): Modifier {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val baseColor = if (isDark) DarkTranslucentBase else LightTranslucentBase
    val fallbackColor = baseColor.copy(alpha = if (isDark) 0.92f else 0.94f)
    if (hazeState == null) {
        return this.background(fallbackColor)
    }
    val material = HazeMaterials.thin(containerColor = baseColor)
    val style = remember(material, isDark, fallbackColor) {
        material.copy(
            blurRadius = material.blurRadius * 1.3f,
            tints = material.tints.map { tint ->
                HazeTint(
                    color = tint.color.copy(alpha = tint.color.alpha * 1.2f),
                    blendMode = tint.blendMode,
                )
            },
            noiseFactor = if (isDark) 0.02f else 0.015f,
            fallbackTint = HazeTint(fallbackColor),
        )
    }
    val edgeHeightPx = with(LocalDensity.current) { 2.dp.toPx() }
    val edgeMask = remember(edgeHeightPx) {
        object : ShaderBrush() {
            override fun createShader(size: Size): Shader = LinearGradientShader(
                from = Offset(0f, size.height - edgeHeightPx),
                to = Offset(0f, size.height),
                colors = listOf(Color.Black, Color.Black.copy(alpha = 0.65f)),
            )
        }
    }
    return this.hazeEffect(state = hazeState, style = style) {
        canDrawArea = { it.key == FollowingFeedHazeKey }
        mask = edgeMask
    }
}
