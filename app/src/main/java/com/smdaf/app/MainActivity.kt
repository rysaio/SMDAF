package com.smdaf.app

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.feature.update.AppUpdateButton
import com.smdaf.app.feature.update.AppUpdateHost
import com.smdaf.app.feature.update.rememberAppUpdateChecker
import com.smdaf.app.ui.ShaderPrewarmer
import com.smdaf.app.ui.applyPreferredHighRefreshRate
import com.smdaf.app.ui.theme.LocalAppBrightness
import com.smdaf.app.ui.theme.LocalAppBrightnessPreview
import com.smdaf.app.ui.theme.LocalDiscoverAmbientStrength
import com.smdaf.app.ui.theme.LocalDiscoverAmbientStrengthPreview
import com.smdaf.app.ui.theme.SmdafTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyPreferredHighRefreshRate()
        ShaderPrewarmer.scheduleOnceOnIdle(this, BuildConfig.VERSION_NAME)
        val container = (application as SmdafApplication).container
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle(
                initialValue = SmdafSettings(),
            )
            var previewBrightness by remember { mutableStateOf<Float?>(null) }
            var previewDiscoverAmbientStrength by remember { mutableStateOf<Float?>(null) }
            val effectiveBrightness = previewBrightness ?: settings.appBrightness
            val effectiveDiscoverAmbientStrength =
                previewDiscoverAmbientStrength ?: settings.discoverAmbientStrength
            CompositionLocalProvider(
                LocalAppBrightness provides effectiveBrightness,
                LocalAppBrightnessPreview provides { previewBrightness = it },
                LocalDiscoverAmbientStrength provides effectiveDiscoverAmbientStrength,
                LocalDiscoverAmbientStrengthPreview provides { previewDiscoverAmbientStrength = it },
            ) {
                SmdafTheme(fontScale = settings.fontScale) {
                    AppUpdateHost(currentVersion = BuildConfig.VERSION_NAME) {
                        val checkForUpdate = rememberAppUpdateChecker()
                        SmdafApp(
                            container = container,
                            homeTopBarActions = { AppUpdateButton() },
                            onReturnHome = checkForUpdate,
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyPreferredHighRefreshRate()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyPreferredHighRefreshRate()
    }
}
