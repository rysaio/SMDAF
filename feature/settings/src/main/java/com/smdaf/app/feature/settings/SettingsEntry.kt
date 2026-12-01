package com.smdaf.app.feature.settings

import androidx.compose.runtime.Composable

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
