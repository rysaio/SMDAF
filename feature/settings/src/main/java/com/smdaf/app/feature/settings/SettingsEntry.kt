package com.smdaf.app.feature.settings

import androidx.compose.runtime.Composable
import com.smdaf.app.navigation.SettingsCategory

/** 设置页功能模块统一入口。 */
@Composable
fun SettingsEntry(
    viewModel: SettingsViewModel,
    category: SettingsCategory? = null,
    onOpenCategory: (SettingsCategory) -> Unit = {},
    onBack: () -> Unit,
    onLogin: () -> Unit,
) {
    SettingsScreen(
        viewModel = viewModel,
        category = category,
        onOpenCategory = onOpenCategory,
        onBack = onBack,
        onLogin = onLogin,
    )
}
