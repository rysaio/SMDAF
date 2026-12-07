package com.smdaf.app.feature.login

import androidx.compose.runtime.Composable

/** App/TV 端 OAuth 授权会话请求结果。 */
data class AppAuthChallenge(
    val authCode: String,
    val confirmUrl: String,
)

/** 轮询 App/TV 端授权确认状态。 */
enum class AppAuthPollStatus {
    PENDING,
    SUCCESS,
    EXPIRED,
    FAILED,
}

/** B 站登录功能模块统一入口（支持内嵌 App 端 OAuth 授权与传统网页登录）。 */
@Composable
fun LoginEntry(
    onClose: () -> Unit,
    onLoggedIn: () -> Unit,
    requestAppAuth: (suspend () -> AppAuthChallenge)? = null,
    pollAppAuth: (suspend (String) -> AppAuthPollStatus)? = null,
) {
    LoginScreen(
        onClose = onClose,
        onLoggedIn = onLoggedIn,
        requestAppAuth = requestAppAuth,
        pollAppAuth = pollAppAuth,
    )
}
