package com.smdaf.app

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.feature.update.AppUpdateButton
import com.smdaf.app.feature.update.AppUpdateHost
import com.smdaf.app.feature.update.ManualUpdateCheckResult
import com.smdaf.app.feature.update.rememberAppUpdateController
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.smdaf.app.feature.video.player.engine.rife.RifeService
import com.smdaf.app.ui.ShaderPrewarmer
import com.smdaf.app.ui.applyPreferredHighRefreshRate
import com.smdaf.app.ui.theme.LocalAppBrightness
import com.smdaf.app.ui.theme.LocalAppBrightnessPreview
import com.smdaf.app.ui.theme.LocalDiscoverAmbientStrength
import com.smdaf.app.ui.theme.LocalDiscoverAmbientStrengthPreview
import com.smdaf.app.ui.theme.SmdafTheme

class MainActivity : ComponentActivity() {
    private var openRifeTasksNonce by mutableIntStateOf(0)

    private fun consumeLaunchIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(RifeService.EXTRA_OPEN_RIFE_TASKS, false) == true) {
            intent.removeExtra(RifeService.EXTRA_OPEN_RIFE_TASKS)
            openRifeTasksNonce += 1
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consumeLaunchIntent(intent)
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
                SmdafTheme {
                    val updateChannelFlow = remember(container) {
                        container.settings.settings.map { it.updateChannel }.distinctUntilChanged()
                    }
                    AppUpdateHost(
                        currentVersion = BuildConfig.VERSION_NAME,
                        updateChannelFlow = updateChannelFlow,
                    ) {
                        val updateController = rememberAppUpdateController()
                        SmdafApp(
                            container = container,
                            homeTopBarActions = { AppUpdateButton() },
                            isCheckingUpdate = updateController?.isChecking == true,
                            onCheckForUpdate = { channel, onNotice ->
                                updateController?.checkManually(channel) { result ->
                                    when (result) {
                                        ManualUpdateCheckResult.UP_TO_DATE -> onNotice("当前无更新")
                                        ManualUpdateCheckResult.FAILED -> onNotice("检查更新失败，请稍后重试")
                                        ManualUpdateCheckResult.OPENED_DIALOG -> Unit
                                    }
                                }
                            },
                            openRifeTasksNonce = openRifeTasksNonce,
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeLaunchIntent(intent)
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
