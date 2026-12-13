package com.smdaf.app.feature.video.player.engine.mpv

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import com.smdaf.app.feature.video.player.stream.LoudnessEstimator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

/**
 * 面向 libmpv 内核的轻量级异步响度探测器（ITU-R BS.1770 K 加权 + 峰值余量保护）：
 * - 因为 `dev.jdtech.mpv:libmpv` 内置的 `libavfilter.so` 未编译 `loudnorm`/`dynaudnorm`，且 B 站 DASH 流不含 ReplayGain 标签，
 *   此处通过分段拉取音轨前部字节（<=384KB，约 6~15 秒 AAC 或 2~3 秒 FLAC），经系统 `MediaExtractor` + `MediaCodec` 解码计算精确节目响度；
 * - 最终通过 libmpv 原生 `volume-gain`（纯标量 dB 增益）无损施加，零频响染色、零动态压缩、零抽吸，且开关切换对当前视频实时生效。
 */
internal class MpvLoudnessProbe(
    baseClient: OkHttpClient?,
) {
    private val client: OkHttpClient = (baseClient?.newBuilder() ?: OkHttpClient.Builder())
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .build()

    private val cacheLock = Any()
    private val gainCache = object : LinkedHashMap<String, Double>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Double>?): Boolean =
            size > CACHE_SIZE
    }

    fun cachedGainDb(cacheKey: String): Double? = synchronized(cacheLock) { gainCache[cacheKey] }

    suspend fun measureGainDb(
        cacheKey: String,
        mediaUrl: String,
        headers: Map<String, String>,
    ): Double? {
        cachedGainDb(cacheKey)?.let { return it }
        return withContext(Dispatchers.IO) {
            val measured = try {
                val bytes = downloadPrefixBytes(mediaUrl, headers) ?: return@withContext null
                currentCoroutineContext().ensureActive()
                decodeAndEstimateGainDb(bytes) ?: return@withContext null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Loudness probe skipped: ${error.message}")
                return@withContext null
            }
            val context = currentCoroutineContext()
            synchronized(cacheLock) {
                context.ensureActive()
                gainCache[cacheKey] = measured
            }
            measured
        }
    }

    fun clear() = synchronized(cacheLock) { gainCache.clear() }

    private fun downloadPrefixBytes(url: String, headers: Map<String, String>): ByteArray? {
        val builder = Request.Builder()
            .url(url)
            .header("Range", "bytes=0-${MAX_PROBE_BYTES - 1}")
        headers.forEach { (key, value) ->
            val k = key.trim()
            val v = value.trim()
            if (k.isNotEmpty() && v.isNotEmpty()) {
                builder.header(k, v)
            }
        }
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful && response.code != 206) return null
            val body = response.body ?: return null
            val stream = body.byteStream()
            val out = ByteArray(MAX_PROBE_BYTES)
            var total = 0
            while (total < MAX_PROBE_BYTES) {
                val read = stream.read(out, total, MAX_PROBE_BYTES - total)
                if (read <= 0) break
                total += read
            }
            if (total < MIN_PROBE_BYTES) return null
            return if (total == out.size) out else out.copyOf(total)
        }
    }

    private suspend fun decodeAndEstimateGainDb(bytes: ByteArray): Double? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(InMemoryMediaDataSource(bytes))
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || audioFormat == null) return null
            extractor.selectTrack(audioTrackIndex)

            val mime = audioFormat.getString(MediaFormat.KEY_MIME) ?: return null
            var sampleRate = audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channelCount = audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

            val estimator = LoudnessEstimator()
            estimator.configure(sampleRate = sampleRate, channelCount = channelCount)

            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(audioFormat, null, null, 0)
            decoder.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var decodedFrames = 0L
            val maxFrames = (sampleRate * MAX_DECODE_SECONDS).toLong()

            while (!outputDone && decodedFrames < maxFrames) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val inIndex = decoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inBuffer = decoder.getInputBuffer(inIndex)
                        val sampleSize = if (inBuffer != null) extractor.readSampleData(inBuffer, 0) else -1
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val pts = extractor.sampleTime.coerceAtLeast(0L)
                            decoder.queueInputBuffer(inIndex, 0, sampleSize, pts, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIndex = decoder.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = decoder.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                        estimator.configure(sampleRate = sampleRate, channelCount = channelCount)
                    }
                    outIndex >= 0 -> {
                        val outBuf = decoder.getOutputBuffer(outIndex)
                        if (outBuf != null && bufferInfo.size > 0) {
                            decodedFrames += feedDecodedBuffer(
                                buffer = outBuf,
                                offset = bufferInfo.offset,
                                size = bufferInfo.size,
                                pcmEncoding = pcmEncoding,
                                channelCount = channelCount,
                                estimator = estimator,
                            )
                        }
                        decoder.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            return if (estimator.activeBlocks > 0) estimator.safeStaticGainDb() else null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun feedDecodedBuffer(
        buffer: ByteBuffer,
        offset: Int,
        size: Int,
        pcmEncoding: Int,
        channelCount: Int,
        estimator: LoudnessEstimator,
    ): Long {
        val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val end = (offset + size).coerceAtMost(dup.capacity())
        val ch = channelCount.coerceAtLeast(1)
        var pos = offset
        return when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                var samples = 0L
                while (pos + 3 < end) {
                    estimator.observeInterleavedSample(dup.getFloat(pos).toDouble())
                    samples += 1
                    pos += 4
                }
                samples / ch
            }
            else -> {
                var samples = 0L
                while (pos + 1 < end) {
                    estimator.observeInterleavedSample(dup.getShort(pos) / 32768.0)
                    samples += 1
                    pos += 2
                }
                samples / ch
            }
        }
    }

    private class InMemoryMediaDataSource(
        private val data: ByteArray,
    ) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= data.size) return -1
            val start = position.toInt()
            val count = minOf(size, data.size - start)
            if (count <= 0) return -1
            System.arraycopy(data, start, buffer, offset, count)
            return count
        }

        override fun getSize(): Long = data.size.toLong()
        override fun close() = Unit
    }

    companion object {
        private const val TAG = "MpvLoudnessProbe"
        private const val CACHE_SIZE = 32
        private const val MIN_PROBE_BYTES = 8 * 1024
        private const val MAX_PROBE_BYTES = 384 * 1024
        private const val MAX_DECODE_SECONDS = 8.0
        private const val CODEC_TIMEOUT_US = 8_000L
    }
}
