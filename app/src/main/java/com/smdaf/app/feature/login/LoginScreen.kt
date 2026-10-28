package com.smdaf.app.feature.login

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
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
    LaunchedEffect(Unit) {
        while (isActive) {
            if (hasBilibiliSession()) {
                onLoggedIn()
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
                title = {
                    Column {
                        Text("登录 B 站", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "登录态只保存在本机 WebView",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, contentDescription = "关闭登录")
                    }
                },
            )
        },
    ) { padding ->
        AndroidView(
            factory = { context ->
                WebView(context).apply {
                    val target = this
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = true
                    CookieManager.getInstance().apply {
                        setAcceptCookie(true)
                        setAcceptThirdPartyCookies(target, true)
                    }
                    webViewClient = WebViewClient()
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

