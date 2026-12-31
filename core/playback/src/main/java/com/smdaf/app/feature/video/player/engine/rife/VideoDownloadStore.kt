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
            val info = MediaCodec.BufferInfo()
            var buffer = ByteBuffer.allocateDirect(4 * 1024 * 1024)
            var hasVideo = true
            var hasAudio = true
            while (hasVideo || hasAudio) {
                currentCoroutineContext().ensureActive()
                val isVideo = !hasAudio || hasVideo && picture.sampleTime <= sound.sampleTime
                val track = if (isVideo) picture else sound
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && track.sampleSize > buffer.capacity()) {
                    buffer = ByteBuffer.allocateDirect(track.sampleSize.toInt())
                }
                buffer.clear()
                val size = track.readSampleData(buffer, 0)
                if (size < 0) throw IOException("封装失败")
                val sync = track.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                info.set(0, size, track.sampleTime, if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(if (isVideo) videoTrack else audioTrack, buffer, info)
                if (isVideo) hasVideo = track.advance() else hasAudio = track.advance()
            }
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
