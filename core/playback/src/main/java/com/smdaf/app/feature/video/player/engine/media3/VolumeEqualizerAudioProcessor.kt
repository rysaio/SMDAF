package com.smdaf.app.feature.video.player.engine.media3

import androidx.annotation.OptIn
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.TimedValueQueue
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.PcmAudioUtil
import com.smdaf.app.data.bilibili.PlaybackLoudness
import com.smdaf.app.feature.video.player.stream.equalizerGainDb
import java.nio.ByteBuffer
import kotlin.math.pow

/** 按渲染时间给输出块匹配增益。上一集末帧丢失时，切流通知可能晚于下一集首帧。 */
@OptIn(UnstableApi::class)
internal class VolumeEqualizerAudioProcessor : BaseAudioProcessor() {
    @Volatile
    var enabled = false

    private val pendingGains = TimedValueQueue<Float>()
    private var streamGain = linearGain(null)
    private var inputGain = streamGain
    val currentGain: Float get() = if (enabled) streamGain else 1f

    fun onStreamInputChanged(startPositionUs: Long, loudness: PlaybackLoudness?) {
        inputGain = linearGain(loudness)
        pendingGains.add(startPositionUs, inputGain)
    }

    fun onOutputBuffer(presentationTimeUs: Long) {
        pendingGains.pollFloor(presentationTimeUs)?.let { streamGain = it }
    }

    fun onStreamPositionReset() {
        pendingGains.clear()
        streamGain = inputGain
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat = inputAudioFormat

    override fun queueInput(inputBuffer: ByteBuffer) {
        val gain = currentGain
        val output = replaceOutputBuffer(inputBuffer.remaining())
        if (gain == 1f) {
            output.put(inputBuffer)
        } else {
            val encoding = inputAudioFormat.encoding
            while (inputBuffer.hasRemaining()) {
                val sample = PcmAudioUtil.readAs32BitIntPcm(inputBuffer, encoding)
                PcmAudioUtil.write32BitIntPcm(output, (sample * gain).toInt(), encoding)
            }
        }
        output.flip()
    }

    private fun linearGain(loudness: PlaybackLoudness?) =
        10.0.pow(equalizerGainDb(loudness) / 20.0).toFloat()
}
