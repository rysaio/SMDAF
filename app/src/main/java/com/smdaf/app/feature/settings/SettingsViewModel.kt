package com.smdaf.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.core.security.SecretVault
import com.smdaf.app.core.settings.SettingsStore
import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.di.AppContainer
import com.smdaf.app.domain.PlayerAspectMode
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
    val loggedIn: Boolean = false,
    val accountName: String = "",
    val message: String? = null,
)

internal interface SettingsGateway {
    val settings: Flow<SmdafSettings>
    val hasAiKey: Boolean

    suspend fun saveAi(endpoint: String, model: String)
    suspend fun setFontScale(fontScale: Float)
    suspend fun setNotificationsEnabled(enabled: Boolean)
    suspend fun setBackgroundPlayback(enabled: Boolean)
    suspend fun setAutoPlayOnOpen(enabled: Boolean)
    suspend fun setMiniPlayerOnExit(enabled: Boolean)
    suspend fun setPlayerSingleLoop(enabled: Boolean)
    suspend fun setAutoPlayPlaylistSwitch(enabled: Boolean)
    suspend fun setPlayerAspectMode(mode: PlayerAspectMode)
    fun putAiKey(apiKey: String?)
}

private class ContainerSettingsGateway(
    private val container: AppContainer,
) : SettingsGateway {
    override val settings: Flow<SmdafSettings> = container.settings.settings
    override val hasAiKey: Boolean
        get() = container.secrets.has(SecretVault.AI_API_KEY)

    override suspend fun saveAi(endpoint: String, model: String) {
        container.settings.saveAi(endpoint, model)
    }

    override suspend fun setFontScale(fontScale: Float) {
        container.settings.setFontScale(fontScale)
    }

    override suspend fun setNotificationsEnabled(enabled: Boolean) {
        container.settings.setNotificationsEnabled(enabled)
    }

    override suspend fun setBackgroundPlayback(enabled: Boolean) {
        container.settings.setBackgroundPlayback(enabled)
    }

    override suspend fun setAutoPlayOnOpen(enabled: Boolean) {
        container.settings.setAutoPlayOnOpen(enabled)
    }

    override suspend fun setMiniPlayerOnExit(enabled: Boolean) {
        container.settings.setMiniPlayerOnExit(enabled)
    }

    override suspend fun setPlayerSingleLoop(enabled: Boolean) {
        container.settings.setPlayerSingleLoop(enabled)
    }

    override suspend fun setAutoPlayPlaylistSwitch(enabled: Boolean) {
        container.settings.setAutoPlayPlaylistSwitch(enabled)
    }

    override suspend fun setPlayerAspectMode(mode: PlayerAspectMode) {
        container.settings.setPlayerAspectMode(mode)
    }

    override fun putAiKey(apiKey: String?) {
        container.secrets.put(SecretVault.AI_API_KEY, apiKey)
    }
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
        refreshAccount()
    }

    fun updateFontScale(fontScale: Float) {
        val clamped = fontScale.coerceIn(SettingsStore.MIN_FONT_SCALE, SettingsStore.MAX_FONT_SCALE)
        updateSetting("字号配置保存失败") {
            gateway.setFontScale(clamped)
        }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        updateSetting("通知设置保存失败") {
            gateway.setNotificationsEnabled(enabled)
        }
    }

    fun setBackgroundPlayback(enabled: Boolean) {
        updateSetting("后台播放设置保存失败") {
            gateway.setBackgroundPlayback(enabled)
        }
    }

    fun setAutoPlayOnOpen(enabled: Boolean) {
        updateSetting("进入视频直接播放设置保存失败") {
            gateway.setAutoPlayOnOpen(enabled)
        }
    }

    fun setMiniPlayerOnExit(enabled: Boolean) {
        updateSetting("退出视频迷你播放条设置保存失败") {
            gateway.setMiniPlayerOnExit(enabled)
        }
    }

    fun setPlayerSingleLoop(enabled: Boolean) {
        updateSetting("单集循环设置保存失败") {
            gateway.setPlayerSingleLoop(enabled)
        }
    }

    fun setAutoPlayPlaylistSwitch(enabled: Boolean) {
        updateSetting("合集自动播放设置保存失败") {
            gateway.setAutoPlayPlaylistSwitch(enabled)
        }
    }

    fun setPlayerAspectMode(mode: PlayerAspectMode) {
        updateSetting("画面比例设置保存失败") {
            gateway.setPlayerAspectMode(mode)
        }
    }

    fun showMessage(text: String) {
        mutableState.update { it.copy(message = text) }
    }

    private fun updateSetting(fallbackError: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(message = error.message ?: fallbackError)
                }
            }
        }
    }

    fun saveAi(endpoint: String, model: String, apiKey: String) {
        viewModelScope.launch {
            try {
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
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        hasAiKey = gateway.hasAiKey,
                        message = error.message ?: "AI 配置保存失败",
                    )
                }
            }
        }
    }

    fun clearAiKey() {
        gateway.putAiKey(null)
        mutableState.update {
            it.copy(hasAiKey = false, message = "AI 密钥已清除")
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

