package com.smdaf.app.feature.login

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.smdaf.app.ui.components.DeferredPageContent
import com.smdaf.app.ui.designsystem.SmdafIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private enum class LoginMode {
    APP_OAUTH,
    WEB_LOGIN,
}

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(
    onClose: () -> Unit,
    onLoggedIn: () -> Unit,
    requestAppAuth: (suspend () -> AppAuthChallenge)? = null,
    pollAppAuth: (suspend (String) -> AppAuthPollStatus)? = null,
) {
    val supportsAppAuth = requestAppAuth != null && pollAppAuth != null
    val context = LocalContext.current
    val webView = remember { mutableStateOf<WebView?>(null) }
    var finished by remember { mutableStateOf(false) }
    var mode by remember {
        mutableStateOf(if (supportsAppAuth) LoginMode.APP_OAUTH else LoginMode.WEB_LOGIN)
    }
    var authNonce by remember { mutableIntStateOf(0) }
    var challenge by remember { mutableStateOf<AppAuthChallenge?>(null) }
    var loadingChallenge by remember { mutableStateOf(false) }
    var statusText by remember {
        mutableStateOf("在下方登录并点击「确认登录」，一次授权即可启用 App 端原生 gRPC 音视频流")
    }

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

    // App 端 OAuth 授权：拉取官方确认链接并加载到受信任内嵌 WebView
    LaunchedEffect(mode, authNonce, supportsAppAuth) {
        if (mode != LoginMode.APP_OAUTH || requestAppAuth == null) return@LaunchedEffect
        loadingChallenge = true
        challenge = null
        statusText = "正在申请 B 站 App 端授权通道..."
        runCatching { requestAppAuth() }
            .onSuccess { issued ->
                challenge = issued
                loadingChallenge = false
                statusText = "在下方登录并点击「确认登录」即可启用 App 端原生 gRPC 高码率流"
                if (isBilibiliLoginFlowUrl(issued.confirmUrl)) {
                    webView.value?.loadUrl(issued.confirmUrl)
                }
            }
            .onFailure { err ->
                loadingChallenge = false
                statusText = err.message ?: "申请 App 端授权失败，请点击刷新或切换网页登录"
            }
    }

    // App 端 OAuth 轮询：用户点击确认（或跳转 B 站 App 确认）后自动完成登录
    LaunchedEffect(mode, challenge?.authCode) {
        val activeCode = challenge?.authCode ?: return@LaunchedEffect
        val poller = pollAppAuth ?: return@LaunchedEffect
        if (mode != LoginMode.APP_OAUTH) return@LaunchedEffect
        while (isActive && !finished && mode == LoginMode.APP_OAUTH) {
            delay(2_000)
            val poll = runCatching { poller(activeCode) }.getOrDefault(AppAuthPollStatus.PENDING)
            when (poll) {
                AppAuthPollStatus.PENDING -> Unit
                AppAuthPollStatus.SUCCESS -> {
                    statusText = "App 端授权成功，正在同步账号与音视频通道..."
                    completeLogin()
                    break
                }
                AppAuthPollStatus.EXPIRED -> {
                    statusText = "当前授权已过期，请点击「刷新」重新获取"
                    break
                }
                AppAuthPollStatus.FAILED -> {
                    statusText = "授权确认失败，请点击「刷新」重试或切换网页登录"
                    break
                }
            }
        }
    }

    // 传统网页登录模式：监听 CookieManager 中的 SESSDATA
    LaunchedEffect(mode) {
        if (mode != LoginMode.WEB_LOGIN) return@LaunchedEffect
        webView.value?.loadUrl(WEB_LOGIN_URL)
        while (isActive && !finished && mode == LoginMode.WEB_LOGIN) {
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
                        Icon(SmdafIcons.Close, contentDescription = "关闭登录")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (supportsAppAuth) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = mode == LoginMode.APP_OAUTH,
                        onClick = { mode = LoginMode.APP_OAUTH },
                        label = { Text("App 端授权（推荐）") },
                    )
                    FilterChip(
                        selected = mode == LoginMode.WEB_LOGIN,
                        onClick = { mode = LoginMode.WEB_LOGIN },
                        label = { Text("网页登录") },
                    )
                }
                if (mode == LoginMode.APP_OAUTH) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (loadingChallenge) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                            }
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            challenge?.confirmUrl?.let { confirmUrl ->
                                TextButton(
                                    onClick = {
                                        val deepLink = "bilibili://browser/?url=${Uri.encode(confirmUrl)}"
                                        val launched = runCatching {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(deepLink)),
                                            )
                                            true
                                        }.getOrDefault(false)
                                        if (!launched) {
                                            runCatching {
                                                context.startActivity(
                                                    Intent(Intent.ACTION_VIEW, Uri.parse(confirmUrl)),
                                                )
                                            }
                                        }
                                    },
                                ) {
                                    Text("跳转 B 站")
                                }
                            }
                            TextButton(
                                onClick = { authNonce += 1 },
                                enabled = !loadingChallenge,
                            ) {
                                Text("刷新")
                            }
                        }
                    }
                }
            }

            DeferredPageContent(key = "login-webview") {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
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
                                        if (mode == LoginMode.APP_OAUTH) {
                                            // 在 App 端授权模式下，网页端登录完可能先跳主站，重新拉回官方授权确认页
                                            challenge?.confirmUrl?.takeIf(::isBilibiliLoginFlowUrl)?.let { confirm ->
                                                view.loadUrl(confirm)
                                            }
                                        } else {
                                            if (hasBilibiliSession()) completeLogin() else cancelLogin()
                                        }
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
                            val initialUrl = if (mode == LoginMode.APP_OAUTH) {
                                challenge?.confirmUrl?.takeIf(::isBilibiliLoginFlowUrl)
                            } else {
                                WEB_LOGIN_URL
                            }
                            if (initialUrl != null) {
                                loadUrl(initialUrl)
                            }
                            webView.value = this
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
            }
        }
    }
}

private const val WEB_LOGIN_URL = "https://passport.bilibili.com/login"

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
