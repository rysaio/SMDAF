package com.smdaf.app.architecture

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentBoundaryTest {
    @Test
    fun `production code outside agent package cannot reference agent`() {
        val sourceRoot = mainSourceRoot()
        val violations = sourceRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.relativeTo(sourceRoot).invariantSeparatorsPath.startsWith("agent/").not() }
            .flatMap { file ->
                file.readLines()
                    .withIndex()
                    .filter { (_, line) -> "com.smdaf.app.agent" in line }
                    .map { (index, line) -> "${file.path}:${index + 1}: $line" }
            }
            .toList()

        assertTrue(
            "Agent must stay out of production composition:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun `agent package cannot reference application modules`() {
        val agentRoot = mainSourceRoot().resolve("agent")
        val forbiddenReferences = listOf(
            "com.smdaf.app.data",
            "com.smdaf.app.di",
            "com.smdaf.app.feature",
            "com.smdaf.app.navigation",
            "AppContainer",
            "AppNavigator",
            "FollowingRepository",
            "DiscussionService",
            "BilibiliApi",
        )
        val violations = agentRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file ->
                file.readLines()
                    .withIndex()
                    .filter { (_, line) -> forbiddenReferences.any(line::contains) }
                    .map { (index, line) -> "${file.path}:${index + 1}: $line" }
            }
            .toList()

        assertTrue(
            "Agent package must remain host-independent:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun `production host has no agent entry or token`() {
        val appRoot = mainSourceRoot()
        val appContainer = appRoot.resolve("di/AppContainer.kt").readText()
        val settingsScreen = appRoot.resolve("feature/settings/SettingsScreen.kt").readText()
        val settingsModel = appRoot.resolve("feature/settings/SettingsViewModel.kt").readText()
        val secretVault = appRoot.resolve("core/security/SecretVault.kt").readText()

        assertFalse(appContainer.contains("AgentGateway"))
        assertFalse(appContainer.contains("8747"))
        assertTrue(appContainer.contains("retainOnly(setOf(SecretVault.AI_API_KEY))"))
        assertFalse(settingsScreen.contains("Agent Gateway"))
        assertFalse(settingsScreen.contains("agentPort"))
        assertFalse(settingsModel.contains("AgentGateway"))
        assertFalse(secretVault.contains("agent_token"))
    }

    private fun mainSourceRoot(): File {
        val workingDirectory = File(checkNotNull(System.getProperty("user.dir")))
        val candidates = listOf(
            workingDirectory.resolve("app/src/main/java/com/smdaf/app"),
            workingDirectory.resolve("src/main/java/com/smdaf/app"),
        )
        return candidates.firstOrNull(File::isDirectory)
            ?: error("Cannot locate app main sources from $workingDirectory")
    }
}
