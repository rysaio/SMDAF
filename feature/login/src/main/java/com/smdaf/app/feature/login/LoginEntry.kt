package com.smdaf.app.feature.login

import androidx.compose.runtime.Composable

/** B 站 WebView 登录功能模块统一入口。 */
@Composable
fun LoginEntry(
    onClose: () -> Unit,
    onLoggedIn: () -> Unit,
) {
    LoginScreen(
        onClose = onClose,
        onLoggedIn = onLoggedIn,
    )
}
