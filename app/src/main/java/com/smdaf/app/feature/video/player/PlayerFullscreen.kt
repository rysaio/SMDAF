package com.smdaf.app.feature.video.player

import android.content.pm.ActivityInfo
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

@Composable
internal fun PlayerFullscreen(portrait: Boolean?, onExit: () -> Unit) {
    val activity = LocalActivity.current
    val view = LocalView.current
    BackHandler(enabled = portrait != null, onBack = onExit)
    DisposableEffect(activity, view, portrait) {
        if (activity == null || portrait == null) return@DisposableEffect onDispose {}
        val window = activity.window
        val controller = WindowCompat.getInsetsController(window, view)
        val previousOrientation = activity.requestedOrientation
        val insets = ViewCompat.getRootWindowInsets(view)
        val systemBars = WindowInsetsCompat.Type.systemBars()
        val statusWasVisible = insets?.isVisible(WindowInsetsCompat.Type.statusBars()) != false
        val navWasVisible = insets?.isVisible(WindowInsetsCompat.Type.navigationBars()) != false
        val lightNavigation = controller.isAppearanceLightNavigationBars
        val previousBehavior = controller.systemBarsBehavior
        val previousCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode
        } else {
            0
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        activity.requestedOrientation = if (portrait) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        controller.isAppearanceLightNavigationBars = false
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(systemBars)
        onDispose {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = previousCutoutMode
                }
            }
            activity.requestedOrientation = previousOrientation
            controller.isAppearanceLightNavigationBars = lightNavigation
            controller.systemBarsBehavior = previousBehavior
            if (statusWasVisible) controller.show(WindowInsetsCompat.Type.statusBars())
            if (navWasVisible) controller.show(WindowInsetsCompat.Type.navigationBars())
        }
    }
}
