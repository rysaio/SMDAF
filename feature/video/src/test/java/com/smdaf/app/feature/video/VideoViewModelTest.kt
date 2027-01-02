package com.smdaf.app.feature.video

import com.smdaf.app.data.bilibili.LoginRequiredException
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackPart
import com.smdaf.app.data.playlist.PlaybackQueueStore
import com.smdaf.app.domain.BilibiliFavoriteFolder
import com.smdaf.app.domain.CommentFilterResult
import com.smdaf.app.domain.CommentPage
import com.smdaf.app.domain.CommentSortMode
import com.smdaf.app.domain.CommentSubRepliesPage
import com.smdaf.app.domain.CommentSummary
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.LocalDiscoverFeedback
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
import com.smdaf.app.domain.VideoInteractionState
import com.smdaf.app.domain.VideoPage
import com.smdaf.app.domain.VideoSeasonInfo
import com.smdaf.app.domain.VideoStaffMember
import com.smdaf.app.domain.VideoTag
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
    fun `missing detail tags can load without delaying playback`() = runTest {
        val tags = CompletableDeferred<List<VideoTag>>()
        val requests = mutableListOf<Boolean>()
        val vm = VideoViewModel(
            bvid = DETAIL.bvid, loadVideoDetail = { DETAIL }, loadPlayback = { SOURCE },
            loadFilteredComments = { emptyComments() }, summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = MutableStateFlow(emptyMap()), loadFollowState = { false }, setFollowing = { _, f -> f },
            loadVideoTags = { _, _ -> tags.await() },
            loadRecommendations = { detail, force ->
                requests += force
                RecommendationBatch(detail.bvid, emptyList())
            },
        )
        runCurrent()
        assertEquals(SOURCE, vm.state.value.playback)
        vm.retryRecommendations()
        tags.complete(listOf(VideoTag(9L, "物理")))
        advanceUntilIdle()
        assertEquals(listOf("物理"), vm.state.value.detail?.tagNames)
        assertEquals(listOf(false), requests)
        assertFalse(vm.state.value.recommendationsLoading)
    }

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
    fun `reopening comments or closing thread refreshes silently without hiding cached content`() = runTest {
        var vmCalls = 0
        var shouldFail = false
        val first = comment(1)
        val second = comment(2)
        val viewModel = viewModel(
            loadComments = {
                vmCalls += 1
                if (shouldFail) throw IOException("网络波动")
                if (vmCalls == 1) CommentFilterResult(listOf(first), emptyList())
                else CommentFilterResult(listOf(first, second), emptyList())
            },
        )
        advanceUntilIdle()

        viewModel.toggleComments()
        advanceUntilIdle()
        assertEquals(1, vmCalls)
        assertEquals(listOf(first), viewModel.state.value.comments)

        // 退出并重进评论区：静默刷新，失败时保留旧数据且不展示错误
        viewModel.toggleComments()
        viewModel.toggleComments()
        advanceUntilIdle()
        assertEquals(2, vmCalls)
        assertEquals(listOf(first, second), viewModel.state.value.comments)
        shouldFail = true
        viewModel.leaveComments()
        viewModel.openComments()
        advanceUntilIdle()
        assertEquals(3, vmCalls)
        assertEquals(listOf(first, second), viewModel.state.value.comments)
        assertNull(viewModel.state.value.commentsError)

        // 静默刷新期间不置 commentsLoading，原有列表保持可见；已翻页时合并首页并保留翻页数据与游标
        var gatedCalls = 0
        val refreshGate = CompletableDeferred<CommentPage>()
        val page2Item = comment(3)
        val gatedVm = VideoViewModel(
            bvid = DETAIL.bvid,
            loadVideoDetail = { DETAIL },
            loadPlayback = { SOURCE },
            loadFilteredComments = { emptyComments() },
            summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, f -> f },
            loadCommentsPage = { _, _, offset, _ ->
                gatedCalls += 1
                when {
                    gatedCalls == 1 -> CommentPage(listOf(first), totalCount = 2, hasMore = true, nextOffset = "c2", nextPage = 2)
                    offset == "c2" -> CommentPage(listOf(page2Item), totalCount = 2, hasMore = false, nextOffset = "", nextPage = 3)
                    else -> refreshGate.await()
                }
            },
        )
        advanceUntilIdle()
        gatedVm.openComments()
        advanceUntilIdle()
        gatedVm.loadMoreComments()
        advanceUntilIdle()
        assertEquals(listOf(first, page2Item), gatedVm.state.value.comments)

        gatedVm.leaveComments()
        gatedVm.openComments()
        runCurrent()
        assertFalse(gatedVm.state.value.commentsLoading)
        assertEquals(listOf(first, page2Item), gatedVm.state.value.comments)
        refreshGate.complete(CommentPage(listOf(first.copy(likeCount = 99L), second), totalCount = 3, hasMore = true, nextOffset = "new-c2", nextPage = 2))
        advanceUntilIdle()
        assertEquals(listOf(1L, 2L, 3L), gatedVm.state.value.comments.map { it.id })
        assertEquals(99L, gatedVm.state.value.comments.first().likeCount)
        assertEquals(3, gatedVm.state.value.commentsTotalCount)
        assertFalse(gatedVm.state.value.commentsHasMore)

        // 从楼内评论返回评论区主界面时也触发一次静默刷新
        var threadBackRefreshes = 0
        val root = DiscussionComment(100L, "楼主", "主评", 10L, 1000L, replyCount = 1)
        val threadVm = VideoViewModel(
            bvid = DETAIL.bvid,
            loadVideoDetail = { DETAIL },
            loadPlayback = { SOURCE },
            loadFilteredComments = { emptyComments() },
            summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, f -> f },
            loadCommentsPage = { _, _, _, _ ->
                threadBackRefreshes += 1
                CommentPage(listOf(root.copy(replyCount = threadBackRefreshes)), totalCount = 1, hasMore = false)
            },
            loadSubRepliesPage = { _, _, _ -> CommentSubRepliesPage(root, emptyList(), 0, false, 1) },
        )
        advanceUntilIdle()
        threadVm.openComments()
        advanceUntilIdle()
        assertEquals(1, threadBackRefreshes)
        threadVm.openCommentThread(root)
        advanceUntilIdle()
        assertEquals(1, threadBackRefreshes)
        threadVm.closeCommentThread()
        advanceUntilIdle()
        assertEquals(2, threadBackRefreshes)
        assertEquals(2, threadVm.state.value.comments.single().replyCount)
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
        val previousDownloads = PlaybackPlaylist(
            "downloads", "本地下载", sourceType = PlaylistSourceType.LOCAL_DOWNLOADS,
            items = listOf(PlaylistItem("BVOTHER", "其他视频", "UP", 1L, "", downloadKey = "BVOTHER:2:720p")),
        )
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
            activePlaylistFlow = MutableStateFlow(previousDownloads),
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
        assertEquals(seasonQueue, viewModel.resolveDisplayedCollection())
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
    fun `activateSeasonPlaylist applies chosen order and ordinary playback replaces it`() = runTest {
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

        val jumped = PlaylistItem("BV1JUMP", "跳转视频", "其他UP", 88L, "")
        queueStore.beginPlayback(jumped)
        queueStore.recordVideoPlayed(jumped)
        advanceUntilIdle()
        assertEquals(listOf(jumped), queueStore.activePlaylist.value?.orderedItems())
        assertEquals("BV1JUMP", queueStore.activePlaylist.value?.currentItem()?.bvid)
        assertNull(queueStore.activeNativeCollection.value)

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

    @Test
    fun `selectPage resolves target cid playback while preserving detail and ugc_season`() = runTest {
        val pages = listOf(
            VideoPage(cid = 1001L, page = 1, part = "第一章", durationSeconds = 120L),
            VideoPage(cid = 1002L, page = 2, part = "第二章", durationSeconds = 240L),
        )
        val multiPageDetail = DETAIL.copy(
            cid = 1001L,
            pages = pages,
            ugcSeason = VideoSeasonInfo(
                seasonId = 99L,
                mid = 3L,
                title = "系列合集",
                episodes = listOf(
                    PlaylistItem(bvid = DETAIL.bvid, title = DETAIL.title, creatorName = DETAIL.creatorName, creatorId = 3L, coverUrl = ""),
                    PlaylistItem(bvid = "BV1NEXT", title = "下一集", creatorName = DETAIL.creatorName, creatorId = 3L, coverUrl = ""),
                ),
            ),
        )
        val sourceP1 = PlaybackSource.Progressive(
            parts = listOf(PlaybackPart(listOf("https://video.invalid/p1.m4s"), 120_000)),
            qualityLabel = "1080P",
        )
        val sourceP2 = PlaybackSource.Progressive(
            parts = listOf(PlaybackPart(listOf("https://video.invalid/p2.m4s"), 240_000)),
            qualityLabel = "1080P",
        )
        val requestedCids = mutableListOf<Long>()
        val vm = VideoViewModel(
            bvid = multiPageDetail.bvid,
            loadVideoDetail = { multiPageDetail },
            loadPlayback = { sourceP1 },
            loadFilteredComments = { emptyComments() },
            summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, follow -> follow },
            loadPlaybackForCid = { _, cid, _ ->
                requestedCids += cid
                if (cid == 1002L) sourceP2 else sourceP1
            },
        )
        advanceUntilIdle()

        assertEquals(1001L, vm.state.value.selectedCid)
        assertEquals(1001L, vm.state.value.playbackCid)
        assertEquals(sourceP1, vm.state.value.playback)
        assertEquals(listOf(1001L), requestedCids)

        vm.selectPage(1002L)
        advanceUntilIdle()

        assertEquals(1002L, vm.state.value.selectedCid)
        assertEquals(1002L, vm.state.value.playbackCid)
        assertEquals(sourceP2, vm.state.value.playback)
        assertFalse(vm.state.value.pageSwitching)
        assertEquals(multiPageDetail, vm.state.value.detail)
        assertEquals("系列合集", vm.resolveNativeCollection()?.title)
        assertEquals(listOf(1001L, 1002L), requestedCids)

        // 外部全屏切回 P1 时同步高亮且清空旧分 P 流引用
        vm.syncExternalCid(1001L)
        assertEquals(1001L, vm.state.value.selectedCid)
        assertEquals(1001L, vm.state.value.playbackCid)
        assertNull(vm.state.value.playback)

        // 自动连播下一 P：仅在非手动切换态且宿主 loadedCid 属于本视频有效分 P 时返回目标 cid
        assertEquals(
            1002L,
            resolveExternalSyncedCid(
                videoBvid = multiPageDetail.bvid,
                snapshotBvid = multiPageDetail.bvid,
                snapshotLoadedCid = 1002L,
                pageSwitching = false,
                pages = pages,
            ),
        )
        assertNull(
            resolveExternalSyncedCid(
                videoBvid = multiPageDetail.bvid,
                snapshotBvid = multiPageDetail.bvid,
                snapshotLoadedCid = 1002L,
                pageSwitching = true,
                pages = pages,
            ),
        )
        assertNull(
            resolveExternalSyncedCid(
                videoBvid = multiPageDetail.bvid,
                snapshotBvid = "BV1OTHER",
                snapshotLoadedCid = 1002L,
                pageSwitching = false,
                pages = pages,
            ),
        )
        assertNull(
            resolveExternalSyncedCid(
                videoBvid = multiPageDetail.bvid,
                snapshotBvid = multiPageDetail.bvid,
                snapshotLoadedCid = 9999L,
                pageSwitching = false,
                pages = pages,
            ),
        )
    }

    @Test
    fun `retryPlayback after failed selectPage retries the selected page cid`() = runTest {
        val pages = listOf(
            VideoPage(cid = 1001L, page = 1, part = "P1", durationSeconds = 120L),
            VideoPage(cid = 1002L, page = 2, part = "P2", durationSeconds = 180L),
        )
        val detail = DETAIL.copy(cid = 1001L, pages = pages)
        val sourceP2 = PlaybackSource.Progressive(
            parts = listOf(PlaybackPart(listOf("https://video.invalid/p2.m4s"), 180_000)),
            qualityLabel = "1080P",
        )
        var p2Attempts = 0
        val vm = VideoViewModel(
            bvid = detail.bvid,
            loadVideoDetail = { detail },
            loadPlayback = { SOURCE },
            loadFilteredComments = { emptyComments() },
            summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, follow -> follow },
            loadPlaybackForCid = { _, cid, _ ->
                if (cid == 1002L) {
                    p2Attempts += 1
                    if (p2Attempts == 1) throw IOException("分集拉流失败")
                    sourceP2
                } else {
                    SOURCE
                }
            },
        )
        advanceUntilIdle()

        vm.selectPage(1002L)
        advanceUntilIdle()
        assertEquals(1002L, vm.state.value.selectedCid)
        assertEquals("分集拉流失败", vm.state.value.playbackError)
        assertFalse(vm.state.value.pageSwitching)

        vm.retryPlayback()
        advanceUntilIdle()
        assertEquals(1002L, vm.state.value.selectedCid)
        assertEquals(1002L, vm.state.value.playbackCid)
        assertEquals(sourceP2, vm.state.value.playback)
        assertNull(vm.state.value.playbackError)
        assertEquals(2, p2Attempts)
    }

    @Test
    fun `collaborative staff loads individual follow states and toggles independently`() = runTest {
        val followMap = MutableStateFlow(mapOf(3L to true, 202L to false))
        val toggledCalls = mutableListOf<Pair<Long, Boolean>>()
        val collabDetail = DETAIL.copy(
            staff = listOf(
                VideoStaffMember(mid = 3L, name = "作者", role = "UP主"),
                VideoStaffMember(mid = 202L, name = "后期君", role = "后期"),
                VideoStaffMember(mid = 303L, name = "配音君", role = "配音"),
            ),
        )
        val vm = VideoViewModel(
            bvid = collabDetail.bvid,
            loadVideoDetail = { collabDetail },
            loadPlayback = { SOURCE },
            loadFilteredComments = { emptyComments() },
            summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = followMap,
            loadFollowState = { mid -> mid == 3L || mid == 303L },
            setFollowing = { mid, follow ->
                toggledCalls += mid to follow
                followMap.value = followMap.value + (mid to follow)
                follow
            },
        )
        advanceUntilIdle()

        assertTrue(vm.state.value.isFollowed)
        assertEquals(true, vm.state.value.staffFollowStates[3L])
        assertEquals(false, vm.state.value.staffFollowStates[202L])
        assertEquals(true, vm.state.value.staffFollowStates[303L])

        vm.toggleFollowFor(202L)
        advanceUntilIdle()
        assertEquals(listOf(202L to true), toggledCalls)
        assertEquals(true, vm.state.value.staffFollowStates[202L])
        assertTrue(vm.state.value.isFollowed)

        vm.toggleFollowFor(3L)
        advanceUntilIdle()
        assertEquals(false, vm.state.value.isFollowed)
        assertEquals(false, vm.state.value.staffFollowStates[3L])
        assertEquals(true, vm.state.value.staffFollowStates[202L])
    }

    @Test
    fun `handles comment pagination sort reactions posting thread and setting toggle`() = runTest {
        val settingsFlow = MutableStateFlow(SmdafSettings(commentsEnabled = true))
        val posted = mutableListOf<Triple<String, Long, Long>>()
        var failLike = false
        val root = DiscussionComment(100L, "楼主", "热门主评", 10L, 1000L, replyCount = 2)
        val sub1 = DiscussionComment(1001L, "甲", "直回", 1L, 1100L, rootId = 100L, parentId = 100L)
        val sub2 = DiscussionComment(1002L, "乙", "回复 @甲 :赞", 2L, 1200L, rootId = 100L, parentId = 1001L)

        val vm = VideoViewModel(
            bvid = DETAIL.bvid, loadVideoDetail = { DETAIL }, loadPlayback = { SOURCE },
            loadFilteredComments = { emptyComments() }, summarizeDiscussion = { CommentSummary("摘要", 1, "fake") },
            followStates = MutableStateFlow(emptyMap()), loadFollowState = { false }, setFollowing = { _, f -> f },
            settingsFlow = settingsFlow,
            loadCommentsPage = { _, sort, offset, _ ->
                when {
                    sort == CommentSortMode.HOT && offset.isBlank() -> CommentPage(listOf(root), 30, true, "c2", 2)
                    sort == CommentSortMode.HOT -> CommentPage(listOf(comment(101L)), 30, false, "", 3)
                    else -> CommentPage(listOf(comment(200L)), 30, false, "", 2)
                }
            },
            loadSubRepliesPage = { _, _, page ->
                if (page == 1) CommentSubRepliesPage(root, listOf(sub1), 2, true, 1)
                else CommentSubRepliesPage(root, listOf(sub2), 2, false, 2)
            },
            likeCommentAction = { _, _, _ -> if (failLike) throw LoginRequiredException("需登录") },
            hateCommentAction = { _, _, _ -> },
            postCommentAction = { _, msg, r, p ->
                posted += Triple(msg, r, p)
                DiscussionComment(9999L, "我", msg, 0L, 3000L, rootId = r, parentId = p)
            },
        )
        advanceUntilIdle()

        vm.openComments(); advanceUntilIdle()
        vm.loadMoreComments(); advanceUntilIdle()
        assertEquals(listOf(100L, 101L), vm.state.value.comments.map { it.id })

        vm.toggleCommentLike(vm.state.value.comments.first()); advanceUntilIdle()
        assertEquals(11L, vm.state.value.comments.first().likeCount)
        failLike = true
        vm.toggleCommentLike(vm.state.value.comments.first()); advanceUntilIdle()
        assertTrue(vm.state.value.comments.first().isLiked && vm.state.value.commentRequiresLogin)

        vm.toggleCommentHate(vm.state.value.comments.first()); advanceUntilIdle()
        assertTrue(vm.state.value.comments.first().isHated && vm.state.value.comments.first().likeCount == 10L)

        vm.openCommentThread(vm.state.value.comments.first()); advanceUntilIdle()
        vm.loadMoreThreadReplies(); advanceUntilIdle()
        assertEquals(listOf(1001L, 1002L), vm.state.value.threadReplies.map { it.id })

        vm.startReplyTo(sub2)
        var cleared = false
        vm.submitComment("赞同") { cleared = true }
        advanceUntilIdle()
        assertTrue(cleared && vm.state.value.threadReplies.any { it.id == 9999L })
        assertEquals(Triple("回复 @乙 :赞同", 100L, 1002L), posted.single())
        assertEquals(3, vm.state.value.comments.first().replyCount)

        // 负 ID 本地占位评论拒绝触发远端交互；关闭设置自动收起楼中楼
        val local = DiscussionComment(-1L, "我", "占位", 0L, 1L)
        vm.startReplyTo(local); vm.openCommentThread(local)
        assertEquals(100L, vm.state.value.activeThreadRoot?.id)
        settingsFlow.value = SmdafSettings(commentsEnabled = false); advanceUntilIdle()
        assertNull(vm.state.value.activeThreadRoot)

        settingsFlow.value = SmdafSettings(commentsEnabled = true)
        vm.switchCommentSort(CommentSortMode.LATEST); advanceUntilIdle()
        assertEquals(listOf(200L), vm.state.value.comments.map { it.id })
    }

    @Test
    fun `buildThreadedCommentNodes groups reply chains chronologically and computes continuous trunk lines`() {
        val rootId = 100L
        val a = DiscussionComment(101L, "A", "直回A", 0L, 10L, rootId = rootId, parentId = rootId)
        val b = DiscussionComment(102L, "B", "直回B", 0L, 20L, rootId = rootId, parentId = rootId)
        val c = DiscussionComment(103L, "C", "回复A-1", 0L, 30L, rootId = rootId, parentId = 101L, dialogId = 103L)
        val d = DiscussionComment(104L, "D", "回复C", 0L, 40L, rootId = rootId, parentId = 103L, dialogId = 103L)
        val e = DiscussionComment(105L, "E", "回复A-2", 0L, 50L, rootId = rootId, parentId = 101L, dialogId = 105L)
        val f = DiscussionComment(106L, "F", "回复B", 0L, 60L, rootId = rootId, parentId = 102L, dialogId = 106L)
        val g = DiscussionComment(107L, "G", "回复D-深度3", 0L, 70L, rootId = rootId, parentId = 104L, dialogId = 103L)
        val h = DiscussionComment(108L, "H", "回复G-超深钳位", 0L, 80L, rootId = rootId, parentId = 107L, dialogId = 103L)
        val i = DiscussionComment(109L, "I", "父评已删但dialog指向C", 0L, 90L, rootId = rootId, parentId = 999L, dialogId = 103L)
        val orphan = DiscussionComment(110L, "O", "孤立回复", 0L, 25L, rootId = rootId, parentId = 888L, dialogId = 888L)

        // 乱序输入，验证：按回复关系聚组，同父回复按时间顺序排列
        val nodes = buildThreadedCommentNodes(rootId, listOf(orphan, h, i, g, f, e, d, c, b, a))
        assertEquals(
            listOf(101L, 103L, 104L, 107L, 108L, 109L, 105L, 102L, 106L, 110L),
            nodes.map { it.comment.id },
        )

        val byId = nodes.associateBy { it.comment.id }
        // A: depth 0，有子回复 C/E 且下方还有 B/O，故 root(-1) 延续，自身 0 号竖线启动
        assertEquals(0, byId[101L]!!.visualDepth)
        assertTrue(byId[101L]!!.parentTrunkContinuesBelow)
        assertTrue(byId[101L]!!.startsChildTrunkBelow)
        assertEquals(emptyList<Int>(), byId[101L]!!.passThroughTrunkLevels)

        // C: depth 1，下方有同级 E（0 号延续）与子回复 D/I（1 号启动），左侧穿过 root(-1)
        assertEquals(1, byId[103L]!!.visualDepth)
        assertTrue(byId[103L]!!.parentTrunkContinuesBelow)
        assertTrue(byId[103L]!!.startsChildTrunkBelow)
        assertEquals(listOf(-1), byId[103L]!!.passThroughTrunkLevels)

        // G(depth 3 -> vd=3) 与 H(depth 4 -> vd=3): 钳位后共享 2 号父竖线，G 不另起 3 号竖线且 2 号竖线延续至 H
        assertEquals(3, byId[107L]!!.depth)
        assertEquals(3, byId[107L]!!.visualDepth)
        assertFalse(byId[107L]!!.startsChildTrunkBelow)
        assertTrue(byId[107L]!!.parentTrunkContinuesBelow)
        assertEquals(4, byId[108L]!!.depth)
        assertEquals(3, byId[108L]!!.visualDepth)
        assertFalse(byId[108L]!!.parentTrunkContinuesBelow)
        assertEquals(listOf(-1, 0, 1), byId[108L]!!.passThroughTrunkLevels)

        // I 通过 dialogId 挂回 C，位于 D 之后（时间 90 > 40），为 C 的最后一个直子，1 号竖线终止
        assertEquals(2, byId[109L]!!.visualDepth)
        assertFalse(byId[109L]!!.parentTrunkContinuesBelow)
        assertEquals(listOf(-1, 0), byId[109L]!!.passThroughTrunkLevels)

        // 末尾孤立回复 O 挂在 root 下，无任何延续竖线
        assertEquals(0, byId[110L]!!.visualDepth)
        assertFalse(byId[110L]!!.parentTrunkContinuesBelow)
        assertFalse(byId[110L]!!.startsChildTrunkBelow)
        assertEquals(emptyList<Int>(), byId[110L]!!.passThroughTrunkLevels)
    }

    @Test
    fun `buildThreadedCommentNodes handles cycles and same-second local placeholders without dropping replies`() {
        val rootId = 500L
        val serverSameSec = DiscussionComment(501L, "甲", "同秒服务器", 0L, 100L, rootId = rootId, parentId = rootId)
        val localPlaceholder = DiscussionComment(-100L, "我", "刚发送", 0L, 100L, rootId = rootId, parentId = rootId)
        val cycleA = DiscussionComment(502L, "环A", "A", 0L, 110L, rootId = rootId, parentId = 503L)
        val cycleB = DiscussionComment(503L, "环B", "B", 0L, 120L, rootId = rootId, parentId = 502L)

        val nodes = buildThreadedCommentNodes(rootId, listOf(localPlaceholder, cycleB, serverSameSec, cycleA))
        assertEquals(listOf(501L, -100L, 502L, 503L), nodes.map { it.comment.id })
        assertEquals(0, nodes[2].depth)
        assertEquals(1, nodes[3].depth)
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

    @Test
    fun `remote video like dislike and favorite sync state handle mutual exclusion and rollback on login errors`() = runTest {
        val likeCalls = mutableListOf<Boolean>()
        val dislikeCalls = mutableListOf<Boolean>()
        val dealCalls = mutableListOf<Pair<List<Long>, List<Long>>>()
        var unfavAllCalls = 0
        var failDislikeWithLogin = false
        val folders = listOf(
            BilibiliFavoriteFolder(id = 1001L, title = "默认收藏夹", mediaCount = 5, isFavorited = false, isDefault = true),
            BilibiliFavoriteFolder(id = 1002L, title = "音乐", mediaCount = 2, isFavorited = false, isDefault = false),
        )

        val vm = VideoViewModel(
            bvid = DETAIL.bvid,
            loadVideoDetail = { DETAIL },
            loadPlayback = { SOURCE },
            loadFilteredComments = { CommentFilterResult(emptyList(), emptyList()) },
            summarizeDiscussion = { CommentSummary("", 0, "") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, f -> f },
            loadVideoRelation = { VideoInteractionState(isLiked = true, isDisliked = false, isFavorited = false) },
            likeVideoRemote = { _, like -> likeCalls += like },
            dislikeVideoRemote = { _, dislike ->
                if (failDislikeWithLogin) throw LoginRequiredException("需要 App 端授权")
                dislikeCalls += dislike
            },
            loadFavoriteFoldersRemote = { folders },
            dealFavoriteRemote = { _, addIds, delIds -> dealCalls += addIds to delIds },
            unfavAllRemote = { unfavAllCalls += 1 },
            createFavoriteFolderRemote = { title -> BilibiliFavoriteFolder(id = 2001L, title = title) },
        )
        advanceUntilIdle()

        // 远端关系拉取后直接回填已点赞状态
        assertTrue(vm.state.value.isLiked)
        assertFalse(vm.state.value.isDisliked)
        assertFalse(vm.state.value.isFavorite)

        // 点踩与点赞互斥：点踩成功自动取消赞
        vm.toggleDislike()
        advanceUntilIdle()
        assertEquals(listOf(true), dislikeCalls)
        assertTrue(vm.state.value.isDisliked)
        assertFalse(vm.state.value.isLiked)

        // 点赞与点踩互斥：再次点赞自动取消踩
        vm.toggleLike()
        advanceUntilIdle()
        assertEquals(listOf(true), likeCalls)
        assertTrue(vm.state.value.isLiked)
        assertFalse(vm.state.value.isDisliked)

        // 点踩遇登录/授权异常时完整回滚状态并提示登录
        failDislikeWithLogin = true
        vm.toggleDislike()
        advanceUntilIdle()
        assertFalse(vm.state.value.isDisliked)
        assertTrue(vm.state.value.isLiked)
        assertTrue(vm.state.value.interactionRequiresLogin)
        assertEquals("需要 App 端授权", vm.state.value.interactionNotice)

        // 一键收藏自动写入默认收藏夹；再点取消收藏走 unfavAll
        vm.toggleFavorite()
        advanceUntilIdle()
        assertTrue(vm.state.value.isFavorite)
        assertEquals(listOf(listOf(1001L) to emptyList<Long>()), dealCalls)

        vm.toggleFavorite()
        advanceUntilIdle()
        assertFalse(vm.state.value.isFavorite)
        assertEquals(1, unfavAllCalls)

        // 加载收藏夹并单独切换指定收藏夹 + 新建远端收藏夹
        vm.loadFavoriteFolders()
        advanceUntilIdle()
        assertEquals(2, vm.state.value.bilibiliFavoriteFolders.size)

        vm.toggleBilibiliFavoriteFolder(vm.state.value.bilibiliFavoriteFolders[1])
        advanceUntilIdle()
        assertTrue(vm.state.value.isFavorite)
        assertEquals(listOf(1002L) to emptyList<Long>(), dealCalls.last())

        vm.createAndSelectCategory("学习资料")
        advanceUntilIdle()
        assertEquals(listOf(2001L) to emptyList<Long>(), dealCalls.last())
        assertTrue(vm.state.value.bilibiliFavoriteFolders.any { it.id == 2001L && it.isFavorited })
    }

    @Test
    fun `favoriteAndLoadFolders ensures default folder once and rolls back on login error`() = runTest {
        val dealCalls = mutableListOf<Pair<List<Long>, List<Long>>>()
        var folderLoadCalls = 0
        var remoteFolders = listOf(
            BilibiliFavoriteFolder(id = 1001L, title = "默认收藏夹", mediaCount = 5, isFavorited = false, isDefault = true),
            BilibiliFavoriteFolder(id = 1002L, title = "音乐", mediaCount = 2, isFavorited = false, isDefault = false),
        )
        var failWithLogin = false

        val vm = VideoViewModel(
            bvid = DETAIL.bvid,
            loadVideoDetail = { DETAIL },
            loadPlayback = { SOURCE },
            loadFilteredComments = { CommentFilterResult(emptyList(), emptyList()) },
            summarizeDiscussion = { CommentSummary("", 0, "") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, f -> f },
            loadFavoriteFoldersRemote = {
                folderLoadCalls += 1
                if (failWithLogin) throw LoginRequiredException("需要登录")
                remoteFolders
            },
            dealFavoriteRemote = { _, addIds, delIds -> dealCalls += addIds to delIds },
        )
        advanceUntilIdle()

        // 未收藏时单次调用：只拉取一次收藏夹并加入默认收藏夹
        vm.favoriteAndLoadFolders()
        advanceUntilIdle()
        assertEquals(1, folderLoadCalls)
        assertEquals(listOf(listOf(1001L) to emptyList<Long>()), dealCalls)
        assertTrue(vm.state.value.isFavorite)
        assertFalse(vm.state.value.favoriteFoldersLoading)
        assertTrue(vm.state.value.bilibiliFavoriteFolders.first { it.isDefault }.isFavorited)
        assertEquals(6, vm.state.value.bilibiliFavoriteFolders.first { it.isDefault }.mediaCount)

        // 已收藏时再次点击：只刷新收藏夹列表，不重复写入
        remoteFolders = listOf(
            BilibiliFavoriteFolder(id = 1001L, title = "默认收藏夹", mediaCount = 6, isFavorited = true, isDefault = true),
            BilibiliFavoriteFolder(id = 1002L, title = "音乐", mediaCount = 2, isFavorited = false, isDefault = false),
        )
        vm.favoriteAndLoadFolders()
        advanceUntilIdle()
        assertEquals(2, folderLoadCalls)
        assertEquals(1, dealCalls.size)
        assertTrue(vm.state.value.isFavorite)

        // 远端已在其他收藏夹收藏时，不重复写入默认收藏夹
        val vmAlreadyRemote = VideoViewModel(
            bvid = DETAIL.bvid,
            loadVideoDetail = { DETAIL },
            loadPlayback = { SOURCE },
            loadFilteredComments = { CommentFilterResult(emptyList(), emptyList()) },
            summarizeDiscussion = { CommentSummary("", 0, "") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, f -> f },
            loadFavoriteFoldersRemote = {
                listOf(
                    BilibiliFavoriteFolder(id = 1001L, title = "默认收藏夹", mediaCount = 5, isFavorited = false, isDefault = true),
                    BilibiliFavoriteFolder(id = 1002L, title = "音乐", mediaCount = 3, isFavorited = true, isDefault = false),
                )
            },
            dealFavoriteRemote = { _, addIds, delIds -> dealCalls += addIds to delIds },
        )
        advanceUntilIdle()
        vmAlreadyRemote.favoriteAndLoadFolders()
        advanceUntilIdle()
        assertEquals(1, dealCalls.size)
        assertTrue(vmAlreadyRemote.state.value.isFavorite)

        // 登录异常时回滚状态并关闭加载态
        failWithLogin = true
        val vmUnauth = VideoViewModel(
            bvid = DETAIL.bvid,
            loadVideoDetail = { DETAIL },
            loadPlayback = { SOURCE },
            loadFilteredComments = { CommentFilterResult(emptyList(), emptyList()) },
            summarizeDiscussion = { CommentSummary("", 0, "") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, f -> f },
            loadFavoriteFoldersRemote = { throw LoginRequiredException("需要登录") },
            dealFavoriteRemote = { _, addIds, delIds -> dealCalls += addIds to delIds },
        )
        advanceUntilIdle()
        vmUnauth.favoriteAndLoadFolders()
        advanceUntilIdle()
        assertFalse(vmUnauth.state.value.isFavorite)
        assertFalse(vmUnauth.state.value.favoriteFoldersLoading)
        assertTrue(vmUnauth.state.value.interactionRequiresLogin)
    }

    @Test
    fun `local recommend feedback loads and toggles between like dislike and none without network`() = runTest {
        val saved = mutableListOf<LocalDiscoverFeedback>()
        val vm = VideoViewModel(
            bvid = DETAIL.bvid,
            loadVideoDetail = { DETAIL },
            loadPlayback = { SOURCE },
            loadFilteredComments = { CommentFilterResult(emptyList(), emptyList()) },
            summarizeDiscussion = { CommentSummary("", 0, "") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, f -> f },
            loadLocalRecommendFeedback = { LocalDiscoverFeedback.LIKE },
            setLocalRecommendFeedback = { _, fb -> saved += fb },
        )
        advanceUntilIdle()
        assertEquals(LocalDiscoverFeedback.LIKE, vm.state.value.localRecommendFeedback)

        vm.toggleLocalRecommendFeedback(LocalDiscoverFeedback.LIKE)
        advanceUntilIdle()
        assertEquals(LocalDiscoverFeedback.NONE, vm.state.value.localRecommendFeedback)

        vm.toggleLocalRecommendFeedback(LocalDiscoverFeedback.DISLIKE)
        advanceUntilIdle()
        assertEquals(LocalDiscoverFeedback.DISLIKE, vm.state.value.localRecommendFeedback)
        assertEquals(listOf(LocalDiscoverFeedback.NONE, LocalDiscoverFeedback.DISLIKE), saved)
    }

    @Test
    fun `downloaded playback loads immediately offline enriches online without changing page or writing history and switches to online page on tap`() = runTest {
        val downloadKey = "BV1TEST:40:1280x720"
        val localDetail = DETAIL.copy(
            cid = 40L,
            title = "离线缓存标题 · P4",
            pages = listOf(VideoPage(cid = 40L, page = 4, part = "P4", durationSeconds = 60)),
        )
        val multiPageOnlineDetail = DETAIL.copy(
            cid = 10L,
            title = "在线补全标题",
            pages = listOf(
                VideoPage(cid = 10L, page = 1, part = "第一P", durationSeconds = 60),
                VideoPage(cid = 20L, page = 2, part = "第二P", durationSeconds = 60),
                VideoPage(cid = 40L, page = 4, part = "第四P", durationSeconds = 60),
            ),
        )
        val localSource = PlaybackSource.Progressive(
            parts = listOf(PlaybackPart(listOf("file:///storage/emulated/0/Download/SMDAF/v.mp4"), 60_000)),
            qualityLabel = "1080P",
        )
        val onlinePage2Source = PlaybackSource.Progressive(
            parts = listOf(PlaybackPart(listOf("https://video.invalid/p2.m4s"), 60_000)),
            qualityLabel = "1080P",
        )
        var resolveCalls = 0
        var cidResolveCalls = 0
        var historyWrites = 0
        var playlistMetadataUpdates = 0

        val offlineVm = VideoViewModel(
            bvid = DETAIL.bvid,
            loadVideoDetail = { throw IOException("无网络") },
            loadPlayback = {
                resolveCalls += 1
                SOURCE
            },
            loadFilteredComments = { CommentFilterResult(emptyList(), emptyList()) },
            summarizeDiscussion = { CommentSummary("", 0, "") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, f -> f },
            recordHistory = { historyWrites += 1 },
            updatePlaylistMetadata = { playlistMetadataUpdates += 1 },
            loadDownloadedPlayback = { localDetail to localSource },
            downloadKey = downloadKey,
        )
        advanceUntilIdle()

        assertFalse(offlineVm.state.value.loading)
        assertNull(offlineVm.state.value.error)
        assertEquals("离线缓存标题 · P4", offlineVm.state.value.detail?.title)
        assertEquals(40L, offlineVm.state.value.selectedCid)
        assertEquals(40L, offlineVm.state.value.playbackCid)
        assertEquals(downloadKey, offlineVm.state.value.downloadKey)
        assertEquals(localSource, offlineVm.state.value.playback)
        assertEquals(0, resolveCalls)
        assertEquals(0, historyWrites)
        assertEquals(0, playlistMetadataUpdates)

        val detailGate = CompletableDeferred<VideoDetail>()
        val onlineVm = VideoViewModel(
            bvid = DETAIL.bvid,
            loadVideoDetail = { detailGate.await() },
            loadPlayback = {
                resolveCalls += 1
                SOURCE
            },
            loadFilteredComments = { CommentFilterResult(emptyList(), emptyList()) },
            summarizeDiscussion = { CommentSummary("", 0, "") },
            followStates = MutableStateFlow(emptyMap()),
            loadFollowState = { false },
            setFollowing = { _, f -> f },
            recordHistory = { historyWrites += 1 },
            updatePlaylistMetadata = { playlistMetadataUpdates += 1 },
            loadPlaybackForCid = { _, cid, _ ->
                cidResolveCalls += 1
                assertEquals(20L, cid)
                onlinePage2Source
            },
            loadDownloadedPlayback = { localDetail to localSource },
            downloadKey = downloadKey,
        )
        runCurrent()

        // 详情尚未返回前，本地第 4 P 已经立即可播
        assertFalse(onlineVm.state.value.loading)
        assertEquals(40L, onlineVm.state.value.selectedCid)
        assertEquals(downloadKey, onlineVm.state.value.downloadKey)
        assertEquals(localSource, onlineVm.state.value.playback)

        // 有网补全在线详情后：保留第 4 P 与本地源，绝不重置到第 1 P、不拉在线流、不写在线历史
        detailGate.complete(multiPageOnlineDetail)
        advanceUntilIdle()

        assertEquals("在线补全标题", onlineVm.state.value.detail?.title)
        assertEquals(3, onlineVm.state.value.detail?.pages?.size)
        assertEquals(40L, onlineVm.state.value.selectedCid)
        assertEquals(40L, onlineVm.state.value.playbackCid)
        assertEquals(downloadKey, onlineVm.state.value.downloadKey)
        assertEquals(localSource, onlineVm.state.value.playback)
        assertEquals(0, resolveCalls)
        assertEquals(0, cidResolveCalls)
        assertEquals(0, historyWrites)
        assertEquals(0, playlistMetadataUpdates)

        // 用户手动点其他分 P（第 2 P）：切到在线流并清空 downloadKey
        onlineVm.selectPage(20L)
        advanceUntilIdle()

        assertEquals(1, cidResolveCalls)
        assertEquals(20L, onlineVm.state.value.selectedCid)
        assertEquals(20L, onlineVm.state.value.playbackCid)
        assertNull(onlineVm.state.value.downloadKey)
        assertEquals(onlinePage2Source, onlineVm.state.value.playback)

        // 再点回本地已下载的第 4 P：复用本地源且恢复 downloadKey，不再发在线拉流请求
        onlineVm.selectPage(40L)
        advanceUntilIdle()

        assertEquals(1, cidResolveCalls)
        assertEquals(40L, onlineVm.state.value.selectedCid)
        assertEquals(downloadKey, onlineVm.state.value.downloadKey)
        assertEquals(localSource, onlineVm.state.value.playback)

        // m1: 本地下载分 P 点击重试（forceRefresh = true）仍重新走本地源，绝不发在线流请求
        onlineVm.retryPlayback()
        advanceUntilIdle()

        assertEquals(0, resolveCalls)
        assertEquals(1, cidResolveCalls)
        assertEquals(downloadKey, onlineVm.state.value.downloadKey)
        assertEquals(localSource, onlineVm.state.value.playback)

        // M1: 外部同步切至在线第 2 P -> downloadKey 清空；若外部以在线态同步回第 4 P（externalDownloadKey = null）不误恢复本地键
        onlineVm.syncExternalCid(20L, externalDownloadKey = null)
        assertEquals(20L, onlineVm.state.value.selectedCid)
        assertNull(onlineVm.state.value.downloadKey)
        onlineVm.syncExternalCid(40L, externalDownloadKey = null)
        assertEquals(40L, onlineVm.state.value.selectedCid)
        assertNull("宿主播放的是在线第 4 P 时不得误把 downloadKey 改回本地键", onlineVm.state.value.downloadKey)
        // 外部明确同步回本地第 4 P 时才保留本地 downloadKey
        onlineVm.syncExternalCid(20L, externalDownloadKey = null)
        onlineVm.syncExternalCid(40L, externalDownloadKey = downloadKey)
        assertEquals(downloadKey, onlineVm.state.value.downloadKey)

        // 其他本地分 P 的 externalDownloadKey 不得劫持当前 VideoViewModel 的分 P 或清空已有流
        onlineVm.retryPlayback()
        advanceUntilIdle()
        onlineVm.syncExternalCid(20L, externalDownloadKey = "BV1MULTI:20:1280x720")
        assertEquals(40L, onlineVm.state.value.selectedCid)
        assertEquals(downloadKey, onlineVm.state.value.downloadKey)
        assertEquals(localSource, onlineVm.state.value.playback)
    }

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
