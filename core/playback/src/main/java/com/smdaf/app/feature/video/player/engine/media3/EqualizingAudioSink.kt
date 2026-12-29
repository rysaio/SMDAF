package com.smdaf.app.feature.video.player.engine.media3

import android.content.Context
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
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import java.nio.ByteBuffer

@OptIn(UnstableApi::class)
internal class EqualizingAudioSink(
    private val context: Context,
    sink: AudioSink,
    private val equalizer: VolumeEqualizerAudioProcessor,
) : ForwardingAudioSink(sink) {
    private var processPcm = false
    private var playerVolume = 1f
    private var pendingOutput: ByteBuffer? = null

    override fun supportsFormat(format: Format): Boolean =
        getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatSupport(format: Format): Int {
        val support = super.getFormatSupport(format)
        return if (support != AudioSink.SINK_FORMAT_UNSUPPORTED && canDecodeToPcm(format)) {
            AudioSink.SINK_FORMAT_UNSUPPORTED
        } else support
    }

    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport {
        val support = super.getFormatOffloadSupport(format)
        return if (support.isFormatSupported && canDecodeToPcm(format)) {
            AudioOffloadSupport.DEFAULT_UNSUPPORTED
        } else support
    }

    private fun canDecodeToPcm(format: Format): Boolean {
        if (format.sampleMimeType == null || format.sampleMimeType == MimeTypes.AUDIO_RAW) return false
        return try {
            MediaCodecUtil.getDecoderInfosSoftMatch(MediaCodecSelector.DEFAULT, format, false, false)
                .any { it.isFormatSupported(context, format) }
        } catch (_: MediaCodecUtil.DecoderQueryException) {
            false
        }
    }

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        super.configure(audioSinkConfig)
        pendingOutput = null
        val format = audioSinkConfig.format
        processPcm = format.sampleMimeType == MimeTypes.AUDIO_RAW && Util.isEncodingLinearPcm(format.pcmEncoding)
        if (processPcm) {
            super.setVolume(playerVolume)
            equalizer.configure(AudioFormat(format))
            equalizer.flush(StreamMetadata.DEFAULT)
        }
    }

    override fun setVolume(volume: Float) {
        playerVolume = volume
        super.setVolume(if (processPcm) volume else volume * equalizer.currentGain)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (pendingOutput == null) equalizer.onOutputBuffer(presentationTimeUs)
        if (!processPcm) {
            super.setVolume(playerVolume * equalizer.currentGain)
            return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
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
        if (processPcm) equalizer.flush(StreamMetadata.DEFAULT)
    }

    override fun reset() {
        super.reset()
        pendingOutput = null
        processPcm = false
        equalizer.reset()
    }
}
