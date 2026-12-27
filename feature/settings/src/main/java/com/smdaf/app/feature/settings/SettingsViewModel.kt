package com.smdaf.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.core.security.SecretVault
import com.smdaf.app.core.settings.SettingsStore
import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.domain.DeviceCodecReport
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.domain.SponsorBlockSkipMode
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoTransitionStyle
import com.smdaf.app.feature.video.player.engine.RifeStorage
import kotlinx.coroutines.CancellationException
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
    suspend fun setAppBrightness(brightness: Float)
    suspend fun setAutoCollapseBars(enabled: Boolean)
    suspend fun setNotificationsEnabled(enabled: Boolean)
    suspend fun setBackgroundPlayback(enabled: Boolean)
    suspend fun setBackgroundKeepVideoStream(enabled: Boolean)
    suspend fun setAutoPlayOnOpen(enabled: Boolean)
    suspend fun setAutoPlayCollection(enabled: Boolean)
    suspend fun setMiniPlayerOnExit(enabled: Boolean)
    suspend fun setKeepMiniPlayerOnNewVideo(enabled: Boolean)
    suspend fun setAbsoluteKeepMiniPlayer(enabled: Boolean)
    suspend fun setPlayerSingleLoop(enabled: Boolean)
    suspend fun setPlayerListLoop(enabled: Boolean)
    suspend fun setPlayerAspectMode(mode: PlayerAspectMode)
    suspend fun setPlayerPlaybackSpeed(speed: Float)
    suspend fun setPlayerVolume(volume: Float)
    suspend fun setVolumeEqualizerEnabled(enabled: Boolean)
    suspend fun setVideoCodecPreference(preference: VideoCodecPreference)
    suspend fun setPlayerEngine(engine: PlayerEngineType)
    suspend fun setFrameInterpolationEnabled(enabled: Boolean)
    suspend fun setRifeEnabled(enabled: Boolean)
    suspend fun setRifeModel(model: RifeModel)
    suspend fun setShowVideoFps(enabled: Boolean)
    suspend fun setPreferOfficialUposCdn(enabled: Boolean)
    suspend fun setEnableWebPlayinfoFallback(enabled: Boolean)
    suspend fun setDiscoverDualColumn(enabled: Boolean)
    suspend fun setDiscoverAmbientStrength(strength: Float)
    suspend fun setEnableAppDiscoverPush(enabled: Boolean)
    suspend fun setSponsorBlockEnabled(enabled: Boolean)
    suspend fun setSponsorBlockSkipMode(mode: SponsorBlockSkipMode)
    suspend fun setVideoTransitionStyle(style: VideoTransitionStyle)
    suspend fun setAnimatedDescriptionExpand(enabled: Boolean)
    suspend fun setCommentsEnabled(enabled: Boolean)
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

    override suspend fun setAppBrightness(brightness: Float) {
        store.setAppBrightness(brightness)
    }

    override suspend fun setAutoCollapseBars(enabled: Boolean) {
        store.setAutoCollapseBars(enabled)
    }

    override suspend fun setNotificationsEnabled(enabled: Boolean) {
        store.setNotificationsEnabled(enabled)
    }

    override suspend fun setBackgroundPlayback(enabled: Boolean) {
        store.setBackgroundPlayback(enabled)
    }

    override suspend fun setBackgroundKeepVideoStream(enabled: Boolean) {
        store.setBackgroundKeepVideoStream(enabled)
    }

    override suspend fun setAutoPlayOnOpen(enabled: Boolean) {
        store.setAutoPlayOnOpen(enabled)
    }

    override suspend fun setAutoPlayCollection(enabled: Boolean) {
        store.setAutoPlayCollection(enabled)
    }

    override suspend fun setMiniPlayerOnExit(enabled: Boolean) {
        store.setMiniPlayerOnExit(enabled)
    }

    override suspend fun setKeepMiniPlayerOnNewVideo(enabled: Boolean) {
        store.setKeepMiniPlayerOnNewVideo(enabled)
    }

    override suspend fun setAbsoluteKeepMiniPlayer(enabled: Boolean) {
        store.setAbsoluteKeepMiniPlayer(enabled)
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

    override suspend fun setFrameInterpolationEnabled(enabled: Boolean) {
        store.setFrameInterpolationEnabled(enabled)
    }

    override suspend fun setRifeEnabled(enabled: Boolean) = store.setRifeEnabled(enabled)
    override suspend fun setRifeModel(model: RifeModel) = store.setRifeModel(model)

    override suspend fun setShowVideoFps(enabled: Boolean) {
        store.setShowVideoFps(enabled)
    }

    override suspend fun setPreferOfficialUposCdn(enabled: Boolean) {
        store.setPreferOfficialUposCdn(enabled)
    }

    override suspend fun setEnableWebPlayinfoFallback(enabled: Boolean) {
        store.setEnableWebPlayinfoFallback(enabled)
    }

    override suspend fun setDiscoverDualColumn(enabled: Boolean) = store.setDiscoverDualColumn(enabled)

    override suspend fun setDiscoverAmbientStrength(strength: Float) =
        store.setDiscoverAmbientStrength(strength)

    override suspend fun setEnableAppDiscoverPush(enabled: Boolean) {
        store.setEnableAppDiscoverPush(enabled)
    }

    override suspend fun setSponsorBlockEnabled(enabled: Boolean) {
        store.setSponsorBlockEnabled(enabled)
    }

    override suspend fun setSponsorBlockSkipMode(mode: SponsorBlockSkipMode) {
        store.setSponsorBlockSkipMode(mode)
    }

    override suspend fun setVideoTransitionStyle(style: VideoTransitionStyle) {
        store.setVideoTransitionStyle(style)
    }

    override suspend fun setAnimatedDescriptionExpand(enabled: Boolean) {
        store.setAnimatedDescriptionExpand(enabled)
    }

    override suspend fun setCommentsEnabled(enabled: Boolean) {
        store.setCommentsEnabled(enabled)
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
    private val readCachedAccount: suspend () -> NavData? = { null },
    private val onPreviewPlayerVolume: (Float) -> Unit = {},
    private val onPreviewVolumeEqualizer: (Boolean) -> Unit = {},
    val frameInterpolationUnsupported: StateFlow<String?> = MutableStateFlow(null),
    val rifeStorage: RifeStorage? = null,
) : ViewModel() {
    constructor(
        settings: SettingsStore,
        secrets: SecretVault,
        readAccount: suspend () -> NavData,
        clearSession: () -> Unit,
        deviceCodecReport: DeviceCodecReport = DeviceCodecReport.Fallback,
        readHasAppSession: () -> Boolean = { false },
        readCachedAccount: suspend () -> NavData? = { null },
        onPreviewPlayerVolume: (Float) -> Unit = {},
        onPreviewVolumeEqualizer: (Boolean) -> Unit = {},
        frameInterpolationUnsupported: StateFlow<String?> = MutableStateFlow(null),
        rifeStorage: RifeStorage,
    ) : this(
        StoreSettingsGateway(settings, secrets),
        readAccount,
        clearSession,
        deviceCodecReport,
        readHasAppSession,
        readCachedAccount,
        onPreviewPlayerVolume,
        onPreviewVolumeEqualizer,
        frameInterpolationUnsupported,
        rifeStorage,
    )

    private val mutableState = MutableStateFlow(
        SettingsUiState(
            deviceCodecReport = deviceCodecReport,
            hasAiKey = gateway.hasAiKey,
            hasAppSession = readHasAppSession(),
        ),
    )
    val state: StateFlow<SettingsUiState> = mutableState.asStateFlow()

    private var accountJob: kotlinx.coroutines.Job? = null

    init {
        viewModelScope.launch {
            gateway.settings.collect { settings ->
                mutableState.update { it.copy(settings = settings) }
            }
        }
        refreshAccount()
    }

    fun updateAppBrightness(brightness: Float) {
        val clamped = brightness.coerceIn(
            SettingsStore.MIN_APP_BRIGHTNESS,
            SettingsStore.MAX_APP_BRIGHTNESS,
        )
        updateSetting(
            fallbackError = "亮度配置保存失败",
            optimistic = { it.copy(appBrightness = clamped) },
        ) {
            gateway.setAppBrightness(clamped)
        }
    }

    fun setAutoCollapseBars(enabled: Boolean) {
        updateSetting(
            fallbackError = "上下边栏自动收回设置保存失败",
            optimistic = { it.copy(autoCollapseBars = enabled) },
        ) {
            gateway.setAutoCollapseBars(enabled)
        }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        updateSetting(
            fallbackError = "通知设置保存失败",
            optimistic = { it.copy(notificationsEnabled = enabled) },
        ) {
            gateway.setNotificationsEnabled(enabled)
        }
    }

    fun setBackgroundPlayback(enabled: Boolean) {
        updateSetting(
            fallbackError = "后台播放设置保存失败",
            optimistic = { it.copy(backgroundPlayback = enabled) },
        ) {
            gateway.setBackgroundPlayback(enabled)
        }
    }

    fun setBackgroundKeepVideoStream(enabled: Boolean) {
        updateSetting(
            fallbackError = "后台维持视频流设置保存失败",
            optimistic = { it.copy(backgroundKeepVideoStream = enabled) },
        ) {
            gateway.setBackgroundKeepVideoStream(enabled)
        }
    }

    fun setAutoPlayOnOpen(enabled: Boolean) {
        updateSetting(
            fallbackError = "进入视频直接播放设置保存失败",
            optimistic = { it.copy(autoPlayOnOpen = enabled) },
        ) {
            gateway.setAutoPlayOnOpen(enabled)
        }
    }

    fun setAutoPlayCollection(enabled: Boolean) {
        updateSetting(
            fallbackError = "自动连播所属合集设置保存失败",
            optimistic = { it.copy(autoPlayCollection = enabled) },
        ) {
            gateway.setAutoPlayCollection(enabled)
        }
    }

    fun setMiniPlayerOnExit(enabled: Boolean) {
        updateSetting(
            fallbackError = "应用内小窗播放设置保存失败",
            optimistic = { it.copy(miniPlayerOnExit = enabled) },
        ) {
            gateway.setMiniPlayerOnExit(enabled)
        }
    }

    fun setKeepMiniPlayerOnNewVideo(enabled: Boolean) {
        updateSetting(
            fallbackError = "持久小窗设置保存失败",
            optimistic = { it.copy(keepMiniPlayerOnNewVideo = enabled) },
        ) {
            gateway.setKeepMiniPlayerOnNewVideo(enabled)
        }
    }

    fun setAbsoluteKeepMiniPlayer(enabled: Boolean) {
        updateSetting(
            fallbackError = "绝对持久小窗设置保存失败",
            optimistic = { it.copy(absoluteKeepMiniPlayer = enabled) },
        ) {
            gateway.setAbsoluteKeepMiniPlayer(enabled)
        }
    }

    fun setPlayerSingleLoop(enabled: Boolean) {
        updateSetting(
            fallbackError = "单集循环设置保存失败",
            optimistic = {
                it.copy(
                    playerSingleLoop = enabled,
                    playerListLoop = if (enabled) false else it.playerListLoop,
                )
            },
        ) {
            gateway.setPlayerSingleLoop(enabled)
        }
    }

    fun setPlayerListLoop(enabled: Boolean) {
        updateSetting(
            fallbackError = "列表循环设置保存失败",
            optimistic = {
                it.copy(
                    playerListLoop = enabled,
                    playerSingleLoop = if (enabled) false else it.playerSingleLoop,
                )
            },
        ) {
            gateway.setPlayerListLoop(enabled)
        }
    }

    fun setPlayerAspectMode(mode: PlayerAspectMode) {
        updateSetting(
            fallbackError = "画面比例设置保存失败",
            optimistic = { it.copy(playerAspectMode = mode) },
        ) {
            gateway.setPlayerAspectMode(mode)
        }
    }

    fun setPlayerPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(SettingsStore.MIN_PLAYBACK_SPEED, SettingsStore.MAX_PLAYBACK_SPEED)
        updateSetting(
            fallbackError = "播放速度设置保存失败",
            optimistic = { it.copy(playerPlaybackSpeed = clamped) },
        ) {
            gateway.setPlayerPlaybackSpeed(clamped)
        }
    }

    fun previewPlayerVolume(volume: Float) {
        onPreviewPlayerVolume(volume.coerceIn(0f, 1f))
    }

    fun setPlayerVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        onPreviewPlayerVolume(clamped)
        updateSetting(
            fallbackError = "播放器音量设置保存失败",
            optimistic = { it.copy(playerVolume = clamped) },
        ) {
            gateway.setPlayerVolume(clamped)
        }
    }

    fun setVolumeEqualizerEnabled(enabled: Boolean) {
        onPreviewVolumeEqualizer(enabled)
        updateSetting(
            fallbackError = "音量均衡设置保存失败",
            optimistic = { it.copy(volumeEqualizerEnabled = enabled) },
        ) {
            gateway.setVolumeEqualizerEnabled(enabled)
        }
    }

    fun setVideoCodecPreference(preference: VideoCodecPreference) {
        updateSetting(
            fallbackError = "视频编码偏好保存失败",
            optimistic = { it.copy(videoCodecPreference = preference) },
        ) {
            gateway.setVideoCodecPreference(preference)
        }
    }

    fun setPlayerEngine(engine: PlayerEngineType) {
        updateSetting(
            fallbackError = "播放内核设置保存失败",
            optimistic = { it.copy(playerEngine = engine) },
        ) {
            gateway.setPlayerEngine(engine)
        }
    }

    fun setRifeEnabled(enabled: Boolean) {
        updateSetting(
            fallbackError = "补帧设置保存失败",
            optimistic = { it.copy(rifeEnabled = enabled) },
        ) { gateway.setRifeEnabled(enabled) }
    }

    fun setRifeModel(model: RifeModel) {
        updateSetting(
            fallbackError = "模型设置保存失败",
            optimistic = { it.copy(rifeModel = model) },
        ) { gateway.setRifeModel(model) }
    }

    fun setShowVideoFps(enabled: Boolean) {
        updateSetting(
            fallbackError = "帧率显示设置保存失败",
            optimistic = { it.copy(showVideoFps = enabled) },
        ) {
            gateway.setShowVideoFps(enabled)
        }
    }

    fun setFrameInterpolationEnabled(enabled: Boolean) {
        updateSetting(
            fallbackError = "补帧设置保存失败",
            optimistic = { it.copy(frameInterpolationEnabled = enabled) },
        ) {
            gateway.setFrameInterpolationEnabled(enabled)
        }
    }

    fun setPreferOfficialUposCdn(enabled: Boolean) {
        updateSetting(
            fallbackError = "官方 CDN 节点设置保存失败",
            optimistic = { it.copy(preferOfficialUposCdn = enabled) },
        ) {
            gateway.setPreferOfficialUposCdn(enabled)
        }
    }

    fun setEnableWebPlayinfoFallback(enabled: Boolean) {
        updateSetting(
            fallbackError = "高画质网页补取设置保存失败",
            optimistic = { it.copy(enableWebPlayinfoFallback = enabled) },
        ) {
            gateway.setEnableWebPlayinfoFallback(enabled)
        }
    }

    fun setDiscoverDualColumn(enabled: Boolean) {
        updateSetting(
            fallbackError = "发现页布局保存失败",
            optimistic = { it.copy(discoverDualColumn = enabled) },
        ) { gateway.setDiscoverDualColumn(enabled) }
    }

    fun setDiscoverAmbientStrength(strength: Float) {
        val value = strength.coerceIn(
            SettingsStore.MIN_DISCOVER_AMBIENT_STRENGTH,
            SettingsStore.MAX_DISCOVER_AMBIENT_STRENGTH,
        )
        updateSetting(
            fallbackError = "发现页光效强度保存失败",
            optimistic = { it.copy(discoverAmbientStrength = value) },
        ) { gateway.setDiscoverAmbientStrength(value) }
    }

    fun setEnableAppDiscoverPush(enabled: Boolean) {
        updateSetting(
            fallbackError = "发现页推送方式设置保存失败",
            optimistic = { it.copy(enableAppDiscoverPush = enabled) },
        ) {
            gateway.setEnableAppDiscoverPush(enabled)
        }
    }

    fun setSponsorBlockEnabled(enabled: Boolean) {
        updateSetting(
            fallbackError = "空降助手开关保存失败",
            optimistic = { it.copy(sponsorBlockEnabled = enabled) },
        ) {
            gateway.setSponsorBlockEnabled(enabled)
        }
    }

    fun setSponsorBlockSkipMode(mode: SponsorBlockSkipMode) {
        updateSetting(
            fallbackError = "空降助手跳过策略保存失败",
            optimistic = { it.copy(sponsorBlockSkipMode = mode) },
        ) {
            gateway.setSponsorBlockSkipMode(mode)
        }
    }

    fun setVideoTransitionStyle(style: VideoTransitionStyle) {
        updateSetting(
            fallbackError = "视频页过渡动画设置保存失败",
            optimistic = { it.copy(videoTransitionStyle = style) },
        ) {
            gateway.setVideoTransitionStyle(style)
        }
    }

    fun setAnimatedDescriptionExpand(enabled: Boolean) {
        updateSetting(
            fallbackError = "动效简介展开设置保存失败",
            optimistic = { it.copy(animatedDescriptionExpand = enabled) },
        ) {
            gateway.setAnimatedDescriptionExpand(enabled)
        }
    }

    fun setCommentsEnabled(enabled: Boolean) {
        updateSetting(
            fallbackError = "评论功能开关保存失败",
            optimistic = { it.copy(commentsEnabled = enabled) },
        ) {
            gateway.setCommentsEnabled(enabled)
        }
    }

    fun showMessage(text: String) {
        mutableState.update { it.copy(message = text) }
    }

    private fun updateSetting(
        fallbackError: String,
        optimistic: (SmdafSettings) -> SmdafSettings = { it },
        block: suspend () -> Unit,
    ) {
        val previous = mutableState.value.settings
        val next = optimistic(previous)
        if (next != previous) {
            mutableState.update { it.copy(settings = next) }
        }
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update { state ->
                    state.copy(
                        settings = if (state.settings == next) previous else state.settings,
                        message = error.message ?: fallbackError,
                    )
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
        accountJob?.cancel()
        mutableState.update { it.copy(hasAppSession = readHasAppSession()) }
        accountJob = viewModelScope.launch {
            readCachedAccount()?.let { cached ->
                mutableState.update { it.copy(loggedIn = true, accountName = cached.uname) }
            }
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
        accountJob?.cancel()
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

