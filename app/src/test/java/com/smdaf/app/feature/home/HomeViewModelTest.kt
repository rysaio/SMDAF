package com.smdaf.app.feature.home

import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.data.feed.FollowingState
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.AuthorVideosPage
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.PlaylistSourceType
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
    fun `groups videos by author ordered by latest publish timestamp`() = runTest {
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
        assertEquals(listOf(20L, 10L), sections.map { it.mid })
        assertEquals(listOf("BV1NEW"), sections[0].videos.map { it.bvid })
        assertEquals(listOf("BV1OLD2", "BV1OLD"), sections[1].videos.map { it.bvid })
        assertFalse(sections[0].expanded)
        assertFalse(sections[1].expanded)
    }

    @Test
    fun `collapsed preview keeps latest feed video without extra request and expanded author loads all pages`() = runTest {
        val feed = MutableStateFlow(
            FollowingState(
                videos = listOf(
                    video("BV1LATEST", creatorId = 10L, creatorName = "作者甲", publishedAt = 500L),
                ),
            ),
        )
        val requestedPages = mutableListOf<Int>()
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
            loadAuthorVideos = { mid, page, _ ->
                requestedPages += page
                when (page) {
                    1 -> AuthorVideosPage(
                        profile = AuthorProfile(mid, "作者甲", "", ""),
                        videos = listOf(
                            searchVideo("BV1LATEST", mid, 500L),
                            searchVideo("BV1SECOND", mid, 400L),
                            searchVideo("BV1THIRD", mid, 300L),
                        ),
                        page = 1,
                        totalCount = 5,
                        hasMore = true,
                    )
                    2 -> AuthorVideosPage(
                        profile = AuthorProfile(mid, "作者甲", "", ""),
                        videos = listOf(
                            searchVideo("BV1FOURTH", mid, 200L),
                            searchVideo("BV1FIFTH", mid, 100L),
                        ),
                        page = 2,
                        totalCount = 5,
                        hasMore = false,
                    )
                    else -> error("unexpected page $page")
                }
            },
        )
        advanceUntilIdle()

        // 已有最新一条视频时，未展开态不再额外预拉作者投稿页
        viewModel.ensureAuthorPreview(10L)
        advanceUntilIdle()

        val collapsedSection = viewModel.state.value.authorSections.single()
        assertFalse(collapsedSection.expanded)
        assertNull(viewModel.state.value.expandedSectionKey)
        assertEquals(listOf("BV1LATEST"), collapsedSection.videos.map { it.bvid })
        assertTrue(requestedPages.isEmpty())

        // 展开全屏后自动加载第 1 页并支持继续加载更早第 2 页直至全部加载完成
        viewModel.expandAuthor("mid:10")
        advanceUntilIdle()
        val firstPageSection = viewModel.state.value.authorSections.single()
        assertTrue(firstPageSection.expanded)
        assertEquals("mid:10", viewModel.state.value.expandedSectionKey)
        assertEquals(listOf(1), requestedPages)
        assertEquals(listOf("BV1LATEST", "BV1SECOND", "BV1THIRD"), firstPageSection.videos.map { it.bvid })
        assertTrue(firstPageSection.hasMore)

        viewModel.loadMoreAuthorVideos(10L)
        advanceUntilIdle()

        val expandedSection = viewModel.state.value.authorSections.single()
        assertEquals(listOf(1, 2), requestedPages)
        assertEquals(
            listOf("BV1LATEST", "BV1SECOND", "BV1THIRD", "BV1FOURTH", "BV1FIFTH"),
            expandedSection.videos.map { it.bvid },
        )
        assertFalse(expandedSection.hasMore)
    }

    @Test
    fun `expanding author without preview loads page 1 and preserves videos on page 2 failure`() = runTest {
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

        viewModel.toggleAuthorExpanded(10L)
        advanceUntilIdle()
        assertEquals(listOf("BV1NOW", "BV1OLDER"), viewModel.state.value.authorSections.single().videos.map { it.bvid })

        viewModel.loadMoreAuthorVideos(10L)
        advanceUntilIdle()
        val failedSection = viewModel.state.value.authorSections.single()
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
        assertEquals(listOf(10L), viewModel.state.value.authorSections.map { it.mid })
    }

    @Test
    fun `expanding another author collapses previous one and collapse clears fullscreen state`() = runTest {
        val feed = MutableStateFlow(
            FollowingState(
                videos = listOf(
                    video("BV1_A", creatorId = 10L, creatorName = "作者甲", publishedAt = 500L),
                    video("BV1_B", creatorId = 20L, creatorName = "作者乙", publishedAt = 400L),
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

        viewModel.expandAuthor("mid:10")
        assertEquals("mid:10", viewModel.state.value.expandedSectionKey)
        assertTrue(viewModel.state.value.authorSections.first { it.mid == 10L }.expanded)
        assertFalse(viewModel.state.value.authorSections.first { it.mid == 20L }.expanded)

        viewModel.expandAuthor("mid:20")
        assertEquals("mid:20", viewModel.state.value.expandedSectionKey)
        assertFalse(viewModel.state.value.authorSections.first { it.mid == 10L }.expanded)
        assertTrue(viewModel.state.value.authorSections.first { it.mid == 20L }.expanded)

        viewModel.collapseAuthor()
        assertNull(viewModel.state.value.expandedSectionKey)
        assertTrue(viewModel.state.value.authorSections.none { it.expanded })
    }

    @Test
    fun `appends dormant followed creators after recent dynamic authors and loads archive preview`() = runTest {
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
                AuthorVideosPage(
                    profile = AuthorProfile(mid, "年更UP", "https://example.invalid/30.jpg", ""),
                    videos = listOf(searchVideo("BV1OLDYEAR", mid, 1680000000L)),
                    page = 1,
                    totalCount = 1,
                    hasMore = false,
                )
            },
        )
        advanceUntilIdle()

        assertEquals(listOf(10L, 30L), viewModel.state.value.authorSections.map { it.mid })
        assertTrue(viewModel.state.value.authorSections[1].videos.isEmpty())

        viewModel.ensureAuthorPreview(30L)
        advanceUntilIdle()

        val dormantSection = viewModel.state.value.authorSections[1]
        assertEquals(listOf("BV1OLDYEAR"), dormantSection.videos.map { it.bvid })
        assertEquals(1680000000L, dormantSection.latestPublishedAtEpochSeconds)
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
        // 二次刷新已知 mid，不等 nav 返回就已经并行触发了关注流刷新
        assertEquals(2, refreshCalls)
        accountGate.complete(NavData(isLogin = true, uname = "测试用户", mid = 999L, face = "https://example.invalid/face.jpg"))
        advanceUntilIdle()
    }

    @Test
    fun `defers preview rebuild while list is scrolling and flushes on scroll settle`() = runTest {
        val feed = MutableStateFlow(
            FollowingState(
                followedCreators = listOf(
                    FollowedCreator(mid = 10L, name = "作者甲", avatarUrl = ""),
                ),
            ),
        )
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
            loadAuthorVideos = { mid, page, _ ->
                AuthorVideosPage(
                    profile = AuthorProfile(mid, "作者甲", "", ""),
                    videos = listOf(
                        searchVideo("BV1NOW", mid, 500L),
                        searchVideo("BV1SECOND", mid, 400L),
                    ),
                    page = page,
                    totalCount = 2,
                    hasMore = false,
                )
            },
        )
        advanceUntilIdle()
        assertTrue(viewModel.state.value.authorSections.single().videos.isEmpty())

        viewModel.setListScrolling(true)
        viewModel.ensureAuthorPreview(10L)
        advanceUntilIdle()

        // 滚动期间冻结重排，列表保持原有引用，停滑后立即一次性刷新合并预览结果
        assertTrue(viewModel.state.value.authorSections.single().videos.isEmpty())

        viewModel.setListScrolling(false)
        assertEquals(listOf("BV1NOW", "BV1SECOND"), viewModel.state.value.authorSections.single().videos.map { it.bvid })
    }

    @Test
    fun `ensureAuthorPreview with card list threshold backfills multi video list once`() = runTest {
        val feed = MutableStateFlow(
            FollowingState(
                videos = listOf(
                    video("BV1LATEST", creatorId = 10L, creatorName = "作者甲", publishedAt = 500L),
                ),
            ),
        )
        var pageRequests = 0
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
            loadAuthorVideos = { mid, page, _ ->
                pageRequests += 1
                AuthorVideosPage(
                    profile = AuthorProfile(mid, "作者甲", "", ""),
                    videos = listOf(
                        searchVideo("BV1LATEST", mid, 500L),
                        searchVideo("BV1SECOND", mid, 400L),
                        searchVideo("BV1THIRD", mid, 300L),
                    ),
                    page = page,
                    totalCount = 3,
                    hasMore = false,
                )
            },
        )
        advanceUntilIdle()

        viewModel.ensureAuthorPreview(10L, minVideos = HomeViewModel.CARD_LIST_PREVIEW_COUNT)
        advanceUntilIdle()

        assertEquals(1, pageRequests)
        assertEquals(
            listOf("BV1LATEST", "BV1SECOND", "BV1THIRD"),
            viewModel.state.value.authorSections.single().videos.map { it.bvid },
        )

        viewModel.ensureAuthorPreview(10L, minVideos = HomeViewModel.CARD_LIST_PREVIEW_COUNT)
        advanceUntilIdle()
        assertEquals(1, pageRequests)
    }

    @Test
    fun `prioritizes frequently watched creators before publish timestamp and builds uploads playlist`() = runTest {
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

        // 喜好主播(30L, affinity>=5) > 常看UP(10L, affinity>=1.5) > 未常看最新UP(20L)
        assertEquals(listOf(30L, 10L, 20L), viewModel.state.value.authorSections.map { it.mid })

        val section = viewModel.state.value.authorSections.first { it.mid == 10L }
        val playlist = viewModel.buildAuthorUploadsPlaylist(section, "BV1FREQUENT_OLD")
        assertEquals(PlaylistSourceType.AUTHOR_UPLOADS, playlist?.sourceType)
        assertEquals(listOf("BV1FREQUENT_OLD"), playlist?.items?.map { it.bvid })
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
    )

    private fun searchVideo(bvid: String, creatorId: Long, publishedAt: Long) = SearchVideo(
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
