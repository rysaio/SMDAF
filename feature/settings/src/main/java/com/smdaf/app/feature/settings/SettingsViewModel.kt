package com.smdaf.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.core.security.SecretVault
import com.smdaf.app.core.settings.SettingsStore
import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.domain.DeviceCodecReport
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.domain.VideoCodecPreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: SmdafSettings = SmdafSettings(),
    val deviceCodecReport: DeviceCodecReport = DeviceCodecReport.Fallback,
    val hasAiKey: Boolean = false,
    val loggedIn: Boolean = false,
    val hasAppSession: Boolean = false,
    val accountName: String = "",
    val message: String? = null,
)

internal interface SettingsGateway {
    val settings: Flow<SmdafSettings>
    val hasAiKey: Boolean

    suspend fun saveAi(endpoint: String, model: String)
    suspend fun setFontScale(fontScale: Float)
    suspend fun setAppBrightness(brightness: Float)
    suspend fun setNotificationsEnabled(enabled: Boolean)
    suspend fun setBackgroundPlayback(enabled: Boolean)
    suspend fun setAutoPlayOnOpen(enabled: Boolean)
    suspend fun setMiniPlayerOnExit(enabled: Boolean)
    suspend fun setKeepMiniPlayerOnNewVideo(enabled: Boolean)
    suspend fun setPlayerSingleLoop(enabled: Boolean)
    suspend fun setPlayerListLoop(enabled: Boolean)
    suspend fun setPlayerAspectMode(mode: PlayerAspectMode)
    suspend fun setPlayerPlaybackSpeed(speed: Float)
    suspend fun setPlayerVolume(volume: Float)
    suspend fun setVolumeEqualizerEnabled(enabled: Boolean)
    suspend fun setVideoCodecPreference(preference: VideoCodecPreference)
    suspend fun setPlayerEngine(engine: PlayerEngineType)
    suspend fun setPreferOfficialUposCdn(enabled: Boolean)
    suspend fun setEnableWebPlayinfoFallback(enabled: Boolean)
    suspend fun setPreferAppGrpcStream(enabled: Boolean) {}
    fun putAiKey(apiKey: String?)
}

private class StoreSettingsGateway(
    private val store: SettingsStore,
    private val secrets: SecretVault,
) : SettingsGateway {
    override val settings: Flow<SmdafSettings> = store.settings
    override val hasAiKey: Boolean
        get() = secrets.has(SecretVault.AI_API_KEY)

    override suspend fun saveAi(endpoint: String, model: String) {
        store.saveAi(endpoint, model)
    }

    override suspend fun setFontScale(fontScale: Float) {
        store.setFontScale(fontScale)
    }

    override suspend fun setAppBrightness(brightness: Float) {
        store.setAppBrightness(brightness)
    }

    override suspend fun setNotificationsEnabled(enabled: Boolean) {
        store.setNotificationsEnabled(enabled)
    }

    override suspend fun setBackgroundPlayback(enabled: Boolean) {
        store.setBackgroundPlayback(enabled)
    }

    override suspend fun setAutoPlayOnOpen(enabled: Boolean) {
        store.setAutoPlayOnOpen(enabled)
    }

    override suspend fun setMiniPlayerOnExit(enabled: Boolean) {
        store.setMiniPlayerOnExit(enabled)
    }

    override suspend fun setKeepMiniPlayerOnNewVideo(enabled: Boolean) {
        store.setKeepMiniPlayerOnNewVideo(enabled)
    }

    override suspend fun setPlayerSingleLoop(enabled: Boolean) {
        store.setPlayerSingleLoop(enabled)
    }

    override suspend fun setPlayerListLoop(enabled: Boolean) {
        store.setPlayerListLoop(enabled)
    }

    override suspend fun setPlayerAspectMode(mode: PlayerAspectMode) {
        store.setPlayerAspectMode(mode)
    }

    override suspend fun setPlayerPlaybackSpeed(speed: Float) {
        store.setPlayerPlaybackSpeed(speed)
    }

    override suspend fun setPlayerVolume(volume: Float) {
        store.setPlayerVolume(volume)
    }

    override suspend fun setVolumeEqualizerEnabled(enabled: Boolean) {
        store.setVolumeEqualizerEnabled(enabled)
    }

    override suspend fun setVideoCodecPreference(preference: VideoCodecPreference) {
        store.setVideoCodecPreference(preference)
    }

    override suspend fun setPlayerEngine(engine: PlayerEngineType) {
        store.setPlayerEngine(engine)
    }

    override suspend fun setPreferOfficialUposCdn(enabled: Boolean) {
        store.setPreferOfficialUposCdn(enabled)
    }

    override suspend fun setEnableWebPlayinfoFallback(enabled: Boolean) {
        store.setEnableWebPlayinfoFallback(enabled)
    }

    override suspend fun setPreferAppGrpcStream(enabled: Boolean) {
        store.setPreferAppGrpcStream(enabled)
    }

    override fun putAiKey(apiKey: String?) {
        secrets.put(SecretVault.AI_API_KEY, apiKey)
    }
}

