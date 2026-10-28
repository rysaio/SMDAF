package com.smdaf.app.data.bilibili

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

class BilibiliCookieJar(
    private val cookieManager: CookieManager,
) : CookieJar {
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        cookies.forEach { cookieManager.setCookie(url.toString(), it.toString()) }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val header = cookieManager.getCookie(url.toString()).orEmpty()
        if (header.isBlank()) return emptyList()

        return header.split(';').mapNotNull { pair ->
            Cookie.parse(url, pair.trim())
        }
    }
}

