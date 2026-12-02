package com.smdaf.app.feature.video.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException

/** 播放器纯逻辑归口测试：控制状态机、手势轴向判定与 CDN 线路切换。 */
class PlayerLogicTest {
    @Test
    fun `diagonal movement is neutral and scrubbing respects duration`() {
        assertNull(dragAxis(80f, -75f))
        assertEquals(DragAxis.Vertical, dragAxis(20f, -80f))
        assertEquals(DragAxis.Horizontal, dragAxis(-80f, 20f))
        assertEquals(55_000L, dragPosition(10_000, 300_000, 0.5f))
        assertEquals(0L, dragPosition(10_000, 20_000, -0.75f))
        assertEquals(20_000L, dragPosition(15_000, 20_000, 1f))
    }

    @Test
    fun `timeout hides playing controls and preserves paused or scrubbing controls`() {
        val controls = PlayerControlsState()

        assertFalse(controls.hideAfterTimeout(isPlaying = true).visible)
        assertTrue(controls.hideAfterTimeout(isPlaying = false).visible)
        assertTrue(controls.scrub(2_000, 10_000).hideAfterTimeout(isPlaying = true).visible)
    }

    @Test
    fun `scrubbing clamps to media bounds and ignores unknown duration`() {
        val controls = PlayerControlsState()

        assertEquals(0L, controls.scrub(-1_000, 10_000).seekPositionMs)
        assertEquals(10_000L, controls.scrub(20_000, 10_000).seekPositionMs)
        assertEquals(controls, controls.scrub(2_000, 0))
    }

    @Test
    fun `finishing a scrub clears preview and restarts visible controls timeout`() {
        val dragging = PlayerControlsState().scrub(5_000, 10_000)
        val finished = dragging.finishScrubbing()

        assertNull(finished.seekPositionMs)
        assertTrue(finished.visible)
        assertTrue(finished.interactionId > dragging.interactionId)
        assertFalse(finished.hideAfterTimeout(isPlaying = true).visible)
    }

    @Test
    fun `volume equalizer boosts quiet audio tames loud peaks and never clips`() {
        val processor = VolumeEqualizerAudioProcessor()
        processor.configure(AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT))
        processor.flush(StreamMetadata.DEFAULT)
        processor.enabled = true

        fun feedSine(amplitude: Float, blocks: Int = 16): Float {
            var lastRms = 0f
            repeat(blocks) {
                val samples = 1024
                val input = ByteBuffer.allocateDirect(samples * 2).order(ByteOrder.nativeOrder())
                for (i in 0 until samples) {
                    val value = (sin(2.0 * Math.PI * i / 48.0) * amplitude * 32767.0).toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    input.putShort(value.toShort())
                }
                input.flip()
                processor.queueInput(input)
                val out = processor.output
                var sumSq = 0.0
                var count = 0
                while (out.remaining() >= 2) {
                    val s = out.short / 32768f
                    assertTrue(abs(s) <= 1.0f)
                    sumSq += s * s
                    count += 1
                }
                lastRms = sqrt(sumSq / count.coerceAtLeast(1)).toFloat()
            }
            return lastRms
        }

        val quietInputRms = 0.05f / sqrt(2f)
        val quietOutRms = feedSine(amplitude = 0.05f)
        assertTrue("Quiet audio should be lifted toward target loudness", quietOutRms > quietInputRms * 1.5f)

