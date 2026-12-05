package com.smdaf.app.feature.video.player

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `:core:playback` 子系统双内核隔离与分层边界架构守卫测试：
 * - `engine/media3` 与 `engine/mpv` 必须严格独立、互不引用；
 * - `stream/` 与 `ui/` 必须保持内核无关，禁止直接耦合 `ExoPlayer` / `MPVLib`。
 */
class PlaybackBoundaryTest {
    @Test
    fun `media3 and mpv engines stay strictly isolated and stream plus ui layers stay engine-agnostic`() {
        val playerRoot = playbackSourceRoot()
        val media3Dir = playerRoot.resolve("engine/media3")
        val mpvDir = playerRoot.resolve("engine/mpv")
        val streamDir = playerRoot.resolve("stream")
        val uiDir = playerRoot.resolve("ui")

        assertNoForbiddenReferences(
            dir = media3Dir,
            forbidden = listOf(
                "com.smdaf.app.feature.video.player.engine.mpv",
                "dev.jdtech.mpv",
                "MPVLib",
            ),
            rule = "engine/media3 禁止依赖 engine/mpv 或 libmpv",
        )
        assertNoForbiddenReferences(
            dir = mpvDir,
            forbidden = listOf(
                "com.smdaf.app.feature.video.player.engine.media3",
                "androidx.media3.exoplayer",
                "ExoPlayer",
                "PlayerView",
            ),
            rule = "engine/mpv 禁止依赖 engine/media3 或 ExoPlayer",
        )
        assertNoForbiddenReferences(
            dir = streamDir,
            forbidden = listOf(
                "androidx.media3",
                "dev.jdtech.mpv",
                "com.smdaf.app.feature.video.player.engine",
            ),
            rule = "stream/ 必须保持内核无关，不引用 Media3、libmpv 或 engine",
        )
        assertNoForbiddenReferences(
            dir = uiDir,
            forbidden = listOf(
                "androidx.media3.exoplayer",
                "androidx.media3.ui",
                "ExoPlayer",
                "PlayerView",
                "dev.jdtech.mpv",
                "MPVLib",
                "com.smdaf.app.feature.video.player.engine.media3",
                "com.smdaf.app.feature.video.player.engine.mpv",
            ),
            rule = "ui/ 必须保持内核无关，仅消费 EnginePlaybackState 与回调",
        )
    }

    private fun assertNoForbiddenReferences(
        dir: File,
        forbidden: List<String>,
        rule: String,
    ) {
        val files = dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("目录 $dir 不能为空", files.isNotEmpty())
        val violations = files.flatMap { file ->
            file.readLines()
                .withIndex()
                .filter { (_, line) ->
                    val trimmed = line.trim()
                    !trimmed.startsWith("//") && !trimmed.startsWith("*") && forbidden.any(trimmed::contains)
                }
                .map { (idx, line) -> "${file.name}:${idx + 1}: $line" }
        }
        assertTrue("$rule:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    private fun playbackSourceRoot(): File {
        val wd = File(checkNotNull(System.getProperty("user.dir"))).absoluteFile
        val root = generateSequence(wd) { it.parentFile }
            .first { it.resolve("settings.gradle.kts").isFile }
        return root.resolve("core/playback/src/main/java/com/smdaf/app/feature/video/player")
    }
}
