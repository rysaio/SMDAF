package com.smdaf.app.feature.settings

import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.domain.CodecDecodeSupport
import com.smdaf.app.domain.DeviceCodecReport
import com.smdaf.app.domain.DiscoverPreferencePreset
import com.smdaf.app.domain.LogExportScope
import com.smdaf.app.domain.MiniPlayerMode
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerDiagnosticsReport
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.domain.SponsorBlockSkipMode
import com.smdaf.app.domain.UpdateChannel
import com.smdaf.app.domain.UserPreferenceConfig
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoTransitionStyle
import com.smdaf.app.testing.MainDispatcherRule
import java.io.File
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `initial state maps settings status and account`() = runTest {
        val gateway = FakeSettingsGateway(
            settings = SmdafSettings(
                aiEndpoint = "https://api.example.invalid/v1",
                aiModel = "test-model",
            ),
            initialKey = "old-key",
        )
        val viewModel = viewModel(gateway, NavData(isLogin = true, uname = "测试用户"))

        advanceUntilIdle()

        assertEquals("test-model", viewModel.state.value.settings.aiModel)
        assertTrue(viewModel.state.value.loggedIn)
        assertEquals("测试用户", viewModel.state.value.accountName)
        assertTrue(viewModel.state.value.hasAiKey)
    }

    @Test
    fun `saving ai config stores key and updates state`() = runTest {
        val gateway = FakeSettingsGateway()
        val viewModel = viewModel(gateway)
        advanceUntilIdle()

        viewModel.saveAi("https://api.example.invalid/v1", "test-model", "new-key")
        advanceUntilIdle()

        assertEquals(1, gateway.saveAiCalls)
        assertEquals("https://api.example.invalid/v1", gateway.settings.value.aiEndpoint)
        assertEquals("test-model", gateway.settings.value.aiModel)
        assertEquals("new-key", gateway.apiKey)
        assertTrue(viewModel.state.value.hasAiKey)
        assertEquals("AI 配置已保存在本机", viewModel.state.value.message)
    }

    @Test
    fun `updating video transition style persists cupertino option`() = runTest {
        val gateway = FakeSettingsGateway()
        val viewModel = viewModel(gateway)
        advanceUntilIdle()

        assertEquals(VideoTransitionStyle.DEFAULT, viewModel.state.value.settings.videoTransitionStyle)

        viewModel.setVideoTransitionStyle(VideoTransitionStyle.CUPERTINO)
        advanceUntilIdle()

        assertEquals(VideoTransitionStyle.CUPERTINO, gateway.settings.value.videoTransitionStyle)
        assertEquals(VideoTransitionStyle.CUPERTINO, viewModel.state.value.settings.videoTransitionStyle)
    }

    @Test
    fun `updateChannel defaults to beta and persists channel switch`() = runTest {
        val gateway = FakeSettingsGateway()
        val viewModel = viewModel(gateway)
        advanceUntilIdle()

        assertEquals(UpdateChannel.BETA, viewModel.state.value.settings.updateChannel)

        viewModel.setUpdateChannel(UpdateChannel.STABLE)
        advanceUntilIdle()
        assertEquals(UpdateChannel.STABLE, gateway.settings.value.updateChannel)
        assertEquals(UpdateChannel.STABLE, viewModel.state.value.settings.updateChannel)

        viewModel.setUpdateChannel(UpdateChannel.BETA)
        advanceUntilIdle()
        assertEquals(UpdateChannel.BETA, gateway.settings.value.updateChannel)
    }

    @Test
    fun `animatedDescriptionExpand defaults to disabled and persists toggle`() = runTest {
        val gateway = FakeSettingsGateway()
        val viewModel = viewModel(gateway)
        advanceUntilIdle()
        assertFalse(viewModel.state.value.settings.animatedDescriptionExpand)

        viewModel.setAnimatedDescriptionExpand(true)
        advanceUntilIdle()
        assertTrue(gateway.settings.value.animatedDescriptionExpand)
        assertTrue(viewModel.state.value.settings.animatedDescriptionExpand)
    }

    @Test
    fun `commentsEnabled defaults to enabled and persists toggle`() = runTest {
        val gateway = FakeSettingsGateway()
        val viewModel = viewModel(gateway)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.settings.commentsEnabled)

        viewModel.setCommentsEnabled(false)
        advanceUntilIdle()
        assertFalse(gateway.settings.value.commentsEnabled)
    }

    @Test
    fun `previewing player volume and toggling equalizer forward immediately without waiting for persistence`() = runTest {
        val gateway = FakeSettingsGateway()
        val previewedVolumes = mutableListOf<Float>()
        val previewedEqualizers = mutableListOf<Boolean>()
        val viewModel = SettingsViewModel(
            gateway = gateway,
            readAccount = { NavData(isLogin = false) },
            clearSession = {},
            onPreviewPlayerVolume = { previewedVolumes += it },
            onPreviewVolumeEqualizer = { previewedEqualizers += it },
        )

        // 未 advanceUntilIdle（模拟异步 DataStore 写入尚未完成），回调应已同步直达宿主
        viewModel.previewPlayerVolume(1.5f)
        viewModel.previewPlayerVolume(0.35f)
        viewModel.setPlayerVolume(0.6f)
        viewModel.setVolumeEqualizerEnabled(false)
        assertEquals(listOf(1.0f, 0.35f, 0.6f), previewedVolumes)
        assertEquals(listOf(false), previewedEqualizers)

        advanceUntilIdle()
        assertEquals(0.6f, gateway.settings.value.playerVolume, 0.001f)
        assertFalse(gateway.settings.value.volumeEqualizerEnabled)
    }

    @Test
    fun `saving with blank key preserves existing key`() = runTest {
        val gateway = FakeSettingsGateway(initialKey = "existing-key")
        val viewModel = viewModel(gateway)
        advanceUntilIdle()

        viewModel.saveAi("https://api.example.invalid/v1", "new-model", "")
        advanceUntilIdle()

        assertEquals("existing-key", gateway.apiKey)
        assertEquals(0, gateway.putKeyCalls)
        assertTrue(viewModel.state.value.hasAiKey)
    }

    @Test
    fun `clearing key removes secret`() = runTest {
        val gateway = FakeSettingsGateway(initialKey = "existing-key")
        val viewModel = viewModel(gateway)
        advanceUntilIdle()

        viewModel.clearAiKey()

        assertNull(gateway.apiKey)
        assertFalse(viewModel.state.value.hasAiKey)
        assertEquals("AI 密钥已清除", viewModel.state.value.message)
    }

    @Test
    fun `logout clears session and local account state`() = runTest {
        val gateway = FakeSettingsGateway()
        var clearCalls = 0
        val viewModel = SettingsViewModel(
            gateway = gateway,
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            clearSession = { clearCalls += 1 },
        )
        advanceUntilIdle()

        viewModel.logout()

        assertEquals(1, clearCalls)
        assertFalse(viewModel.state.value.loggedIn)
        assertEquals("", viewModel.state.value.accountName)
    }

    @Test
    fun `sponsorBlock defaults to disabled and persists toggle and skip mode`() = runTest {
        val gateway = FakeSettingsGateway()
        val viewModel = viewModel(gateway)
        advanceUntilIdle()

        assertFalse(viewModel.state.value.settings.sponsorBlockEnabled)
        assertEquals(SponsorBlockSkipMode.AUTO, viewModel.state.value.settings.sponsorBlockSkipMode)

        viewModel.setSponsorBlockEnabled(true)
        viewModel.setSponsorBlockSkipMode(SponsorBlockSkipMode.MANUAL)
        advanceUntilIdle()

        assertTrue(gateway.settings.value.sponsorBlockEnabled)
        assertEquals(SponsorBlockSkipMode.MANUAL, gateway.settings.value.sponsorBlockSkipMode)
    }

    @Test
    fun `saving ai config failure keeps original values`() = runTest {
        val gateway = FakeSettingsGateway(
            settings = SmdafSettings(
                aiEndpoint = "https://old.example.invalid/v1",
                aiModel = "old-model",
            ),
            initialKey = "old-key",
        )
        val viewModel = viewModel(gateway)
        advanceUntilIdle()
        gateway.saveAiError = IOException("设置存储不可用")

        viewModel.saveAi(
            "https://new.example.invalid/v1",
            "new-model",
            "new-key",
        )
        advanceUntilIdle()

        assertEquals("https://old.example.invalid/v1", viewModel.state.value.settings.aiEndpoint)
        assertEquals("old-model", viewModel.state.value.settings.aiModel)
        assertEquals("old-key", gateway.apiKey)
        assertEquals("设置存储不可用", viewModel.state.value.message)
        assertTrue(viewModel.state.value.hasAiKey)

        gateway.saveAiError = null
        viewModel.saveAi(
            "https://new.example.invalid/v1",
            "new-model",
            "new-key",
        )
        advanceUntilIdle()

        assertEquals("https://new.example.invalid/v1", viewModel.state.value.settings.aiEndpoint)
        assertEquals("new-model", viewModel.state.value.settings.aiModel)
        assertEquals("new-key", gateway.apiKey)
        assertEquals("AI 配置已保存在本机", viewModel.state.value.message)
    }

    @Test
    fun `updates app preferences and discover ambient strength`() = runTest {
        val gateway = FakeSettingsGateway()
        val viewModel = viewModel(gateway)
        advanceUntilIdle()

        val saved = viewModel.state.value.settings
        assertEquals(1.00f, saved.appBrightness, 0.001f)
        assertEquals(1.00f, saved.playerPlaybackSpeed, 0.001f)
        assertFalse(saved.autoCollapseBars)
        assertTrue(saved.autoPlayOnOpen)
        assertFalse(saved.autoPlayCollection)
        assertTrue(saved.miniPlayerOnExit)
        assertTrue(saved.keepMiniPlayerOnNewVideo)
        assertFalse(saved.absoluteKeepMiniPlayer)
        assertTrue(saved.volumeEqualizerEnabled)
        assertFalse(saved.playerSingleLoop)
        assertFalse(saved.playerListLoop)
        assertFalse(saved.preferOfficialUposCdn)
        assertFalse(saved.enableWebPlayinfoFallback)
        assertFalse(saved.discoverDualColumn)
        assertEquals(1.00f, saved.discoverAmbientStrength, 0.001f)
        assertEquals(VideoCodecPreference.AUTO, saved.videoCodecPreference)
        assertEquals(PlayerEngineType.MEDIA3, saved.playerEngine)

        viewModel.updateAppBrightness(0.62f)
        viewModel.setAutoCollapseBars(true)
        viewModel.setNotificationsEnabled(false)
        viewModel.setBackgroundPlayback(true)
        viewModel.setBackgroundKeepVideoStream(true)
        viewModel.setAutoPlayOnOpen(false)
        viewModel.setAutoPlayCollection(true)
        viewModel.setMiniPlayerOnExit(false)
        viewModel.setKeepMiniPlayerOnNewVideo(false)
        viewModel.setAbsoluteKeepMiniPlayer(true)
        viewModel.setPlayerSingleLoop(true)
        viewModel.setPlayerListLoop(true)
        viewModel.setPlayerAspectMode(PlayerAspectMode.FILL)
        viewModel.setPlayerPlaybackSpeed(1.5f)
        viewModel.setPlayerVolume(0.65f)
        viewModel.setVolumeEqualizerEnabled(false)
        viewModel.setVideoCodecPreference(VideoCodecPreference.AV1)
        viewModel.setPlayerEngine(PlayerEngineType.LIBMPV)
        viewModel.setPreferOfficialUposCdn(true)
        viewModel.setEnableWebPlayinfoFallback(true)
        viewModel.setDiscoverDualColumn(true)
        viewModel.setDiscoverAmbientStrength(1.25f)
        advanceUntilIdle()

        val updated = viewModel.state.value.settings
        assertEquals(0.62f, updated.appBrightness, 0.001f)
        assertTrue(updated.autoCollapseBars)
        assertFalse(updated.notificationsEnabled)
        assertTrue(updated.backgroundPlayback)
        assertTrue(updated.backgroundKeepVideoStream)
        assertFalse(updated.autoPlayOnOpen)
        assertTrue(updated.autoPlayCollection)
        assertFalse(updated.miniPlayerOnExit)
        assertFalse(updated.keepMiniPlayerOnNewVideo)
        assertTrue(updated.absoluteKeepMiniPlayer)
        assertFalse(updated.playerSingleLoop)
        assertTrue(updated.playerListLoop)
        assertEquals(PlayerAspectMode.FILL, updated.playerAspectMode)
        assertEquals(1.5f, updated.playerPlaybackSpeed, 0.001f)
        assertEquals(0.65f, updated.playerVolume, 0.001f)
        assertFalse(updated.volumeEqualizerEnabled)
        assertEquals(VideoCodecPreference.AV1, updated.videoCodecPreference)
        assertEquals(PlayerEngineType.LIBMPV, updated.playerEngine)
        assertTrue(updated.preferOfficialUposCdn)
        assertTrue(updated.enableWebPlayinfoFallback)
        assertEquals(1.25f, updated.discoverAmbientStrength, 0.001f)
        assertTrue(updated.discoverDualColumn)

        viewModel.setPlayerSingleLoop(true)
        viewModel.updateAppBrightness(0.05f)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.settings.playerSingleLoop)
        assertFalse(viewModel.state.value.settings.playerListLoop)
        assertEquals(0.30f, viewModel.state.value.settings.appBrightness, 0.001f)
    }

    @Test
    fun `exposes device hardware codec report and auto recommendation`() = runTest {
        val report = DeviceCodecReport(
            av1 = CodecDecodeSupport(VideoCodecPreference.AV1, hardwareSupported = true, maxHardwareResolutionLabel = "4K60"),
            hevc = CodecDecodeSupport(VideoCodecPreference.HEVC, hardwareSupported = true, maxHardwareResolutionLabel = "4K60"),
            avc = CodecDecodeSupport(VideoCodecPreference.AVC, hardwareSupported = true, maxHardwareResolutionLabel = "4K60"),
            supportsHdr10Display = true,
            supportsHdr10HardwareDecode = true,
            maxDisplayRefreshRate = 120f,
        )
        val viewModel = SettingsViewModel(
            gateway = FakeSettingsGateway(),
            readAccount = { NavData() },
            clearSession = {},
            deviceCodecReport = report,
        )
        advanceUntilIdle()
        assertEquals(VideoCodecPreference.AV1, viewModel.state.value.deviceCodecReport.recommendedAutoCodec)
        assertTrue(viewModel.state.value.deviceCodecReport.supportsHdr10Pipeline)
        assertEquals("硬解 · 4K60", viewModel.state.value.deviceCodecReport.av1.statusBadge)
    }

    @Test
    fun `player settings apply optimistically before persistence finishes`() = runTest {
        val gateway = FakeSettingsGateway()
        val viewModel = viewModel(gateway)
        advanceUntilIdle()

        viewModel.setPlayerAspectMode(PlayerAspectMode.FILL)
        viewModel.setPlayerSingleLoop(true)
        // 在协程持久化完成前，UI 状态即已同步更新，避免首次点击出现延迟或吞击
        assertEquals(PlayerAspectMode.FILL, viewModel.state.value.settings.playerAspectMode)
        assertTrue(viewModel.state.value.settings.playerSingleLoop)
        assertFalse(viewModel.state.value.settings.playerListLoop)

        advanceUntilIdle()
        assertEquals(PlayerAspectMode.FILL, gateway.settings.value.playerAspectMode)
        assertTrue(gateway.settings.value.playerSingleLoop)
    }

    @Test
    fun frameInterpolationIsOffByDefaultAndPersistsToggle() = runTest {
        val gateway = FakeSettingsGateway()
        val viewModel = viewModel(gateway)
        advanceUntilIdle()

        assertFalse(viewModel.state.value.settings.frameInterpolationEnabled)
        viewModel.setFrameInterpolationEnabled(true)
        advanceUntilIdle()
        assertTrue(gateway.settings.value.frameInterpolationEnabled)
        viewModel.setFrameInterpolationEnabled(false)
        advanceUntilIdle()
        assertFalse(gateway.settings.value.frameInterpolationEnabled)
    }

    @Test
    fun videoFpsDisplayIsIndependentOfInterpolation() = runTest {
        val gateway = FakeSettingsGateway()
        val viewModel = viewModel(gateway)
        advanceUntilIdle()
        assertFalse(viewModel.state.value.settings.showVideoFps)
        viewModel.setShowVideoFps(true)
        advanceUntilIdle()
        assertTrue(gateway.settings.value.showVideoFps)
        assertFalse(gateway.settings.value.frameInterpolationEnabled)
        viewModel.setFrameInterpolationEnabled(true)
        advanceUntilIdle()
        viewModel.setShowVideoFps(false)
        advanceUntilIdle()
        assertFalse(gateway.settings.value.showVideoFps)
        assertTrue(gateway.settings.value.frameInterpolationEnabled)
    }

    @Test
    fun rifeSelectionSurvivesSwitchingOffWithoutChangingMemc() = runTest {
        val gateway = FakeSettingsGateway()
        val viewModel = viewModel(gateway)
        advanceUntilIdle()
        viewModel.setPlayerEngine(PlayerEngineType.LIBMPV)
        viewModel.setRifeEnabled(true)
        viewModel.setRifeModel(RifeModel.V4_25_LITE_QNN)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.settings.rifeEnabled)
        assertEquals(PlayerEngineType.LIBMPV, gateway.settings.value.playerEngine)
        viewModel.setPlayerEngine(PlayerEngineType.MEDIA3)
        advanceUntilIdle()
        assertTrue(gateway.settings.value.rifeEnabled)
        viewModel.setRifeEnabled(false)
        advanceUntilIdle()
        assertEquals(RifeModel.V4_25_LITE_QNN, gateway.settings.value.rifeModel)
        assertFalse(gateway.settings.value.frameInterpolationEnabled)
    }

    @Test
    fun `miniPlayerMode maps off normal persistent and absolute to underlying flags`() = runTest {
        val gateway = FakeSettingsGateway()
        val viewModel = viewModel(gateway)
        advanceUntilIdle()

        assertEquals(MiniPlayerMode.PERSISTENT, viewModel.state.value.settings.miniPlayerMode)

        viewModel.setMiniPlayerMode(MiniPlayerMode.OFF)
        advanceUntilIdle()
        assertFalse(gateway.settings.value.miniPlayerOnExit)
        assertFalse(gateway.settings.value.keepMiniPlayerOnNewVideo)
        assertFalse(gateway.settings.value.absoluteKeepMiniPlayer)
        assertEquals(MiniPlayerMode.OFF, viewModel.state.value.settings.miniPlayerMode)

        viewModel.setMiniPlayerMode(MiniPlayerMode.NORMAL)
        advanceUntilIdle()
        assertTrue(gateway.settings.value.miniPlayerOnExit)
        assertFalse(gateway.settings.value.keepMiniPlayerOnNewVideo)
        assertFalse(gateway.settings.value.absoluteKeepMiniPlayer)
        assertEquals(MiniPlayerMode.NORMAL, viewModel.state.value.settings.miniPlayerMode)

        viewModel.setMiniPlayerMode(MiniPlayerMode.PERSISTENT)
        advanceUntilIdle()
        assertTrue(gateway.settings.value.miniPlayerOnExit)
        assertTrue(gateway.settings.value.keepMiniPlayerOnNewVideo)
        assertFalse(gateway.settings.value.absoluteKeepMiniPlayer)

        viewModel.setMiniPlayerMode(MiniPlayerMode.ABSOLUTE)
        advanceUntilIdle()
        assertTrue(gateway.settings.value.miniPlayerOnExit)
        assertTrue(gateway.settings.value.keepMiniPlayerOnNewVideo)
        assertTrue(gateway.settings.value.absoluteKeepMiniPlayer)
        assertEquals(MiniPlayerMode.ABSOLUTE, viewModel.state.value.settings.miniPlayerMode)
    }

    @Test
    fun `detailed logging toggle persists and diagnostics report reflects player state`() = runTest {
        val gateway = FakeSettingsGateway()
        val exportedScopes = mutableListOf<LogExportScope>()
        val dummyFile = File.createTempFile("smdaf-vm-test", ".log")
        try {
            val viewModel = SettingsViewModel(
                gateway = gateway,
                readAccount = { NavData() },
                clearSession = {},
                readPlayerDiagnostics = {
                    PlayerDiagnosticsReport(
                        engineLabel = "Media3",
                        playbackState = "播放中",
                        resolution = "1920×1080",
                        recentEvents = listOf("1000 [Host] ready"),
                    )
                },
                exportDiagnosticsLog = { scope ->
                    exportedScopes += scope
                    dummyFile
                },
                appVersionName = "0.1.0-test",
            )
            advanceUntilIdle()

            assertFalse(viewModel.state.value.settings.detailedLoggingEnabled)
            viewModel.setDetailedLoggingEnabled(true)
            advanceUntilIdle()
            assertTrue(gateway.settings.value.detailedLoggingEnabled)

            viewModel.refreshPlayerDiagnostics()
            val reportText = viewModel.buildPlayerDiagnosticsReportText()
            assertTrue(reportText.contains("0.1.0-test"))
            assertTrue(reportText.contains("1920×1080"))
            assertTrue(reportText.contains("1000 [Host] ready"))

            var delivered: File? = null
            viewModel.exportLog(LogExportScope.CRASH_SUMMARY) { delivered = it }
            advanceUntilIdle()
            assertEquals(listOf(LogExportScope.CRASH_SUMMARY), exportedScopes)
            assertEquals(dummyFile, delivered)
        } finally {
            dummyFile.delete()
        }
    }

    @Test
    fun `enableInAppRecommend defaults to true and persists toggle`() = runTest {
        val gateway = FakeSettingsGateway()
        val viewModel = viewModel(gateway)
        advanceUntilIdle()

        assertTrue(viewModel.state.value.settings.enableInAppRecommend)

        viewModel.setEnableInAppRecommend(false)
        assertFalse(viewModel.state.value.settings.enableInAppRecommend)
        advanceUntilIdle()
        assertFalse(gateway.settings.value.enableInAppRecommend)

        viewModel.setEnableInAppRecommend(true)
        advanceUntilIdle()
        assertTrue(gateway.settings.value.enableInAppRecommend)
    }

    @Test
    fun `recommend presets support multi-select and keywords support batch add remove and mutual exclusion`() = runTest {
        val gateway = FakeSettingsGateway()
        val prefs = FakeRecommendPrefsGateway()
        val viewModel = SettingsViewModel(
            gateway = gateway,
            readAccount = { NavData() },
            clearSession = {},
            recommendPrefs = prefs,
        )
        advanceUntilIdle()

        assertEquals("二游", DiscoverPreferencePreset.ACG_GAME.label)
        assertTrue(DiscoverPreferencePreset.entries.none { it.label == "自动" })
        assertTrue(viewModel.state.value.recommendConfig.selectedPresets.isEmpty())

        viewModel.toggleRecommendPreset(DiscoverPreferencePreset.ACG_GAME)
        viewModel.toggleRecommendPreset(DiscoverPreferencePreset.TECH)
        advanceUntilIdle()
        assertEquals(listOf("acg_game", "tech"), viewModel.state.value.recommendConfig.selectedPresets)

        viewModel.toggleRecommendPreset(DiscoverPreferencePreset.ACG_GAME)
        advanceUntilIdle()
        assertEquals(listOf("tech"), viewModel.state.value.recommendConfig.selectedPresets)

        viewModel.addRecommendKeyword("明日方舟, #终末地#\nX")
        advanceUntilIdle()
        assertEquals(listOf("明日方舟", "终末地"), viewModel.state.value.recommendConfig.customKeywords)

        viewModel.addExcludedKeyword("终末地，引战")
        advanceUntilIdle()
        assertEquals(listOf("终末地", "引战"), viewModel.state.value.recommendConfig.excludedKeywords)
        assertEquals(listOf("明日方舟"), viewModel.state.value.recommendConfig.customKeywords)

        viewModel.removeRecommendKeyword("明日方舟")
        viewModel.removeExcludedKeyword("引战")
        advanceUntilIdle()
        assertTrue(viewModel.state.value.recommendConfig.customKeywords.isEmpty())
        assertEquals(listOf("终末地"), viewModel.state.value.recommendConfig.excludedKeywords)
    }

    private fun viewModel(
        gateway: FakeSettingsGateway,
        account: NavData = NavData(),
    ) = SettingsViewModel(
        gateway = gateway,
        readAccount = { account },
        clearSession = {},
    )

    private class FakeSettingsGateway(
        settings: SmdafSettings = SmdafSettings(),
        initialKey: String? = null,
    ) : SettingsGateway {
        override val settings = MutableStateFlow(settings)
        override val hasAiKey: Boolean
            get() = !apiKey.isNullOrBlank()

        var apiKey: String? = initialKey
        var saveAiError: Throwable? = null
        var saveAiCalls = 0
        var putKeyCalls = 0

        override suspend fun saveAi(endpoint: String, model: String) {
            saveAiCalls += 1
            saveAiError?.let { throw it }
            this.settings.value = this.settings.value.copy(
                aiEndpoint = endpoint,
                aiModel = model,
            )
        }

        override suspend fun setAppBrightness(brightness: Float) {
            this.settings.value = this.settings.value.copy(appBrightness = brightness)
        }

        override suspend fun setAutoCollapseBars(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(autoCollapseBars = enabled)
        }

        override suspend fun setNotificationsEnabled(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(notificationsEnabled = enabled)
        }

        override suspend fun setBackgroundPlayback(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(backgroundPlayback = enabled)
        }

        override suspend fun setBackgroundKeepVideoStream(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(backgroundKeepVideoStream = enabled)
        }

        override suspend fun setAutoPlayOnOpen(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(autoPlayOnOpen = enabled)
        }

        override suspend fun setAutoPlayCollection(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(autoPlayCollection = enabled)
        }

        override suspend fun setMiniPlayerMode(mode: MiniPlayerMode) {
            this.settings.value = this.settings.value.copy(
                miniPlayerOnExit = mode != MiniPlayerMode.OFF,
                keepMiniPlayerOnNewVideo = mode == MiniPlayerMode.PERSISTENT || mode == MiniPlayerMode.ABSOLUTE,
                absoluteKeepMiniPlayer = mode == MiniPlayerMode.ABSOLUTE,
            )
        }

        override suspend fun setMiniPlayerOnExit(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(miniPlayerOnExit = enabled)
        }

        override suspend fun setKeepMiniPlayerOnNewVideo(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(keepMiniPlayerOnNewVideo = enabled)
        }

        override suspend fun setAbsoluteKeepMiniPlayer(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(absoluteKeepMiniPlayer = enabled)
        }

        override suspend fun setPlayerSingleLoop(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(
                playerSingleLoop = enabled,
                playerListLoop = if (enabled) false else this.settings.value.playerListLoop,
            )
        }

        override suspend fun setPlayerListLoop(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(
                playerListLoop = enabled,
                playerSingleLoop = if (enabled) false else this.settings.value.playerSingleLoop,
            )
        }

        override suspend fun setPlayerAspectMode(mode: PlayerAspectMode) {
            this.settings.value = this.settings.value.copy(playerAspectMode = mode)
        }

        override suspend fun setPlayerPlaybackSpeed(speed: Float) {
            this.settings.value = this.settings.value.copy(playerPlaybackSpeed = speed)
        }

        override suspend fun setPlayerVolume(volume: Float) {
            this.settings.value = this.settings.value.copy(playerVolume = volume)
        }

        override suspend fun setVolumeEqualizerEnabled(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(volumeEqualizerEnabled = enabled)
        }

        override suspend fun setVideoCodecPreference(preference: VideoCodecPreference) {
            this.settings.value = this.settings.value.copy(videoCodecPreference = preference)
        }

        override suspend fun setPlayerEngine(engine: PlayerEngineType) {
            this.settings.value = this.settings.value.copy(playerEngine = engine)
        }

        override suspend fun setFrameInterpolationEnabled(enabled: Boolean) {
            settings.value = settings.value.copy(frameInterpolationEnabled = enabled)
        }

        override suspend fun setRifeEnabled(enabled: Boolean) {
            settings.value = settings.value.copy(rifeEnabled = enabled)
        }

        override suspend fun setRifeModel(model: RifeModel) {
            settings.value = settings.value.copy(rifeModel = model)
        }

        override suspend fun setShowVideoFps(enabled: Boolean) {
            settings.value = settings.value.copy(showVideoFps = enabled)
        }

        override suspend fun setPreferOfficialUposCdn(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(preferOfficialUposCdn = enabled)
        }

        override suspend fun setEnableWebPlayinfoFallback(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(enableWebPlayinfoFallback = enabled)
        }

        override suspend fun setDiscoverDualColumn(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(discoverDualColumn = enabled)
        }

        override suspend fun setDiscoverAmbientStrength(strength: Float) {
            this.settings.value = this.settings.value.copy(discoverAmbientStrength = strength)
        }

        override suspend fun setEnableInAppRecommend(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(enableInAppRecommend = enabled)
        }

        override suspend fun setSponsorBlockEnabled(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(sponsorBlockEnabled = enabled)
        }

        override suspend fun setSponsorBlockSkipMode(mode: SponsorBlockSkipMode) {
            this.settings.value = this.settings.value.copy(sponsorBlockSkipMode = mode)
        }

        override suspend fun setVideoTransitionStyle(style: VideoTransitionStyle) {
            this.settings.value = this.settings.value.copy(videoTransitionStyle = style)
        }

        override suspend fun setAnimatedDescriptionExpand(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(animatedDescriptionExpand = enabled)
        }

        override suspend fun setCommentsEnabled(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(commentsEnabled = enabled)
        }

        override suspend fun setDetailedLoggingEnabled(enabled: Boolean) {
            this.settings.value = this.settings.value.copy(detailedLoggingEnabled = enabled)
        }

        override suspend fun setUpdateChannel(channel: UpdateChannel) {
            this.settings.value = this.settings.value.copy(updateChannel = channel)
        }

        override fun putAiKey(apiKey: String?) {
            putKeyCalls += 1
            this.apiKey = apiKey
        }

    }

    private class FakeRecommendPrefsGateway(
        initial: UserPreferenceConfig = UserPreferenceConfig(),
    ) : RecommendPrefsGateway {
        override val config = MutableStateFlow(initial)

        override suspend fun togglePreset(presetId: String) {
            val clean = presetId.trim()
            if (clean.isEmpty()) return
            config.value = config.value.let { current ->
                val exists = current.selectedPresets.any { it.equals(clean, ignoreCase = true) }
                val next = if (exists) {
                    current.selectedPresets.filterNot { it.equals(clean, ignoreCase = true) }
                } else {
                    (current.selectedPresets + clean).distinctBy { it.lowercase() }
                }
                current.copy(selectedPresets = next)
            }
        }

        override suspend fun addCustomKeyword(keyword: String) {
            val cleaned = normalizeRecommendKeywords(keyword)
            if (cleaned.isEmpty()) return
            config.value = config.value.let { current ->
                current.copy(
                    customKeywords = (cleaned + current.customKeywords).distinctBy { it.lowercase() },
                    excludedKeywords = current.excludedKeywords.filterNot { ex -> cleaned.any { it.equals(ex, ignoreCase = true) } },
                )
            }
        }

        override suspend fun removeCustomKeyword(keyword: String) {
            config.value = config.value.copy(
                customKeywords = config.value.customKeywords.filterNot { it.equals(keyword, ignoreCase = true) },
            )
        }

        override suspend fun addExcludedKeyword(keyword: String) {
            val cleaned = normalizeRecommendKeywords(keyword)
            if (cleaned.isEmpty()) return
            config.value = config.value.let { current ->
                current.copy(
                    excludedKeywords = (cleaned + current.excludedKeywords).distinctBy { it.lowercase() },
                    customKeywords = current.customKeywords.filterNot { kw -> cleaned.any { it.equals(kw, ignoreCase = true) } },
                )
            }
        }

        override suspend fun removeExcludedKeyword(keyword: String) {
            config.value = config.value.copy(
                excludedKeywords = config.value.excludedKeywords.filterNot { it.equals(keyword, ignoreCase = true) },
            )
        }
    }
}
