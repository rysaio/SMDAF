package com.smdaf.app.di

import android.content.Context
import android.webkit.CookieManager
import com.smdaf.app.agent.gateway.AgentGateway
import com.smdaf.app.agent.tools.AgentToolRegistry
import com.smdaf.app.core.security.SecretVault
import com.smdaf.app.core.settings.SettingsStore
import com.smdaf.app.data.ai.AiCommentSummarizer
import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.data.bilibili.BilibiliCookieJar
import com.smdaf.app.data.bilibili.PlaybackResolver
import com.smdaf.app.data.comments.CommentQualityFilter
import com.smdaf.app.data.comments.DiscussionService
import com.smdaf.app.data.feed.FollowingRepository
import com.smdaf.app.navigation.AppNavigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
        isLenient = true
    }
    val settings = SettingsStore(context)
    val secrets = SecretVault(context)
    val navigator = AppNavigator()
    private val mutableSessionCleared = MutableSharedFlow<Unit>(
        replay = 1,
        extraBufferCapacity = 1,
    )
    val sessionCleared = mutableSessionCleared.asSharedFlow()

    private val cookieManager = CookieManager.getInstance().apply {
        setAcceptCookie(true)
    }
    private val httpClient = OkHttpClient.Builder()
        .cookieJar(BilibiliCookieJar(cookieManager))
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()
    val bilibiliApi = BilibiliApi(httpClient, json)
    val playbackResolver = PlaybackResolver(bilibiliApi)
    val following = FollowingRepository(bilibiliApi)
    val commentFilter = CommentQualityFilter()
    val summarizer = AiCommentSummarizer(settings, secrets, httpClient, json)
    val discussions = DiscussionService(bilibiliApi, commentFilter, summarizer)
    private val tools = AgentToolRegistry(
        api = bilibiliApi,
        following = following,
        discussions = discussions,
        commentFilter = commentFilter,
        navigator = navigator,
        json = json,
    )
    val agentGateway = AgentGateway(
        scope = scope,
        tools = tools,
        json = json,
        tokenProvider = { secrets.get(SecretVault.AGENT_TOKEN) },
    )

    init {
        if (!secrets.has(SecretVault.AGENT_TOKEN)) {
            secrets.put(SecretVault.AGENT_TOKEN, secrets.randomToken())
        }
        scope.launch {
            settings.settings
                .distinctUntilChanged { old, new ->
                    old.agentEnabled == new.agentEnabled && old.agentPort == new.agentPort
                }
                .collect { current ->
                    if (current.agentEnabled) {
                        agentGateway.start(current.agentPort)
                    } else {
                        agentGateway.stop()
                    }
                }
        }
    }

    fun rotateAgentToken(): String {
        val token = secrets.randomToken()
        secrets.put(SecretVault.AGENT_TOKEN, token)
        return token
    }

    fun clearBilibiliSession() {
        cookieManager.removeAllCookies(null)
        cookieManager.flush()
        following.clear()
        mutableSessionCleared.tryEmit(Unit)
    }

    fun finishLogin() {
        cookieManager.flush()
    }
}

