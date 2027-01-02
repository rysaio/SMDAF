package com.smdaf.app.feature.video.player.engine.rife

import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.engine.VideoCacheState
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap

private const val SEGMENT_MS = 60_000L
private val infoLocks = ConcurrentHashMap<String, Any>()

internal fun migrateRifeTasks(legacy: File, directory: File) {
    val staging = directory.parentFile!!.resolve(".rife-migration")
    for (folder in legacy.listFiles().orEmpty().filter { it.resolve("info").isFile }) {
        val target = directory.resolve(folder.name)
        if (target.exists()) continue
        val pending = staging.resolve(folder.name)
        try {
            folder.copyRecursively(pending, overwrite = true)
            if (pending.renameTo(target)) folder.deleteRecursively() else pending.deleteRecursively()
        } catch (_: IOException) {
            pending.deleteRecursively()
        }
    }
    val legacySources = legacy.resolve("sources").listFiles { file -> file.isDirectory && file.name.startsWith("v-") }.orEmpty()
    for (folder in legacySources) {
        if (!folder.isLegacySilentRifeSource()) continue
        val key = runCatching { folder.readInfo().getProperty("key") }.getOrNull() ?: continue
        val src = folder.sourceFile()
        if (src.isFile && src.length() > 0L) {
            val target = directory.rifeOriginalFolder(key).rifeOriginalFile()
            if (!moveOrCopyFileAtomically(src, target)) continue
        }
        folder.deleteRecursively()
    }
    staging.delete()
    legacy.resolve("sources").delete()
    legacy.delete()
}

private fun File.cleanPendingInfo() {
    resolve("pending").delete()
    listFiles()?.forEach { file ->
        if (file.name.startsWith("info-") && file.name.endsWith(".pending")) {
            file.delete()
        }
    }
}

internal enum class RifeTaskIntent {
    RUNNING,
    PAUSED,
    READY,
    FAILED,
}

internal data class CommittedCheckpoint(
    val segments: Int = 0,
    val hasTail: Boolean = false,
    val cutFrames: Int = 0,
    val durationMs: Long = 0L,
    val bytes: Long = 0L,
) {
    fun advancedBeyond(previous: CommittedCheckpoint): Boolean =
        segments > previous.segments ||
            (!previous.hasTail && hasTail) ||
            durationMs > previous.durationMs ||
            cutFrames > previous.cutFrames
}

internal fun File.sourceFolder(key: String) = resolve("sources/v-${URLEncoder.encode(key, "UTF-8")}")

internal fun File.rifeOriginalFolder(key: String) = resolve("originals/v-${URLEncoder.encode(key, "UTF-8")}")

internal fun File.rifeOriginalFile(): File = resolve("source.mp4")

