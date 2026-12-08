package com.smdaf.app.feature.video

import com.smdaf.app.data.bilibili.LoginRequiredException
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackPart
import com.smdaf.app.data.playlist.EnqueueNextResult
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
            saveSingleLoop = { enabled ->
                settings.value = settings.value.copy(
                    playerSingleLoop = enabled,
                    playerListLoop = if (enabled) false else settings.value.playerListLoop,
                )
            },
            saveListLoop = { enabled ->
                settings.value = settings.value.copy(
                    playerListLoop = enabled,
                    playerSingleLoop = if (enabled) false else settings.value.playerSingleLoop,
                )
            },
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
        assertFalse(viewModel.state.value.playerListLoop)
        // 视频右上角设置的画面比例仅在本视频内生效，不覆盖全局默认设置
        assertEquals(PlayerAspectMode.FILL, viewModel.state.value.playerAspectMode)
        assertTrue(viewModel.state.value.backgroundPlayback)
        assertTrue(settings.value.playerSingleLoop)
        assertEquals(PlayerAspectMode.FIT, settings.value.playerAspectMode)
        assertTrue(settings.value.backgroundPlayback)

        // 其他全局设置变化时保留本视频的局部画面比例覆盖；仅当全局画面比例本身变更时再同步
        viewModel.setListLoop(true)
        advanceUntilIdle()
        assertFalse(viewModel.state.value.playerSingleLoop)
        assertTrue(viewModel.state.value.playerListLoop)
        assertTrue(settings.value.playerListLoop)
        assertFalse(settings.value.playerSingleLoop)
        assertEquals(PlayerAspectMode.FILL, viewModel.state.value.playerAspectMode)

        settings.value = settings.value.copy(playerAspectMode = PlayerAspectMode.STRETCH)
        advanceUntilIdle()
        assertEquals(PlayerAspectMode.STRETCH, viewModel.state.value.playerAspectMode)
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

        // 完全退出视频播放清空整个播放队列
        store.clear()
        assertNull(store.activePlaylist.value)
        assertNull(store.activeNativeCollection.value)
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
    fun `activateSeasonPlaylist applies chosen order and separates native collection from jump queue`() = runTest {
        val queueStore = PlaybackQueueStore()
        val seasonDetail = DETAIL.copy(
            ugcSeason = VideoSeasonInfo(
                seasonId = 77L,
                mid = 3L,
                title = "系列合集",
                episodes = listOf(
                    PlaylistItem("BV1TEST", "测试视频", "作者", 3L, "", publishedAtEpochSeconds = 200L),
                    PlaylistItem("BV1EP1", "第一集", "作者", 3L, "", publishedAtEpochSeconds = 100L),
                    PlaylistItem("BV1EP3", "第三集", "作者", 3L, "", publishedAtEpochSeconds = 300L),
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
            activeNativeCollectionFlow = queueStore.activeNativeCollection,
            startPlaylistAction = { playlist, startIndex ->
                queueStore.startPlaylist(playlist, startIndex = startIndex)
            },
        )
        advanceUntilIdle()
        assertNull(viewModel.state.value.activePlaylist)

        // 原生合集按发布时间规整后默认倒序：EP3 -> TEST -> EP1
        val resolvedDesc = checkNotNull(viewModel.resolveNativeCollection())
        assertEquals(listOf("BV1EP3", "BV1TEST", "BV1EP1"), resolvedDesc.orderedItems().map { it.bvid })

        // 按正序激活顺序播放：EP1 -> TEST -> EP3，且锚定当前 BV1TEST
        val activatedAsc = checkNotNull(viewModel.activateSeasonPlaylist(reverseOrder = false))
        assertEquals("season-77", activatedAsc.id)
        assertFalse(activatedAsc.reverseOrder)
        assertEquals(listOf("BV1EP1", "BV1TEST", "BV1EP3"), activatedAsc.orderedItems().map { it.bvid })
        assertEquals(1, activatedAsc.currentIndex)
        assertEquals("BV1TEST", activatedAsc.currentItem()?.bvid)
        assertEquals("season-77", queueStore.activePlaylist.value?.id)
        assertEquals("season-77", queueStore.activeNativeCollection.value?.id)

        // 普通跳转至外部视频并起播：合集队列顺序不破坏，外部视频插入当前项之后，原生合集保持纯净
        val jumped = PlaylistItem("BV1JUMP", "跳转视频", "其他UP", 88L, "")
        queueStore.recordVideoOpen(jumped, fromVideo = true, fromBvid = "BV1TEST")
        queueStore.recordVideoPlayed(jumped)
        advanceUntilIdle()
        assertEquals(
            listOf("BV1EP1", "BV1TEST", "BV1JUMP", "BV1EP3"),
            queueStore.activePlaylist.value?.orderedItems()?.map { it.bvid },
        )
        assertEquals("BV1JUMP", queueStore.activePlaylist.value?.currentItem()?.bvid)
        assertEquals(
            listOf("BV1EP1", "BV1TEST", "BV1EP3"),
            queueStore.activeNativeCollection.value?.orderedItems()?.map { it.bvid },
        )

        // 进入新的合集播放顺序：直接刷新播放队列
        val otherCollection = PlaybackPlaylist(
            id = "other-season",
            title = "其他合集",
            sourceType = PlaylistSourceType.AUTHOR_COLLECTION,
            items = listOf(
                PlaylistItem("BV1O1", "新合集1", "其他UP", 88L, ""),
                PlaylistItem("BV1O2", "新合集2", "其他UP", 88L, ""),
            ),
            reverseOrder = false,
        )
        queueStore.startPlaylist(otherCollection, startIndex = 0)
        advanceUntilIdle()
        assertEquals("other-season", queueStore.activePlaylist.value?.id)
        assertEquals(listOf("BV1O1", "BV1O2"), queueStore.activePlaylist.value?.orderedItems()?.map { it.bvid })
    }

    @Test
    fun `autoPlayOnOpen miniPlayerOnExit and keepMiniPlayerOnNewVideo default true and persist changes cleanly`() = runTest {
        val settingsFlow = MutableStateFlow(SmdafSettings())
        var savedAutoPlay: Boolean? = null
        var savedMiniPlayer: Boolean? = null
        var savedKeepMiniOnNewVideo: Boolean? = null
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
            saveKeepMiniPlayerOnNewVideo = { enabled ->
                savedKeepMiniOnNewVideo = enabled
                settingsFlow.value = settingsFlow.value.copy(keepMiniPlayerOnNewVideo = enabled)
            },
        )
        advanceUntilIdle()

        assertTrue(viewModel.state.value.autoPlayOnOpen)
        assertTrue(viewModel.state.value.miniPlayerOnExit)
        assertTrue(viewModel.state.value.keepMiniPlayerOnNewVideo)
        assertFalse(shouldKeepMiniPlayerOnExit(miniPlayerEnabled = false, isActivelyPlaying = true))
        assertFalse(shouldKeepMiniPlayerOnExit(miniPlayerEnabled = true, isActivelyPlaying = false))
        assertTrue(shouldKeepMiniPlayerOnExit(miniPlayerEnabled = true, isActivelyPlaying = true))

        viewModel.setAutoPlayOnOpen(false)
        viewModel.setMiniPlayerOnExit(false)
        viewModel.setKeepMiniPlayerOnNewVideo(false)
        advanceUntilIdle()

        assertEquals(false, savedAutoPlay)
        assertEquals(false, savedMiniPlayer)
        assertEquals(false, savedKeepMiniOnNewVideo)
        assertFalse(viewModel.state.value.autoPlayOnOpen)
        assertFalse(viewModel.state.value.miniPlayerOnExit)
        assertFalse(viewModel.state.value.keepMiniPlayerOnNewVideo)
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
    fun `jump queue tracks only played videos and updates order cleanly when backing to parent`() {
        val store = PlaybackQueueStore()
        val a = PlaylistItem("BV1A", "视频A", "UP1", 1L, "https://a.jpg")
        val b = PlaylistItem("BV1B", "视频B", "UP2", 2L, "https://b.jpg")
        val c = PlaylistItem("BV1C", "", "", 0L, "https://c.jpg")
        val d = PlaylistItem("BV1D", "视频D", "UP4", 4L, "https://d.jpg")

        // 单纯依次进入 A -> B -> C 但从未播放，均不应放入播放队列
        store.recordVideoOpen(a, fromVideo = false)
        store.recordVideoOpen(b, fromVideo = true, fromBvid = "BV1A")
        store.recordVideoOpen(c, fromVideo = true, fromBvid = "BV1B")
        assertNull(store.activePlaylist.value)

        // 实际播放 A：单视频即纳入播放队列
        store.recordVideoPlayed(a)
        assertEquals(listOf("BV1A"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })

        // 跳过 B 直接起播 C：仅包含实际播放过的 [A, C]
        store.updateItemMetadata(c.copy(title = "视频C完整标题", creatorName = "UP3", durationText = "03:20"))
        store.recordVideoPlayed(PlaylistItem("BV1C", "", "", 0L, ""))
        val afterC = checkNotNull(store.activePlaylist.value)
        assertEquals(PlaylistSourceType.SESSION_TRAIL, afterC.sourceType)
        assertEquals(listOf("BV1A", "BV1C"), afterC.orderedItems().map { it.bvid })
        assertEquals("BV1C", afterC.currentItem()?.bvid)
        assertEquals("视频C完整标题", afterC.currentItem()?.title)
        assertEquals("03:20", afterC.currentItem()?.durationText)

        // 从 C 退回未播放过的上级 B 并起播 B：B 插入到 A 与 C 之间，列表顺序更新为 [A, B(▶), C]
        store.syncVideoStack(videoStackBvids = listOf("BV1A", "BV1B"), pinnedMiniBvid = null)
        assertEquals("BV1A", store.activePlaylist.value?.currentItem()?.bvid)
        store.recordVideoPlayed(b)
        assertEquals(listOf("BV1A", "BV1B", "BV1C"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })
        assertEquals("BV1B", store.activePlaylist.value?.currentItem()?.bvid)

        // 再从 B 跳转并起播 D：D 插入当前项 B 之后，列表顺序更新为 [A, B, D(▶), C]
        store.recordVideoOpen(d, fromVideo = true, fromBvid = "BV1B")
        store.recordVideoPlayed(d)
        assertEquals(listOf("BV1A", "BV1B", "BV1D", "BV1C"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })
        assertEquals("BV1D", store.activePlaylist.value?.currentItem()?.bvid)

        // 退回上级 A：当前指针更新至 A，原队列完整可回切
        store.syncVideoStack(videoStackBvids = listOf("BV1A"), pinnedMiniBvid = null)
        assertEquals("BV1A", store.activePlaylist.value?.currentItem()?.bvid)
    }

    @Test
    fun `mini player exit preserves queue until outer video actually plays and enqueueNext inserts after current`() {
        val store = PlaybackQueueStore()
        val e1 = PlaylistItem("BV1E1", "合集1", "UP", 1L, "")
        val e2 = PlaylistItem("BV1E2", "合集2", "UP", 1L, "")
        val e3 = PlaylistItem("BV1E3", "合集3", "UP", 1L, "")
        val nextUp = PlaylistItem("BV1NEXT", "下一个播放", "UP2", 2L, "")
        val outer = PlaylistItem("BV1OUT", "外层新视频", "UP3", 3L, "")
        val collection = PlaybackPlaylist(
            id = "col-1",
            title = "测试合集",
            sourceType = PlaylistSourceType.AUTHOR_COLLECTION,
            items = listOf(e1, e2, e3),
            reverseOrder = false,
        )

        store.startPlaylist(collection, startIndex = 0)
        // 「下一个播放」将视频插入当前项下一位，不改变当前播放指针
        assertEquals(EnqueueNextResult.ADDED, store.enqueueNext(nextUp))
        assertEquals(EnqueueNextResult.ALREADY_CURRENT, store.enqueueNext(e1))
        assertEquals(listOf("BV1E1", "BV1NEXT", "BV1E2", "BV1E3"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })
        assertEquals("BV1E1", store.activePlaylist.value?.currentItem()?.bvid)

        // 已有项再次点「下一个播放」会移至当前项的下一位
        assertEquals(EnqueueNextResult.ADDED, store.enqueueNext(e3))
        assertEquals(listOf("BV1E1", "BV1E3", "BV1NEXT", "BV1E2"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })

        // 保持小窗退出后从外层进入新视频但未实际播放：小窗自动续播与返回小窗均保持原队列
        store.recordVideoOpen(outer, fromVideo = false, activeMiniBvid = "BV1E1")
        store.syncVideoStack(videoStackBvids = listOf("BV1OUT"), pinnedMiniBvid = "BV1E1")
        // 小窗自动播完切到 E3 时不误触发外层刷新
        store.recordVideoPlayed(e3)
        assertEquals(listOf("BV1E1", "BV1E3", "BV1NEXT", "BV1E2"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })
        assertEquals("BV1E3", store.activePlaylist.value?.currentItem()?.bvid)

        // 未播放外层视频而回到小窗：原队列保持不变
        store.onReturnToMiniPlayer("BV1E3")
        assertEquals(listOf("BV1E1", "BV1E3", "BV1NEXT", "BV1E2"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })

        // 从外层进入新视频并实际播放：刷新整个播放队列
        store.recordVideoOpen(outer, fromVideo = false, activeMiniBvid = "BV1E3")
        store.recordVideoPlayed(outer)
        assertEquals(listOf("BV1OUT"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })
        assertEquals(PlaylistSourceType.SESSION_TRAIL, store.activePlaylist.value?.sourceType)
        assertNull(store.activeNativeCollection.value)

        // 空队列时先从卡片点「下一个播放」，随后起播视频 A：队列为 [A(▶), nextUp]
        store.clear()
        assertEquals(EnqueueNextResult.ADDED, store.enqueueNext(nextUp))
        store.recordVideoPlayed(e1)
        assertEquals(listOf("BV1E1", "BV1NEXT"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })
        assertEquals("BV1E1", store.activePlaylist.value?.currentItem()?.bvid)
    }

    @Test
    fun `playback queue drag reorder updates order and current pointer without altering native collection`() {
        val store = PlaybackQueueStore()
        val e1 = PlaylistItem("BV1E1", "第1集", "UP", 1L, "")
        val e2 = PlaylistItem("BV1E2", "第2集", "UP", 1L, "")
        val e3 = PlaylistItem("BV1E3", "第3集", "UP", 1L, "")
        val e4 = PlaylistItem("BV1E4", "第4集", "UP", 1L, "")
        // 倒序合集：展示顺序为 [E4, E3(▶), E2, E1]
        val reverseCollection = PlaybackPlaylist(
            id = "col-rev",
            title = "倒序合集",
            sourceType = PlaylistSourceType.AUTHOR_COLLECTION,
            items = listOf(e1, e2, e3, e4),
            reverseOrder = true,
        )

        store.startPlaylist(reverseCollection, startIndex = 1)
        assertEquals(listOf("BV1E4", "BV1E3", "BV1E2", "BV1E1"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })
        assertEquals("BV1E3", store.activePlaylist.value?.currentItem()?.bvid)

        // 将末尾 E1 拖到最前（3 -> 0）：顺序变为 [E1, E4, E3(▶), E2]，当前项仍指向 E3（index=2）
        store.moveItem(3, 0)
        assertEquals(listOf("BV1E1", "BV1E4", "BV1E3", "BV1E2"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })
        assertEquals(2, store.activePlaylist.value?.currentIndex)
        assertEquals("BV1E3", store.activePlaylist.value?.currentItem()?.bvid)

        // 将当前播放项 E3 拖到首位（2 -> 0）：顺序变为 [E3(▶), E1, E4, E2]，下一首连播变为 E1
        store.moveItem(2, 0)
        assertEquals(listOf("BV1E3", "BV1E1", "BV1E4", "BV1E2"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })
        assertEquals(0, store.activePlaylist.value?.currentIndex)
        assertEquals("BV1E1", store.advanceNext()?.bvid)

        // 越界拖动安全忽略，且 B 站原生合集顺序不受队列自定义排序影响
        store.moveItem(-1, 2)
        store.moveItem(0, 9)
        assertEquals(listOf("BV1E4", "BV1E3", "BV1E2", "BV1E1"), store.activeNativeCollection.value?.orderedItems()?.map { it.bvid })

        // 唯一键生成器可处理重复 bvid 不冲突
        assertEquals(listOf("BV1A", "BV1B", "BV1A#1"), uniqueQueueKeys(listOf(e1.copy(bvid = "BV1A"), e2.copy(bvid = "BV1B"), e3.copy(bvid = "BV1A"))))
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
        assertTrue(viewModel.state.value.volumeEqualizerEnabled)

        viewModel.setPlayerVolume(0.45f)
        viewModel.setVolumeEqualizerEnabled(false)
        advanceUntilIdle()
        assertEquals(0.45f, viewModel.state.value.playerVolume, 0.001f)
        assertFalse(viewModel.state.value.volumeEqualizerEnabled)
        assertEquals(0.45f, settingsFlow.value.playerVolume, 0.001f)
        assertFalse(settingsFlow.value.volumeEqualizerEnabled)
    }

    @Test
    fun `queue removeItemAt deletes non-current current and last items while preserving native collection`() {
        val store = PlaybackQueueStore()
        val e1 = PlaylistItem("BV1E1", "第1集", "UP", 1L, "https://1.jpg", publishedAtEpochSeconds = 100L)
        val e2 = PlaylistItem("BV1E2", "第2集", "UP", 1L, "https://2.jpg", publishedAtEpochSeconds = 200L)
        val e3 = PlaylistItem("BV1E3", "第3集", "UP", 1L, "https://3.jpg", publishedAtEpochSeconds = 300L)
        val e4 = PlaylistItem("BV1E4", "第4集", "UP", 1L, "https://4.jpg", publishedAtEpochSeconds = 400L)
        val season = PlaybackPlaylist(
            id = "season-99",
            title = "测试合集",
            sourceType = PlaylistSourceType.AUTHOR_COLLECTION,
            items = listOf(e1, e2, e3, e4),
            currentIndex = 1, // reverseOrder=true -> ordered=[E4, E3, E2, E1], current=E3
            reverseOrder = true,
        )
        store.startPlaylist(season, startIndex = 1)
        assertEquals(listOf("BV1E4", "BV1E3", "BV1E2", "BV1E1"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })

        // 1. 删除当前播放项之前的条目 E4 -> 当前项仍指向 E3，索引前移至 0
        val r1 = store.removeItemAt(0)!!
        assertEquals("BV1E4", r1.removedItem.bvid)
        assertFalse(r1.removedCurrent)
        assertEquals("BV1E3", r1.replacementCurrent?.bvid)
        assertEquals(listOf("BV1E3", "BV1E2", "BV1E1"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })
        assertEquals(0, store.activePlaylist.value?.currentIndex)

        // 2. 删除当前播放项之后的条目 E1 -> 当前项仍为 E3，索引不变
        val r2 = store.removeItemAt(2)!!
        assertEquals("BV1E1", r2.removedItem.bvid)
        assertFalse(r2.removedCurrent)
        assertEquals("BV1E3", store.activePlaylist.value?.currentItem()?.bvid)
        assertEquals(listOf("BV1E3", "BV1E2"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })

        // 3. 删除当前播放项 E3 -> 指针自动衔接下一项 E2
        val r3 = store.removeItemAt(0)!!
        assertEquals("BV1E3", r3.removedItem.bvid)
        assertTrue(r3.removedCurrent)
        assertEquals("BV1E2", r3.replacementCurrent?.bvid)
        assertEquals(listOf("BV1E2"), store.activePlaylist.value?.orderedItems()?.map { it.bvid })
        assertEquals(0, store.activePlaylist.value?.currentIndex)

        // 4. 越界删除安全返回 null
        assertNull(store.removeItemAt(-1))
        assertNull(store.removeItemAt(5))

        // 5. 删除队列中仅剩的最后一项 E2 -> 队列清空，且不影响 B 站原生合集
        val r4 = store.removeItemAt(0)!!
        assertEquals("BV1E2", r4.removedItem.bvid)
        assertTrue(r4.removedCurrent)
        assertNull(r4.replacementCurrent)
        assertNull(store.activePlaylist.value)
        assertEquals(listOf("BV1E4", "BV1E3", "BV1E2", "BV1E1"), store.activeNativeCollection.value?.orderedItems()?.map { it.bvid })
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
