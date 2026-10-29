package com.smdaf.app.feature.settings

import com.smdaf.app.agent.gateway.AgentGatewayStatus
import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.testing.MainDispatcherRule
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
                agentPort = 9000,
            ),
            initialKey = "old-key",
        )
        gateway.agentStatus.value = AgentGatewayStatus(running = true, port = 9000)
        val viewModel = viewModel(gateway, NavData(isLogin = true, uname = "测试用户"))

        advanceUntilIdle()

        assertEquals("test-model", viewModel.state.value.settings.aiModel)
        assertEquals(9000, viewModel.state.value.settings.agentPort)
        assertTrue(viewModel.state.value.agentStatus.running)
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
    fun `invalid port does not reach settings store`() = runTest {
        val gateway = FakeSettingsGateway()
        val viewModel = viewModel(gateway)
        advanceUntilIdle()

        viewModel.setAgentPort("80")
        advanceUntilIdle()

        assertEquals(0, gateway.savedPorts.size)
        assertEquals("端口必须为 1024 到 65535", viewModel.state.value.message)
    }

    @Test
    fun `valid port is stored`() = runTest {
        val gateway = FakeSettingsGateway()
        val viewModel = viewModel(gateway)
        advanceUntilIdle()

        viewModel.setAgentPort("9090")
        advanceUntilIdle()

        assertEquals(listOf(9090), gateway.savedPorts)
        assertEquals(9090, gateway.settings.value.agentPort)
        assertEquals("Agent 端口已更新", viewModel.state.value.message)
    }

    @Test
    fun `token can be revealed hidden and rotated`() = runTest {
        val gateway = FakeSettingsGateway(token = "token-old")
        val viewModel = viewModel(gateway)
        advanceUntilIdle()

        viewModel.revealToken()
        assertEquals("token-old", viewModel.state.value.revealedAgentToken)

        viewModel.hideToken()
        assertNull(viewModel.state.value.revealedAgentToken)

        viewModel.rotateToken()
        assertEquals("token-new", viewModel.state.value.revealedAgentToken)
        assertEquals("token-new", gateway.token)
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
        var token: String = "token-old",
    ) : SettingsGateway {
        override val settings = MutableStateFlow(settings)
        override val agentStatus = MutableStateFlow(AgentGatewayStatus())
        override val hasAiKey: Boolean
            get() = !apiKey.isNullOrBlank()

        var apiKey: String? = initialKey
        var saveAiCalls = 0
        var putKeyCalls = 0
        val savedPorts = mutableListOf<Int>()

        override suspend fun saveAi(endpoint: String, model: String) {
            saveAiCalls += 1
            this.settings.value = this.settings.value.copy(
                aiEndpoint = endpoint,
                aiModel = model,
            )
        }

        override fun putAiKey(apiKey: String?) {
            putKeyCalls += 1
            this.apiKey = apiKey
        }

        override suspend fun setAgentEnabled(enabled: Boolean) {
            settings.value = settings.value.copy(agentEnabled = enabled)
        }

        override suspend fun setAgentPort(port: Int) {
            savedPorts += port
            settings.value = settings.value.copy(agentPort = port)
        }

        override fun getAgentToken(): String? = token

        override fun rotateAgentToken(): String {
            token = "token-new"
            return token
        }
    }
}
