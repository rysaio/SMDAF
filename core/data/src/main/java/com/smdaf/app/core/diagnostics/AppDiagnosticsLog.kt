package com.smdaf.app.core.diagnostics

import android.os.Build
import com.smdaf.app.domain.LogExportScope
import com.smdaf.app.domain.PlaybackDebugTrace
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 本地排查日志管理：
 * - 始终保存脱敏后的崩溃摘要，供「导出日志」默认导出；
 * - 开启「详细运行日志」后，将 `PlaybackDebugTrace` 与运行排查事件异步轮转写入本地私有目录；
 * - 写入与导出前统一脱敏，隐藏账号凭据、密钥与观看内容。
 */
class AppDiagnosticsLog(
    private val logDir: File,
    private val exportDir: File,
) {
    private val fileLock = Any()
    private val writerExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "smdaf-diagnostics-log").apply { isDaemon = true }
    }

    @Volatile
    private var detailedEnabled: Boolean = false

    private val crashFile: File get() = File(logDir, CRASH_FILE_NAME)
    private val runtimeFile: File get() = File(logDir, RUNTIME_FILE_NAME)
    private val runtimeBackupFile: File get() = File(logDir, RUNTIME_BACKUP_FILE_NAME)

    fun configureDetailedLogging(
        enabled: Boolean,
        forwardToLogcat: ((tag: String, message: String) -> Unit)? = null,
    ) {
        detailedEnabled = enabled
        when {
            enabled -> {
                PlaybackDebugTrace.install { tag, message ->
                    forwardToLogcat?.invoke(tag, message)
                    appendRuntimeAsync("[$tag] $message")
                }
                appendRuntimeAsync("[Diagnostics] detailed_logging=enabled")
            }
            forwardToLogcat != null -> {
                PlaybackDebugTrace.install(forwardToLogcat)
            }
            else -> {
                PlaybackDebugTrace.uninstall()
            }
        }
    }

    fun recordRuntimeEvent(category: String, message: String) {
        if (!detailedEnabled) return
        appendRuntimeAsync("[$category] $message")
    }

    fun recordCrash(
        threadName: String,
        throwable: Throwable,
        playbackSummary: String? = null,
        recentTrace: List<String> = emptyList(),
    ) {
        val stack = StringWriter().also { throwable.printStackTrace(PrintWriter(it)) }.toString()
        val entry = buildString {
            appendLine("=== CRASH ${formatTimestamp(System.currentTimeMillis())} ===")
            appendLine("thread: $threadName")
            appendLine("exception: ${throwable::class.java.name}: ${throwable.message.orEmpty()}")
            if (!playbackSummary.isNullOrBlank()) {
                appendLine("playback: $playbackSummary")
            }
            if (recentTrace.isNotEmpty()) {
                appendLine("recent_trace(${recentTrace.size}):")
                recentTrace.forEach { appendLine("  $it") }
            }
            appendLine("stacktrace:")
            appendLine(stack.trimEnd())
            appendLine()
        }
        val sanitized = sanitizeDiagnosticsText(entry)
        synchronized(fileLock) {
            runCatching {
                logDir.mkdirs()
                crashFile.appendText(sanitized)
                trimFileTail(crashFile, MAX_CRASH_BYTES)
            }
        }
    }

    fun readCrashSummary(): String = synchronized(fileLock) {
        if (!crashFile.isFile) "" else runCatching { crashFile.readText() }.getOrDefault("")
    }

    fun readDetailedLog(): String = synchronized(fileLock) {
        buildString {
            if (runtimeBackupFile.isFile) {
                append(runCatching { runtimeBackupFile.readText() }.getOrDefault(""))
            }
            if (runtimeFile.isFile) {
                append(runCatching { runtimeFile.readText() }.getOrDefault(""))
            }
        }
    }

    fun clearDetailedLogs() {
        PlaybackDebugTrace.clear()
        synchronized(fileLock) {
            runCatching { runtimeFile.delete() }
            runCatching { runtimeBackupFile.delete() }
        }
    }

    fun exportLogFile(
        scope: LogExportScope,
        appVersion: String,
        playbackDiagnostics: String,
        extraConfigSummary: String,
    ): File {
        val now = System.currentTimeMillis()
        val fileTag = if (scope == LogExportScope.DETAILED_LOGS) "detailed" else "crash-summary"
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
        val target = File(exportDir, "smdaf-$fileTag-$stamp.log")
        val content = buildExportContent(
            scope = scope,
            now = now,
            appVersion = appVersion,
            playbackDiagnostics = playbackDiagnostics,
            extraConfigSummary = extraConfigSummary,
        )
        synchronized(fileLock) {
            exportDir.mkdirs()
            pruneOldExports()
            target.writeText(sanitizeDiagnosticsText(content))
        }
        return target
    }

    private fun buildExportContent(
        scope: LogExportScope,
        now: Long,
        appVersion: String,
        playbackDiagnostics: String,
        extraConfigSummary: String,
    ): String {
        val crashSummary = readCrashSummary().trim()
        return buildString {
            appendLine("SMDAF 排查日志")
            appendLine("导出时间: ${formatTimestamp(now)}")
            appendLine("导出范围: ${scope.label}")
            appendLine("应用版本: $appVersion")
            appendLine("设备型号: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            appendLine("详细运行日志: ${if (detailedEnabled) "已开启" else "未开启"}")
            appendLine()
            if (extraConfigSummary.isNotBlank()) {
                appendLine("=== 当前配置 ===")
                appendLine(extraConfigSummary.trim())
                appendLine()
            }
            appendLine("=== 崩溃摘要 ===")
            if (crashSummary.isNotBlank()) {
                appendLine(crashSummary)
            } else {
                appendLine("(无崩溃记录)")
            }
            if (scope == LogExportScope.DETAILED_LOGS) {
                appendLine()
                appendLine("=== 播放器诊断 ===")
                appendLine(playbackDiagnostics.trim().ifBlank { "(无活跃播放状态)" })
                appendLine()
                appendLine("=== 近期内存追踪 ===")
                val memoryEvents = PlaybackDebugTrace.recentEvents(160)
                if (memoryEvents.isNotEmpty()) {
                    memoryEvents.forEach { appendLine(it) }
                } else {
                    appendLine("(无记录)")
                }
                appendLine()
                appendLine("=== 本地详细运行日志 ===")
                val runtimeText = readDetailedLog().trim()
                if (runtimeText.isNotBlank()) {
                    appendLine(runtimeText)
                } else {
                    appendLine("(无记录)")
                }
            }
        }
    }

    private fun appendRuntimeAsync(rawMessage: String) {
        val line = "${formatTimestamp(System.currentTimeMillis())} ${sanitizeDiagnosticsText(rawMessage)}\n"
        runCatching {
            writerExecutor.execute {
                synchronized(fileLock) {
                    runCatching {
                        logDir.mkdirs()
                        if (runtimeFile.isFile && runtimeFile.length() >= MAX_RUNTIME_FILE_BYTES) {
                            if (runtimeBackupFile.exists()) runtimeBackupFile.delete()
                            runtimeFile.renameTo(runtimeBackupFile)
                        }
                        runtimeFile.appendText(line)
                    }
                }
            }
        }
    }

    private fun trimFileTail(file: File, maxBytes: Long) {
        if (!file.isFile || file.length() <= maxBytes) return
        val bytes = file.readBytes()
        val keep = (maxBytes * 3 / 4).toInt().coerceAtMost(bytes.size)
        val sliced = bytes.copyOfRange(bytes.size - keep, bytes.size)
        val firstNewline = sliced.indexOf('\n'.code.toByte())
        val start = if (firstNewline in 0 until sliced.lastIndex) firstNewline + 1 else 0
        file.writeBytes(sliced.copyOfRange(start, sliced.size))
    }

    private fun pruneOldExports() {
        val files = exportDir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_EXPORT_FILES - 1).forEach { runCatching { it.delete() } }
    }

    private fun formatTimestamp(epochMillis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(epochMillis))

    companion object {
        private const val CRASH_FILE_NAME = "crash_summary.log"
        private const val RUNTIME_FILE_NAME = "runtime.log"
        private const val RUNTIME_BACKUP_FILE_NAME = "runtime.log.1"
        private const val MAX_CRASH_BYTES = 128L * 1024L
        private const val MAX_RUNTIME_FILE_BYTES = 512L * 1024L
        private const val MAX_EXPORT_FILES = 6
    }
}

