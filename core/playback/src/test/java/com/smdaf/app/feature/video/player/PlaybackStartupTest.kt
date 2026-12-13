package com.smdaf.app.feature.video.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import com.smdaf.app.feature.video.player.engine.media3.VolumeEqualizerAudioProcessor
import com.smdaf.app.feature.video.player.engine.media3.openMediaCache
import com.smdaf.app.feature.video.player.engine.mpv.MpvLoudnessProbe
import com.smdaf.app.feature.video.player.stream.LoudnessEstimator
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStartupTest {
    @Test
    fun `broken cache directory and failed index recover without disabling future opens`() {
        val root = Files.createTempDirectory(java.io.File("build").toPath(), "media-cache").toFile()
        val directory = root.resolve("cache")
        try {
            directory.writeText("not a directory")
            var attempts = 0
            var rebuilds = 0
            val cache = openMediaCache(directory, { rebuilds++ }) {
                assertTrue(directory.isDirectory)
                if (++attempts == 1) throw IOException("broken index")
                "ready"
            }
            assertEquals("ready", cache)
            assertEquals(1, rebuilds)
            assertNull(openMediaCache<String>(directory, {}) { throw IOException("out of space") })
            assertEquals("next", openMediaCache(directory, {}) { "next" })
        } finally {
            directory.delete()
            root.delete()
        }
    }

    @Test
    fun `first audible block is normalized without waiting for the integrated window`() {
        val processor = VolumeEqualizerAudioProcessor().apply {
            configure(AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
            flush(StreamMetadata.DEFAULT)
            enabled = true
        }
        val measurements = listOf(-6.0, -16.0, -28.0).map { level ->
            processor.resetForNewVideo()
            val amplitude = LoudnessEstimator.dbToLinear(level)
            val expected = (-16.0 - level).coerceIn(-12.0, 9.0)
            val gains = List(120) {
                val input = ByteBuffer.allocateDirect(960 * 8).order(ByteOrder.nativeOrder())
                repeat(960) { frame ->
                    val sample = (amplitude * sin(2.0 * Math.PI * frame / 48)).toFloat()
                    input.putFloat(sample).putFloat(sample)
                }
                input.flip()
                processor.queueInput(input)
                val output = processor.output
                var energy = 0.0
                while (output.hasRemaining()) {
                    val sample = output.float
                    assertTrue(abs(sample) <= 0.961f)
                    energy += sample * sample
                }
                10.0 * log10(energy / (960 * amplitude * amplitude))
            }
            val settledMs = (gains.indexOfLast { abs(it - expected) > 0.5 } + 1) * 20
            println("$level LUFS: first 20 ms ${gains.first()} dB, outside tolerance for $settledMs ms")
            Triple(expected, gains.first(), settledMs)
        }
        for ((expected, first, settledMs) in measurements) {
            assertEquals(expected, first, 0.75)
            assertTrue(settledMs <= 100)
        }
    }

    @Test
    fun `pcm16 startup ignores silence and protects a sudden full scale peak`() {
        val processor = VolumeEqualizerAudioProcessor().apply {
            configure(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
            flush(StreamMetadata.DEFAULT)
            enabled = true
        }
        fun block(amplitude: Int): Int {
            val input = ByteBuffer.allocateDirect(960 * 4).order(ByteOrder.nativeOrder())
            repeat(960) { frame ->
                val sample = (amplitude * sin(2.0 * Math.PI * frame / 48)).toInt().toShort()
                input.putShort(sample).putShort(sample)
            }
            input.flip()
            processor.queueInput(input)
            val output = processor.output
            var peak = 0
            while (output.hasRemaining()) peak = maxOf(peak, abs(output.short.toInt()))
            return peak
        }
        repeat(10) { assertEquals(0, block(0)) }
        assertTrue(block(1_300) > 3_000)
        assertTrue(block(32_767) in 1..31_500)
    }

    @Test
    fun `failed probe leaves no gain and retries the same track`() = runTest {
        var requests = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(503).message("Unavailable").body(ByteArray(0).toResponseBody()).build()
        }.build()
        val probe = MpvLoudnessProbe(client)
        repeat(2) {
            probe.measureGainDb("track", "https://example.test/audio", emptyMap())
            assertNull(probe.cachedGainDb("track"))
        }
        assertEquals(2, requests)
    }
}
