package com.smdaf.app.architecture

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentBoundaryTest {
    @Test
    fun `production code outside agent package cannot reference agent`() {
        val root = projectRoot()
        val modules = listOf(root.resolve("app")) + listOf("core", "feature").flatMap { group ->
            checkNotNull(root.resolve(group).listFiles())
                .filter { it.resolve("build.gradle.kts").isFile }
        }
        val violations = modules.asSequence()
            .flatMap { kotlinSources(it.resolve("src/main")) }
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
        val agentRoot = projectRoot().resolve("agent/src/main")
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
        val violations = kotlinSources(agentRoot)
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
        val root = projectRoot()
        val appContainer = root.resolve("app/src/main/java/com/smdaf/app/di/AppContainer.kt").readText()
        val settings = root.resolve("feature/settings/src/main/java/com/smdaf/app/feature/settings")
        val settingsScreen = settings.resolve("SettingsScreen.kt").readText()
        val settingsModel = settings.resolve("SettingsViewModel.kt").readText()
        val secretVault = root.resolve("core/data/src/main/java/com/smdaf/app/core/security/SecretVault.kt").readText()

        assertFalse(appContainer.contains("AgentGateway"))
        assertFalse(appContainer.contains("8747"))
        assertTrue(appContainer.contains("retainOnly(setOf(SecretVault.AI_API_KEY))"))
        assertFalse(settingsScreen.contains("Agent Gateway"))
        assertFalse(settingsScreen.contains("agentPort"))
        assertFalse(settingsModel.contains("AgentGateway"))
        assertFalse(secretVault.contains("agent_token"))
    }

    private fun projectRoot(): File {
        val workingDirectory = File(checkNotNull(System.getProperty("user.dir"))).absoluteFile
        return generateSequence(workingDirectory) { it.parentFile }
            .first { it.resolve("settings.gradle.kts").isFile }
    }

    private fun kotlinSources(sourceRoot: File): List<File> {
        val files = sourceRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        check(files.isNotEmpty()) { "No Kotlin sources in $sourceRoot" }
        return files
    }
}