private val CREDENTIAL_KV_REGEX = Regex(
    """(?i)\b(SESSDATA|bili_jct|DedeUserID|DedeUserID__ckMd5|sid|buvid3|buvid4|access_key|refresh_token|api[_-]?key|token|csrf|auth_key|cookie|authorization|sign)\s*([=:])\s*([^\s,;&"'\]}]+)""",
)
private val BEARER_REGEX = Regex("""(?i)\bBearer\s+[A-Za-z0-9._\-+/=]+""")
private val BVID_REGEX = Regex("""\bBV[0-9A-Za-z]{10}\b""")
private val CONTENT_FIELD_REGEX = Regex("""(?i)\b(title|creator|author|uname)\s*=\s*("[^"]*"|'[^']*'|[^\s,\n\]}]+)""")
private val URL_QUERY_REGEX = Regex("""(https?://[^\s?]+)\?[^\s\]"')]+""")

/**
 * 脱敏日志文本，隐藏账号凭据、密钥、URL 查询参数与观看视频标识/标题。
 */
fun sanitizeDiagnosticsText(raw: String): String {
    if (raw.isBlank()) return raw
    return raw
        .replace(URL_QUERY_REGEX) { match ->
            "${match.groupValues[1]}?[redacted]"
        }
        .replace(BEARER_REGEX, "Bearer [redacted]")
        .replace(CREDENTIAL_KV_REGEX) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}[redacted]"
        }
        .replace(BVID_REGEX, "[video]")
        .replace(CONTENT_FIELD_REGEX) { match ->
            "${match.groupValues[1]}=[redacted]"
        }
}
