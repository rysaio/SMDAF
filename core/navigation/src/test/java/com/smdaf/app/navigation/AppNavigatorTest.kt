package com.smdaf.app.navigation

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppNavigatorTest {
    @Test
    fun `downloads open outside root tabs and return through the list to my library`() {
        val navigator = AppNavigator()
        navigator.selectRoot(AppRoute.Library)
        navigator.push(AppRoute.Downloads)
        assertNull(navigator.current.tab)

        val key = "BV1TEST:7:1280x720"
        navigator.openVideo("BV1TEST", "", autoPlay = null, downloadKey = key)
        val restored = AppNavigator(navigator.saveStack())
        assertEquals(key, (restored.current as AppRoute.Video).downloadKey)
        restored.back()
        assertEquals(AppRoute.Downloads, restored.current)
        restored.back()
        assertEquals(AppRoute.Library, restored.current)
    }

    @Test
    fun `same bvid with distinct download keys coexists and deduplicates exact pair`() {
        val navigator = AppNavigator()
        val p1Key = "BV1MULTI:10:1280x720"
        val p4Key = "BV1MULTI:40:1280x720"

        navigator.openVideo("BV1MULTI", coverUrl = "", autoPlay = null, downloadKey = p1Key)
        navigator.openVideo("BV1MULTI", coverUrl = "", autoPlay = null, downloadKey = p1Key)
        assertEquals(2, navigator.routes.value.size)
        assertEquals(p1Key, (navigator.current as AppRoute.Video).downloadKey)

        // 同 BV 不同分 P downloadKey 允许入栈与原地替换
        navigator.openVideo("BV1MULTI", coverUrl = "", autoPlay = null, downloadKey = p4Key)
        assertEquals(3, navigator.routes.value.size)
        assertEquals(p4Key, (navigator.current as AppRoute.Video).downloadKey)

        navigator.replaceTopVideo("BV1MULTI", coverUrl = "", autoPlay = true, downloadKey = p1Key)
        assertEquals(3, navigator.routes.value.size)
        assertEquals(p1Key, (navigator.current as AppRoute.Video).downloadKey)

        // 同 BV 切回在线版（downloadKey = null）不被视为重复路由
        navigator.replaceTopVideo("BV1MULTI", coverUrl = "", autoPlay = true, downloadKey = null)
        assertNull((navigator.current as AppRoute.Video).downloadKey)
    }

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
    fun `search results pushes on search page replaces top on repeat search and pops back to search`() {
        val navigator = AppNavigator()
        navigator.push(AppRoute.Search)
        assertEquals(AppRoute.Search, navigator.current)
        assertEquals(2, navigator.routes.value.size)

        navigator.openSearchResults("  Compose  ")
        assertEquals(3, navigator.routes.value.size)
        assertEquals("search_results", navigator.routeLabel())
        assertEquals("Compose", (navigator.current as AppRoute.SearchResults).query)

        navigator.openSearchResults("Kotlin")
        assertEquals(3, navigator.routes.value.size)
        assertEquals("Kotlin", (navigator.current as AppRoute.SearchResults).query)

        assertTrue(navigator.back())
        assertEquals(AppRoute.Search, navigator.current)
        assertTrue(navigator.back())
        assertEquals(AppRoute.Following, navigator.current)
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

        navigator.selectRoot(AppRoute.Following)
        navigator.push(AppRoute.Search)
        navigator.openRecommendLab()
        assertEquals(3, navigator.routes.value.size)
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
        val cardKey = "video-card:home:all:BV1SEED"
        val coverKey = "video-cover:home:all:BV1SEED"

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
            AppRoute.AllSubscriptions,
            AppRoute.LibraryPage(LibrarySubPage.FAVORITES),
            AppRoute.RecommendLab,
            AppRoute.Library,
            AppRoute.Settings,
            AppRoute.SettingsPage(SettingsCategory.PLAYBACK),
            AppRoute.SettingsPage(SettingsCategory.NETWORK),
            AppRoute.Login,
            AppRoute.Video(bvid = "BV1NAV3", blockedAuthorMid = 42L, initialCoverUrl = "https://example.invalid/a.jpg", autoPlay = true),
            AppRoute.Author(mid = 42L, initialName = "UP", initialAvatar = "https://example.invalid/u.jpg", isSelf = false),
            AppRoute.FavoriteFolder(folderId = 101L, title = "默认收藏夹", isCollected = false, isSeason = false),
        )

        routes.forEach { route ->
            val encoded = Json.encodeToString<AppRoute>(route)
            val decoded = Json.decodeFromString<AppRoute>(encoded)
            assertEquals(route, decoded)
        }

        val legacyStack = """[{"type":"com.smdaf.app.navigation.AppRoute.Library"},{"type":"com.smdaf.app.navigation.AppRoute.LibraryPage","page":"LIKED"},{"type":"com.smdaf.app.navigation.AppRoute.LibraryPage","page":"FOLLOWINGS"}]"""
        val restored = AppNavigator(savedStack = legacyStack)
        assertEquals(listOf(AppRoute.Library), restored.routes.value)
    }

    @Test
    fun `prepareVideoTransition attaches once only for matching bvid and replaceTopVideo clears shared key`() {
        val navigator = AppNavigator()
        val key = "video-cover:home:mid:101:BV1SHARED"

        navigator.prepareVideoTransition(
            bvid = "BV1SHARED",
            key = key,
            placeholderCacheKey = "https://i0.hdslb.com/bfs/a.jpg@960w_540h_1c.webp",
        )
        navigator.openVideo("BV1SHARED", coverUrl = "https://i0.hdslb.com/bfs/a.jpg")
        val opened = navigator.current as AppRoute.Video
        assertEquals(key, opened.sharedTransitionKey)
        assertEquals("https://i0.hdslb.com/bfs/a.jpg@960w_540h_1c.webp", opened.coverPlaceholderKey)

        // Switching episode in-place must clear sharedTransitionKey and skip expand animation while preserving metadata
        navigator.replaceTopVideo(
            bvid = "BV1NEXT",
            coverUrl = "https://i0.hdslb.com/bfs/b.jpg",
            autoPlay = true,
            transitionSeed = VideoTransitionSeed(
                title = "下一集",
                creatorName = "UP主",
                creatorId = 99L,
                launchRect = VideoLaunchRect(10f, 20f, 300f, 168f),
                coverTransitionKey = "stale-key",
            ),
        )
        val replaced = navigator.current as AppRoute.Video
        assertEquals("", replaced.sharedTransitionKey)
        assertEquals("", replaced.coverPlaceholderKey)
        assertTrue(replaced.transitionSeed.skipExpandAnimation)
        assertFalse(replaced.transitionSeed.launchRect.isValid)
        assertEquals("下一集", replaced.transitionSeed.title)
        assertEquals("UP主", replaced.transitionSeed.creatorName)
        assertEquals(99L, replaced.transitionSeed.creatorId)

        // Mismatched pending transition is ignored and cleared
        navigator.prepareVideoTransition(bvid = "BV1OTHER", key = "video-cover:search:BV1OTHER")
        navigator.openVideo("BV1DIRECT", coverUrl = "https://i0.hdslb.com/bfs/c.jpg")
        val direct = navigator.current as AppRoute.Video
        assertEquals("", direct.sharedTransitionKey)
        assertFalse(direct.transitionSeed.skipExpandAnimation)
    }

    @Test
    fun `tabs restore the actual parent page including nested subscriptions and library lists`() {
        val navigator = AppNavigator()
        navigator.push(AppRoute.AllSubscriptions)
        navigator.push(AppRoute.Search)
        assertTrue(navigator.back())
        assertEquals(AppRoute.AllSubscriptions, navigator.current)
        navigator.selectRoot(AppRoute.Library)
        navigator.push(AppRoute.LibraryPage(LibrarySubPage.HISTORY))
        navigator.push(AppRoute.Search)
        assertTrue(navigator.back())
        assertEquals(AppRoute.LibraryPage(LibrarySubPage.HISTORY), navigator.current)
        navigator.selectRoot(AppRoute.Following)
        assertEquals(listOf(AppRoute.Following, AppRoute.AllSubscriptions), navigator.routes.value)
    }

    @Test
    fun `related video retains its own card as the start of the opening animation`() {
        val navigator = AppNavigator()
        val card = VideoTransitionSeed(title = "视频", launchRect = VideoLaunchRect(0f, 800f, 600f, 338f))
        navigator.prepareVideoTransition("A", card)
        navigator.openVideo("A")
        val parent = navigator.current as AppRoute.Video
        assertEquals(card.launchRect, parent.transitionSeed.launchRect)
        val relatedCard = card.copy(launchRect = VideoLaunchRect(20f, 650f, 560f, 315f))
        navigator.prepareVideoTransition("B", relatedCard)
        navigator.openVideo("B")
        val target = navigator.current as AppRoute.Video
        assertEquals(relatedCard.launchRect, target.transitionSeed.launchRect)
        assertEquals(card.title, target.transitionSeed.title)
        navigator.back()
        assertEquals(parent, navigator.current)
    }

    @Test
    fun `reopening a video creates a fresh entry and always pops exactly one level`() {
        val navigator = AppNavigator()
        navigator.push(AppRoute.Search)
        val visits = mutableSetOf<Long>()
        repeat(8) {
            navigator.openVideo("BV1A")
            val video = navigator.current as AppRoute.Video
            assertTrue(visits.add(video.visit))
            navigator.openAuthor(101L)
            assertTrue(navigator.back())
            assertEquals(video, navigator.current)
            assertTrue(navigator.back())
            assertEquals(AppRoute.Search, navigator.current)
        }
    }

    @Test
    fun `updateVideoDownloadKey updates mediaKey in place without changing visit`() {
        val navigator = AppNavigator()
        val p1Key = "BV1MULTI:10:1280x720"
        navigator.openVideo("BV1MULTI", coverUrl = "", autoPlay = true, downloadKey = p1Key)
        val initial = navigator.current as AppRoute.Video
        assertEquals(p1Key, initial.mediaKey)

        navigator.updateVideoDownloadKey(initial.visit, null)
        val switchedOnline = navigator.current as AppRoute.Video
        assertEquals(initial.visit, switchedOnline.visit)
        assertNull(switchedOnline.downloadKey)
        assertEquals("BV1MULTI", switchedOnline.mediaKey)

        navigator.updateVideoDownloadKey(initial.visit, p1Key)
        val switchedBackLocal = navigator.current as AppRoute.Video
        assertEquals(initial.visit, switchedBackLocal.visit)
        assertEquals(p1Key, switchedBackLocal.mediaKey)

        // 未知 visit 不影响栈内路由
        navigator.updateVideoDownloadKey(initial.visit + 99L, null)
        assertEquals(p1Key, (navigator.current as AppRoute.Video).downloadKey)
    }
}
