/*
 * 登录 WebView 只允许主页面停留在 B 站登录认证域名，防止点击网页返回跳转到主站推荐流。
 */
package com.smdaf.app.feature.login

import java.net.URI

private val LOGIN_FLOW_HOSTS = setOf(
    "passport.bilibili.com",
    "account.bilibili.com",
    "passport.biligame.com",
)

internal fun isTrustedBilibiliLoginUrl(value: String): Boolean {
    val uri = runCatching { URI(value) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null) return false
    if (uri.port != -1 && uri.port != 443) return false

    val host = uri.host?.trimEnd('.')?.lowercase() ?: return false
    return host == "bilibili.com" || host.endsWith(".bilibili.com")
}

internal fun isBilibiliLoginFlowUrl(value: String): Boolean {
    if (!isTrustedBilibiliLoginUrl(value)) return false
    val host = runCatching { URI(value).host?.trimEnd('.')?.lowercase() }.getOrNull() ?: return false
    return host in LOGIN_FLOW_HOSTS
}
