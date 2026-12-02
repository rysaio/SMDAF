package com.smdaf.app.feature.video

import com.smdaf.app.data.bilibili.LoginRequiredException
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackPart
import com.smdaf.app.data.playlist.PlaybackQueueStore
import com.smdaf.app.domain.CommentFilterResult
import com.smdaf.app.domain.CommentSummary
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.RecommendationBatch
import com.smdaf.app.domain.RecommendationBucket
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.RecommendedVideo
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.domain.VideoSeasonInfo
import com.smdaf.app.testing.MainDispatcherRule
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VideoViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `opening video loads detail and playback without comments`() = runTest {
        var commentCalls = 0
        val viewModel = viewModel(
            loadComments = {
                commentCalls += 1
                emptyComments()
            },
        )

        advanceUntilIdle()

        assertEquals("BV1TEST", viewModel.state.value.detail?.bvid)
        assertEquals(SOURCE, viewModel.state.value.playback)
        assertFalse(viewModel.state.value.loading)
        assertEquals(0, commentCalls)
    }

    @Test
    fun `comments load once and expose counts`() = runTest {
        var commentCalls = 0
        val kept = listOf(comment(1))
        val viewModel = viewModel(
            loadComments = {
                commentCalls += 1
                CommentFilterResult(
                    kept = kept,
                    dropped = listOf(
                        com.smdaf.app.domain.DroppedComment(2, com.smdaf.app.domain.FilterReason.PROMOTION),
                    ),
                )
            },
        )
        advanceUntilIdle()

        viewModel.toggleComments()
        advanceUntilIdle()

        assertEquals(1, commentCalls)
        assertTrue(viewModel.state.value.commentsVisible)
        assertTrue(viewModel.state.value.commentsLoaded)
        assertEquals(kept, viewModel.state.value.comments)
        assertEquals(2, viewModel.state.value.rawCommentCount)
        assertEquals(1, viewModel.state.value.filteredCommentCount)
    }

    @Test
    fun `empty comments stay loaded after collapse and reopen`() = runTest {
        var commentCalls = 0
        val viewModel = viewModel(
            loadComments = {
                commentCalls += 1
                emptyComments()
            },
        )
        advanceUntilIdle()

        viewModel.toggleComments()
        advanceUntilIdle()
        viewModel.toggleComments()
        viewModel.toggleComments()
        advanceUntilIdle()

        assertEquals(1, commentCalls)
        assertTrue(viewModel.state.value.commentsVisible)
        assertTrue(viewModel.state.value.commentsLoaded)
        assertTrue(viewModel.state.value.comments.isEmpty())
    }

    @Test
    fun `clicking while comments load keeps one request and visible state`() = runTest {
        var commentCalls = 0
        val request = CompletableDeferred<CommentFilterResult>()
        val viewModel = viewModel(
            loadComments = {
                commentCalls += 1
                request.await()
            },
        )
        advanceUntilIdle()

        viewModel.toggleComments()
        viewModel.toggleComments()
        runCurrent()

        assertEquals(1, commentCalls)
        assertTrue(viewModel.state.value.commentsVisible)
        assertTrue(viewModel.state.value.commentsLoading)

        request.complete(emptyComments())
        advanceUntilIdle()
        assertFalse(viewModel.state.value.commentsLoading)
        assertTrue(viewModel.state.value.commentsLoaded)
    }

    @Test
    fun `failed comments remain retryable`() = runTest {
        var commentCalls = 0
        val viewModel = viewModel(
            loadComments = {
                commentCalls += 1
                if (commentCalls == 1) throw IOException("评论服务不可用")
                emptyComments()
            },
        )
        advanceUntilIdle()

        viewModel.toggleComments()
        advanceUntilIdle()

        assertEquals(1, commentCalls)
        assertEquals("评论服务不可用", viewModel.state.value.commentsError)
        assertFalse(viewModel.state.value.commentsLoaded)

        viewModel.retryComments()
        advanceUntilIdle()

        assertEquals(2, commentCalls)
        assertNull(viewModel.state.value.commentsError)
        assertTrue(viewModel.state.value.commentsLoaded)
    }

    @Test
    fun `detail failure stops playback and comments`() = runTest {
        var playbackCalls = 0
        var commentCalls = 0
        val viewModel = viewModel(
            loadDetail = { throw IOException("视频详情不可用") },
            loadPlayback = {
                playbackCalls += 1
                SOURCE
            },
            loadComments = {
                commentCalls += 1
                emptyComments()
            },
        )

        advanceUntilIdle()

        assertEquals("视频详情不可用", viewModel.state.value.error)
        assertFalse(viewModel.state.value.loading)
        assertNull(viewModel.state.value.detail)
        assertEquals(0, playbackCalls)
        assertEquals(0, commentCalls)
    }

    @Test
    fun `playback failure keeps detail and skips comments`() = runTest {
        var commentCalls = 0
        val viewModel = viewModel(
            loadPlayback = { throw IOException("播放源不可用") },
            loadComments = {
                commentCalls += 1
                emptyComments()
            },
        )

        advanceUntilIdle()

        assertEquals(DETAIL, viewModel.state.value.detail)
        assertEquals("播放源不可用", viewModel.state.value.playbackError)
        assertNull(viewModel.state.value.error)
        assertEquals(0, commentCalls)
    }

    @Test
    fun `playback retry refreshes url once and preserves loaded comments`() = runTest {
        var detailCalls = 0
        var playbackCalls = 0
        var commentCalls = 0
        val request = CompletableDeferred<PlaybackSource>()
        val viewModel = viewModel(
            loadDetail = {
                detailCalls += 1
                DETAIL
            },
            loadPlayback = {
                playbackCalls += 1
                if (playbackCalls == 1) throw IOException("旧地址不可用")
                request.await()
            },
            loadComments = {
                commentCalls += 1
                CommentFilterResult(listOf(comment(1)), emptyList())
            },
        )
        advanceUntilIdle()
        viewModel.toggleComments()
        advanceUntilIdle()

        viewModel.retryPlayback()
        viewModel.retryPlayback()
        runCurrent()

        assertTrue(viewModel.state.value.loading)
        assertNull(viewModel.state.value.playbackError)
        assertEquals(2, playbackCalls)
        assertEquals(listOf(comment(1)), viewModel.state.value.comments)

        request.complete(SOURCE)
        advanceUntilIdle()

        assertEquals(SOURCE, viewModel.state.value.playback)
        assertFalse(viewModel.state.value.loading)
        assertTrue(viewModel.state.value.commentsVisible)
        assertEquals(1, detailCalls)
        assertEquals(1, commentCalls)
    }

    @Test
    fun `duplicate summarize keeps one request`() = runTest {
        val request = CompletableDeferred<CommentSummary>()
        var summaryCalls = 0
        val viewModel = viewModel(
            loadComments = { emptyComments() },
            summarize = {
                summaryCalls += 1
                request.await()
            },
        )
        advanceUntilIdle()

        viewModel.summarize()
        viewModel.summarize()
        runCurrent()

        assertEquals(1, summaryCalls)
        assertTrue(viewModel.state.value.summaryLoading)

        request.complete(CommentSummary("摘要", 1, "fake"))
        advanceUntilIdle()

        assertEquals(1, summaryCalls)
        assertFalse(viewModel.state.value.summaryLoading)
        assertNull(viewModel.state.value.summaryError)
    }

    @Test
    fun `retry while video is loading keeps one request`() = runTest {
        val request = CompletableDeferred<VideoDetail>()
        var detailCalls = 0
        val viewModel = viewModel(
            loadDetail = {
                detailCalls += 1
                request.await()
            },
            loadComments = { emptyComments() },
        )
        runCurrent()

        viewModel.load()
        runCurrent()

        assertEquals(1, detailCalls)

        request.complete(DETAIL)
        advanceUntilIdle()

        assertEquals(DETAIL, viewModel.state.value.detail)
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun `loads and toggles creator follow state and surfaces login prompt`() = runTest {
        val followStates = MutableStateFlow(emptyMap<Long, Boolean>())
        var requireLogin = false
        val viewModel = VideoViewModel(
            bvid = DETAIL.bvid,
            loadVideoDetail = { DETAIL },
            loadPlayback = { SOURCE },
            loadFilteredComments = { emptyComments() },
            summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = followStates,
            loadFollowState = { false },
            setFollowing = { mid, follow ->
                if (requireLogin) throw LoginRequiredException("请先登录 B 站")
                followStates.value = mapOf(mid to follow)
                follow
            },
        )
        advanceUntilIdle()
        assertFalse(viewModel.state.value.isFollowed)

        viewModel.toggleFollow()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.isFollowed)

        requireLogin = true
        viewModel.toggleFollow()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.followRequiresLogin)
        assertEquals("请先登录 B 站", viewModel.state.value.followError)
    }

    @Test
    fun `records history toggles favorite and syncs player settings`() = runTest {
        val recorded = mutableListOf<LibraryVideo>()
        val favored = MutableStateFlow(false)
        val settings = MutableStateFlow(SmdafSettings())
        val viewModel = VideoViewModel(
            bvid = DETAIL.bvid,
            loadVideoDetail = { DETAIL },
            loadPlayback = { SOURCE },
            loadFilteredComments = { emptyComments() },
            summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, follow -> follow },
            recordHistory = { recorded += it },
            isFavoriteFlow = favored,
            saveFavorite = { _, enabled -> favored.value = enabled },
            settingsFlow = settings,
            saveSingleLoop = { enabled -> settings.value = settings.value.copy(playerSingleLoop = enabled) },
            saveAspectMode = { mode -> settings.value = settings.value.copy(playerAspectMode = mode) },
            saveBackgroundPlayback = { enabled -> settings.value = settings.value.copy(backgroundPlayback = enabled) },
        )

        advanceUntilIdle()
        assertEquals(1, recorded.size)
        assertEquals("BV1TEST", recorded.single().bvid)
        assertEquals("01:00", recorded.single().durationText)

        viewModel.toggleFavorite()
        viewModel.setSingleLoop(true)
        viewModel.setAspectMode(PlayerAspectMode.FILL)
        viewModel.setBackgroundPlayback(true)
        advanceUntilIdle()

        assertTrue(viewModel.state.value.isFavorite)
        assertTrue(favored.value)
        assertTrue(viewModel.state.value.playerSingleLoop)
        assertEquals(PlayerAspectMode.FILL, viewModel.state.value.playerAspectMode)
        assertTrue(viewModel.state.value.backgroundPlayback)
        assertTrue(settings.value.playerSingleLoop)
        assertEquals(PlayerAspectMode.FILL, settings.value.playerAspectMode)
        assertTrue(settings.value.backgroundPlayback)
    }

    @Test
    fun `openComments is idempotent and keeps comments loaded`() = runTest {
        var commentCalls = 0
        val viewModel = viewModel(
            loadComments = {
                commentCalls += 1
                CommentFilterResult(listOf(comment(1)), emptyList())
            },
        )
        advanceUntilIdle()

        viewModel.openComments()
        advanceUntilIdle()
        viewModel.openComments()
        advanceUntilIdle()

        assertEquals(1, commentCalls)
        assertTrue(viewModel.state.value.commentsVisible)
        assertTrue(viewModel.state.value.commentsLoaded)
        assertEquals(1, viewModel.state.value.comments.size)
    }

    @Test
    fun `toggles like independently from favorite and manages favorite category`() = runTest {
        val liked = MutableStateFlow(false)
        val favored = MutableStateFlow(false)
        val favCategory = MutableStateFlow<String?>(null)
        val categories = MutableStateFlow(listOf("教程"))
        val viewModel = VideoViewModel(
            bvid = DETAIL.bvid,
            loadVideoDetail = { DETAIL },
            loadPlayback = { SOURCE },
            loadFilteredComments = { emptyComments() },
            summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, follow -> follow },
            isFavoriteFlow = favored,
            saveFavoriteWithCategory = { _, enabled, cat ->
                favored.value = enabled
                favCategory.value = if (enabled) cat else null
            },
            isLikedFlow = liked,
            saveLiked = { _, enabled -> liked.value = enabled },
            favoriteCategoryFlow = favCategory,
            favoriteCategoriesFlow = categories,
            assignFavoriteCategoryAction = { _, cat -> favCategory.value = cat },
            createCategoryAction = { name -> categories.value = (categories.value + name).distinct() },
        )
        advanceUntilIdle()

        viewModel.toggleLike()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.isLiked)
        assertFalse(viewModel.state.value.isFavorite)

        viewModel.createAndSelectCategory("音乐")
        advanceUntilIdle()
        assertTrue(viewModel.state.value.isFavorite)
        assertEquals("音乐", viewModel.state.value.favoriteCategory)
        assertTrue("音乐" in viewModel.state.value.availableCategories)

        viewModel.selectFavoriteCategory("教程")
        advanceUntilIdle()
        assertEquals("教程", viewModel.state.value.favoriteCategory)
    }

    @Test
    fun `retry playback invokes dedicated refresh path instead of cached loader`() = runTest {
        var cachedLoads = 0
        var forcedRefreshes = 0
        val freshSource = PlaybackSource.Progressive(
            parts = listOf(PlaybackPart(listOf("https://upos-sz-mirrorcos.bilivideo.com/fresh.m4s"), 60_000)),
            qualityLabel = "1080p",
        )
        val viewModel = VideoViewModel(
            bvid = DETAIL.bvid,
            loadVideoDetail = { DETAIL },
            loadPlayback = {
                cachedLoads += 1
                SOURCE
            },
            loadFilteredComments = { emptyComments() },
            summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, follow -> follow },
            refreshPlayback = {
                forcedRefreshes += 1
                freshSource
            },
        )
        advanceUntilIdle()
        assertEquals(1, cachedLoads)
        assertEquals(0, forcedRefreshes)
        assertEquals(SOURCE, viewModel.state.value.playback)

        viewModel.retryPlayback()
        advanceUntilIdle()

        assertEquals(1, cachedLoads)
        assertEquals(1, forcedRefreshes)
        assertEquals(freshSource, viewModel.state.value.playback)
    }

    @Test
    fun `playbackQueueStore steps reverses preserves active item and clears on standalone open`() {
        val store = PlaybackQueueStore()
        val playlist = PlaybackPlaylist(
            id = "p1",
            title = "测试队列",
            sourceType = PlaylistSourceType.AUTHOR_UPLOADS,
            items = listOf(
                PlaylistItem("BV1A", "A", "UP", 1L, ""),
                PlaylistItem("BV1B", "B", "UP", 1L, ""),
                PlaylistItem("BV1C", "C", "UP", 1L, ""),
            ),
            currentIndex = 0,
        )

        val started = store.startPlaylist(playlist, startIndex = 1)
        assertTrue(store.activePlaylist.value?.reverseOrder == true)
        assertEquals("BV1B", started?.bvid)
        // 默认倒序（C -> B -> A）：下一集为 A，上一集为 C
        assertEquals("BV1A", store.advanceNext()?.bvid)
        assertEquals("BV1B", store.movePrevious()?.bvid)

        // 切回正序后仍锚定当前播放的 BV1B（在正序列表中仍为 index 1）
        store.toggleReverseOrder()
        assertFalse(store.activePlaylist.value?.reverseOrder == true)
        assertEquals("BV1B", store.activePlaylist.value?.currentItem()?.bvid)
        assertEquals("BV1C", store.advanceNext()?.bvid)

        // 打开队列外视频会自动清理队列
        store.syncStandaloneOpen("BV1OUTSIDE")
        assertNull(store.activePlaylist.value)
    }

    @Test
    fun `videoViewModel loads recommendations and builds season or mix playlists`() = runTest {
        val seasonDetail = DETAIL.copy(
            ugcSeason = VideoSeasonInfo(
                seasonId = 10L,
                mid = 3L,
                title = "原生合集",
                episodes = listOf(
                    PlaylistItem("BV1TEST", "测试视频", "作者", 3L, ""),
                    PlaylistItem("BV1EP2", "第二集", "作者", 3L, ""),
                ),
            ),
        )
        val recCandidate = RecommendationCandidate(
            bvid = "BV1REC1",
            title = "精选推荐",
            creatorName = "其他UP",
            creatorId = 99L,
        )
        val viewModel = VideoViewModel(
            bvid = "BV1TEST",
            loadVideoDetail = { seasonDetail },
            loadPlayback = { SOURCE },
            loadFilteredComments = { emptyComments() },
            summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, f -> f },
            loadRecommendations = { _, _ ->
                RecommendationBatch(
                    seedBvid = "BV1TEST",
                    items = listOf(
                        RecommendedVideo(
                            candidate = recCandidate,
                            totalScore = 88f,
                            qualityScore = 80f,
                            affinityScore = 94f,
                            badges = listOf("高投币收藏"),
                            bucket = RecommendationBucket.DISCOVERY,
                        ),
                    ),
                )
            },
        )
        advanceUntilIdle()

        assertEquals(listOf("BV1REC1"), viewModel.state.value.recommendations?.items?.map { it.candidate.bvid })
        val seasonQueue = viewModel.buildSeasonPlaylist()
        assertEquals(PlaylistSourceType.AUTHOR_COLLECTION, seasonQueue?.sourceType)
        assertEquals(listOf("BV1TEST", "BV1EP2"), seasonQueue?.items?.map { it.bvid })

        val mixQueue = viewModel.buildRecommendedMixPlaylist()
        assertEquals(PlaylistSourceType.RECOMMENDED_MIX, mixQueue?.sourceType)
        assertEquals(listOf("BV1TEST", "BV1REC1"), mixQueue?.items?.map { it.bvid })
    }

    @Test
    fun `failed recommendations remain retryable and deduplicate concurrent retries`() = runTest {
        var calls = 0
        var lastForceRefresh = false
        val retryDeferred = CompletableDeferred<RecommendationBatch>()
        val recCandidate = RecommendationCandidate(
            bvid = "BV1REC2",
            title = "重试后推荐视频",
            creatorName = "其他UP",
            creatorId = 100L,
        )
        val viewModel = VideoViewModel(
            bvid = "BV1TEST",
            loadVideoDetail = { DETAIL },
            loadPlayback = { SOURCE },
            loadFilteredComments = { emptyComments() },
            summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, f -> f },
            loadRecommendations = { _, force ->
                calls += 1
                lastForceRefresh = force
                if (calls == 1) throw IOException("推荐服务不可用")
                retryDeferred.await()
            },
        )
        advanceUntilIdle()

        assertEquals(1, calls)
        assertFalse(lastForceRefresh)
        assertEquals("推荐服务不可用", viewModel.state.value.recommendationsError)
        assertFalse(viewModel.state.value.recommendationsLoading)

        viewModel.retryRecommendations()
        viewModel.retryRecommendations()
        runCurrent()

        assertEquals(2, calls)
        assertTrue(lastForceRefresh)
        assertTrue(viewModel.state.value.recommendationsLoading)
        assertNull(viewModel.state.value.recommendationsError)

        retryDeferred.complete(
            RecommendationBatch(
                seedBvid = "BV1TEST",
                items = listOf(
                    RecommendedVideo(
                        candidate = recCandidate,
                        totalScore = 82f,
                        qualityScore = 80f,
                        affinityScore = 84f,
                        badges = emptyList(),
                        bucket = RecommendationBucket.DISCOVERY,
                    ),
                ),
            ),
        )
        advanceUntilIdle()

        assertFalse(viewModel.state.value.recommendationsLoading)
        assertNull(viewModel.state.value.recommendationsError)
        assertEquals(listOf("BV1REC2"), viewModel.state.value.recommendations?.items?.map { it.candidate.bvid })
    }

    @Test
    fun `formatRelatedVideoMeta omits missing fields cleanly`() {
        assertEquals("1.2万 播放", formatRelatedVideoMeta(viewCount = 12_000L, publishedAtEpochSeconds = 0L))
        assertEquals("", formatRelatedVideoMeta(viewCount = 0L, publishedAtEpochSeconds = 0L))
        assertTrue(
            formatRelatedVideoMeta(
                viewCount = 500L,
                publishedAtEpochSeconds = 1_700_000_000L,
            ).startsWith("500 播放 · "),
        )
    }

    @Test
    fun `activateSeasonPlaylist activates queue immediately and sync clears unrelated playlist on return`() = runTest {
        val queueStore = PlaybackQueueStore()
        val seasonDetail = DETAIL.copy(
            ugcSeason = VideoSeasonInfo(
                seasonId = 77L,
                mid = 3L,
                title = "系列合集",
                episodes = listOf(
                    PlaylistItem("BV1EP1", "第一集", "作者", 3L, ""),
                    PlaylistItem("BV1TEST", "测试视频", "作者", 3L, ""),
                ),
            ),
        )
        val viewModel = VideoViewModel(
            bvid = "BV1TEST",
            loadVideoDetail = { seasonDetail },
            loadPlayback = { SOURCE },
            loadFilteredComments = { emptyComments() },
            summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, f -> f },
            activePlaylistFlow = queueStore.activePlaylist,
            startPlaylistAction = { playlist, startIndex ->
                queueStore.startPlaylist(playlist, startIndex = startIndex)
            },
            syncQueueOnOpen = queueStore::syncStandaloneOpen,
        )
        advanceUntilIdle()
        assertNull(viewModel.state.value.activePlaylist)

        val activated = viewModel.activateSeasonPlaylist()
        assertEquals("season-77", activated?.id)
        assertTrue(activated?.reverseOrder == true)
        // 倒序后 BV1TEST（原末位）对齐到 index 0
        assertEquals(0, activated?.currentIndex)
        assertEquals("BV1TEST", activated?.currentItem()?.bvid)
        assertEquals("season-77", viewModel.state.value.activePlaylist?.id)
        assertEquals("season-77", queueStore.activePlaylist.value?.id)

        // 模拟跳到相关推荐视频并打开了另一个合集后返回原视频，校准应清掉无关队列
        queueStore.startPlaylist(
            PlaybackPlaylist(
                id = "other-season",
                title = "其他合集",
                sourceType = PlaylistSourceType.AUTHOR_COLLECTION,
                items = listOf(PlaylistItem("BV1OTHER", "其他视频", "其他UP", 88L, "")),
            ),
        )
        advanceUntilIdle()
        viewModel.syncActivePlaylistForCurrentVideo()
        advanceUntilIdle()
        assertNull(queueStore.activePlaylist.value)
        assertNull(viewModel.state.value.activePlaylist)
    }

    @Test
    fun `autoPlayOnOpen and miniPlayerOnExit default false and persist changes cleanly`() = runTest {
        val settingsFlow = MutableStateFlow(SmdafSettings())
        var savedAutoPlay: Boolean? = null
        var savedMiniPlayer: Boolean? = null
        val viewModel = VideoViewModel(
            bvid = DETAIL.bvid,
            loadVideoDetail = { DETAIL },
            loadPlayback = { SOURCE },
            loadFilteredComments = { emptyComments() },
            summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, follow -> follow },
            settingsFlow = settingsFlow,
            saveAutoPlayOnOpen = { enabled ->
                savedAutoPlay = enabled
                settingsFlow.value = settingsFlow.value.copy(autoPlayOnOpen = enabled)
            },
            saveMiniPlayerOnExit = { enabled ->
                savedMiniPlayer = enabled
                settingsFlow.value = settingsFlow.value.copy(miniPlayerOnExit = enabled)
            },
        )
        advanceUntilIdle()

        assertFalse(viewModel.state.value.autoPlayOnOpen)
        assertFalse(viewModel.state.value.miniPlayerOnExit)
        assertFalse(shouldKeepMiniPlayerOnExit(miniPlayerEnabled = false, isActivelyPlaying = true))
        assertFalse(shouldKeepMiniPlayerOnExit(miniPlayerEnabled = true, isActivelyPlaying = false))
        assertTrue(shouldKeepMiniPlayerOnExit(miniPlayerEnabled = true, isActivelyPlaying = true))

        viewModel.setAutoPlayOnOpen(true)
        viewModel.setMiniPlayerOnExit(true)
        advanceUntilIdle()

        assertEquals(true, savedAutoPlay)
        assertEquals(true, savedMiniPlayer)
        assertTrue(viewModel.state.value.autoPlayOnOpen)
        assertTrue(viewModel.state.value.miniPlayerOnExit)
    }

    @Test
    fun `progressive recommendations emit preliminary batch immediately before enriched batch arrives`() = runTest {
        val enrichGate = CompletableDeferred<Unit>()
        val fastBatch = RecommendationBatch(
            seedBvid = "BV1TEST",
            items = listOf(
                RecommendedVideo(
                    candidate = RecommendationCandidate(
                        bvid = "BV1FAST",
                        title = "快速首屏推荐",
                        creatorName = "UP1",
                        creatorId = 11L,
                    ),
                    totalScore = 80f,
                    qualityScore = 80f,
                    affinityScore = 80f,
                    badges = emptyList(),
                    bucket = RecommendationBucket.DISCOVERY,
                ),
            ),
        )
        val fullBatch = RecommendationBatch(
            seedBvid = "BV1TEST",
            items = fastBatch.items + RecommendedVideo(
                candidate = RecommendationCandidate(
                    bvid = "BV1ENRICH",
                    title = "二阶段增强推荐",
                    creatorName = "UP2",
                    creatorId = 22L,
                ),
                totalScore = 90f,
                qualityScore = 90f,
                affinityScore = 90f,
                badges = emptyList(),
                bucket = RecommendationBucket.DISCOVERY,
            ),
        )
        val viewModel = VideoViewModel(
            bvid = "BV1TEST",
            loadVideoDetail = { DETAIL },
            loadPlayback = { SOURCE },
            loadFilteredComments = { emptyComments() },
            summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, f -> f },
            loadRecommendationsProgressive = { _, _, onPreliminary ->
                onPreliminary(fastBatch)
                enrichGate.await()
                fullBatch
            },
        )
        runCurrent()

        // 一阶段已立即结束 loading 并上屏，无需等待二阶段长尾召回
        assertFalse(viewModel.state.value.recommendationsLoading)
        assertEquals(listOf("BV1FAST"), viewModel.state.value.recommendations?.items?.map { it.candidate.bvid })

        enrichGate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("BV1FAST", "BV1ENRICH"), viewModel.state.value.recommendations?.items?.map { it.candidate.bvid })
    }

    @Test
    fun `session trail playlist includes only videos that actually started playback`() {
        val store = PlaybackQueueStore()
        val a = PlaylistItem("BV1A", "视频A", "UP1", 1L, "https://a.jpg")
        val b = PlaylistItem("BV1B", "视频B", "UP2", 2L, "https://b.jpg")
        val c = PlaylistItem("BV1C", "", "", 0L, "https://c.jpg")
        val d = PlaylistItem("BV1D", "视频D", "UP4", 4L, "https://d.jpg")

        // 单纯依次进入 A -> B -> C 但从未播放，均不应放入本次播放列表
        store.recordVideoOpen(a, fromVideo = false)
        store.recordVideoOpen(b, fromVideo = true)
        store.recordVideoOpen(c, fromVideo = true)
        assertNull(store.activePlaylist.value)

        // 仅实际播放 A：单视频暂不展示本次播放列表
        store.recordVideoPlayed(a)
        assertNull(store.activePlaylist.value)

        // 详情先补全 C 元数据后起播 C：仅包含实际播放过的 [A, C]，未播放的 B 不会被纳入
        store.updateItemMetadata(c.copy(title = "视频C完整标题", creatorName = "UP3", durationText = "03:20"))
        store.recordVideoPlayed(PlaylistItem("BV1C", "", "", 0L, ""))
        val afterC = checkNotNull(store.activePlaylist.value)
        assertEquals(PlaylistSourceType.SESSION_TRAIL, afterC.sourceType)
        assertEquals(listOf("BV1A", "BV1C"), afterC.orderedItems().map { it.bvid })
        assertEquals("BV1C", afterC.currentItem()?.bvid)
        assertEquals("视频C完整标题", afterC.currentItem()?.title)
        assertEquals("03:20", afterC.currentItem()?.durationText)

        // 继续跳进 D 但不播放：当前页不展示无关列表且不纳入 D，退回 C 或 A 时完整恢复 [A, C]
        store.recordVideoOpen(d, fromVideo = true)
        assertNull(store.activePlaylist.value)
        store.syncStandaloneOpen("BV1C")
        val backOnC = checkNotNull(store.activePlaylist.value)
        assertEquals(listOf("BV1A", "BV1C"), backOnC.orderedItems().map { it.bvid })
        assertEquals("BV1C", backOnC.currentItem()?.bvid)

        store.syncStandaloneOpen("BV1A")
        val backOnA = checkNotNull(store.activePlaylist.value)
        assertEquals(listOf("BV1A", "BV1C"), backOnA.orderedItems().map { it.bvid })
        assertEquals("BV1A", backOnA.currentItem()?.bvid)
    }

    @Test
    fun `starting a collection without playback does not pollute session trail`() {
        val store = PlaybackQueueStore()
        val ep1 = PlaylistItem("BV1EP1", "第一集", "UP", 1L, "")
        val ep2 = PlaylistItem("BV1EP2", "第二集", "UP", 1L, "")
        val outside = PlaylistItem("BV1OUT", "外部视频", "UP2", 2L, "")
        val collection = PlaybackPlaylist(
            id = "col-1",
            title = "测试合集",
            sourceType = PlaylistSourceType.AUTHOR_COLLECTION,
            items = listOf(ep1, ep2),
            reverseOrder = false,
        )

        store.startPlaylist(collection, startIndex = 0)
        store.recordVideoOpen(outside, fromVideo = true)
        store.recordVideoPlayed(outside)
        // ep1 未实际播放，因此会话链仅含 outside（1 项），不会生成包含 ep1 的本次播放列表
        assertNull(store.activePlaylist.value)
    }

    @Test
    fun `player volume and volume equalizer settings sync and persist cleanly`() = runTest {
        val settingsFlow = MutableStateFlow(SmdafSettings())
        val viewModel = VideoViewModel(
            bvid = DETAIL.bvid,
            loadVideoDetail = { DETAIL },
            loadPlayback = { SOURCE },
            loadFilteredComments = { emptyComments() },
            summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, follow -> follow },
            settingsFlow = settingsFlow,
            savePlayerVolume = { v -> settingsFlow.value = settingsFlow.value.copy(playerVolume = v) },
            saveVolumeEqualizerEnabled = { e -> settingsFlow.value = settingsFlow.value.copy(volumeEqualizerEnabled = e) },
        )
        advanceUntilIdle()
        assertEquals(1f, viewModel.state.value.playerVolume, 0.001f)
        assertFalse(viewModel.state.value.volumeEqualizerEnabled)

        viewModel.setPlayerVolume(0.45f)
        viewModel.setVolumeEqualizerEnabled(true)
        advanceUntilIdle()
        assertEquals(0.45f, viewModel.state.value.playerVolume, 0.001f)
        assertTrue(viewModel.state.value.volumeEqualizerEnabled)
        assertEquals(0.45f, settingsFlow.value.playerVolume, 0.001f)
        assertTrue(settingsFlow.value.volumeEqualizerEnabled)
    }

    private fun viewModel(
        loadDetail: suspend (String) -> VideoDetail = { DETAIL },
        loadPlayback: suspend (VideoDetail) -> PlaybackSource = { SOURCE },
        loadComments: suspend (VideoDetail) -> CommentFilterResult,
        summarize: suspend (VideoDetail) -> CommentSummary = {
            CommentSummary("摘要", 1, "fake")
        },
    ) = VideoViewModel(
        bvid = DETAIL.bvid,
        loadVideoDetail = loadDetail,
        loadPlayback = loadPlayback,
        loadFilteredComments = loadComments,
        summarizeDiscussion = summarize,
    )

    private fun emptyComments() = CommentFilterResult(emptyList(), emptyList())

    private fun comment(id: Long) = DiscussionComment(
        id = id,
        author = "用户",
        text = "包含具体问题的评论",
        likeCount = 1,
        createdAtEpochSeconds = 0,
    )

    private companion object {
        val DETAIL = VideoDetail(
            bvid = "BV1TEST",
            aid = 1,
            cid = 2,
            title = "测试视频",
            description = "",
            creatorName = "作者",
            creatorId = 3,
            creatorAvatar = "",
            publishedAtEpochSeconds = 0,
            durationSeconds = 60,
            coverUrl = "",
        )

        val SOURCE = PlaybackSource.Progressive(
            parts = listOf(PlaybackPart(listOf("https://video.invalid/stream.m4s"), 60_000)),
            qualityLabel = "720p",
        )
    }
}
