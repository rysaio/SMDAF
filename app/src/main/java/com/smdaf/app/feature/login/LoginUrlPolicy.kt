/*
 * 登录 WebView 只允许主页面停留在 B 站 HTTPS 域，避免跳转到任意网页或本地文件。
 */
package com.smdaf.app.feature.login

import java.net.URI

internal fun isTrustedBilibiliLoginUrl(value: String): Boolean {
    val uri = runCatching { URI(value) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null) return false
    if (uri.port != -1 && uri.port != 443) return false

    val host = uri.host?.trimEnd('.')?.lowercase() ?: return false
    return host == "bilibili.com" || host.endsWith(".bilibili.com")
}
