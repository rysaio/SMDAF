package com.smdaf.app.feature.video.player.engine.media3

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.TimedValueQueue
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.PcmAudioUtil
import com.smdaf.app.data.bilibili.PlaybackLoudness
import com.smdaf.app.feature.video.player.stream.LiveLevel
import com.smdaf.app.feature.video.player.stream.MEDIA3_GAIN
import com.smdaf.app.feature.video.player.stream.TruePeakLimiter
import com.smdaf.app.feature.video.player.stream.equalizerGainDb
import com.smdaf.app.feature.video.player.stream.linearGain
import com.smdaf.app.feature.video.player.stream.measuredLufs
import java.nio.ByteBuffer

/** 按渲染时间切换整段增益。预加载下一集时，上一集的输出可能还没写完。 */
@OptIn(UnstableApi::class)
internal class VolumeEqualizerAudioProcessor : BaseAudioProcessor() {
    @Volatile
    var enabled = false

    private class Track(val loudness: PlaybackLoudness?) {
        val gain = linearGain(equalizerGainDb(loudness))
    }

    private val pending = TimedValueQueue<Track>()
    private var input = Track(null)
    private var playing = input
    private var live: LiveLevel? = null
    private var limiter: TruePeakLimiter? = null
    private var samples = FloatArray(0)
    val currentGain: Float get() = if (enabled) live?.gain ?: playing.gain else MEDIA3_GAIN.toFloat()

    fun onStreamInputChanged(startPositionUs: Long, loudness: PlaybackLoudness?) {
        input = Track(loudness)
        pending.add(startPositionUs, input)
    }

    fun onOutputBuffer(presentationTimeUs: Long) {
        pending.pollFloor(presentationTimeUs)?.let {
            playing = it
            live = null
        }
    }

    fun onStreamPositionReset() {
        pending.clear()
        playing = input
        live = null
        limiter = null
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat = inputAudioFormat

    override fun onFlush(streamMetadata: StreamMetadata) {
        live = null
        limiter = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val format = inputAudioFormat
        val channels = format.channelCount
        val frames = inputBuffer.remaining() / format.bytesPerFrame
        val count = frames * channels
        val output = replaceOutputBuffer(inputBuffer.remaining())
        if (samples.size < count) samples = FloatArray(count)
        val floatPcm = format.encoding == C.ENCODING_PCM_FLOAT
        for (i in 0 until count) {
            samples[i] = if (floatPcm) inputBuffer.float else
                PcmAudioUtil.readAs32BitIntPcm(inputBuffer, format.encoding) / 2147483648f
        }

        val active = enabled
        if (active && playing.loudness.measuredLufs == null) {
            val meter = live ?: LiveLevel(format.sampleRate, channels, MEDIA3_GAIN).also { live = it }
            meter.apply(samples, count)
        } else {
            live = null
            val gain = if (active) playing.gain else MEDIA3_GAIN.toFloat()
            for (i in 0 until count) samples[i] *= gain
        }
        val peaks = limiter ?: TruePeakLimiter(format.sampleRate, channels).also { limiter = it }
        peaks.apply(samples, count)
        for (i in 0 until count) {
            if (floatPcm) output.putFloat(samples[i]) else
                PcmAudioUtil.write32BitIntPcm(output, (samples[i] * 2147483648f).toInt(), format.encoding)
        }
        output.flip()
    }
}
