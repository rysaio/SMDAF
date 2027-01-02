package com.smdaf.app.feature.video

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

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

    @Test
    fun `parses http, https, and bare www urls while trimming punctuation and Chinese boundaries`() {
        val desc = """
            项目主页：https://github.com/example/smdaf?tab=readme#top，欢迎 Star！
            参考百科 (https://en.wikipedia.org/wiki/Kotlin_(programming_language)).
            短链 http://b23.tv/abc123；裸域名 www.bilibili.com/read/cv12345。
            无效链接 https://localhost 与 https://.invalid
        """.trimIndent()

        val parsed = parseDescriptionUrls(desc)
        assertEquals(4, parsed.size)

        assertEquals("https://github.com/example/smdaf?tab=readme#top", parsed[0].rawText)
        assertEquals("https://github.com/example/smdaf?tab=readme#top", parsed[0].url)

        assertEquals("https://en.wikipedia.org/wiki/Kotlin_(programming_language)", parsed[1].rawText)
        assertEquals("https://en.wikipedia.org/wiki/Kotlin_(programming_language)", parsed[1].url)

        assertEquals("http://b23.tv/abc123", parsed[2].rawText)
        assertEquals("http://b23.tv/abc123", parsed[2].url)

        assertEquals("www.bilibili.com/read/cv12345", parsed[3].rawText)
        assertEquals("https://www.bilibili.com/read/cv12345", parsed[3].url)

        parsed.forEach { link ->
            assertEquals(link.rawText, desc.substring(link.start, link.end))
        }
    }

    @Test
    fun `formats description date with month-day primary for current year and year primary for other years`() {
        val zone = ZoneOffset.UTC
        val currentYearEpoch = ZonedDateTime.of(2026, 8, 16, 12, 0, 0, 0, zone).toEpochSecond()
        val previousYearEpoch = ZonedDateTime.of(2025, 3, 9, 12, 0, 0, 0, zone).toEpochSecond()

        assertEquals(
            "8月16日" to "2026年",
            formatDescriptionDateParts(currentYearEpoch, zoneId = zone, currentYear = 2026),
        )
        assertEquals(
            "2025" to "3月9日",
            formatDescriptionDateParts(previousYearEpoch, zoneId = zone, currentYear = 2026),
        )
        assertNull(formatDescriptionDateParts(0L, zoneId = zone, currentYear = 2026))
    }

    @Test
    fun `playing wave bars share one continuous cyclic wave shifted evenly across three bars`() {
        for (i in 0..2) {
            assertEquals(
                computePlayingWaveBarFraction(0f, i),
                computePlayingWaveBarFraction(1f, i),
                0.0001f,
            )
            val atMin = computePlayingWaveBarFraction(i / 3f, i)
            val atMax = computePlayingWaveBarFraction((i / 3f + 0.5f) % 1f, i)
            assertEquals(0.28f, atMin, 0.0001f)
            assertEquals(0.96f, atMax, 0.0001f)
        }
        assertEquals(
            computePlayingWaveBarFraction(0.25f, 0),
            computePlayingWaveBarFraction(0.25f + 1f / 3f, 1),
            0.0001f,
        )
    }

    @Test
    fun `normalizes video description tags by trimming outer hashes and deduplicating case-insensitively`() {
        val normalized = normalizeVideoDescriptionTags(
            listOf("  #原神# ", "明日方舟", "# #", "  ", "##终末地##", "ACG", "acg", "#明日方舟"),
        )
        assertEquals(listOf("原神", "明日方舟", "终末地", "ACG"), normalized)
    }

    @Test
    fun `builds description annotated string with double newline and contiguous blue tag links`() {
        val linkBlue = Color(0xFF1A6FD1)
        val tsColor = Color(0xFFFB7299)
        val openedTags = mutableListOf<String>()
        val openedUrls = mutableListOf<String>()
        val seekedMs = mutableListOf<Long>()

        val annotated = buildDescriptionAnnotatedString(
            description = "00:30 片段 https://example.com/a   \n",
            durationSeconds = 300L,
            timestampLinkColor = tsColor,
            urlLinkColor = linkBlue,
            onSeekToTimestamp = { seekedMs += it },
            onOpenUrl = { openedUrls += it },
            tags = listOf("二游", "#明日方舟#", "终末地", "二游"),
            onOpenTag = { openedTags += it },
        )

        assertEquals("00:30 片段 https://example.com/a\n\n#二游#明日方舟#终末地", annotated.text)

        val links = annotated.getLinkAnnotations(0, annotated.length)
        val tagLinks = links.filter { (it.item as? LinkAnnotation.Clickable)?.tag?.startsWith("tag_") == true }
        assertEquals(3, tagLinks.size)
        assertEquals(listOf("#二游", "#明日方舟", "#终末地"), tagLinks.map { annotated.text.substring(it.start, it.end) })
        tagLinks.forEach { range ->
            val clickable = range.item as LinkAnnotation.Clickable
            assertEquals(linkBlue, clickable.styles?.style?.color)
            assertEquals(FontWeight.Normal, clickable.styles?.style?.fontWeight)
            clickable.linkInteractionListener?.onClick(clickable)
        }
        assertEquals(listOf("二游", "明日方舟", "终末地"), openedTags)

        val urlLinks = links.filter { (it.item as? LinkAnnotation.Clickable)?.tag?.startsWith("url_") == true }
        assertEquals(1, urlLinks.size)
        val tsLinks = links.filter { (it.item as? LinkAnnotation.Clickable)?.tag?.startsWith("timestamp_") == true }
        assertEquals(1, tsLinks.size)
    }

    @Test
    fun `renders tags directly without leading newlines when description is blank and never misparses tags as timestamps or urls`() {
        val linkBlue = Color(0xFF64AEFF)
        val tsColor = Color(0xFFFB7299)
        val openedTags = mutableListOf<String>()
        val seekedMs = mutableListOf<Long>()
        val openedUrls = mutableListOf<String>()

        val annotated = buildDescriptionAnnotatedString(
            description = "   ",
            durationSeconds = 600L,
            timestampLinkColor = tsColor,
            urlLinkColor = linkBlue,
            onSeekToTimestamp = { seekedMs += it },
            onOpenUrl = { openedUrls += it },
            tags = listOf("01:23", "www.example.com"),
            onOpenTag = { openedTags += it },
        )

        assertEquals("#01:23#www.example.com", annotated.text)
        val links = annotated.getLinkAnnotations(0, annotated.length)
        assertEquals(2, links.size)
        links.forEach { range ->
            val clickable = range.item as LinkAnnotation.Clickable
            assertTrue(clickable.tag.startsWith("tag_"))
            clickable.linkInteractionListener?.onClick(clickable)
        }
        assertEquals(listOf("01:23", "www.example.com"), openedTags)
        assertTrue(seekedMs.isEmpty())
        assertTrue(openedUrls.isEmpty())
    }
}
