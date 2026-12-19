/*
 * 验证 Atmos 标记只在 ec-3 基础上提升为 EAC3 JOC，普通 EAC3 与其它编码不受影响。
 */
package com.smdaf.app.feature.video.player

import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.feature.video.player.stream.StreamMimeTypes
import com.smdaf.app.feature.video.player.stream.audioMimeType
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamAudioMimeTest {
    private fun track(codec: String, atmos: Boolean = false) = PlaybackTrack(
        urls = listOf("https://audio.invalid/track.m4s"),
        qualityLabel = "test",
        codec = codec,
        bandwidth = 448000,
        width = 0,
        height = 0,
        frameRate = 0f,
        index = null,
        isDolbyAtmos = atmos,
    )

    @Test
    fun `atmos ec-3 resolves to eac3 joc`() {
        assertEquals(StreamMimeTypes.AUDIO_E_AC3_JOC, track("ec-3", atmos = true).audioMimeType)
    }

    @Test
    fun `plain ec-3 stays eac3`() {
        assertEquals(StreamMimeTypes.AUDIO_E_AC3, track("ec-3", atmos = false).audioMimeType)
    }

    @Test
    fun `non dolby codecs unchanged`() {
        assertEquals(StreamMimeTypes.AUDIO_AAC, track("mp4a.40.2", atmos = true).audioMimeType)
        assertEquals(StreamMimeTypes.AUDIO_FLAC, track("fLaC").audioMimeType)
        assertEquals(StreamMimeTypes.AUDIO_OPUS, track("opus").audioMimeType)
    }
}
