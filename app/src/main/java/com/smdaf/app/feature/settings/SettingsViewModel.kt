package com.smdaf.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.agent.gateway.AgentGatewayStatus
import com.smdaf.app.core.security.SecretVault
import com.smdaf.app.di.AppContainer
import com.smdaf.app.domain.SmdafSettings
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

class SettingsViewModel(
    private val container: AppContainer,
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        SettingsUiState(hasAiKey = container.secrets.has(SecretVault.AI_API_KEY)),
    )
    val state: StateFlow<SettingsUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            container.settings.settings.collect { settings ->
                mutableState.update { it.copy(settings = settings) }
            }
        }
        viewModelScope.launch {
            container.agentGateway.status.collect { status ->
                mutableState.update { it.copy(agentStatus = status) }
            }
        }
        refreshAccount()
    }

    fun saveAi(endpoint: String, model: String, apiKey: String) {
        viewModelScope.launch {
            container.settings.saveAi(endpoint, model)
            if (apiKey.isNotBlank()) {
                container.secrets.put(SecretVault.AI_API_KEY, apiKey)
            }
            mutableState.update {
                it.copy(
                    hasAiKey = container.secrets.has(SecretVault.AI_API_KEY),
                    message = "AI 配置已保存在本机",
                )
            }
        }
    }

    fun clearAiKey() {
        container.secrets.put(SecretVault.AI_API_KEY, null)
        mutableState.update {
            it.copy(hasAiKey = false, message = "AI 密钥已清除")
        }
    }

    fun setAgentEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.settings.setAgentEnabled(enabled)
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
            container.settings.setAgentPort(port)
            mutableState.update { it.copy(message = "Agent 端口已更新") }
        }
    }

    fun revealToken() {
        mutableState.update {
            it.copy(revealedAgentToken = container.secrets.get(SecretVault.AGENT_TOKEN))
        }
    }

    fun hideToken() {
        mutableState.update { it.copy(revealedAgentToken = null) }
    }

    fun rotateToken() {
        mutableState.update {
            it.copy(
                revealedAgentToken = container.rotateAgentToken(),
                message = "Agent Token 已轮换，旧 Token 立即失效",
            )
        }
    }

    fun clearMessage() {
        mutableState.update { it.copy(message = null) }
    }

    fun refreshAccount() {
        viewModelScope.launch {
            runCatching { container.bilibiliApi.nav() }
                .onSuccess { nav ->
                    mutableState.update {
                        it.copy(loggedIn = nav.isLogin, accountName = nav.uname)
                    }
                }
        }
    }

    fun logout() {
        container.clearBilibiliSession()
        mutableState.update {
            it.copy(loggedIn = false, accountName = "", message = "已在浏览器存储中退出 B 站")
        }
    }
}

