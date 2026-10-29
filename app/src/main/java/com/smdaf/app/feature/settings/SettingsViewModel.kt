package com.smdaf.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.agent.gateway.AgentGatewayStatus
import com.smdaf.app.core.security.SecretVault
import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.di.AppContainer
import com.smdaf.app.domain.SmdafSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: SmdafSettings = SmdafSettings(),
    val hasAiKey: Boolean = false,
    val agentStatus: AgentGatewayStatus = AgentGatewayStatus(),
    val revealedAgentToken: String? = null,
    val loggedIn: Boolean = false,
    val accountName: String = "",
    val message: String? = null,
)

internal interface SettingsGateway {
    val settings: Flow<SmdafSettings>
    val agentStatus: Flow<AgentGatewayStatus>
    val hasAiKey: Boolean

    suspend fun saveAi(endpoint: String, model: String)
    fun putAiKey(apiKey: String?)
    suspend fun setAgentEnabled(enabled: Boolean)
    suspend fun setAgentPort(port: Int)
    fun getAgentToken(): String?
    fun rotateAgentToken(): String
}

private class ContainerSettingsGateway(
    private val container: AppContainer,
) : SettingsGateway {
    override val settings: Flow<SmdafSettings> = container.settings.settings
    override val agentStatus: Flow<AgentGatewayStatus> = container.agentGateway.status
    override val hasAiKey: Boolean
        get() = container.secrets.has(SecretVault.AI_API_KEY)

    override suspend fun saveAi(endpoint: String, model: String) {
        container.settings.saveAi(endpoint, model)
    }

    override fun putAiKey(apiKey: String?) {
        container.secrets.put(SecretVault.AI_API_KEY, apiKey)
    }

    override suspend fun setAgentEnabled(enabled: Boolean) {
        container.settings.setAgentEnabled(enabled)
    }

    override suspend fun setAgentPort(port: Int) {
        container.settings.setAgentPort(port)
    }

    override fun getAgentToken(): String? =
        container.secrets.get(SecretVault.AGENT_TOKEN)

    override fun rotateAgentToken(): String =
        container.rotateAgentToken()
}

class SettingsViewModel internal constructor(
    private val gateway: SettingsGateway,
    private val readAccount: suspend () -> NavData,
    private val clearSession: () -> Unit,
) : ViewModel() {
    constructor(container: AppContainer) : this(
        gateway = ContainerSettingsGateway(container),
        readAccount = container.bilibiliApi::nav,
        clearSession = container::clearBilibiliSession,
    )

    private val mutableState = MutableStateFlow(
        SettingsUiState(hasAiKey = gateway.hasAiKey),
    )
    val state: StateFlow<SettingsUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            gateway.settings.collect { settings ->
                mutableState.update { it.copy(settings = settings) }
            }
        }
        viewModelScope.launch {
            gateway.agentStatus.collect { status ->
                mutableState.update { it.copy(agentStatus = status) }
            }
        }
        refreshAccount()
    }

    fun saveAi(endpoint: String, model: String, apiKey: String) {
        viewModelScope.launch {
            gateway.saveAi(endpoint, model)
            if (apiKey.isNotBlank()) {
                gateway.putAiKey(apiKey)
            }
            mutableState.update {
                it.copy(
                    hasAiKey = gateway.hasAiKey,
                    message = "AI 配置已保存在本机",
                )
            }
        }
    }

    fun clearAiKey() {
        gateway.putAiKey(null)
        mutableState.update {
            it.copy(hasAiKey = false, message = "AI 密钥已清除")
        }
    }

    fun setAgentEnabled(enabled: Boolean) {
        viewModelScope.launch {
            gateway.setAgentEnabled(enabled)
            if (enabled) revealToken()
        }
    }

    fun setAgentPort(portText: String) {
        val port = portText.toIntOrNull()
        if (port == null || port !in 1024..65535) {
            mutableState.update { it.copy(message = "端口必须为 1024 到 65535") }
            return
        }
        viewModelScope.launch {
            gateway.setAgentPort(port)
            mutableState.update { it.copy(message = "Agent 端口已更新") }
        }
    }

    fun revealToken() {
        mutableState.update {
            it.copy(revealedAgentToken = gateway.getAgentToken())
        }
    }

    fun hideToken() {
        mutableState.update { it.copy(revealedAgentToken = null) }
    }

    fun rotateToken() {
        mutableState.update {
            it.copy(
                revealedAgentToken = gateway.rotateAgentToken(),
                message = "Agent Token 已轮换，旧 Token 立即失效",
            )
        }
    }

    fun clearMessage() {
        mutableState.update { it.copy(message = null) }
    }

    fun refreshAccount() {
        viewModelScope.launch {
            runCatching { readAccount() }
                .onSuccess { nav ->
                    mutableState.update {
                        it.copy(loggedIn = nav.isLogin, accountName = nav.uname)
                    }
                }
        }
    }

    fun logout() {
        clearSession()
        mutableState.update {
            it.copy(loggedIn = false, accountName = "", message = "已在浏览器存储中退出 B 站")
        }
    }
}