internal fun moveOrCopyFileAtomically(src: File, target: File): Boolean {
    val expectedLen = src.length()
    if (!src.isFile || expectedLen <= 0L) return false
    if (target.isFile && target.length() == expectedLen) return true
    target.parentFile?.mkdirs()
    if (src.renameTo(target) && target.isFile && target.length() == expectedLen) return true
    val pending = target.parentFile!!.resolve("${target.name}.pending")
    return try {
        Files.copy(src.toPath(), pending.toPath(), StandardCopyOption.REPLACE_EXISTING)
        if (pending.length() != expectedLen) {
            pending.delete()
            false
        } else {
            Files.move(pending.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            target.isFile && target.length() == expectedLen
        }
    } catch (_: IOException) {
        pending.delete()
        false
    }
}

internal fun File.isLegacySilentRifeSource(): Boolean {
    if (!resolve("info").isFile) return false
    val meta = runCatching { readInfo() }.getOrNull() ?: return false
    val hasAudio = meta.getProperty("hasAudio").toBoolean()
    val userDownload = meta.getProperty("userDownload").toBoolean()
    return !hasAudio && !userDownload
}

internal fun File.sourceFile(): File {
    val path = if (resolve("info").isFile) readInfo().getProperty("path") else null
    return path?.let(::File) ?: resolve("source.mp4")
}

internal fun File.saveSource(source: VideoCacheState) = saveInfo(
    source.key, source.title, source.quality, durationMs = source.durationMs, source = source,
)

internal fun File.saveInfo(
    key: String,
    title: String,
    quality: String,
    model: RifeModel? = null,
    durationMs: Long = 0,
    order: Long = 0,
    pinned: Boolean = false,
    pinOrder: Long = 0,
    intent: RifeTaskIntent? = null,
    failedStage: String? = null,
    lastError: String? = null,
    source: VideoCacheState? = null,
) = synchronized(infoLocks.computeIfAbsent(canonicalPath) { Any() }) {
    mkdirs()
    val meta = Properties().apply {
        setProperty("key", key)
        setProperty("title", title)
        setProperty("quality", quality)
        setProperty("durationMs", durationMs.toString())
        if (source != null) {
            setProperty("path", requireNotNull(source.file).absolutePath)
            setProperty("hasAudio", source.hasAudio.toString())
            setProperty("userDownload", "true")
            setProperty("creatorName", source.creatorName)
            setProperty("frameRate", source.frameRate.toString())
            setProperty("dynamicRange", source.dynamicRange.name)
            setProperty("coverUrl", source.coverUrl)
            setProperty("completedAt", source.completedAt.toString())
            if (source.pageNumber > 0) setProperty("pageNumber", source.pageNumber.toString())
            if (source.pageTitle.isNotBlank()) setProperty("pageTitle", source.pageTitle)
        }
        if (model != null) {
            setProperty("model", model.name)
            if (order > 0L) setProperty("order", order.toString())
            if (pinned) setProperty("pinned", "true")
            if (pinOrder > 0L) setProperty("pinOrder", pinOrder.toString())
            if (intent != null) setProperty("intent", intent.name)
            if (!failedStage.isNullOrBlank()) setProperty("failedStage", failedStage)
            if (!lastError.isNullOrBlank()) setProperty("lastError", lastError)
        }
    }
    val pending = File.createTempFile("info-", ".pending", this)
    try {
        pending.outputStream().use { meta.store(it, null) }
        Files.move(pending.toPath(), resolve("info").toPath(), StandardCopyOption.REPLACE_EXISTING)
    } finally {
        pending.delete()
    }
}

private fun File.readInfo() = synchronized(infoLocks.computeIfAbsent(canonicalPath) { Any() }) {
    Properties().apply { resolve("info").inputStream().use { load(it) } }
}

internal fun File.committedCheckpoint(): CommittedCheckpoint {
    var segments = 0
    var cutFrames = 0
    var durationMs = 0L
    var bytes = 0L
    while (true) {
        val part = resolve("prepared.mp4.$segments")
        if (!part.isFile || part.length() <= 0L) break
        bytes += part.length()
        val cut = resolve("prepared.mp4.$segments.cut")
        if (cut.isFile) {
            val tokens = runCatching { cut.readText().trim().split(Regex("\\s+")) }.getOrDefault(emptyList())
            cutFrames += tokens.getOrNull(0)?.toIntOrNull() ?: 0
            durationMs += tokens.getOrNull(1)?.toLongOrNull() ?: SEGMENT_MS
        } else {
            durationMs += SEGMENT_MS
        }
        segments++
    }
    val tail = resolve("prepared.mp4.tail")
    val hasTail = tail.isFile && tail.length() > 0L
    if (hasTail) bytes += tail.length()
    return CommittedCheckpoint(segments, hasTail, cutFrames, durationMs, bytes)
}

internal fun restoreVideoSource(folder: File): VideoCacheState? {
    val meta = if (folder.resolve("info").isFile) folder.readInfo() else null
    val file = meta?.getProperty("path")?.let(::File) ?: folder.resolve("source.mp4")
    if (meta == null || file.length() == 0L) {
        folder.deleteRecursively()
        return null
    }
    folder.cleanPendingInfo()
    folder.resolve("source.mp4.pending").delete()
    folder.resolve("audio.m4a.pending").delete()
    val range = meta.getProperty("dynamicRange")
    return VideoCacheState(
        key = meta.getProperty("key") ?: return null,
        title = meta.getProperty("title").orEmpty(),
        quality = meta.getProperty("quality").orEmpty(),
        bytes = file.length(), ready = true, file = file,
        hasAudio = meta.getProperty("hasAudio").toBoolean(),
        coverUrl = meta.getProperty("coverUrl").orEmpty(),
        creatorName = meta.getProperty("creatorName").orEmpty(),
        durationMs = meta.getProperty("durationMs")?.toLongOrNull() ?: 0,
        frameRate = meta.getProperty("frameRate")?.toFloatOrNull() ?: 0f,
        dynamicRange = VideoDynamicRange.entries.firstOrNull { it.name == range } ?: VideoDynamicRange.SDR,
        completedAt = meta.getProperty("completedAt")?.toLongOrNull() ?: file.lastModified(),
        pageNumber = meta.getProperty("pageNumber")?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        pageTitle = meta.getProperty("pageTitle").orEmpty(),
    )
}

internal fun restoreRifeEntry(folder: File, interruption: String = "补帧中断"): RifeEntry? {
    if (!folder.resolve("info").isFile) {
        folder.deleteRecursively()
        return null
    }
    folder.cleanPendingInfo()
    folder.resolve("prepared.mp4.pending").delete()
    folder.resolve("prepared.mp4.merging").delete()
    val meta = folder.readInfo()
    val model = RifeModel.fromStorage(meta.getProperty("model")) ?: return null
    val key = meta.getProperty("key") ?: return null
    val title = meta.getProperty("title").orEmpty()
    val quality = meta.getProperty("quality").orEmpty()
    val durationMs = meta.getProperty("durationMs", "0").toLongOrNull() ?: 0L
    val order = meta.getProperty("order", "0").toLongOrNull() ?: 0L
    val pinned = meta.getProperty("pinned") == "true"
    val pinOrder = meta.getProperty("pinOrder", "0").toLongOrNull() ?: 0L
    val intent = meta.getProperty("intent")?.let { runCatching { RifeTaskIntent.valueOf(it) }.getOrNull() }
    val failedStage = meta.getProperty("failedStage")?.takeIf { it.isNotBlank() }
    val lastError = meta.getProperty("lastError")?.takeIf { it.isNotBlank() }
    val ready = folder.resolve("prepared.mp4").length() > 0
    val retired = model !in RifeModel.generationModels
    val checkpoint = folder.committedCheckpoint()
    val restoredProgress = if (ready) 100
    else if (checkpoint.hasTail) 99
    else if (durationMs > 0L && checkpoint.durationMs > 0L) {
        ((checkpoint.durationMs * 100L) / durationMs).toInt().coerceIn(1, 99)
    } else null

    val entry = RifeEntry(
        key = key,
        title = title,
        quality = quality,
        model = model,
        folder = folder,
        durationMs = durationMs,
        progress = restoredProgress,
        paused = !ready && !retired && intent == RifeTaskIntent.PAUSED,
        pinned = !ready && pinned,
        pinOrder = if (ready) 0L else pinOrder,
        queueOrder = order,
        committedFrames = checkpoint.cutFrames,
        failedStage = if (ready) null else failedStage,
        restoredIntent = intent,
        ready = ready,
        error = when {
            ready -> null
            retired -> "补帧模型已移除"
            intent == RifeTaskIntent.PAUSED -> null
            else -> lastError ?: interruption
        },
    )
    val legacy = folder.resolve("source.mp4")
    if (legacy.length() > 0) {
        if (entry.original.length() > 0) legacy.delete()
        else {
            entry.original.parentFile?.mkdirs()
            if (!legacy.renameTo(entry.original)) {
                runCatching { Files.move(legacy.toPath(), entry.original.toPath(), StandardCopyOption.REPLACE_EXISTING) }
            }
        }
    }
    val hasOriginal = entry.original.length() > 0
    val pausedWithMissingSource = entry.paused && !hasOriginal
    return entry.copy(
        bytes = folder.cacheBytes(),
        paused = entry.paused && hasOriginal,
        error = if (pausedWithMissingSource) "原片已移除" else entry.error,
        canRetry = !ready && !retired && !entry.paused && hasOriginal,
    )
}

internal fun File.cacheBytes() = listFiles().orEmpty().sumOf { it.length() }

internal fun RifeEntry.requiredBytes(pixels: Long): Long {
    var completed = 0L
    var segments = 0
    var remainingMs = durationMs
    for (file in folder.listFiles().orEmpty()) {
        if (!file.name.startsWith("prepared.mp4.")) continue
        val suffix = file.extension
        if (suffix == "tail") remainingMs = 0
        else if (suffix.toIntOrNull() != null) {
            val cut = folder.resolve("${file.name}.cut")
            remainingMs -= if (cut.isFile) {
                cut.readText().trim().substringAfter(' ').toLongOrNull() ?: SEGMENT_MS
            } else SEGMENT_MS
        }
        else continue
        completed += file.length()
        segments++
    }
    val remaining = pixels * remainingMs.coerceAtLeast(0) / 1000
    val merge = if (durationMs > SEGMENT_MS || segments > 1 || segments == 1 && remaining > 0) completed + remaining else 0L
    return remaining + merge
}
