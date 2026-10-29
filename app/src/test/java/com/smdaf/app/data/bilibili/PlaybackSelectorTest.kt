/*
 * 验证播放选择的主要业务分支，测试只消费 JSON，不访问网络或 Android 环境。
 */
package com.smdaf.app.data.bilibili

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PlaybackSelectorTest {
    @Test
    fun `selects highest dash video and audio`() {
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
                  {"id": 2, "bandwidth": 320000, "base_url": "https://audio.invalid/320.m4s"}
                ]
              }
            }
            """,
        )

        assertEquals("https://video.invalid/1080.m4s", source.videoUrl)
        assertEquals("https://audio.invalid/320.m4s", source.audioUrl)
        assertEquals(
            listOf(
                "https://backup.invalid/1080-a.m4s",
                "https://backup.invalid/1080-b.m4s",
            ),
            source.fallbackVideoUrls,
        )
        assertEquals("1080p", source.qualityLabel)
        assertEquals(BilibiliApi.USER_AGENT, source.headers["User-Agent"])
        assertEquals("https://www.bilibili.com/", source.headers["Referer"])
        assertEquals("https://www.bilibili.com", source.headers["Origin"])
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

        assertEquals("https://video.invalid/720.m4s", source.videoUrl)
        assertNull(source.audioUrl)
        assertEquals("720p", source.qualityLabel)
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

        assertEquals("https://video.invalid/progressive.m4s", source.videoUrl)
        assertEquals(
            listOf("https://backup.invalid/progressive.m4s"),
            source.fallbackVideoUrls,
        )
        assertEquals("1080P", source.qualityLabel)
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

        assertEquals(
            listOf(
                "https://backup.invalid/first.m4s",
                "https://backup.invalid/second.m4s",
            ),
            source.fallbackVideoUrls,
        )
        assertEquals("720P", source.qualityLabel)
    }

    @Test
    fun `uses quality id when dash height is absent`() {
        val source = select(
            """
            {"dash": {"video": [{"id": 80, "baseUrl": "https://video.invalid/1080.m4s"}]}}
            """,
        )

        assertEquals("1080P", source.qualityLabel)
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

        assertEquals("https://video.invalid/720.m4s", source.videoUrl)
        assertEquals("720p", source.qualityLabel)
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
