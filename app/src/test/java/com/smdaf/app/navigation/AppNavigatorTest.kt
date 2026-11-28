package com.smdaf.app.navigation

import com.smdaf.app.ui.components.NavEntrySlot
import com.smdaf.app.ui.components.buildIndexedNavStack
import com.smdaf.app.ui.components.parseIndexedNavDepth
import com.smdaf.app.ui.components.resolveNavEntrySlot
import com.smdaf.app.ui.components.videoCardTransitionKey
import com.smdaf.app.ui.components.videoCoverTransitionKey
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppNavigatorTest {
    @Test
    fun `openAuthor ignores non positive mid deduplicates top and pops cleanly`() {
        val navigator = AppNavigator()

        navigator.openAuthor(0L)
        navigator.openAuthor(-10L)
        assertEquals(AppRoute.Following, navigator.current)

        navigator.openAuthor(10001L, name = "作者甲")
        navigator.openAuthor(10001L, name = "作者甲")
        assertEquals(2, navigator.routes.value.size)
        assertEquals("author", navigator.routeLabel())

        assertTrue(navigator.back())
        assertEquals(AppRoute.Following, navigator.current)
        assertFalse(navigator.back())
    }

    @Test
    fun `video opened from author page blocks reentering same author but allows other authors`() {
        val navigator = AppNavigator()
        navigator.openAuthor(10001L, name = "作者甲")
        navigator.openVideo("BV1TEST")

        assertEquals(10001L, navigator.blockedAuthorMidForCurrentVideo())

        navigator.openAuthor(10001L, name = "作者甲")
        assertEquals(3, navigator.routes.value.size)
        assertEquals("video", navigator.routeLabel())

        navigator.openAuthor(20002L, name = "作者乙")
        assertEquals(4, navigator.routes.value.size)
        assertEquals("author", navigator.routeLabel())
        assertNull(navigator.blockedAuthorMidForCurrentVideo())
    }

    @Test
    fun `selects library root and preserves initial cover url when opening video`() {
        val navigator = AppNavigator()
        navigator.selectRoot(AppRoute.Library)
        assertEquals(AppRoute.Library, navigator.current)
        assertEquals("library", navigator.routeLabel())

        navigator.openVideo("BV1COVER", coverUrl = "https://example.invalid/cover.jpg")
        val route = navigator.current as AppRoute.Video
        assertEquals("BV1COVER", route.bvid)
        assertEquals("https://example.invalid/cover.jpg", route.initialCoverUrl)

        navigator.openAuthor(999L, name = "我自己", isSelf = true)
        val selfAuthor = navigator.current as AppRoute.Author
        assertEquals(999L, selfAuthor.mid)
        assertTrue(selfAuthor.isSelf)
    }

    @Test
    fun `search results pushes on discover root replaces top on repeat search and pops back to discover`() {
        val navigator = AppNavigator()
        navigator.selectRoot(AppRoute.Search)
        assertEquals(AppRoute.Search, navigator.current)

        navigator.openSearchResults("  Compose  ")
        assertEquals(2, navigator.routes.value.size)
        assertEquals("search_results", navigator.routeLabel())
        assertEquals("Compose", (navigator.current as AppRoute.SearchResults).query)

        navigator.openSearchResults("Kotlin")
        assertEquals(2, navigator.routes.value.size)
        assertEquals("Kotlin", (navigator.current as AppRoute.SearchResults).query)

        assertTrue(navigator.back())
        assertEquals(AppRoute.Search, navigator.current)
        assertFalse(navigator.back())
    }

    @Test
    fun `replaceTopVideo keeps stack depth and blockedAuthorMid and openRecommendLab pushes cleanly`() {
        val navigator = AppNavigator()
        navigator.openAuthor(10001L, name = "作者甲")
        navigator.openVideo("BV1FIRST", coverUrl = "https://example.invalid/1.jpg")
        assertEquals(3, navigator.routes.value.size)

        navigator.replaceTopVideo("BV1SECOND", coverUrl = "https://example.invalid/2.jpg")
        assertEquals(3, navigator.routes.value.size)
        val topVideo = navigator.current as AppRoute.Video
        assertEquals("BV1SECOND", topVideo.bvid)
        assertEquals(10001L, topVideo.blockedAuthorMid)

        navigator.selectRoot(AppRoute.Search)
        navigator.openRecommendLab()
        assertEquals(2, navigator.routes.value.size)
        assertEquals("recommend_lab", navigator.routeLabel())
        assertTrue(navigator.back())
        assertEquals(AppRoute.Search, navigator.current)
    }

    @Test
    fun `opening related video pushes on top of current video and back returns step by step`() {
        val navigator = AppNavigator()
        navigator.openVideo("BV1FIRST", coverUrl = "https://example.invalid/1.jpg")
        navigator.openVideo("BV1RELATED", coverUrl = "https://example.invalid/2.jpg")
        navigator.openVideo("BV1RELATED", coverUrl = "https://example.invalid/2.jpg")

        assertEquals(3, navigator.routes.value.size)
        assertEquals("BV1RELATED", navigator.currentVideoBvid())

        assertTrue(navigator.back())
        assertEquals(2, navigator.routes.value.size)
        assertEquals("BV1FIRST", navigator.currentVideoBvid())

        assertTrue(navigator.back())
        assertEquals(AppRoute.Following, navigator.current)
    }

    @Test
    fun `prepareVideoTransition with seed carries dual shared keys and frame zero metadata`() {
        val navigator = AppNavigator()
        val cardKey = videoCardTransitionKey("home:all", "BV1SEED")
        val coverKey = videoCoverTransitionKey("home:all", "BV1SEED")
        assertEquals("video-card:home:all:BV1SEED", cardKey)
        assertEquals("", videoCardTransitionKey("", "BV1SEED"))

        navigator.prepareVideoTransition(
            bvid = "BV1SEED",
            seed = VideoTransitionSeed(
                title = "预填标题",
                creatorName = "预填作者",
                creatorId = 88L,
                creatorAvatar = "https://example.invalid/avatar.jpg",
                publishedAtEpochSeconds = 1_700_000_000L,
                viewCount = 12_345L,
                cardTransitionKey = cardKey,
                coverTransitionKey = coverKey,
                coverPlaceholderKey = "cache-key",
            ),
        )
        navigator.openVideo("BV1SEED", coverUrl = "https://example.invalid/cover.jpg")
        val opened = navigator.current as AppRoute.Video
        assertTrue(opened.hasSharedBoundsTransition)
        assertEquals(cardKey, opened.effectiveCardTransitionKey)
        assertEquals(coverKey, opened.effectiveCoverTransitionKey)
        assertEquals("cache-key", opened.effectiveCoverPlaceholderKey)
        assertEquals("预填标题", opened.transitionSeed.title)
        assertEquals(88L, opened.transitionSeed.creatorId)
        assertEquals(12_345L, opened.transitionSeed.viewCount)
    }

    @Test
    fun `app routes serialize cleanly as navigation3 NavKey values`() {
        val routes: List<AppRoute> = listOf(
            AppRoute.Following,
            AppRoute.Search,
            AppRoute.SearchResults("Kotlin"),
            AppRoute.RecommendLab,
            AppRoute.Library,
            AppRoute.Settings,
            AppRoute.Login,
            AppRoute.Video(bvid = "BV1NAV3", blockedAuthorMid = 42L, initialCoverUrl = "https://example.invalid/a.jpg", autoPlay = true),
            AppRoute.Author(mid = 42L, initialName = "UP", initialAvatar = "https://example.invalid/u.jpg", isSelf = false),
        )

        routes.forEach { route ->
            val encoded = Json.encodeToString<AppRoute>(route)
            val decoded = Json.decodeFromString<AppRoute>(encoded)
            assertEquals(route, decoded)
        }
    }

    @Test
    fun `indexed nav stack disambiguates repeated routes by depth and keeps root key stable`() {
        val stack = listOf(
            AppRoute.Following,
            AppRoute.Video("BV1A"),
            AppRoute.Video("BV1B"),
            AppRoute.Video("BV1A"),
        )
        val keyOf: (AppRoute) -> Any = { route ->
            when (route) {
                AppRoute.Following, AppRoute.Search, AppRoute.Library -> "root"
                is AppRoute.Video -> "video-${route.bvid}"
                else -> route.toString()
            }
        }
        val keyed = buildIndexedNavStack(stack, keyOf)
        assertEquals(listOf("1:root", "2:video-BV1A", "3:video-BV1B", "4:video-BV1A"), keyed.map { it.contentKey })
        assertEquals(4, keyed.map { it.contentKey }.toSet().size)
        assertEquals(1, parseIndexedNavDepth(keyed.first().contentKey))
        assertEquals(4, parseIndexedNavDepth(keyed.last().contentKey))
        assertNull(parseIndexedNavDepth("malformed"))

        val searchRoot = buildIndexedNavStack(listOf(AppRoute.Search), keyOf)
        assertEquals(keyed.first(), searchRoot.first())
    }

    @Test
    fun `prepareVideoTransition attaches once only for matching bvid and replaceTopVideo clears shared key`() {
        val navigator = AppNavigator()
        val key = videoCoverTransitionKey("home:mid:101", "BV1SHARED")
        assertEquals("video-cover:home:mid:101:BV1SHARED", key)
        assertEquals("", videoCoverTransitionKey("", "BV1SHARED"))
        assertEquals("", videoCoverTransitionKey("home", " "))

        navigator.prepareVideoTransition(
            bvid = "BV1SHARED",
            key = key,
            placeholderCacheKey = "https://i0.hdslb.com/bfs/a.jpg@960w_540h_1c.webp",
        )
        navigator.openVideo("BV1SHARED", coverUrl = "https://i0.hdslb.com/bfs/a.jpg")
        val opened = navigator.current as AppRoute.Video
        assertEquals(key, opened.sharedTransitionKey)
        assertEquals("https://i0.hdslb.com/bfs/a.jpg@960w_540h_1c.webp", opened.coverPlaceholderKey)

        // Switching episode in-place must clear sharedTransitionKey so back will not morph wrong video
        navigator.replaceTopVideo("BV1NEXT", coverUrl = "https://i0.hdslb.com/bfs/b.jpg")
        val replaced = navigator.current as AppRoute.Video
        assertEquals("", replaced.sharedTransitionKey)
        assertEquals("", replaced.coverPlaceholderKey)

        // Mismatched pending transition is ignored and cleared
        navigator.prepareVideoTransition(bvid = "BV1OTHER", key = "video-cover:search:BV1OTHER")
        navigator.openVideo("BV1DIRECT", coverUrl = "https://i0.hdslb.com/bfs/c.jpg")
        val direct = navigator.current as AppRoute.Video
        assertEquals("", direct.sharedTransitionKey)
    }

    @Test
    fun `nav entry slot preserves nullable root entries such as library home`() {
        val stack: List<String?> = listOf(null, "HISTORY")
        val keys = buildIndexedNavStack(stack) { it ?: "library-home" }
        val live = keys.zip(stack) { key, entry -> key to NavEntrySlot(entry) }.toMap()

        val rootSlot = resolveNavEntrySlot(keys[0], live, fallback = null)
        assertTrue(rootSlot != null)
        assertNull(rootSlot?.value)

        val exitingFallback = live[keys[1]]
        val poppedLive = mapOf(keys[0] to live.getValue(keys[0]))
        val exitingSlot = resolveNavEntrySlot(keys[1], poppedLive, fallback = exitingFallback)
        assertEquals("HISTORY", exitingSlot?.value)
    }

    @Test
    fun `early navigation during closing top video drops dying route cleanly and makes finish idempotent`() {
        val navigator = AppNavigator()
        navigator.openVideo("BV1OLD", coverUrl = "https://example.invalid/old.jpg")
        navigator.markTopVideoClosing("BV1OLD")

        // 关闭动画尾段提前点击同一视频或新视频：应先清掉关闭中路由，不残留旧视频层
        navigator.openVideo("BV1OLD", coverUrl = "https://example.invalid/old.jpg")
        assertEquals(2, navigator.routes.value.size)
        assertEquals("BV1OLD", navigator.currentVideoBvid())
        assertFalse(navigator.finishTopVideoClosing("BV1OLD"))

        navigator.markTopVideoClosing("BV1OLD")
        navigator.openAuthor(500L, name = "新作者")
        assertEquals(2, navigator.routes.value.size)
        assertEquals("author", navigator.routeLabel())
        assertFalse(navigator.finishTopVideoClosing("BV1OLD"))

        // 正常结束关闭时 finishTopVideoClosing 精确弹出一次
        navigator.openVideo("BV1END")
        navigator.markTopVideoClosing("BV1END")
        assertTrue(navigator.finishTopVideoClosing("BV1END"))
        assertEquals("author", navigator.routeLabel())
        assertFalse(navigator.finishTopVideoClosing("BV1END"))
    }
}
