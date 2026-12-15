package com.smdaf.app.feature.search

import androidx.lifecycle.SavedStateHandle
import com.smdaf.app.data.bilibili.LoginRequiredException
import com.smdaf.app.data.recommend.RecommendationEngine
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationBucket
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.RecommendationDropReason
import com.smdaf.app.domain.SearchAllPage
import com.smdaf.app.domain.SearchCreator
import com.smdaf.app.domain.SearchUserSort
import com.smdaf.app.domain.SearchUsersPage
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.domain.SearchVideoSort
import com.smdaf.app.domain.TopicBoostRule
import com.smdaf.app.domain.UserPreferenceConfig
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.domain.VideoStat
import com.smdaf.app.testing.MainDispatcherRule
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `recognizes BV and AV numbers and video links`() {
        val bvid = "BV17x411w7KC"
        assertEquals(bvid, videoBvid("  $bvid  "))
        assertEquals(bvid, videoBvid("https://www.bilibili.com/video/$bvid/?from=search"))
        assertEquals(bvid, videoBvid("av170001"))
        assertEquals(bvid, videoBvid("AV170001"))
        assertEquals(bvid, videoBvid("bilibili.com/video/av170001"))
        assertEquals(bvid, videoBvid("https://www.bilibili.com/video/AV170001?from=search"))
        assertEquals(bvid, videoBvid("https://www.bilibili.com/s/video/$bvid"))
        assertNull(videoBvid("Kotlin $bvid"))
        assertNull(videoBvid("Kotlin av170001"))
        assertNull(videoBvid("https://other.invalid/video/av170001"))
        assertNull(videoBvid("https://evil-bilibili.com/video/$bvid"))
        assertNull(videoBvid("https://evil.com/bilibili.com/video/$bvid"))
        assertNull(videoBvid("https://evil.com?next=https://www.bilibili.com/video/$bvid"))
        assertNull(videoBvid("av2251799813685248"))
    }

    @Test
    fun `extracts video bvid from share text snippets and bilibili deep links`() {
        val bvid = "BV17x411w7KC"
        assertEquals(
            bvid,
            videoBvid("【Kotlin 协程实战】 https://www.bilibili.com/video/$bvid/?p=2&vd_source=abc"),
        )
        assertEquals(
            bvid,
            videoBvid("分享视频：https://m.bilibili.com/video/av170001。"),
        )
        assertEquals(
            bvid,
            videoBvid("看这个 www.bilibili.com/video/$bvid，很有启发"),
        )
        assertEquals(bvid, videoBvid("bilibili://video/170001"))
        assertEquals(bvid, videoBvid("bilibili://video/av170001?page=2"))
        assertEquals(bvid, videoBvid("bilibili://video/$bvid"))
        assertEquals(bvid, videoBvid("打开客户端 bilibili://video/170001）"))
        assertNull(videoBvid("bilibili://video/0"))
        assertNull(videoBvid("bilibili://video/${bvid}extra"))
    }

    @Test
    fun `parses space urls and uid inputs for author direct entry`() {
        assertEquals(123456L, authorMid("https://space.bilibili.com/123456/video"))
        assertEquals(123456L, authorMid("space.bilibili.com/123456"))
        assertEquals(123456L, authorMid("m.bilibili.com/space/123456?from=share"))
        assertEquals(123456L, authorMid("推荐 UP 主 https://space.bilibili.com/123456/dynamic。"))
        assertEquals(123456L, authorMid("bilibili://space/123456"))
        assertEquals(123456L, authorMid("bilibili://author/123456?tab=video"))
        assertEquals(98765L, authorMid("uid:98765"))
        assertEquals(98765L, authorMid("MID: 98765"))
        assertNull(authorMid("https://other.invalid/123456"))
        assertNull(authorMid("https://evil-space.bilibili.com/123456"))
        assertNull(authorMid("bilibili://space/0"))
        assertNull(authorMid("Compose"))
    }

    @Test
    fun `normalizes direct search history token for share links while keeping bare ids`() {
        val bvid = "BV17x411w7KC"
        assertEquals("av170001", directSearchHistoryToken("  av170001  ", bvid))
        assertEquals(bvid, directSearchHistoryToken(bvid, bvid))
        assertEquals("uid:98765", directSearchHistoryToken("uid:98765", "uid:98765"))
        assertEquals(
            bvid,
            directSearchHistoryToken("【标题】 https://www.bilibili.com/video/$bvid/?vd_source=1", bvid),
        )
        assertEquals(
            "uid:123456",
            directSearchHistoryToken("推荐 https://space.bilibili.com/123456/video", "uid:123456"),
        )
    }

    @Test
    fun `shows skeleton until empty first page completes`() = runTest {
        val response = CompletableDeferred<SearchAllPage>()
        val model = resultsModel(searchAll = { _, _, _, _ -> response.await() })
        assertFalse(model.state.value.allTab.page.hasLoaded)
        assertTrue(model.state.value.allTab.page.showSkeleton("", "Kotlin"))

        model.showResults("  Kotlin  ")
        runCurrent()
        assertTrue(model.state.value.allTab.page.showSkeleton("Kotlin", "Kotlin"))
        assertEquals("Kotlin", model.state.value.query)

        response.complete(SearchAllPage(emptyList()))
        advanceUntilIdle()
        val page = model.state.value.allTab.page
        assertTrue(page.hasLoaded)
        assertFalse(page.showSkeleton("Kotlin", "Kotlin"))
        assertTrue(page.showSkeleton("Kotlin", "Compose"))
        assertTrue(model.state.value.allTab.videos.isEmpty())
        assertNull(page.error)
    }

    @Test
    fun `loads users only on first selection and keeps each tab cached`() = runTest {
        val calls = mutableListOf<String>()
        val model = resultsModel(
            searchAll = { query, _, _, _ ->
                calls += "all:$query"
                SearchAllPage(listOf(video("video")), inlineCreators = listOf(creator(1)))
            },
            searchUsers = { query, _, _, _ ->
                calls += "users:$query"
                SearchUsersPage(listOf(creator(2)))
            },
        )

        model.showResults("Kotlin")
        advanceUntilIdle()
        assertEquals(listOf("all:Kotlin"), calls)
        assertEquals(listOf(1L), model.state.value.allTab.inlineCreators.map(SearchCreator::mid))
        model.selectTab(SearchResultTab.USERS)
        model.selectTab(SearchResultTab.USERS)
        advanceUntilIdle()
        model.selectTab(SearchResultTab.ALL)
        model.selectTab(SearchResultTab.USERS)
        advanceUntilIdle()
        assertEquals(listOf("all:Kotlin", "users:Kotlin"), calls)
        assertEquals(listOf(2L), model.state.value.usersTab.creators.map(SearchCreator::mid))

        model.showResults("Compose")
        advanceUntilIdle()
        assertEquals("users:Compose", calls.last())
        assertFalse(model.state.value.allTab.page.hasLoaded)
        assertTrue(model.state.value.allTab.videos.isEmpty())
    }

    @Test
    fun `error retry uses submitted word even after draft has changed`() = runTest {
        val queries = mutableListOf<String>()
        val model = resultsModel(searchAll = { query, _, _, _ ->
            queries += query
            if (queries.size == 1) throw IOException("暂时不可用")
            SearchAllPage(listOf(video("recovered")))
        })
        model.showResults("Compose")
        advanceUntilIdle()
        assertEquals("暂时不可用", model.state.value.allTab.page.error)
        assertFalse(model.state.value.allTab.page.showSkeleton("Compose", "Compose"))

        model.onQueryChange("Kot")
        model.retry(SearchResultTab.ALL, "Compose")
        advanceUntilIdle()
        assertEquals(listOf("Compose", "Compose"), queries)
        assertEquals("Kot", model.state.value.query)
        assertEquals("recovered", model.state.value.allTab.videos.single().bvid)
    }

    @Test
    fun `failed video append preserves visible results and retries the same cursor`() = runTest {
        val pages = mutableListOf<Pair<Int, String>>()
        val model = resultsModel(searchAll = { _, page, cursor, _ ->
            pages += page to cursor
            when (pages.size) {
                1 -> SearchAllPage(listOf(video("first"), video("first")), nextCursor = "all:2", hasMore = true)
                2 -> throw IOException("超时")
                else -> SearchAllPage(listOf(video("first"), video("second"), video("second")))
            }
        })
        model.showResults("Compose")
        advanceUntilIdle()
        model.loadMoreAll()
        advanceUntilIdle()
        assertEquals(listOf("first"), model.state.value.allTab.videos.map(SearchVideo::bvid))
        assertNotNull(model.state.value.allTab.page.appendError)
        assertNull(model.state.value.allTab.page.error)

        model.loadMoreAll()
        advanceUntilIdle()
        assertEquals(listOf(1 to "", 2 to "all:2", 2 to "all:2"), pages)
        assertEquals(listOf("first", "second"), model.state.value.allTab.videos.map(SearchVideo::bvid))
        assertNull(model.state.value.allTab.page.appendError)
    }

    @Test
    fun `failed user append preserves creators and retry deduplicates by mid`() = runTest {
        val requests = mutableListOf<Pair<Int, String>>()
        val model = resultsModel(searchUsers = { _, page, cursor, _ ->
            requests += page to cursor
            when (requests.size) {
                1 -> SearchUsersPage(listOf(creator(1)), nextCursor = "users:2", hasMore = true)
                2 -> throw IOException("超时")
                else -> SearchUsersPage(listOf(creator(1), creator(2), creator(2)))
            }
        })
        model.selectTab(SearchResultTab.USERS)
        model.showResults("Compose")
        advanceUntilIdle()
        model.loadMoreUsers()
        advanceUntilIdle()
        assertEquals(listOf(1L), model.state.value.usersTab.creators.map(SearchCreator::mid))
        assertNotNull(model.state.value.usersTab.page.appendError)

        model.loadMoreUsers()
        advanceUntilIdle()
        assertEquals(listOf(1 to "", 2 to "users:2", 2 to "users:2"), requests)
        assertEquals(listOf(1L, 2L), model.state.value.usersTab.creators.map(SearchCreator::mid))
        assertNull(model.state.value.usersTab.page.appendError)
    }

    @Test
    fun `refresh replaces the first page and ignores a superseded append`() = runTest {
        val append = CompletableDeferred<SearchUsersPage>()
        val refreshed = CompletableDeferred<SearchUsersPage>()
        val requests = mutableListOf<Pair<Int, String>>()
        val model = resultsModel(searchUsers = { _, page, cursor, _ ->
            requests += page to cursor
            when (requests.size) {
                1 -> SearchUsersPage(listOf(creator(1)), nextCursor = "old", hasMore = true)
                2 -> withContext(NonCancellable) { append.await() }
                else -> refreshed.await()
            }
        })
        model.selectTab(SearchResultTab.USERS)
        model.showResults("Compose")
        advanceUntilIdle()
        model.loadMoreUsers()
        runCurrent()
        model.refresh(SearchResultTab.USERS)
        runCurrent()
        assertTrue(model.state.value.usersTab.page.refreshing)
        assertEquals(listOf(1L), model.state.value.usersTab.creators.map(SearchCreator::mid))

        refreshed.complete(SearchUsersPage(listOf(creator(3)), nextCursor = "new", hasMore = true))
        append.complete(SearchUsersPage(listOf(creator(2))))
        advanceUntilIdle()
        assertEquals(listOf(1 to "", 2 to "old", 1 to ""), requests)
        assertEquals(listOf(3L), model.state.value.usersTab.creators.map(SearchCreator::mid))
        assertEquals("new", model.state.value.usersTab.page.nextCursor)
        assertFalse(model.state.value.usersTab.page.refreshing)
    }

    @Test
    fun `late results cannot overwrite a new keyword`() = runTest {
        val old = CompletableDeferred<SearchAllPage>()
        val model = resultsModel(searchAll = { query, _, _, _ ->
            if (query == "old") withContext(NonCancellable) { old.await() }
            else SearchAllPage(listOf(video(query)))
        })
        model.showResults("old")
        runCurrent()
        model.showResults("new")
        runCurrent()
        old.complete(SearchAllPage(listOf(video("old"))))
        advanceUntilIdle()
        assertEquals("new", model.state.value.submittedQuery)
        assertEquals("new", model.state.value.allTab.videos.single().bvid)
        assertNull(model.state.value.allTab.page.error)
    }

    @Test
    fun `late results cannot overwrite a new sort or change other tab`() = runTest {
        val previousSort = CompletableDeferred<SearchAllPage>()
        val model = resultsModel(
            searchAll = { _, _, _, sort ->
                when (sort) {
                    SearchVideoSort.PUBDATE -> withContext(NonCancellable) { previousSort.await() }
                    else -> SearchAllPage(listOf(video(sort.name)), inlineCreators = listOf(creator(1)))
                }
            },
            searchUsers = { _, _, _, _ -> SearchUsersPage(listOf(creator(2))) },
        )
        model.showResults("Compose")
        advanceUntilIdle()
        model.selectTab(SearchResultTab.USERS)
        advanceUntilIdle()
        val users = model.state.value.usersTab
        model.selectTab(SearchResultTab.ALL)

        model.selectVideoSort(SearchVideoSort.PUBDATE)
        runCurrent()
        model.selectVideoSort(SearchVideoSort.VIEW)
        runCurrent()
        previousSort.complete(SearchAllPage(listOf(video("old"))))
        advanceUntilIdle()
        assertEquals(SearchVideoSort.VIEW, model.state.value.allTab.sort)
        assertEquals("VIEW", model.state.value.allTab.videos.single().bvid)
        assertTrue(model.state.value.allTab.inlineCreators.isEmpty())
        assertEquals(users, model.state.value.usersTab)
    }

    @Test
    fun `restoring a blank draft uses the route word without recording it again`() = runTest {
        val recorded = mutableListOf<String>()
        val model = resultsModel(
            savedState = SavedStateHandle(mapOf("submittedSearchQuery" to "Compose", "searchDraft" to "")),
            recordSearchQuery = { recorded += it },
        )
        model.showResults(" Compose ")
        advanceUntilIdle()
        assertEquals("Compose", model.state.value.query)
        assertTrue(recorded.isEmpty())
        model.onQueryChange("unsent")
        model.showResults("Kotlin")
        advanceUntilIdle()
        assertEquals("Kotlin", model.state.value.query)
        assertEquals(listOf("Kotlin"), recorded)
    }

    @Test
    fun `follow exposes login requirement and uses shared follow state for toggles`() = runTest {
        val following = MutableStateFlow(mapOf(1L to true))
        val finish = CompletableDeferred<Unit>()
        val requested = mutableListOf<Boolean>()
        val model = resultsModel(
            followStates = following,
            setFollowing = { _, follow ->
                requested += follow
                finish.await()
                throw LoginRequiredException()
            },
        )
        model.toggleFollowing(1)
        model.toggleFollowing(1)
        runCurrent()
        assertEquals(listOf(false), requested)
        assertEquals(setOf(1L), model.state.value.followLoadingMids)
        finish.complete(Unit)
        advanceUntilIdle()
        assertTrue(model.state.value.followRequiresLogin)
        assertTrue(model.state.value.followLoadingMids.isEmpty())
        model.dismissFollowMessage()
        assertFalse(model.state.value.followRequiresLogin)
    }

    @Test
    fun `input history records direct visits and supports removal and clearing`() = runTest {
        val history = MutableStateFlow(listOf("旧词"))
        val model = SearchInputViewModel(
            searchHistoryFlow = history,
            recordSearchQuery = { history.value = listOf(it) + history.value },
            removeSearchQuery = { history.value = history.value - it },
            clearSearchQueries = { history.value = emptyList() },
            savedState = SavedStateHandle(),
        )
        assertEquals(listOf("旧词"), model.searchHistory.first { it.isNotEmpty() })
        model.onQueryChange("草稿")
        assertEquals("草稿", model.query.value)
        model.recordDirectSearch("  av170001  ")
        advanceUntilIdle()
        assertEquals(listOf("av170001", "旧词"), model.searchHistory.value)
        model.removeSearchHistory("旧词")
        advanceUntilIdle()
        assertEquals(listOf("av170001"), model.searchHistory.value)
        model.clearSearchHistory()
        advanceUntilIdle()
        assertTrue(model.searchHistory.value.isEmpty())
    }

    @Test
    fun `visibleHistory caps default preview count and expands on demand`() {
        val terms = (1..10).map { "关键词$it" }
        assertEquals(terms.take(6), SearchInputViewModel.visibleHistory(terms, expanded = false))
        assertEquals(terms, SearchInputViewModel.visibleHistory(terms, expanded = true))
    }

    @Test
    fun `recommendationEngine filters clips and shorts exempts official PVs boosts star rail ratios and diversifies`() {
        val config = UserPreferenceConfig(
            filterShortsAndClips = true,
            minDurationSeconds = 120,
            preferredCreatorRatio = 0.25f,
            officialAccountRatio = 0.20f,
            favoriteCreatorMids = listOf(888L),
            topicRules = TopicBoostRule.DEFAULT_RULES,
        )
        val profile = RecommendationEngine.buildUserProfile(
            history = listOf(LibraryVideo("BV1OLD", "星铁前瞻", "星铁主播", 888L, "")),
            favorites = emptyList(),
            likedVideos = emptyList(),
            followedMids = setOf(888L),
            seedDetails = listOf(
                VideoDetail(
                    bvid = "BV1SEED00001",
                    aid = 1L,
                    cid = 2L,
                    title = "崩坏：星穹铁道 3.0 剧情深度解析",
                    description = "",
                    creatorName = "分析UP",
                    creatorId = 100L,
                    creatorAvatar = "",
                    publishedAtEpochSeconds = 1700000000L,
                    durationSeconds = 900L,
                    coverUrl = "",
                    tname = "单机游戏",
                ),
            ),
            seedTags = mapOf("BV1SEED00001" to listOf("崩坏：星穹铁道", "剧情解析")),
            config = config,
        )

        val candidates = listOf(
            // 低质短视频（非官号 <120s）应过滤
            RecommendationCandidate("BV1SHORT", title = "崩铁60秒小视频", creatorName = "路人", creatorId = 11L, durationSeconds = 55L, stat = VideoStat(10000, 300, 10, 10)),
            // 切片搬运应过滤
            RecommendationCandidate("BV1CLIP", title = "主播直播切片录屏合集", creatorName = "切片号", creatorId = 12L, durationSeconds = 600L, stat = VideoStat(20000, 400, 5, 5)),
            // 官方账号 90s 角色 PV 应豁免并命中官方桶
            RecommendationCandidate("BV1OFF1", title = "崩坏：星穹铁道 角色PV", creatorName = "崩坏星穹铁道", creatorId = 1340190821L, isOfficialAccount = true, durationSeconds = 95L, stat = VideoStat(800000, 90000, 40000, 50000), recallSource = RecallSource.OFFICIAL_TOPIC),
            // 喜好主播崩铁视频
            RecommendationCandidate("BV1PREF1", title = "崩铁 3.0 配队攻略", creatorName = "星铁主播", creatorId = 888L, durationSeconds = 720L, stat = VideoStat(150000, 8000, 4500, 7000), tags = listOf("星穹铁道", "剧情解析")),
            RecommendationCandidate("BV1PREF2", title = "崩铁 角色强度评测", creatorName = "星铁主播", creatorId = 888L, durationSeconds = 680L, stat = VideoStat(120000, 6000, 3200, 5500), tags = listOf("星穹铁道")),
            // 普通高质量视频（其中 BV1DISC1 刚展示过，应降权让 BV1DISC2 排在前面）
            RecommendationCandidate("BV1DISC1", title = "崩铁 世界观考据", creatorName = "考据UP", creatorId = 301L, durationSeconds = 1100L, stat = VideoStat(90000, 5000, 3000, 4500), tags = listOf("剧情解析")),
            RecommendationCandidate("BV1DISC2", title = "崩铁 音乐赏析", creatorName = "音乐UP", creatorId = 302L, durationSeconds = 840L, stat = VideoStat(90000, 5000, 3000, 4500), tags = listOf("剧情解析")),
        )

        val batch = RecommendationEngine.rankAndDiversify(
            seedBvid = "BV1SEED00001",
            seedTitle = "崩坏：星穹铁道 3.0 剧情深度解析",
            seedDurationSeconds = 900L,
            seedTags = listOf("崩坏：星穹铁道", "剧情解析"),
            candidates = candidates,
            profile = profile,
            config = config,
            recentlyShownBvids = setOf("BV1DISC1"),
            limit = 4,
        )

        val resultBvids = batch.items.map { it.candidate.bvid }
        assertFalse("BV1SHORT" in resultBvids)
        assertFalse("BV1CLIP" in resultBvids)
        assertTrue("BV1OFF1" in resultBvids)
        assertTrue("BV1PREF1" in resultBvids)
        assertEquals(2, batch.filteredOutCount)
        assertEquals(1, batch.dropCounts[RecommendationDropReason.SHORT_DURATION])
        assertEquals(1, batch.dropCounts[RecommendationDropReason.CLIP_OR_LOW_QUALITY])
        assertTrue(batch.items.any { it.bucket == RecommendationBucket.OFFICIAL })
        assertTrue(batch.items.any { it.bucket == RecommendationBucket.PREFERRED_CREATOR })
        assertTrue(resultBvids.indexOf("BV1DISC2") < resultBvids.indexOf("BV1DISC1") || "BV1DISC1" !in resultBvids)
    }

    @Test
    fun `extractSeedBvids parses multiple links and bvids cleanly`() {
        val extracted = RecommendLabViewModel.extractSeedBvids(
            "https://www.bilibili.com/video/BV1GJ411x7h7/ , BV1AB411c7mD BV1GJ411x7h7",
        )
        assertEquals(listOf("BV1GJ411x7h7", "BV1AB411c7mD"), extracted)
    }

    private fun resultsModel(
        searchAll: suspend (String, Int, String, SearchVideoSort) -> SearchAllPage = { _, _, _, _ ->
            SearchAllPage(emptyList())
        },
        searchUsers: suspend (String, Int, String, SearchUserSort) -> SearchUsersPage = { _, _, _, _ ->
            SearchUsersPage(emptyList())
        },
        savedState: SavedStateHandle = SavedStateHandle(),
        recordSearchQuery: suspend (String) -> Unit = {},
        followStates: MutableStateFlow<Map<Long, Boolean>> = MutableStateFlow(emptyMap()),
        setFollowing: (suspend (Long, Boolean) -> Boolean)? = null,
    ) = SearchResultsViewModel(
        searchAll = searchAll,
        searchUsers = searchUsers,
        recordSearchQuery = recordSearchQuery,
        savedState = savedState,
        followStates = followStates,
        setCreatorFollowing = setFollowing,
    )

    private fun creator(mid: Long) = SearchCreator(
        mid = mid,
        name = "UP 主 $mid",
        avatarUrl = "",
        sign = "",
        followerCount = 0,
        videoCount = 0,
    )

    private fun video(bvid: String) = SearchVideo(
        bvid = bvid,
        title = "Title",
        creatorName = "Creator",
        creatorId = 1,
        coverUrl = "https://example.invalid/cover.jpg",
        durationText = "01:00",
        publishedAtEpochSeconds = 0,
        viewCount = 0,
    )
}
