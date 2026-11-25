package com.smdaf.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.smdaf.app.di.AppContainer
import com.smdaf.app.di.SimpleViewModelFactory

/** 创建并缓存设置页 ViewModel。 */
@Composable
fun rememberSettingsViewModel(container: AppContainer): SettingsViewModel = viewModel(
    key = "settings",
    factory = remember(container) { SimpleViewModelFactory { SettingsViewModel(container) } },
)

/** 设置页功能模块统一入口。 */
@Composable
fun SettingsEntry(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onLogin: () -> Unit,
) {
    SettingsScreen(
        viewModel = viewModel,
        onBack = onBack,
        onLogin = onLogin,
    )
}
