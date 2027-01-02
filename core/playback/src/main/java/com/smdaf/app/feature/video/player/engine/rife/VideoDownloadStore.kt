package com.smdaf.app.feature.video.player.engine.rife

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

@Suppress("DEPRECATION")
internal fun Context.videoDirectory(): File {
    val media = externalMediaDirs.firstOrNull { it != null }
        ?: Environment.getExternalStorageDirectory().resolve("Android/media/$packageName")
    return media.resolve("SMDAF")
}

internal fun videoName(title: String, key: String, quality: String): String {
    val id = extractPartKey(key).replace(':', '-')
    return "${title.trim().take(44)} - ${quality.take(16)} [$id]"
        .filterNot { it.isSurrogate() }
        .replace(Regex("""[\p{Cntrl}\\/:*?"<>|]"""), "_").trimStart('.', ' ')
}

/** 原片发布后仍由播放器和补帧进程按文件路径读取。 */
internal class VideoDownloadStore(private val context: Context, private val directory: File? = null) {
    private val resolver get() = context.contentResolver
    private val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/SMDAF/"

    private val legacyFolder get() = directory ?: context.videoDirectory().resolve("Downloads")

    suspend fun publish(title: String, key: String, quality: String, video: File, audio: File?): File {
        val name = videoName(title, key, quality)
        if (directory == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return publishShared(name, video, audio)

        val folder = legacyFolder
        folder.mkdirs()
        val pending = File.createTempFile(".download-", ".pending", folder)
        try {
            pending.outputStream().use { writeVideo(it, video, audio) }
            currentCoroutineContext().ensureActive()
            var file = folder.resolve("$name.mp4")
            var suffix = 1
            while (file.exists()) file = folder.resolve("$name (${suffix++}).mp4")
            Files.move(pending.toPath(), file.toPath())
            return file
        } finally {
            pending.delete()
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun publishShared(name: String, video: File, audio: File?): File {
        val values = ContentValues().apply {
            put(MediaColumns.DISPLAY_NAME, "$name.mp4")
            put(MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("保存失败")
        try {
            val fd = resolver.openFileDescriptor(uri, "w") ?: throw IOException("保存失败")
            ParcelFileDescriptor.AutoCloseOutputStream(fd).use { writeVideo(it, video, audio) }
            currentCoroutineContext().ensureActive()
            val ready = ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }
            if (resolver.update(uri, ready, null, null) != 1) throw IOException("保存失败")
            return resolver.query(uri, arrayOf(MediaColumns.DATA), null, null, null)?.use {
                if (it.moveToFirst()) File(it.getString(0)).takeIf { file -> file.canRead() } else null
            } ?: throw IOException("保存失败")
        } catch (failure: Exception) {
            resolver.delete(uri, null, null)
            throw failure
        }
    }

    fun delete(file: File): Boolean {
        if (file.extension != "mp4") return false
        if (file.parentFile == legacyFolder && file.isFile) return file.delete()
        if (directory != null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return resolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaColumns.DATA} = ? AND ${MediaColumns.RELATIVE_PATH} = ? AND ${MediaColumns.OWNER_PACKAGE_NAME} = ?",
            arrayOf(file.absolutePath, relativePath, context.packageName),
        ) == 1
    }
}

private suspend fun writeVideo(output: FileOutputStream, video: File, audio: File?) {
    if (audio == null) {
        video.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
            }
        }
        return
    }

    val picture = MediaExtractor()
    val sound = MediaExtractor()
    try {
        val videoFormat = picture.select(video, "video/")
        val audioFormat = sound.select(audio, "audio/")
        val muxer = MediaMuxer(output.fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val videoTrack = muxer.addTrack(videoFormat)
            val audioTrack = muxer.addTrack(audioFormat)
            if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                muxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION))
            }
            muxer.start()
            val videoMime = videoFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            val info = MediaCodec.BufferInfo()
            var buffer = ByteBuffer.allocateDirect(4 * 1024 * 1024)
            var hasVideo = true
            var hasAudio = true
            var videoSamples = 0
            var audioSamples = 0
            while (hasVideo || hasAudio) {
                currentCoroutineContext().ensureActive()
                val isVideo = !hasAudio || hasVideo && picture.sampleTime <= sound.sampleTime
                val track = if (isVideo) picture else sound
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && track.sampleSize > buffer.capacity()) {
                    buffer = ByteBuffer.allocateDirect(track.sampleSize.toInt())
                }
                buffer.clear()
                val size = track.readSampleData(buffer, 0)
                if (size < 0) {
                    if (isVideo) hasVideo = false else hasAudio = false
                    continue
                }
                val sync = (track.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) ||
                    (isVideo && isVideoKeyFrameSample(videoMime, buffer, size))
                info.set(0, size, track.sampleTime.coerceAtLeast(0L), if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(if (isVideo) videoTrack else audioTrack, buffer, info)
                if (isVideo) {
                    videoSamples += 1
                    hasVideo = track.advance()
                } else {
                    audioSamples += 1
                    hasAudio = track.advance()
                }
            }
            if (videoSamples == 0 || audioSamples == 0) throw IOException("封装失败")
            muxer.stop()
        } finally {
            muxer.release()
        }
    } finally {
        picture.release()
        sound.release()
    }
}

