package com.smdaf.app.feature.video.player.engine.media3

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.test.core.app.ApplicationProvider
import com.smdaf.app.data.bilibili.PlaybackLoudness
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class EqualizingAudioSinkTest {
    private val written = ByteBuffer.allocate(16).order(ByteOrder.nativeOrder())
    private val delegate = Proxy.newProxyInstance(
        AudioSink::class.java.classLoader,
        arrayOf(AudioSink::class.java),
    ) { _, method, args ->
        if (method.name != "handleBuffer") return@newProxyInstance null
        val buffer = args[0] as ByteBuffer
        repeat(minOf(4, buffer.remaining())) { written.put(buffer.get()) }
        !buffer.hasRemaining()
    } as AudioSink
    private val equalizer = VolumeEqualizerAudioProcessor()
    private val sink = EqualizingAudioSink(ApplicationProvider.getApplicationContext(), delegate, equalizer)

    @Test
    fun `float retry writes the original gain once even across a stream change`() {
        configure(C.ENCODING_PCM_FLOAT)
        equalizer.enabled = true
        equalizer.resetForNewVideo(PlaybackLoudness(-24.0))
        val input = ByteBuffer.allocateDirect(12).order(ByteOrder.nativeOrder())
        input.putFloat(4, 0.01f).putFloat(8, -0.01f).position(4)

        assertFalse(sink.handleBuffer(input, 0, 1))
        assertEquals(8, input.position())
        equalizer.resetForNewVideo(PlaybackLoudness(-9.0))
        assertTrue(sink.handleBuffer(input, 0, 1))
        assertFalse(input.hasRemaining())
        assertEquals(0.02512f, written.getFloat(0), 0.0001f)
        assertEquals(-0.02512f, written.getFloat(4), 0.0001f)
    }

    @Test
    fun `flush discards pending float and disabled PCM16 passes through unchanged`() {
        configure(C.ENCODING_PCM_FLOAT)
        val input = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder())
        assertFalse(sink.handleBuffer(input, 0, 1))
        sink.flush()
        configure(C.ENCODING_PCM_16BIT)
        val pcm = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).putInt(0, 0x7fff8000)
        assertTrue(sink.handleBuffer(pcm, 0, 1))
        assertEquals(0x7fff8000, written.getInt(4))
    }

    private fun configure(encoding: Int) {
        val format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setSampleRate(48_000).setChannelCount(1).setPcmEncoding(encoding).build()
        sink.configure(AudioSink.AudioSinkConfig.Builder(format).build())
    }
}
