package com.smdaf.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import com.smdaf.app.core.settings.SettingsStore
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafDesignTokens

private val LightColors = lightColorScheme(
    primary = BiliPink,
    onPrimary = Color.White,
    primaryContainer = BiliPinkSoftLight,
    onPrimaryContainer = BiliPinkDarkText,
    secondary = BiliPink,
    onSecondary = Color.White,
    background = Paper,
    onBackground = Ink,
    surface = PaperRaised,
    onSurface = Ink,
    surfaceVariant = PaperLow,
    onSurfaceVariant = InkMuted,
    outline = Hairline,
    error = ErrorLight,
)

private val DarkColors = darkColorScheme(
    primary = BiliPink,
    onPrimary = Color.White,
    primaryContainer = BiliPinkSoftDark,
    onPrimaryContainer = BiliPinkDark,
    secondary = BiliPink,
    onSecondary = Color.White,
    background = Night,
    onBackground = NightText,
    surface = NightRaised,
    onSurface = NightText,
    surfaceVariant = NightLow,
    onSurfaceVariant = NightMuted,
    surfaceContainerLow = NightSurfaceContainerLow,
    outline = NightHairline,
    error = ErrorDark,
)

internal fun smdafColorScheme(darkTheme: Boolean): ColorScheme = if (darkTheme) DarkColors else LightColors

/** 播放器相对详情页其他区域的默认提亮幅度（+20%，上限 100%）。 */
const val PLAYER_BRIGHTNESS_BOOST = 0.20f

/** 当前生效的应用画面亮度（0.30f..1.00f，默认 0.90f）。 */
val LocalAppBrightness = compositionLocalOf { SettingsStore.DEFAULT_APP_BRIGHTNESS }

/** 拖动外观亮度滑块时的实时预览回调（松手后清除并交回持久化值），零磁盘高频写入。 */
val LocalAppBrightnessPreview = staticCompositionLocalOf<(Float?) -> Unit> { {} }

/**
 * 将全局应用亮度（0.30f..1.00f，默认 0.90f）换算为非播放器区域的暗化遮罩透明度。
 * 1.00f 时透明度为 0f（原亮无遮罩），0.90f 时为 0.10f。
 */
fun computeAppDimOverlayAlpha(appBrightness: Float): Float =
    (1f - appBrightness.coerceIn(SettingsStore.MIN_APP_BRIGHTNESS, SettingsStore.MAX_APP_BRIGHTNESS))
        .coerceIn(0f, 1f - SettingsStore.MIN_APP_BRIGHTNESS)

/** 计算播放器实际亮度：在应用亮度基础上提亮 20%（上限 1.00f，保持画质不失真）。 */
fun computePlayerBrightness(appBrightness: Float): Float =
    (appBrightness.coerceIn(SettingsStore.MIN_APP_BRIGHTNESS, SettingsStore.MAX_APP_BRIGHTNESS) + PLAYER_BRIGHTNESS_BOOST)
        .coerceIn(SettingsStore.MIN_APP_BRIGHTNESS, SettingsStore.MAX_APP_BRIGHTNESS)

/** 计算播放器区域的暗化遮罩透明度（对应比详情页其他部分亮 20% 的亮度值）。 */
fun computePlayerDimOverlayAlpha(appBrightness: Float): Float =
    computeAppDimOverlayAlpha(computePlayerBrightness(appBrightness))

/** 在节点内容之上叠加单层暗化遮罩（零额外布局节点、不拦截触控、随 graphicsLayer 同步变换）。 */
fun Modifier.brightnessDimOverlay(dimAlpha: Float): Modifier =
    if (dimAlpha <= 0f) {
        this
    } else {
        drawWithContent {
            drawContent()
            drawRect(Color.Black.copy(alpha = dimAlpha))
        }
    }

@Composable
fun SmdafTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    fontScale: Float = 1f,
    content: @Composable () -> Unit,
) {
    val colors = smdafColorScheme(darkTheme)
    val view = LocalView.current
    if (!view.isInEditMode) {
        LaunchedEffect(view, darkTheme) {
            val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    val baseDensity = LocalDensity.current
    val clampedScale = fontScale.coerceIn(SettingsStore.MIN_FONT_SCALE, SettingsStore.MAX_FONT_SCALE)
    CompositionLocalProvider(
        LocalDensity provides Density(
            density = baseDensity.density,
            fontScale = baseDensity.fontScale * clampedScale,
        ),
        LocalSmdafDesignTokens provides SmdafDesignTokens(),
        LocalContentColor provides colors.onBackground,
    ) {
        MaterialTheme(
            colorScheme = colors,
            typography = SmdafTypography,
            content = content,
        )
    }
}
