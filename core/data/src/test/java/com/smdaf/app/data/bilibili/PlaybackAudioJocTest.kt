/*
 * 验证杜比音轨（dash.dolby.audio，ec-3）携带 Atmos 标记，普通 AAC 音轨不带。
 */
package com.smdaf.app.data.bilibili

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackAudioJocTest {
    @Test
    fun `dolby audio track is marked as atmos while standard aac is not`() {
        val data = Json.parseToJsonElement(
            """
            {
              "timelength": 60000,
              "dash": {
                "video": [
                  {"id": 80, "height": 1080, "codecs": "avc1.640028", "baseUrl": "https://video.invalid/1080.m4s"}
                ],
                "audio": [
                  {"id": 30280, "codecs": "mp4a.40.2", "bandwidth": 192000, "baseUrl": "https://audio.invalid/aac.m4s"}
                ],
                "dolby": {
                  "type": 1,
                  "audio": [
                    {"id": 30250, "codecs": "ec-3", "bandwidth": 448000, "baseUrl": "https://audio.invalid/atmos.m4s"}
                  ]
                }
              }
            }
            """.trimIndent(),
        ).jsonObject

        val source = PlaybackSelector.select(data) as PlaybackSource.Dash
        val dolby = source.audio.first { it.qualityId == 30250 }
        val aac = source.audio.first { it.qualityId == 30280 }

        assertTrue(dolby.isDolbyAtmos)
        assertFalse(aac.isDolbyAtmos)
    }
}
