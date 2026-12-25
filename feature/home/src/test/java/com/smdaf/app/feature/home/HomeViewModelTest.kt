package com.smdaf.app.feature.home

import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.data.feed.CreatorGroup
import com.smdaf.app.data.feed.FollowingState
import com.smdaf.app.data.feed.InMemoryCreatorGroupStore
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.AuthorVideosPage
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.domain.SubscriptionVideo
import com.smdaf.app.testing.MainDispatcherRule
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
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
class HomeViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `logged in account refreshes following feed`() = runTest {
        val feed = MutableStateFlow(FollowingState(videos = listOf(video("BV1A"))))
        var refreshCalls = 0
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = feed,
            refreshFollowing = { refreshCalls += 1 },
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
        )

        advanceUntilIdle()

        assertEquals(1, refreshCalls)
        assertTrue(viewModel.state.value.loggedIn)
        assertEquals("测试用户", viewModel.state.value.accountName)
        assertEquals("BV1A", viewModel.state.value.videos.single().bvid)
        assertFalse(viewModel.state.value.checkingAccount)
    }

    @Test
    fun `anonymous account does not refresh following feed`() = runTest {
        var refreshCalls = 0
        var clearCalls = 0
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = false) },
            followingState = MutableStateFlow(FollowingState()),
            refreshFollowing = { refreshCalls += 1 },
            clearFollowing = { clearCalls += 1 },
            sessionCleared = MutableSharedFlow(),
        )

        advanceUntilIdle()

        assertEquals(0, refreshCalls)
        assertEquals(1, clearCalls)
        assertFalse(viewModel.state.value.loggedIn)
        assertFalse(viewModel.state.value.checkingAccount)
    }

    @Test
    fun `session clear immediately resets home state`() = runTest {
        val sessionCleared = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val feed = MutableStateFlow(
            FollowingState(videos = listOf(video("BV1A"))),
        )
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = sessionCleared,
        )
        advanceUntilIdle()

        sessionCleared.emit(Unit)
        advanceUntilIdle()
        feed.value = FollowingState(videos = listOf(video("BV1STALE")))
        advanceUntilIdle()

        assertFalse(viewModel.state.value.loggedIn)
        assertEquals("", viewModel.state.value.accountName)
        assertTrue(viewModel.state.value.videos.isEmpty())
        assertNull(viewModel.state.value.selectedAuthorKey)
    }

    @Test
    fun `account result finishing after session clear cannot restore login`() = runTest {
        val sessionCleared = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val account = CompletableDeferred<NavData>()
        val viewModel = HomeViewModel(
            readAccount = { account.await() },
            followingState = MutableStateFlow(FollowingState()),
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = sessionCleared,
        )
        runCurrent()

        sessionCleared.emit(Unit)
        advanceUntilIdle()
        account.complete(NavData(isLogin = true, uname = "旧账号"))
        advanceUntilIdle()

        assertFalse(viewModel.state.value.loggedIn)
        assertEquals("", viewModel.state.value.accountName)
    }

    @Test
    fun `refresh while account check is running does not overlap`() = runTest {
        val account = CompletableDeferred<NavData>()
        var accountCalls = 0
        var refreshCalls = 0
        val viewModel = HomeViewModel(
            readAccount = {
                accountCalls += 1
                account.await()
            },
            followingState = MutableStateFlow(FollowingState()),
            refreshFollowing = { refreshCalls += 1 },
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
        )
        runCurrent()

        viewModel.refresh()
        runCurrent()
        assertEquals(1, accountCalls)

        account.complete(NavData(isLogin = true, uname = "测试用户"))
        advanceUntilIdle()

        assertEquals(1, accountCalls)
        assertEquals(1, refreshCalls)
        assertFalse(viewModel.state.value.refreshing)
    }

    @Test
    fun `cold start shows cached feed before account check and retains it offline`() = runTest {
        val account = CompletableDeferred<NavData>()
        val feed = MutableStateFlow(FollowingState())
        val model = HomeViewModel(
            readAccount = { account.await() },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = { feed.value = FollowingState() },
            sessionCleared = MutableSharedFlow(),
            readCachedAccount = { NavData(isLogin = true, mid = 7, uname = "上次登录") },
            restoreFollowingSnapshot = { mid ->
                assertEquals(7L, mid)
                feed.value = FollowingState(videos = listOf(video("BV1CACHE")))
                true
            },
        )
        runCurrent()
        assertEquals("BV1CACHE", model.state.value.selectedVideos.single().bvid)
        assertFalse(model.state.value.checkingAccount)
        account.completeExceptionally(IOException("offline"))
        advanceUntilIdle()
        assertTrue(model.state.value.loggedIn)
        assertEquals("BV1CACHE", model.state.value.selectedVideos.single().bvid)
    }

    @Test
    fun `failed account refresh keeps existing videos`() = runTest {
        var accountCalls = 0
        val feed = MutableStateFlow(
            FollowingState(videos = listOf(video("BV1KEEP"))),
        )
        val viewModel = HomeViewModel(
            readAccount = {
                accountCalls += 1
                if (accountCalls == 1) NavData(isLogin = true, uname = "测试用户")
                else throw IOException("账号检查失败")
            },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
        )
        advanceUntilIdle()

        viewModel.refresh()
        advanceUntilIdle()

        assertEquals("BV1KEEP", viewModel.state.value.videos.single().bvid)
        assertEquals("账号检查失败", viewModel.state.value.error)
        assertTrue(viewModel.state.value.loggedIn)
        assertFalse(viewModel.state.value.checkingAccount)
    }

    @Test
    fun `failed following refresh keeps existing videos`() = runTest {
        var refreshCalls = 0
        val feed = MutableStateFlow(
            FollowingState(videos = listOf(video("BV1KEEP"))),
        )
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = feed,
            refreshFollowing = {
                refreshCalls += 1
                if (refreshCalls == 2) {
                    feed.value = feed.value.copy(
                        loading = false,
                        error = "关注更新服务不可用",
                    )
                }
            },
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
        )
        advanceUntilIdle()

        viewModel.refresh()
        advanceUntilIdle()

        assertEquals("BV1KEEP", viewModel.state.value.videos.single().bvid)
        assertEquals("关注更新服务不可用", viewModel.state.value.error)
        assertFalse(viewModel.state.value.refreshing)
    }

    @Test
    fun `empty following feed is a logged in empty state`() = runTest {
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = MutableStateFlow(FollowingState()),
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
        )

        advanceUntilIdle()

        assertTrue(viewModel.state.value.loggedIn)
        assertTrue(viewModel.state.value.videos.isEmpty())
        assertTrue(viewModel.state.value.authorSections.isEmpty())
        assertNull(viewModel.state.value.error)
        assertFalse(viewModel.state.value.checkingAccount)
        assertFalse(viewModel.state.value.refreshing)
    }

    @Test
    fun `account check can recover after failure`() = runTest {
        var accountCalls = 0
        val feed = MutableStateFlow(
            FollowingState(videos = listOf(video("BV1RETRY"))),
        )
        val viewModel = HomeViewModel(
            readAccount = {
                accountCalls += 1
                if (accountCalls == 1) throw IOException("账号检查失败")
                NavData(isLogin = true, uname = "测试用户")
            },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
        )
        advanceUntilIdle()
        assertEquals("账号检查失败", viewModel.state.value.error)

        viewModel.refresh()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.loggedIn)
        assertEquals("BV1RETRY", viewModel.state.value.videos.single().bvid)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `prepends all tab before authors ordered by latest publish timestamp and auto selects all`() = runTest {
        val feed = MutableStateFlow(
            FollowingState(
                videos = listOf(
                    video("BV1OLD", creatorId = 10L, creatorName = "作者旧", publishedAt = 100L),
                    video("BV1NEW", creatorId = 20L, creatorName = "作者新", publishedAt = 300L),
                    video("BV1OLD2", creatorId = 10L, creatorName = "作者旧", publishedAt = 200L),
                ),
            ),
        )
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
        )
        advanceUntilIdle()

        val sections = viewModel.state.value.authorSections
        assertEquals(listOf("all", "mid:20", "mid:10"), sections.map { it.sectionKey })
        assertEquals(FollowingTabKind.ALL, sections.first().kind)
        assertEquals("all", viewModel.state.value.selectedAuthorKey)
        assertEquals(listOf("BV1NEW", "BV1OLD2", "BV1OLD"), viewModel.state.value.selectedVideos.map { it.bvid })

        viewModel.selectAuthor("mid:10")
        advanceUntilIdle()
        assertEquals("mid:10", viewModel.state.value.selectedAuthorKey)
        assertEquals(listOf("BV1OLD2", "BV1OLD"), viewModel.state.value.selectedVideos.map { it.bvid })
    }

    @Test
    fun `places custom creator groups in parallel after all tab filters member videos and falls back on delete`() = runTest {
        val groupStore = InMemoryCreatorGroupStore(
            initialGroups = listOf(
                CreatorGroup(id = 1L, name = "科技组", memberMids = listOf(10L, 30L)),
            ),
        )
        var dynamicLoadMoreCalls = 0
        val feed = MutableStateFlow(
            FollowingState(
                videos = listOf(
                    video("BV1A", creatorId = 10L, creatorName = "UP甲", publishedAt = 500L),
                    video("BV1B", creatorId = 20L, creatorName = "UP乙", publishedAt = 400L),
                    video("BV1C", creatorId = 30L, creatorName = "UP丙", publishedAt = 300L),
                ),
                dynamicHasMore = true,
            ),
        )
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
            loadMoreDynamicFeedAction = { dynamicLoadMoreCalls += 1 },
            creatorGroupStore = groupStore,
        )
        advanceUntilIdle()

        val sections = viewModel.state.value.authorSections
        assertEquals(listOf("all", "group:1", "mid:10", "mid:20", "mid:30"), sections.map { it.sectionKey })
        assertEquals(FollowingTabKind.GROUP, sections[1].kind)
        assertEquals(listOf("BV1A", "BV1C"), sections[1].videos.map { it.bvid })

        // 选中自定义分类并触底加载动态流
        viewModel.selectAuthor("group:1")
        viewModel.loadMoreDynamicFeed()
        advanceUntilIdle()
        assertEquals("group:1", viewModel.state.value.selectedAuthorKey)
        assertEquals(1, dynamicLoadMoreCalls)

        // 删除当前选中的分类后回退至「所有」
        viewModel.deleteCreatorGroup(1L)
        advanceUntilIdle()
        assertEquals("all", viewModel.state.value.selectedAuthorKey)
        assertEquals(listOf("all", "mid:10", "mid:20", "mid:30"), viewModel.state.value.authorSections.map { it.sectionKey })
    }

    @Test
    fun `selected author supports pagination and preserves videos on page 2 failure`() = runTest {
        val sessionCleared = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val feed = MutableStateFlow(
            FollowingState(
                videos = listOf(video("BV1NOW", creatorId = 10L, creatorName = "作者甲", publishedAt = 300L)),
            ),
        )
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = sessionCleared,
            loadAuthorVideos = { mid, page, _ ->
                if (page == 1) {
                    AuthorVideosPage(
                        profile = AuthorProfile(mid, "作者甲", "", ""),
                        videos = listOf(searchVideo("BV1OLDER", mid, 200L)),
                        page = 1,
                        totalCount = 4,
                        hasMore = true,
                    )
                } else {
                    throw IOException("更早视频请求失败")
                }
            },
        )
        advanceUntilIdle()

        viewModel.selectAuthor("mid:10")
        advanceUntilIdle()
        val authorSection = viewModel.state.value.authorSections.first { it.sectionKey == "mid:10" }
        assertEquals(listOf("BV1NOW", "BV1OLDER"), authorSection.videos.map { it.bvid })

        viewModel.loadMoreAuthorVideos(10L)
        advanceUntilIdle()
        val failedSection = viewModel.state.value.authorSections.first { it.sectionKey == "mid:10" }
        assertEquals(listOf("BV1NOW", "BV1OLDER"), failedSection.videos.map { it.bvid })
        assertEquals("更早视频请求失败", failedSection.error)

        sessionCleared.emit(Unit)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.authorSections.isEmpty())
    }

    @Test
    fun `filters out current logged in user own videos from following sections`() = runTest {
        val feed = MutableStateFlow(
            FollowingState(
                videos = listOf(
                    video("BV1SELF", creatorId = 999L, creatorName = "我自己", publishedAt = 500L),
                    video("BV1OTHER", creatorId = 10L, creatorName = "关注的UP", publishedAt = 300L),
                ),
            ),
        )
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "我自己", mid = 999L) },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
        )
        advanceUntilIdle()

        assertEquals(listOf("BV1OTHER"), viewModel.state.value.videos.map { it.bvid })
        assertEquals(
            listOf(10L),
            viewModel.state.value.authorSections
                .filter { it.kind == FollowingTabKind.AUTHOR }
                .map { it.mid },
        )
    }

    @Test
    fun `appends dormant followed creators and loads archive when selected`() = runTest {
        val feed = MutableStateFlow(
            FollowingState(
                videos = listOf(
                    video("BV1RECENT", creatorId = 10L, creatorName = "近期UP", publishedAt = 900L),
                ),
                followedCreators = listOf(
                    FollowedCreator(mid = 999L, name = "我自己", avatarUrl = ""),
                    FollowedCreator(mid = 10L, name = "近期UP", avatarUrl = ""),
                    FollowedCreator(mid = 30L, name = "年更UP", avatarUrl = "https://example.invalid/30.jpg"),
                ),
            ),
        )
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "我自己", mid = 999L) },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
            loadAuthorVideos = { mid, _, _ ->
                if (mid == 30L) {
                    AuthorVideosPage(
                        profile = AuthorProfile(mid, "年更UP", "https://example.invalid/30.jpg", ""),
                        videos = listOf(searchVideo("BV1OLDYEAR", mid, 1680000000L)),
                        page = 1,
                        totalCount = 1,
                        hasMore = false,
                    )
                } else {
                    AuthorVideosPage(
                        profile = AuthorProfile(mid, "近期UP", "", ""),
                        videos = listOf(searchVideo("BV1RECENT", mid, 900L)),
                        page = 1,
                        totalCount = 1,
                        hasMore = false,
                    )
                }
            },
        )
        advanceUntilIdle()

        val authorOnly = viewModel.state.value.authorSections.filter { it.kind == FollowingTabKind.AUTHOR }
        assertEquals(listOf(10L, 30L), authorOnly.map { it.mid })
        assertTrue(authorOnly[1].videos.isEmpty())

        viewModel.selectAuthor("mid:30")
        advanceUntilIdle()

        val dormantSection = viewModel.state.value.authorSections.first { it.sectionKey == "mid:30" }
        assertEquals(listOf("BV1OLDYEAR"), dormantSection.videos.map { it.bvid })
        assertEquals(listOf("BV1OLDYEAR"), viewModel.state.value.selectedVideos.map { it.bvid })
    }

    @Test
    fun `exposes account avatar and overlaps refresh when mid is already known`() = runTest {
        val accountGate = CompletableDeferred<NavData>()
        var refreshCalls = 0
        var initDone = false
        val viewModel = HomeViewModel(
            readAccount = {
                if (!initDone) {
                    initDone = true
                    NavData(isLogin = true, uname = "测试用户", mid = 999L, face = "https://example.invalid/face.jpg")
                } else {
                    accountGate.await()
                }
            },
            followingState = MutableStateFlow(FollowingState()),
            refreshFollowing = { refreshCalls += 1 },
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
        )
        advanceUntilIdle()
        assertEquals("https://example.invalid/face.jpg", viewModel.state.value.accountAvatar)
        assertEquals(1, refreshCalls)

        viewModel.refresh()
        runCurrent()
        assertEquals(2, refreshCalls)
        accountGate.complete(NavData(isLogin = true, uname = "测试用户", mid = 999L, face = "https://example.invalid/face.jpg"))
        advanceUntilIdle()
    }

    @Test
    fun `prioritizes frequently watched creators before publish timestamp`() = runTest {
        val feed = MutableStateFlow(
            FollowingState(
                videos = listOf(
                    video("BV1UNWATCHED_NEW", creatorId = 20L, creatorName = "刚更新陌生UP", publishedAt = 900L),
                    video("BV1FREQUENT_OLD", creatorId = 10L, creatorName = "常看UP", publishedAt = 300L),
                    video("BV1FAV_OLDER", creatorId = 30L, creatorName = "喜好主播", publishedAt = 100L),
                ),
            ),
        )
        val affinities = MutableStateFlow(
            HomeViewModel.computeCreatorAffinities(
                history = listOf(
                    LibraryVideo("BV_H1", "历史", "常看UP", 10L, ""),
                    LibraryVideo("BV_H2", "历史2", "常看UP", 10L, ""),
                ),
                favorites = emptyList(),
                likedVideos = emptyList(),
                favoriteCreatorMids = listOf(30L),
            ),
        )
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
            creatorAffinitiesFlow = affinities,
        )
        advanceUntilIdle()

        assertEquals(
            listOf(30L, 10L, 20L),
            viewModel.state.value.authorSections
                .filter { it.kind == FollowingTabKind.AUTHOR }
                .map { it.mid },
        )
        assertTrue(
            "Unselected author avatar opacity should stay crisp without appearing washed out",
            UNSELECTED_AUTHOR_ALPHA in 0.92f..0.98f,
        )
    }

    @Test
    fun `refreshCurrentSection force refreshes selected single author and toggleCreatorFollow syncs state`() = runTest {
        val feed = MutableStateFlow(
            FollowingState(
                followedCreators = listOf(FollowedCreator(mid = 101L, name = "作者甲", avatarUrl = "")),
            ),
        )
        var forceRefreshCalls = 0
        val followHistory = mutableListOf<Pair<Long, Boolean>>()
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
            loadAuthorVideos = { mid, page, _ ->
                AuthorVideosPage(
                    profile = AuthorProfile(mid = mid, name = "作者甲", avatarUrl = "", sign = ""),
                    videos = listOf(searchVideo("BV1INIT$page", creatorId = mid, publishedAt = 100L)),
                    hasMore = true,
                )
            },
            setCreatorFollowing = { mid, follow ->
                followHistory += mid to follow
                follow
            },
            forceRefreshAuthorFirstPage = { mid, _, _ ->
                forceRefreshCalls += 1
                AuthorVideosPage(
                    profile = AuthorProfile(mid = mid, name = "作者甲", avatarUrl = "", sign = ""),
                    videos = listOf(searchVideo("BV1FRESH", creatorId = mid, publishedAt = 500L)),
                    hasMore = false,
                )
            },
        )
        advanceUntilIdle()

        viewModel.selectAuthor("mid:101")
        advanceUntilIdle()
        assertEquals(listOf("BV1INIT1"), viewModel.state.value.selectedVideos.map { it.bvid })

        viewModel.refreshCurrentSection()
        advanceUntilIdle()
        assertEquals(1, forceRefreshCalls)
        assertEquals(listOf("BV1FRESH"), viewModel.state.value.selectedVideos.map { it.bvid })

        viewModel.toggleCreatorFollow(101L)
        advanceUntilIdle()
        assertTrue(101L in viewModel.state.value.unfollowedCreatorMids)

        viewModel.toggleCreatorFollow(101L)
        advanceUntilIdle()
        assertFalse(101L in viewModel.state.value.unfollowedCreatorMids)
        assertEquals(listOf(101L to false, 101L to true), followHistory)
    }

    @Test
    fun `groupAuthorSections deduplicates repeated followed creators so avatar strip keys stay unique`() {
        val sections = HomeViewModel.groupAuthorSections(
            feedVideos = emptyList(),
            followedCreators = listOf(
                FollowedCreator(mid = 201L, name = "作者A", avatarUrl = ""),
                FollowedCreator(mid = 201L, name = "作者A重复", avatarUrl = ""),
                FollowedCreator(mid = 202L, name = "作者B", avatarUrl = ""),
            ),
            extraVideos = emptyMap(),
            cursors = emptyMap(),
        )
        val keys = sections.map { it.sectionKey }
        assertEquals(keys.distinct(), keys)
        assertEquals(listOf("all", "mid:201", "mid:202"), keys)
    }

    private fun video(
        bvid: String,
        creatorId: Long = 1L,
        creatorName: String = "作者",
        publishedAt: Long = 0L,
    ) = SubscriptionVideo(
        bvid = bvid,
        title = "测试视频",
        creatorName = creatorName,
        creatorId = creatorId,
        coverUrl = "",
        publishedAtEpochSeconds = publishedAt,
        durationText = "01:00",
        viewCount = 1_200L,
    )

    private fun searchVideo(
        bvid: String,
        creatorId: Long,
        publishedAt: Long,
    ) = SearchVideo(
        bvid = bvid,
        title = "投稿 $bvid",
        creatorName = "作者甲",
        creatorId = creatorId,
        coverUrl = "",
        durationText = "03:00",
        publishedAtEpochSeconds = publishedAt,
        viewCount = 10L,
    )
}
