package com.smdaf.app.feature.video.player.engine.media3

import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.engine.VideoCacheState
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.Properties

private const val SEGMENT_MS = 60_000L

internal fun File.sourceFolder(key: String) = resolve("sources/v-${URLEncoder.encode(key, "UTF-8")}")

internal fun File.saveInfo(key: String, title: String, quality: String, model: RifeModel? = null, durationMs: Long = 0) {
    mkdirs()
    val meta = Properties().apply {
        setProperty("key", key)
        setProperty("title", title)
        setProperty("quality", quality)
        if (model != null) {
            setProperty("model", model.name)
            setProperty("durationMs", durationMs.toString())
        }
    }
    val pending = resolve("pending")
    pending.outputStream().use { meta.store(it, null) }
    if (!pending.renameTo(resolve("info"))) throw IOException("保存失败")
}

private fun File.readInfo() = Properties().apply { resolve("info").inputStream().use { load(it) } }

internal fun restoreVideoSource(folder: File): VideoCacheState? {
    if (!folder.resolve("info").isFile || folder.resolve("source.mp4").length() == 0L) {
        folder.deleteRecursively()
        return null
    }
    folder.resolve("source.mp4.pending").delete()
    val meta = folder.readInfo()
    return VideoCacheState(
        meta.getProperty("key"), meta.getProperty("title"), meta.getProperty("quality"),
        bytes = folder.cacheBytes(), ready = true,
    )
}

internal fun restoreRifeEntry(folder: File, interruption: String = "补帧中断"): RifeEntry? {
    if (!folder.resolve("info").isFile) {
        folder.deleteRecursively()
        return null
    }
    folder.resolve("prepared.mp4.pending").delete()
    folder.resolve("prepared.mp4.merging").delete()
    val meta = folder.readInfo()
    val ready = folder.resolve("prepared.mp4").length() > 0
    val entry = RifeEntry(
        meta.getProperty("key"), meta.getProperty("title"), meta.getProperty("quality"),
        RifeModel.valueOf(meta.getProperty("model")), folder, ready = ready,
        durationMs = meta.getProperty("durationMs", "0").toLong(), error = if (ready) null else interruption,
    )
    val legacy = folder.resolve("source.mp4")
    if (legacy.length() > 0) {
        if (entry.original.length() > 0) legacy.delete()
        else {
            entry.original.parentFile!!.saveInfo(entry.sourceKey, entry.title, entry.quality)
            legacy.renameTo(entry.original)
        }
    }
    return entry.copy(bytes = folder.cacheBytes(), canRetry = !ready && entry.original.length() > 0)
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
            remainingMs -= if (cut.isFile) cut.readText().trim().substringAfter(' ').toLong() else SEGMENT_MS
        }
        else continue
        completed += file.length()
        segments++
    }
    val remaining = pixels * remainingMs.coerceAtLeast(0) / 1000
    val merge = if (durationMs > SEGMENT_MS || segments > 1 || segments == 1 && remaining > 0) completed + remaining else 0L
    return remaining + merge
}
