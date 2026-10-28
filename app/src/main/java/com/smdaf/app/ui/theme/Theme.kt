package com.smdaf.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val LightColors = lightColorScheme(
    primary = Teal,
    onPrimary = PaperRaised,
    primaryContainer = TealSoft,
    onPrimaryContainer = Ink,
    secondary = Coral,
    onSecondary = PaperRaised,
    background = Paper,
    onBackground = Ink,
    surface = PaperRaised,
    onSurface = Ink,
    surfaceVariant = PaperLow,
    onSurfaceVariant = InkMuted,
    outline = Hairline,
    error = Coral,
)

private val DarkColors = darkColorScheme(
    primary = NightTeal,
    onPrimary = Night,
    primaryContainer = Teal,
    onPrimaryContainer = NightText,
    secondary = Coral,
    onSecondary = NightText,
    background = Night,
    onBackground = NightText,
    surface = NightRaised,
    onSurface = NightText,
    surfaceVariant = NightLow,
    onSurfaceVariant = NightMuted,
    outline = ColorTokens.darkOutline,
    error = Coral,
)

private object ColorTokens {
    val darkOutline = androidx.compose.ui.graphics.Color(0xFF434B46)
}

@Composable
fun SmdafTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkColors else LightColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colors,
        content = content,
    )
}