private fun MediaExtractor.select(file: File, type: String): MediaFormat {
    setDataSource(file.absolutePath)
    val index = (0 until trackCount).first { getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(type) == true }
    selectTrack(index)
    return getTrackFormat(index)
}

internal fun isVideoKeyFrameSample(mime: String, buffer: ByteBuffer, size: Int): Boolean {
    if (size <= 0) return false
    return when {
        mime.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) ->
            hasNalKeyFrame(buffer, size, isHevc = false)
        mime.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true) ->
            hasNalKeyFrame(buffer, size, isHevc = true)
        mime.equals("video/av01", ignoreCase = true) ->
            hasAv1KeyFrame(buffer, size)
        else -> false
    }
}

private fun hasNalKeyFrame(buffer: ByteBuffer, size: Int, isHevc: Boolean): Boolean {
    val annexB = (size >= 3 && buffer.get(0).toInt() == 0 && buffer.get(1).toInt() == 0 && buffer.get(2).toInt() == 1) ||
        (size >= 4 && buffer.get(0).toInt() == 0 && buffer.get(1).toInt() == 0 && buffer.get(2).toInt() == 0 && buffer.get(3).toInt() == 1)
    if (annexB) {
        var pos = 0
        while (pos < size) {
            val start = findStartCode(buffer, pos, size)
            if (start < 0) return false
            val headerPos = start + if (buffer.get(start + 2).toInt() == 1) 3 else 4
            if (headerPos >= size) return false
            val header = buffer.get(headerPos).toInt() and 0xFF
            classifyNalUnit(header, isHevc)?.let { return it }
            pos = headerPos + 1
        }
        return false
    }
    var pos = 0
    while (pos + 4 < size) {
        val len = ((buffer.get(pos).toInt() and 0xFF) shl 24) or
            ((buffer.get(pos + 1).toInt() and 0xFF) shl 16) or
            ((buffer.get(pos + 2).toInt() and 0xFF) shl 8) or
            (buffer.get(pos + 3).toInt() and 0xFF)
        pos += 4
        if (len <= 0 || pos + len > size) return false
        val header = buffer.get(pos).toInt() and 0xFF
        classifyNalUnit(header, isHevc)?.let { return it }
        pos += len
    }
    return false
}

private fun classifyNalUnit(header: Int, isHevc: Boolean): Boolean? = if (isHevc) {
    val type = (header ushr 1) and 0x3F
    when (type) {
        in 16..21 -> true
        in 0..31 -> false
        else -> null
    }
} else {
    val type = header and 0x1F
    when (type) {
        5 -> true
        in 1..4 -> false
        else -> null
    }
}

private fun findStartCode(buffer: ByteBuffer, from: Int, size: Int): Int {
    var i = from
    while (i + 2 < size) {
        if (buffer.get(i).toInt() == 0 && buffer.get(i + 1).toInt() == 0) {
            if (buffer.get(i + 2).toInt() == 1) return i
            if (i + 3 < size && buffer.get(i + 2).toInt() == 0 && buffer.get(i + 3).toInt() == 1) return i
        }
        i += 1
    }
    return -1
}

private fun hasAv1KeyFrame(buffer: ByteBuffer, size: Int): Boolean {
    var pos = 0
    while (pos < size) {
        val header = buffer.get(pos).toInt() and 0xFF
        pos += 1
        if ((header and 0x80) != 0) return false
        val type = (header ushr 3) and 0x0F
        val hasExtension = (header and 0x04) != 0
        val hasSize = (header and 0x02) != 0
        if (hasExtension) {
            if (pos >= size) return false
            pos += 1
        }
        val payloadSize = if (hasSize) {
            var value = 0L
            var shift = 0
            var done = false
            while (pos < size && shift < 56) {
                val b = buffer.get(pos).toInt() and 0xFF
                pos += 1
                value = value or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) {
                    done = true
                    break
                }
                shift += 7
            }
            if (!done || value < 0 || pos + value > size) return false
            value.toInt()
        } else {
            size - pos
        }
        if ((type == 3 || type == 6) && payloadSize > 0) {
            val first = buffer.get(pos).toInt() and 0xFF
            val showExisting = (first and 0x80) != 0
            val frameType = (first ushr 5) and 0x03
            return !showExisting && frameType == 0
        }
        pos += payloadSize
    }
    return false
}
