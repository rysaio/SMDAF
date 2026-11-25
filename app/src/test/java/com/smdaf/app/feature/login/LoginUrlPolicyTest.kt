/*
 * 验证登录 WebView 的 HTTPS、域名和端口边界。
 */
package com.smdaf.app.feature.login

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginUrlPolicyTest {
    @Test
    fun `allows bilibili https pages`() {
        assertTrue(isTrustedBilibiliLoginUrl("https://passport.bilibili.com/login"))
        assertTrue(isTrustedBilibiliLoginUrl("https://www.bilibili.com/"))
        assertTrue(isTrustedBilibiliLoginUrl("https://bilibili.com:443/"))
    }

    @Test
    fun `blocks external insecure and local pages`() {
        assertFalse(isTrustedBilibiliLoginUrl("https://bilibili.com.evil.invalid/login"))
        assertFalse(isTrustedBilibiliLoginUrl("http://passport.bilibili.com/login"))
        assertFalse(isTrustedBilibiliLoginUrl("file:///sdcard/login.html"))
        assertFalse(isTrustedBilibiliLoginUrl("https://passport.bilibili.com:8443/login"))
        assertFalse(isTrustedBilibiliLoginUrl("https://user@passport.bilibili.com/login"))
    }

    @Test
    fun `login flow policy blocks bilibili main recommendation pages`() {
        assertTrue(isBilibiliLoginFlowUrl("https://passport.bilibili.com/login"))
        assertTrue(isBilibiliLoginFlowUrl("https://account.bilibili.com/account/home"))
        assertFalse(isBilibiliLoginFlowUrl("https://m.bilibili.com/"))
        assertFalse(isBilibiliLoginFlowUrl("https://www.bilibili.com/"))
        assertFalse(isBilibiliLoginFlowUrl("https://bilibili.com/"))
    }
}
