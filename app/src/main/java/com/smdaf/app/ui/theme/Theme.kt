package com.smdaf.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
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
    outline = NightHairline,
    error = ErrorDark,
)

@Composable
fun SmdafTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    fontScale: Float = 1f,
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkColors else LightColors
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
    ) {
        MaterialTheme(
            colorScheme = colors,
            typography = SmdafTypography,
            content = content,
        )
    }
}