        val loudInputRms = 0.92f / sqrt(2f)
        val loudOutRms = feedSine(amplitude = 0.92f)
        assertTrue("Loud audio should be attenuated without clipping", loudOutRms < loudInputRms * 0.7f)
        assertTrue(VolumeEqualizerAudioProcessor.softLimit(1.05f) in 0.86f..0.999f)
        assertTrue(VolumeEqualizerAudioProcessor.softLimit(3.5f) <= 1f)
        assertTrue(VolumeEqualizerAudioProcessor.softLimit(-3.5f) >= -1f)
    }

    @Test
    fun `each track stays on its working signed mirror across requests`() {
        val video = listOf("video", "v?sig=%2Fa")
        val audio = listOf("audio", "a?sig=%2Fb", "a?sig=%2Fc")
        val routes = CdnRoutes(listOf(video, audio))
        assertTrue(routes.advance(audio[0], audio[0]))
        assertEquals(audio[1], routes.current(audio[0]))
        assertEquals(video[0], routes.current(video[0]))
        assertTrue(routes.advance(audio[0], audio[0]))
        assertEquals(audio[1], routes.current(audio[0]))
        assertFalse(routes.advance(video[0], audio[1]))
        assertTrue(routes.advance(audio[0], audio[1]))
        assertFalse(routes.advance(audio[0], audio[2]))
        assertFalse(routes.hasBackup(audio[0]))
        assertTrue(routes.advance(video[0], video[0]))
        assertEquals(video[1], routes.current(video[0]))
    }

    @Test
    fun `cdn routes propagates host failure across video and audio tracks`() {
        val failedCallbacks = mutableListOf<Pair<String, Int?>>()
        val video = listOf(
            "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/1/2/12345-1-30080.m4s?v=1",
            "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/1/2/12345-1-30080.m4s?v=2",
            "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/1/2/12345-1-30080.m4s",
            "https://upos-sz-mirrorhw.bilivideo.com/upgcxcode/1/2/12345-1-30080.m4s",
        )
        val audio = listOf(
            "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/1/2/12345-1-30280.m4s",
            "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/1/2/12345-1-30280.m4s",
            "https://upos-sz-mirrorhw.bilivideo.com/upgcxcode/1/2/12345-1-30280.m4s",
        )
        val routes = CdnRoutes(listOf(video, audio)) { host, code ->
            failedCallbacks += host to code
        }

        // Video fails on mirrorali -> skips duplicate mirrorali URL and jumps straight to mirrorcos
        assertTrue(routes.advance(video[0], video[0], 503))
        assertEquals(video[2], routes.current(video[0]))
        assertEquals(listOf("upos-sz-mirrorali.bilivideo.com" to 503), failedCallbacks)

        // Audio automatically skips degraded mirrorali on its next request without paying a timeout
        assertEquals(audio[1], routes.current(audio[0]))
        assertTrue(routes.hasBackup(audio[0]))

        // Already-in-flight audio failure on mirrorali tells ExoPlayer to retry immediately without double-reporting
        assertTrue(routes.advance(audio[0], audio[0], 503))
        assertEquals(1, failedCallbacks.size)
        assertEquals(audio[1], routes.current(audio[0]))
    }

    @Test
    fun `canonical cache key unifies bilibili stream mirrors across cdns and signatures`() {
        val ali = "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12/34/987654/987654-1-30080.m4s?e=1700001&deadline=1700001&os=alibv&sign=aaa"
        val cos = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/12/34/987654/987654-1-30080.m4s?e=1700099&deadline=1700099&os=cosbv&sign=bbb"
        val mcdn = "https://xy12x34x56x78xy.mcdn.bilivideo.cn:4483/v1/resource/987654-1-30080.m4s?mcdnid=42&deadline=1700099"
        val audio = "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12/34/987654/987654-1-30280.m4s?deadline=1700001"
        val altEncode = "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12/34/987654/987654_nb3-1-30080.m4s?deadline=1700001"

        assertEquals("bili-stream:987654-1-30080.m4s", canonicalMediaCacheKey(ali))
        assertEquals(canonicalMediaCacheKey(ali), canonicalMediaCacheKey(cos))
        assertEquals(canonicalMediaCacheKey(ali), canonicalMediaCacheKey(mcdn))
        assertNotEquals(canonicalMediaCacheKey(ali), canonicalMediaCacheKey(audio))
        assertNotEquals(canonicalMediaCacheKey(ali), canonicalMediaCacheKey(altEncode))

        val genericA = "https://cdn.example.com/media/clip.mp4?id=1&sign=abc&deadline=123"
        val genericB = "https://cdn.example.com/media/clip.mp4?id=1&sign=xyz&deadline=456"
        val genericC = "https://cdn.example.com/media/clip.mp4?id=2&sign=xyz&deadline=456"
        assertEquals(canonicalMediaCacheKey(genericA), canonicalMediaCacheKey(genericB))
        assertNotEquals(canonicalMediaCacheKey(genericA), canonicalMediaCacheKey(genericC))
    }

    @Test
    fun `okhttp media data source sends range headers reports health and ignores cancellation`() {
        val successes = mutableListOf<String>()
        val failures = mutableListOf<Pair<String, Int?>>()
        var capturedRange: String? = null
        var capturedEncoding: String? = null
        var mode = "ok"

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedRange = req.header("Range")
                capturedEncoding = req.header("Accept-Encoding")
                when (mode) {
                    "ok" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(206)
                        .message("Partial Content")
                        .body("0123456789".toResponseBody("application/octet-stream".toMediaType()))
                        .build()
                    "403" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(403)
                        .message("Forbidden")
                        .body("denied".toResponseBody("text/plain".toMediaType()))
                        .build()
                    "interrupt" -> throw InterruptedIOException("canceled")
                    else -> throw IOException("timeout")
                }
            }
            .build()

        val stream = OkHttpMediaStream(
            callFactory = client,
            onHostSuccess = { host, _ -> successes += host },
            onHostFailure = { host, code -> failures += host to code },
        )
        val spec = MediaHttpRequestSpec(
            url = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/12345-1-30080.m4s",
            position = 10,
            length = 10,
            headers = mapOf("Referer" to "https://www.bilibili.com/"),
        )

        val opened = stream.open(spec) as MediaHttpOpenResult.Opened
        val buf = ByteArray(10)
        val read = stream.read(buf, 0, 10)
        assertEquals(10L, opened.bytesToRead)
        assertEquals(10, read)
        assertEquals("0123456789", String(buf))
        assertEquals(C.RESULT_END_OF_INPUT, stream.read(buf, 0, 1))
        stream.close()
        assertEquals("bytes=10-19", capturedRange)
        assertEquals("identity", capturedEncoding)
        assertEquals(listOf("upos-sz-mirrorcos.bilivideo.com"), successes)
        assertTrue(failures.isEmpty())

        mode = "403"
        val httpError = stream.open(spec) as MediaHttpOpenResult.HttpError
        assertEquals(403, httpError.code)
        assertEquals(listOf("upos-sz-mirrorcos.bilivideo.com" to 403), failures)

        mode = "interrupt"
        assertThrows(InterruptedIOException::class.java) {
            stream.open(spec)
        }
        assertEquals(1, failures.size)

        mode = "io"
        assertThrows(IOException::class.java) {
            stream.open(spec)
        }
        assertEquals(2, failures.size)
        assertNull(failures.last().second)
    }
}
