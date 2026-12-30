package com.smdaf.app.feature.video.player.engine.media3

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer

@OptIn(UnstableApi::class)
internal class EqualizingAudioSink(
    sink: AudioSink,
    private val equalizer: VolumeEqualizerAudioProcessor,
) : ForwardingAudioSink(sink) {
    private var pendingOutput: ByteBuffer? = null

    override fun supportsFormat(format: Format): Boolean =
        getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatSupport(format: Format): Int =
        if (format.sampleMimeType == MimeTypes.AUDIO_RAW) super.getFormatSupport(format)
        else AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatOffloadSupport(format: Format) = AudioOffloadSupport.DEFAULT_UNSUPPORTED

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        val format = audioSinkConfig.format
        if (format.sampleMimeType != MimeTypes.AUDIO_RAW || !Util.isEncodingLinearPcm(format.pcmEncoding)) {
            throw AudioSink.ConfigurationException("PCM required for peak limiting", format)
        }
        super.configure(audioSinkConfig)
        pendingOutput = null
        equalizer.configure(AudioFormat(format))
        equalizer.flush(StreamMetadata.DEFAULT)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (pendingOutput == null) equalizer.onOutputBuffer(presentationTimeUs)
        if (pendingOutput == null && !buffer.hasRemaining()) {
            return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        val output = pendingOutput ?: run {
            val start = buffer.position()
            equalizer.queueInput(buffer)
            buffer.position(start)
            equalizer.output.also { pendingOutput = it }
        }
        val consumed = super.handleBuffer(output, presentationTimeUs, encodedAccessUnitCount)
        buffer.position(buffer.limit() - output.remaining())
        if (consumed) pendingOutput = null
        return consumed
    }

    override fun flush() {
        super.flush()
        pendingOutput = null
        equalizer.flush(StreamMetadata.DEFAULT)
    }

    override fun reset() {
        super.reset()
        pendingOutput = null
        equalizer.reset()
    }
}
