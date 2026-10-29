package com.smdaf.app.data.bilibili

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BilibiliMapperTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `maps logged in nav from fixture`() {
        val nav = mapNav(fixture("nav-logged-in.json"))

        assertTrue(nav.isLogin)
        assertEquals("测试用户", nav.uname)
        assertEquals("https://example.invalid/avatar.png", nav.face)
    }

    @Test
    fun `filters union and malformed search results`() {
        val result = mapSearch(fixture("search-mixed.json"), requestedPage = 1)

        assertEquals(1, result.result.size)
        assertEquals("BV1AAAAAAA1", result.result.single().bvid)
        assertEquals("Compose & state", result.result.single().title)
        assertEquals("https://example.invalid/cover.jpg", result.result.single().pic)
        assertEquals(2, result.numberOfPages)
    }

    @Test
    fun `keeps only unique videos in current and legacy following shapes`() {
        val current = mapFollowingFeed(fixture("following-items.json"))
        val legacy = mapFollowingFeed(fixture("following-cards.json"))

        assertEquals(listOf("BV1AAAAAAA1"), current.videos.map { it.bvid })
        assertTrue(current.hasMore)
        assertEquals("next-offset", current.nextOffset)
        assertEquals("BV1BBBBBBB2", legacy.videos.single().bvid)
        assertEquals("https://example.invalid/legacy.jpg", legacy.videos.single().coverUrl)
        assertFalse(legacy.hasMore)
    }

    @Test
    fun `maps video detail and comments from fixtures`() {
        val video = mapVideoView(fixture("video-view.json"))
        val comments = mapReplies(fixture("replies-mixed.json"))

        assertEquals(80001L, video.cid)
        assertEquals("作者甲", video.creatorName)
        assertEquals("https://example.invalid/view.jpg", video.coverUrl)
        assertEquals(1, comments.size)
        assertEquals("03:20 的操作步骤可以复现", comments.single().text)
        assertEquals(9L, comments.single().likeCount)
    }

    @Test
    fun `null result lists map to empty content`() {
        val search = mapSearch(
            json.parseToJsonElement("""{"result":null}""").jsonObject,
            requestedPage = 2,
        )
        val comments = mapReplies(
            json.parseToJsonElement("""{"replies":null}""").jsonObject,
        )

        assertTrue(search.result.isEmpty())
        assertEquals(2, search.page)
        assertTrue(comments.isEmpty())
    }

    private fun fixture(name: String): JsonObject {
        val content = checkNotNull(javaClass.getResource("/fixtures/bilibili/$name")).readText()
        return json.parseToJsonElement(content).jsonObject
    }
}
