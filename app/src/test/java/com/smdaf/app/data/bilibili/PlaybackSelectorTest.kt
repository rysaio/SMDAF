/*
 * 验证播放选择的主要业务分支，测试只消费 JSON，不访问网络或 Android 环境。
 */
package com.smdaf.app.data.bilibili

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PlaybackSelectorTest {
    @Test
    fun `keeps dash renditions and independent signed mirrors`() {
        val source = select(
            """
            {
              "dash": {
                "video": [
                  {"id": 32, "height": 480, "baseUrl": "https://video.invalid/480.m4s"},
                  {
                    "id": 80,
                    "height": 1080,
                    "baseUrl": "https://video.invalid/1080.m4s",
                    "backupUrl": ["https://backup.invalid/1080-a.m4s", "https://backup.invalid/1080-b.m4s"]
                  },
                  {"id": 64, "height": 720, "base_url": "https://video.invalid/720.m4s"}
                ],
                "audio": [
                  {"id": 1, "bandwidth": 128000, "baseUrl": "https://audio.invalid/128.m4s"},
                  {
                    "id": 2,
                    "bandwidth": 320000,
                    "base_url": "https://audio.invalid/320.m4s",
                    "backup_url": ["https://backup.invalid/audio.m4s", "https://127.0.0.1/audio.m4s"]
                  }
                ]
              }
            }
            """,
        )

        val dash = source as PlaybackSource.Dash
        assertEquals(listOf(480, 1080, 720), dash.video.map { it.height })
        assertEquals(listOf(128000, 320000), dash.audio.map { it.bandwidth })
        assertEquals(listOf("https://audio.invalid/320.m4s", "https://backup.invalid/audio.m4s"), dash.audio.last().urls)
        assertEquals(
            listOf(
                "https://video.invalid/1080.m4s",
                "https://backup.invalid/1080-a.m4s",
                "https://backup.invalid/1080-b.m4s",
            ),
            dash.video[1].urls,
        )
        assertEquals("1080p", dash.video[1].qualityLabel)
        assertEquals(BilibiliApi.USER_AGENT, source.headers["User-Agent"])
        assertFalse(source.headers.getValue("User-Agent").contains("Mobile"))
        assertEquals("https://www.bilibili.com/", source.headers["Referer"])
        assertEquals("https://www.bilibili.com", source.headers["Origin"])
    }

    @Test
    fun `keeps alternate codecs for device selection and decoder recovery`() {
        val source = select(
            """
            {
              "dash": {
                "video": [
                  {"height": 1080, "codecid": 12, "baseUrl": "https://video.invalid/hevc.m4s"},
                  {"height": 2160, "codecid": 13, "baseUrl": "https://video.invalid/av1.m4s"},
                  {"height": 480, "codecid": 7, "baseUrl": "https://video.invalid/480-avc.m4s"},
                  {"height": 720, "codecs": "avc1.64001F", "baseUrl": "https://video.invalid/720-avc.m4s"}
                ]
              }
            }
            """,
        )

        val videos = (source as PlaybackSource.Dash).video
        assertEquals(listOf("hev1", "av01", "avc1", "avc1.64001F"), videos.map { it.codec })
    }

    @Test
    fun `skips unusable dash item and supports snake case url`() {
        val source = select(
            """
            {
              "dash": {
                "video": [
                  {"id": 80, "height": 1080, "baseUrl": ""},
                  {"id": 64, "height": 720, "base_url": "https://video.invalid/720.m4s"}
                ]
              }
            }
            """,
        )

        val dash = source as PlaybackSource.Dash
        assertEquals(listOf("https://video.invalid/720.m4s"), dash.video.single().urls)
        assertEquals(emptyList<PlaybackTrack>(), dash.audio)
        assertEquals("720p", dash.video.single().qualityLabel)
    }

    @Test
    fun `falls back to durl when dash has no usable video`() {
        val source = select(
            """
            {
              "dash": {"video": [{"id": 80, "height": 1080, "baseUrl": ""}]},
              "durl": [
                {"url": "https://video.invalid/progressive.m4s", "backup_url": ["https://backup.invalid/progressive.m4s"]}
              ],
              "quality": 80
            }
            """,
        )

        val progressive = source as PlaybackSource.Progressive
        assertEquals(
            listOf("https://video.invalid/progressive.m4s", "https://backup.invalid/progressive.m4s"),
            progressive.parts.single().urls,
        )
        assertEquals("1080P", progressive.qualityLabel)
    }

    @Test
    fun `selects progressive stream and both backup fields in order`() {
        val source = select(
            """
            {
              "durl": [
                {
                  "url": "https://video.invalid/progressive.m4s",
                  "backup_url": ["https://backup.invalid/first.m4s"],
                  "backupUrl": ["https://backup.invalid/second.m4s"]
                }
              ],
              "quality": 64
            }
            """,
        )

        val progressive = source as PlaybackSource.Progressive
        assertEquals(
            listOf(
                "https://video.invalid/progressive.m4s",
                "https://backup.invalid/first.m4s",
                "https://backup.invalid/second.m4s",
            ),
            progressive.parts.single().urls,
        )
        assertEquals("720P", progressive.qualityLabel)
    }

    @Test
    fun `uses quality id when dash height is absent`() {
        val source = select(
            """
            {"dash": {"video": [{"id": 80, "baseUrl": "https://video.invalid/1080.m4s"}]}}
            """,
        )

        assertEquals("1080P", (source as PlaybackSource.Dash).video.single().qualityLabel)
    }

    @Test
    fun `upgrades http media url and skips private host`() {
        val source = select(
            """
            {
              "dash": {
                "video": [
                  {"id": 80, "height": 1080, "baseUrl": "http://127.0.0.1/private.m4s"},
                  {"id": 74, "height": 900, "baseUrl": "https://localhost/private.m4s"},
                  {"id": 70, "height": 800, "baseUrl": "https://192.168.1.10/private.m4s"},
                  {"id": 68, "height": 760, "baseUrl": "https://[::1]/private.m4s"},
                  {"id": 64, "height": 720, "baseUrl": "http://video.invalid/720.m4s"}
                ]
              }
            }
            """,
        )

        val track = (source as PlaybackSource.Dash).video.single()
        assertEquals(listOf("https://video.invalid/720.m4s"), track.urls)
        assertEquals("720p", track.qualityLabel)
    }

    @Test
    fun `reads inclusive index ranges and preserves signed backup when primary is unusable`() {
        val url = "https://backup.invalid/track?sign=A%2fb+C&key=1&key=2"
        val dash = select(
            """{"timelength":12550,"dash":{"duration":13,"video":[
                {"baseUrl":"https://localhost/a","backup_url":["$url"],"frame_rate":"30000/1001",
                 "segment_base":{"initialization":"0-900","index_range":"901-1240"}},
                {"url":"https://video.invalid/b","SegmentBase":{"Initialization":"0-10","indexRange":"1240-901"}}
            ]}}""",
        ) as PlaybackSource.Dash
        assertEquals(12_550L, dash.durationMs)
        assertEquals(listOf(url), dash.video.first().urls)
        assertEquals(SegmentIndex(0L..900L, 901L..1240L), dash.video.first().index)
        assertEquals(29.97f, dash.video.first().frameRate, 0.01f)
        assertNull(dash.video.last().index)
    }

    @Test
    fun `keeps progressive parts in playback order`() {
        val source = select(
            """{"durl":[{"length":2000,"url":"https://video.invalid/1"},
                {"length":3000,"url":"https://video.invalid/2"}]}""",
        ) as PlaybackSource.Progressive
        assertEquals(listOf(2000L, 3000L), source.parts.map { it.durationMs })
        assertEquals("https://video.invalid/2", source.parts.last().urls.first())
    }

    @Test
    fun `rejects non https media url`() {
        val error = assertThrows(BilibiliApiException::class.java) {
            select(
                """
                {"durl": [{"url": "file:///sdcard/private.mp4"}]}
                """,
            )
        }

        assertEquals("当前视频没有可用的公开播放流", error.message)
    }

    @Test
    fun `rejects response without playable url`() {
        val error = assertThrows(BilibiliApiException::class.java) {
            select(
                """
                {"dash": {"video": [{"id": 80, "baseUrl": ""}]}, "durl": [{"url": " "}]}
                """,
            )
        }

        assertEquals("当前视频没有可用的公开播放流", error.message)
    }

    private fun select(raw: String): PlaybackSource =
        PlaybackSelector.select(jsonObject(raw))

    private fun jsonObject(raw: String): JsonObject =
        Json.parseToJsonElement(raw.trimIndent()).jsonObject
}