class SettingsViewModel internal constructor(
    private val gateway: SettingsGateway,
    private val readAccount: suspend () -> NavData,
    private val clearSession: () -> Unit,
    deviceCodecReport: DeviceCodecReport = DeviceCodecReport.Fallback,
    private val readHasAppSession: () -> Boolean = { false },
) : ViewModel() {
    constructor(
        settings: SettingsStore,
        secrets: SecretVault,
        readAccount: suspend () -> NavData,
        clearSession: () -> Unit,
        deviceCodecReport: DeviceCodecReport = DeviceCodecReport.Fallback,
        readHasAppSession: () -> Boolean = { false },
    ) : this(
        StoreSettingsGateway(settings, secrets),
        readAccount,
        clearSession,
        deviceCodecReport,
        readHasAppSession,
    )

    private val mutableState = MutableStateFlow(
        SettingsUiState(
            deviceCodecReport = deviceCodecReport,
            hasAiKey = gateway.hasAiKey,
            hasAppSession = readHasAppSession(),
        ),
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

    fun updateAppBrightness(brightness: Float) {
        val clamped = brightness.coerceIn(
            SettingsStore.MIN_APP_BRIGHTNESS,
            SettingsStore.MAX_APP_BRIGHTNESS,
        )
        updateSetting("亮度配置保存失败") {
            gateway.setAppBrightness(clamped)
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
        updateSetting("应用内小窗播放设置保存失败") {
            gateway.setMiniPlayerOnExit(enabled)
        }
    }

    fun setKeepMiniPlayerOnNewVideo(enabled: Boolean) {
        updateSetting("持久小窗设置保存失败") {
            gateway.setKeepMiniPlayerOnNewVideo(enabled)
        }
    }

    fun setPlayerSingleLoop(enabled: Boolean) {
        updateSetting("单集循环设置保存失败") {
            gateway.setPlayerSingleLoop(enabled)
        }
    }

    fun setPlayerListLoop(enabled: Boolean) {
        updateSetting("列表循环设置保存失败") {
            gateway.setPlayerListLoop(enabled)
        }
    }

    fun setPlayerAspectMode(mode: PlayerAspectMode) {
        updateSetting("画面比例设置保存失败") {
            gateway.setPlayerAspectMode(mode)
        }
    }

    fun setPlayerPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(SettingsStore.MIN_PLAYBACK_SPEED, SettingsStore.MAX_PLAYBACK_SPEED)
        updateSetting("播放速度设置保存失败") {
            gateway.setPlayerPlaybackSpeed(clamped)
        }
    }

    fun setPlayerVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        updateSetting("播放器音量设置保存失败") {
            gateway.setPlayerVolume(clamped)
        }
    }

    fun setVolumeEqualizerEnabled(enabled: Boolean) {
        updateSetting("音量均衡设置保存失败") {
            gateway.setVolumeEqualizerEnabled(enabled)
        }
    }

    fun setVideoCodecPreference(preference: VideoCodecPreference) {
        updateSetting("视频编码偏好保存失败") {
            gateway.setVideoCodecPreference(preference)
        }
    }

    fun setPlayerEngine(engine: PlayerEngineType) {
        updateSetting("播放内核设置保存失败") {
            gateway.setPlayerEngine(engine)
        }
    }

    fun setPreferOfficialUposCdn(enabled: Boolean) {
        updateSetting("官方 UPOS 线路设置保存失败") {
            gateway.setPreferOfficialUposCdn(enabled)
        }
    }

    fun setEnableWebPlayinfoFallback(enabled: Boolean) {
        updateSetting("网页播放通道兜底设置保存失败") {
            gateway.setEnableWebPlayinfoFallback(enabled)
        }
    }

    fun setPreferAppGrpcStream(enabled: Boolean) {
        updateSetting("App 端原生取流设置保存失败") {
            gateway.setPreferAppGrpcStream(enabled)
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
        mutableState.update { it.copy(hasAppSession = readHasAppSession()) }
        viewModelScope.launch {
            runCatching { readAccount() }
                .onSuccess { nav ->
                    mutableState.update {
                        it.copy(
                            loggedIn = nav.isLogin,
                            hasAppSession = readHasAppSession(),
                            accountName = nav.uname,
                        )
                    }
                }
        }
    }

    fun logout() {
        clearSession()
        mutableState.update {
            it.copy(
                loggedIn = false,
                hasAppSession = false,
                accountName = "",
                message = "已退出 B 站网页与 App 端授权会话",
            )
        }
    }
}

