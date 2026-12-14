package com.smdaf.app.feature.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 视频简介时间戳解析与分享链接格式化单测。 */
class VideoDescriptionParserTest {
    @Test
    fun `parses mm-ss, h-mm-ss, and full-width Chinese colon timestamps accurately`() {
        val desc = """
            00:00 开场简介
            02:35 核心架构
            [12：08] 中文全角冒号章节
            01:23-02:45 紧凑区间
            1:05:30. 句尾标点
        """.trimIndent()

        val parsed = parseDescriptionTimestamps(desc, durationSeconds = 4_200L)
        assertEquals(6, parsed.size)
        assertEquals("00:00", parsed[0].rawText)
        assertEquals(0L, parsed[0].positionMs)
        assertEquals("02:35", parsed[1].rawText)
        assertEquals(155_000L, parsed[1].positionMs)
        assertEquals("12：08", parsed[2].rawText)
        assertEquals(728_000L, parsed[2].positionMs)
        assertEquals("01:23", parsed[3].rawText)
        assertEquals(83_000L, parsed[3].positionMs)
        assertEquals("02:45", parsed[4].rawText)
        assertEquals(165_000L, parsed[4].positionMs)
        assertEquals("1:05:30", parsed[5].rawText)
        assertEquals(3_930_000L, parsed[5].positionMs)

        // 校验起止切片精确还原原文
        parsed.forEach { ts ->
            assertEquals(ts.rawText, desc.substring(ts.start, ts.end))
        }
    }

    @Test
    fun `rejects invalid clock segments, urls, and timestamps exceeding video duration`() {
        val desc = """
            非法秒数 01:60 与 02:99
            非法分钟 1:60:00
            非时间串 https://example.com:8080/a 2026:01:02 12:34:56:78
            今晚 22:30 直播预告
            合法片段 04:15 彩蛋
        """.trimIndent()

        val parsed = parseDescriptionTimestamps(desc, durationSeconds = 600L)
        assertEquals(1, parsed.size)
        assertEquals("04:15", parsed[0].rawText)
        assertEquals(255_000L, parsed[0].positionMs)
    }

    @Test
    fun `handles blank description and unknown duration gracefully`() {
        assertTrue(parseDescriptionTimestamps("   ").isEmpty())

        val parsed = parseDescriptionTimestamps("第 65:10 分钟高能回顾", durationSeconds = 0L)
        assertEquals(1, parsed.size)
        assertEquals(3_910_000L, parsed[0].positionMs)
    }

    @Test
    fun `builds canonical Bilibili video url and share text`() {
        assertEquals(
            "https://www.bilibili.com/video/BV1GJ411x7h7",
            buildBilibiliVideoUrl("  BV1GJ411x7h7  "),
        )
        assertEquals(
            "测试视频 https://www.bilibili.com/video/BV1GJ411x7h7",
            buildBilibiliShareText("  测试视频  ", "BV1GJ411x7h7"),
        )
        assertEquals(
            "https://www.bilibili.com/video/BV1GJ411x7h7",
            buildBilibiliShareText("   ", "BV1GJ411x7h7"),
        )
    }
}
