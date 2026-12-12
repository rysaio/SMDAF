package com.smdaf.app.feature.update

import android.app.Application
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.composables.icons.lucide.CircleArrowUp
import com.composables.icons.lucide.Lucide

private val LocalAppUpdate = staticCompositionLocalOf<AppUpdateViewModel?> { null }

/** 更新宿主：持有更新状态并渲染更新弹窗，在应用根组合挂载一次。 */
@Composable
fun AppUpdateHost(currentVersion: String, content: @Composable () -> Unit) {
    val application = LocalContext.current.applicationContext as Application
    val factory = remember(application, currentVersion) {
        viewModelFactory { initializer { AppUpdateViewModel(application, currentVersion) } }
    }
    val updater: AppUpdateViewModel = viewModel(factory = factory)
    CompositionLocalProvider(LocalAppUpdate provides updater) {
        content()
        AppUpdatePrompt(updater, currentVersion)
    }
}

/** 在应用运行期间（例如回到首页）静默触发更新检查；发现新版本且未跳过/稍后时自动弹窗。 */
@Composable
fun rememberAppUpdateChecker(): () -> Unit {
    val updater = LocalAppUpdate.current
    return remember(updater) { { updater?.checkForUpdate() } }
}

/** 我的页右上角更新入口；无更新或已跳过时不显示。 */
@Composable
fun AppUpdateButton() {
    val updater = LocalAppUpdate.current ?: return
    if (!updater.hasUpdate) return
    IconButton(onClick = updater::openDialog) {
        Icon(Lucide.CircleArrowUp, contentDescription = stringResource(R.string.app_update_entry))
    }
}
