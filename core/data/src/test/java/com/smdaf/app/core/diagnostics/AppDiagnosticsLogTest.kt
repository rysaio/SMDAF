package com.smdaf.app.core.diagnostics

import com.smdaf.app.domain.LogExportScope
import com.smdaf.app.domain.PlaybackDebugTrace
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDiagnosticsLogTest {

    @After
    fun tearDown() {
        PlaybackDebugTrace.uninstall()
    }

    @Test
    fun `sanitizeDiagnosticsText redacts credentials urls and watch content`() {
        val raw = "Cookie: SESSDATA=secret123; bili_jct=csrf456 Authorization: Bearer tok_abc " +
            "bvid=BV1xx411c7mD title=私密测试视频 https://upos.example.com/v.m4s?auth_key=xyz&sign=999"

        val cleaned = sanitizeDiagnosticsText(raw)

        assertFalse(cleaned.contains("secret123"))
        assertFalse(cleaned.contains("csrf456"))
        assertFalse(cleaned.contains("tok_abc"))
        assertFalse(cleaned.contains("BV1xx411c7mD"))
        assertFalse(cleaned.contains("私密测试视频"))
        assertFalse(cleaned.contains("auth_key=xyz"))
        assertTrue(cleaned.contains("[video]"))
        assertTrue(cleaned.contains("https://upos.example.com/v.m4s?[redacted]"))
    }

    @Test
    fun `export respects scope and redacts crash summary`() {
        val tempRoot = Files.createTempDirectory("smdaf-diag-test").toFile()
        try {
            val log = AppDiagnosticsLog(
                logDir = tempRoot.resolve("logs"),
                exportDir = tempRoot.resolve("exports"),
            )
            log.recordCrash(
                threadName = "main",
                throwable = IllegalStateException("failed for BV1xx411c7mD SESSDATA=secret999"),
                playbackSummary = "loaded=BV1xx411c7mD title=我的视频",
            )
            log.configureDetailedLogging(enabled = true)
            PlaybackDebugTrace.record("Host") { "switch bvid=BV1xx411c7mD" }
            // 给单线程日志队列一点落盘时间
            Thread.sleep(150)

            val crashOnlyFile = log.exportLogFile(
                scope = LogExportScope.CRASH_SUMMARY,
                appVersion = "0.1.0-test",
                playbackDiagnostics = "内核: Media3 · 状态: 播放中",
                extraConfigSummary = "优先编码: 自动",
            )
            val crashOnlyText = crashOnlyFile.readText()
            assertTrue(crashOnlyText.contains("IllegalStateException"))
            assertFalse(crashOnlyText.contains("secret999"))
            assertFalse(crashOnlyText.contains("BV1xx411c7mD"))
            assertFalse(crashOnlyText.contains("我的视频"))
            assertFalse(crashOnlyText.contains("=== 本地详细运行日志 ==="))

            val detailedFile = log.exportLogFile(
                scope = LogExportScope.DETAILED_LOGS,
                appVersion = "0.1.0-test",
                playbackDiagnostics = "内核: Media3 · 状态: 播放中",
                extraConfigSummary = "优先编码: 自动",
            )
            val detailedText = detailedFile.readText()
            assertTrue(detailedText.contains("=== 播放器诊断 ==="))
            assertTrue(detailedText.contains("=== 本地详细运行日志 ==="))
            assertTrue(detailedText.contains("detailed_logging=enabled"))
            assertFalse(detailedText.contains("BV1xx411c7mD"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
