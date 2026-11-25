package com.smdaf.app.feature.login

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.smdaf.app.ui.components.DeferredPageContent
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(
    onClose: () -> Unit,
    onLoggedIn: () -> Unit,
) {
    val webView = remember { mutableStateOf<WebView?>(null) }
    var finished by remember { mutableStateOf(false) }

    val completeLogin = {
        if (!finished) {
            finished = true
            onLoggedIn()
        }
    }
    val cancelLogin = {
        if (!finished) {
            finished = true
            onClose()
        }
    }

    LaunchedEffect(Unit) {
        while (isActive && !finished) {
            if (hasBilibiliSession()) {
                completeLogin()
                break
            }
            delay(1_000)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            webView.value?.stopLoading()
            webView.value?.destroy()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("登录 B 站") },
                navigationIcon = {
                    IconButton(onClick = cancelLogin) {
                        Icon(Icons.Default.Close, contentDescription = "关闭登录")
                    }
                },
            )
        },
    ) { padding ->
        DeferredPageContent(key = "login-webview") {
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        val target = this
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            mediaPlaybackRequiresUserGesture = true
                            safeBrowsingEnabled = true
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            allowFileAccess = false
                            allowContentAccess = false
                            setGeolocationEnabled(false)
                        }
                        CookieManager.getInstance().apply {
                            setAcceptCookie(true)
                            setAcceptThirdPartyCookies(target, false)
                        }
                        webViewClient = object : WebViewClient() {
                            private fun interceptUrl(view: WebView, url: String): Boolean {
                                if (!isTrustedBilibiliLoginUrl(url)) return true
                                if (!isBilibiliLoginFlowUrl(url)) {
                                    view.stopLoading()
                                    if (hasBilibiliSession()) completeLogin() else cancelLogin()
                                    return true
                                }
                                return false
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                if (!request.isForMainFrame) return false
                                return interceptUrl(view, request.url.toString())
                            }

                            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                                val targetUrl = url ?: return
                                interceptUrl(view, targetUrl)
                            }
                        }
                        loadUrl("https://passport.bilibili.com/login")
                        webView.value = this
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            )
        }
    }
}

private fun hasBilibiliSession(): Boolean {
    val cookie = CookieManager.getInstance()
        .getCookie("https://www.bilibili.com")
        .orEmpty()
    return cookie.split(';').any { part ->
        val clean = part.trim()
        clean.startsWith("SESSDATA=") &&
            clean.length > "SESSDATA=".length &&
            !clean.contains("deleted", ignoreCase = true)
    }
}
