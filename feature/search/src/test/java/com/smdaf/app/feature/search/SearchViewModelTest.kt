package com.smdaf.app.feature.search

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.Observer
import androidx.lifecycle.SavedStateHandle
import com.smdaf.app.data.recommend.RecommendationEngine
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationBucket
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.RecommendationDropReason
import com.smdaf.app.domain.SearchCreator
import com.smdaf.app.domain.SearchVideo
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
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @Test
    fun `direct input recognizes BV numbers and video links only`() {
        val bvid = "BV1GJ411x7h7"
        assertEquals(bvid, videoBvid("  $bvid  "))
        assertEquals(bvid, videoBvid("https://www.bilibili.com/video/$bvid/?from=search"))
        assertNull(videoBvid("Kotlin $bvid"))
        assertNull(videoBvid("https://other.invalid/video/$bvid"))
    }

    @Test
    fun `typing does not request search`() = runTest {
        var calls = 0
        val viewModel = createViewModel {
            calls += 1
            emptyList()
        }

        viewModel.onQueryChange("Compose")
        advanceUntilIdle()

        assertEquals(0, calls)
        assertFalse(viewModel.state.value.hasSearched)
    }

    @Test
    fun `blank query remains unsubmitted`() = runTest {
        var calls = 0
        val viewModel = createViewModel {
            calls += 1
            emptyList()
        }

        viewModel.onQueryChange("   ")
        viewModel.search()
        advanceUntilIdle()

        assertEquals(0, calls)
        assertEquals("请输入搜索关键词", viewModel.state.value.error)
        assertFalse(viewModel.state.value.hasSearched)
    }

    @Test
    fun `submits trimmed query and exposes loading`() = runTest {
        val request = CompletableDeferred<List<SearchVideo>>()
        var receivedQuery = ""
        val viewModel = createViewModel { query ->
            receivedQuery = query
            request.await()
        }

        viewModel.onQueryChange("  Compose  ")
        viewModel.search()
        runCurrent()

        assertEquals("Compose", receivedQuery)
        assertTrue(viewModel.state.value.loading)
        assertTrue(viewModel.state.value.hasSearched)

        request.complete(listOf(video("result")))
        advanceUntilIdle()

        assertEquals("result", viewModel.state.value.results.single().bvid)
        assertFalse(viewModel.state.value.loading)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `new search replaces result from older request`() = runTest {
        val oldStarted = CompletableDeferred<Unit>()
        val oldResult = CompletableDeferred<List<SearchVideo>>()
        val viewModel = createViewModel { query ->
            when (query) {
                "old" -> {
                    oldStarted.complete(Unit)
                    withContext(NonCancellable) { oldResult.await() }
                }
                else -> listOf(video("new"))
            }
        }

        viewModel.onQueryChange("old")
        viewModel.search()
        runCurrent()
        oldStarted.await()

        viewModel.onQueryChange("new")
        viewModel.search()
        runCurrent()
        oldResult.complete(listOf(video("old")))
        advanceUntilIdle()

        assertEquals("new", viewModel.state.value.submittedQuery)
        assertEquals("new", viewModel.state.value.results.single().bvid)
        assertFalse(viewModel.state.value.loading)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `cancelling a running search does not write an error`() = runTest {
        val request = CompletableDeferred<List<SearchVideo>>()
        val viewModel = createViewModel { request.await() }

        viewModel.onQueryChange("first")
        viewModel.search()
        runCurrent()
        viewModel.onQueryChange("second")
        viewModel.search()
        runCurrent()

        assertEquals("second", viewModel.state.value.submittedQuery)
        assertTrue(viewModel.state.value.loading)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `empty result remains a completed search`() = runTest {
        val viewModel = createViewModel { emptyList() }

        viewModel.onQueryChange("没有结果")
        viewModel.search()
        advanceUntilIdle()

        assertEquals("没有结果", viewModel.state.value.submittedQuery)
        assertTrue(viewModel.state.value.hasSearched)
        assertTrue(viewModel.state.value.results.isEmpty())
        assertFalse(viewModel.state.value.loading)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `failed search keeps query and exposes error`() = runTest {
        val viewModel = createViewModel {
            error("搜索服务暂不可用")
        }

        viewModel.onQueryChange("Compose")
        viewModel.search()
        advanceUntilIdle()

        assertEquals("Compose", viewModel.state.value.submittedQuery)
        assertTrue(viewModel.state.value.hasSearched)
        assertTrue(viewModel.state.value.results.isEmpty())
        assertFalse(viewModel.state.value.loading)
        assertEquals("搜索服务暂不可用", viewModel.state.value.error)
    }

    @Test
    fun `failed search can be submitted again`() = runTest {
        var calls = 0
        val viewModel = createViewModel {
            calls += 1
            if (calls == 1) throw IOException("搜索服务暂不可用")
            listOf(video("retry-result"))
        }

        viewModel.onQueryChange("Compose")
        viewModel.search()
        advanceUntilIdle()
        assertEquals("搜索服务暂不可用", viewModel.state.value.error)

        viewModel.search()
        advanceUntilIdle()

        assertEquals(2, calls)
        assertEquals("retry-result", viewModel.state.value.results.single().bvid)
        assertNull(viewModel.state.value.error)
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun `parses space urls and uid inputs for author direct entry`() {
        assertEquals(123456L, authorMid("https://space.bilibili.com/123456/video"))
        assertEquals(98765L, authorMid("uid:98765"))
        assertEquals(98765L, authorMid("MID: 98765"))
        assertNull(authorMid("https://other.invalid/123456"))
        assertNull(authorMid("Compose"))
    }

    @Test
    fun `unified search loads creators and videos in parallel and tolerates creator error`() = runTest {
        var creatorCalls = 0
        val viewModel = createViewModel(
            searchVideos = { listOf(video("BV1VID")) },
            searchCreators = { query ->
                creatorCalls += 1
                if (query == "failCreator") throw IOException("UP主接口波动")
                listOf(
                    SearchCreator(
                        mid = 10001L,
                        name = "$query UP",
                        avatarUrl = "",
                        sign = "",
                        followerCount = 500L,
                        videoCount = 10,
                    ),
                )
            },
        )

        viewModel.onQueryChange("影视")
        viewModel.search()
        advanceUntilIdle()
        assertEquals(1, creatorCalls)
        assertEquals(10001L, viewModel.state.value.creatorResults.single().mid)
        assertEquals("BV1VID", viewModel.state.value.results.single().bvid)

        viewModel.onQueryChange("failCreator")
        viewModel.search()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.creatorResults.isEmpty())
        assertEquals("BV1VID", viewModel.state.value.results.single().bvid)
        assertNull(viewModel.state.value.error)

        val beforeTrigger = viewModel.state.value.focusTrigger
        viewModel.requestInputFocus()
        assertEquals(beforeTrigger + 1, viewModel.state.value.focusTrigger)
    }

    @Test
    fun `records searches supports history search removal and clearing`() = runTest {
        val history = MutableStateFlow(listOf("旧词"))
        val searched = mutableListOf<String>()
        val viewModel = SearchViewModel(
            searchVideos = { query ->
                searched += query
                listOf(video("BV1"))
            },
            searchCreators = { emptyList() },
            searchHistoryFlow = history,
            recordSearchQuery = { q -> history.value = listOf(q) + history.value.filterNot { it == q } },
            removeSearchQuery = { q -> history.value = history.value.filterNot { it == q } },
            clearSearchQueries = { history.value = emptyList() },
            savedState = SavedStateHandle(),
        )
        val observer = Observer<List<String>> {}
        viewModel.searchHistory.observeForever(observer)
        try {
            advanceUntilIdle()
            assertEquals(listOf("旧词"), viewModel.searchHistory.value)

            viewModel.searchFromHistory("Compose")
            advanceUntilIdle()
            assertEquals("Compose", viewModel.state.value.query)
            assertEquals(listOf("Compose"), searched)
            assertEquals(listOf("Compose", "旧词"), viewModel.searchHistory.value)

            viewModel.clearQuery()
            assertEquals("", viewModel.state.value.query)
            assertFalse(viewModel.state.value.hasSearched)
            assertEquals(listOf("Compose", "旧词"), viewModel.searchHistory.value)

            viewModel.removeSearchHistory("旧词")
            advanceUntilIdle()
            assertEquals(listOf("Compose"), viewModel.searchHistory.value)

            viewModel.clearSearchHistory()
            advanceUntilIdle()
            assertEquals(emptyList<String>(), viewModel.searchHistory.value)
        } finally {
            viewModel.searchHistory.removeObserver(observer)
        }
    }

    @Test
    fun `visibleHistory caps default preview count and expands on demand`() {
        val terms = (1..10).map { "关键词$it" }
        val collapsed = SearchViewModel.visibleHistory(terms, expanded = false)
        assertEquals(SearchViewModel.DEFAULT_VISIBLE_HISTORY_COUNT, collapsed.size)
        assertEquals(terms.take(SearchViewModel.DEFAULT_VISIBLE_HISTORY_COUNT), collapsed)

        val expanded = SearchViewModel.visibleHistory(terms, expanded = true)
        assertEquals(terms, expanded)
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

    private fun createViewModel(
        searchCreators: suspend (String) -> List<SearchCreator> = { emptyList() },
        searchVideos: suspend (String) -> List<SearchVideo>,
    ) = SearchViewModel(
        searchVideos = searchVideos,
        searchCreators = searchCreators,
        searchHistoryFlow = emptyFlow(),
        recordSearchQuery = {},
        removeSearchQuery = {},
        clearSearchQueries = {},
        savedState = SavedStateHandle(),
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
