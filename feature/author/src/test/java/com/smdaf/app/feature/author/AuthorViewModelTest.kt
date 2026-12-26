package com.smdaf.app.feature.author

import com.smdaf.app.data.bilibili.LoginRequiredException
import com.smdaf.app.domain.AuthorCollectionSummary
import com.smdaf.app.domain.AuthorCollectionsPage
import com.smdaf.app.domain.AuthorDynamicItem
import com.smdaf.app.domain.AuthorDynamicType
import com.smdaf.app.domain.AuthorDynamicsPage
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.AuthorVideosPage
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.SearchVideo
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
class AuthorViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `initial load fetches profile and page 1 videos without dynamics`() = runTest {
        var dynamicCalls = 0
        val viewModel = AuthorViewModel(
            mid = 10001L,
            loadProfile = { mid, _ -> profile(mid) },
            loadVideos = { mid, page, _, _, _ ->
                AuthorVideosPage(profile(mid), listOf(video("BV1FIRST")), page = page, totalCount = 25, hasMore = true)
            },
            loadDynamics = { _, _ ->
                dynamicCalls += 1
                AuthorDynamicsPage(emptyList(), false, "")
            },
        )

        advanceUntilIdle()

        assertEquals("作者甲", viewModel.state.value.profile.name)
        assertEquals(listOf("BV1FIRST"), viewModel.state.value.videos.map { it.bvid })
        assertTrue(viewModel.state.value.videosHasMore)
        assertEquals(0, dynamicCalls)
    }

    @Test
    fun `switching to dynamics lazy loads once and supports cursor pagination`() = runTest {
        var dynamicCalls = 0
        val viewModel = AuthorViewModel(
            mid = 10001L,
            loadProfile = { mid, _ -> profile(mid) },
            loadVideos = { mid, _, _, _, _ -> AuthorVideosPage(profile(mid), emptyList()) },
            loadDynamics = { _, offset ->
                dynamicCalls += 1
                if (offset.isEmpty()) {
                    AuthorDynamicsPage(listOf(dynamic("d1")), hasMore = true, nextOffset = "off-2")
                } else {
                    AuthorDynamicsPage(listOf(dynamic("d1"), dynamic("d2")), hasMore = false, nextOffset = "")
                }
            },
        )
        advanceUntilIdle()

        viewModel.selectTab(AuthorTab.DYNAMICS)
        advanceUntilIdle()
        viewModel.selectTab(AuthorTab.VIDEOS)
        viewModel.selectTab(AuthorTab.DYNAMICS)
        advanceUntilIdle()

        assertEquals(1, dynamicCalls)
        assertEquals(listOf("d1"), viewModel.state.value.dynamics.map { it.id })

        viewModel.loadMoreDynamics()
        advanceUntilIdle()

        assertEquals(2, dynamicCalls)
        assertEquals(listOf("d1", "d2"), viewModel.state.value.dynamics.map { it.id })
        assertFalse(viewModel.state.value.dynamicsHasMore)
    }

    @Test
    fun `video pagination avoids overlapping calls and keeps loaded list on failure`() = runTest {
        var page2Calls = 0
        val page2Deferred = CompletableDeferred<AuthorVideosPage>()
        val viewModel = AuthorViewModel(
            mid = 10001L,
            loadProfile = { mid, _ -> profile(mid) },
            loadVideos = { mid, page, _, _, _ ->
                when (page) {
                    1 -> AuthorVideosPage(profile(mid), listOf(video("BV1P1")), page = 1, totalCount = 3, hasMore = true)
                    2 -> {
                        page2Calls += 1
                        page2Deferred.await()
                    }
                    else -> throw IOException("分页服务不可用")
                }
            },
            loadDynamics = { _, _ -> AuthorDynamicsPage(emptyList(), false, "") },
        )
        advanceUntilIdle()

        viewModel.loadMoreVideos()
        viewModel.loadMoreVideos()
        runCurrent()
        assertEquals(1, page2Calls)
        assertTrue(viewModel.state.value.videosLoadingMore)

        page2Deferred.complete(
            AuthorVideosPage(profile(10001L), listOf(video("BV1P2")), page = 2, totalCount = 3, hasMore = true),
        )
        advanceUntilIdle()
        assertEquals(listOf("BV1P1", "BV1P2"), viewModel.state.value.videos.map { it.bvid })

        viewModel.loadMoreVideos()
        advanceUntilIdle()
        assertEquals(listOf("BV1P1", "BV1P2"), viewModel.state.value.videos.map { it.bvid })
        assertEquals("分页服务不可用", viewModel.state.value.videosError)
        assertNull(viewModel.state.value.profileError)
    }

    @Test
    fun `toggleFollow updates followed state and surfaces login requirement`() = runTest {
        val followStates = MutableStateFlow(emptyMap<Long, Boolean>())
        var shouldRequireLogin = false
        val viewModel = AuthorViewModel(
            mid = 10001L,
            loadProfile = { mid, _ -> profile(mid).copy(followerCount = 10L) },
            loadVideos = { mid, _, _, _, _ -> AuthorVideosPage(profile(mid), emptyList()) },
            loadDynamics = { _, _ -> AuthorDynamicsPage(emptyList(), false, "") },
            followStates = followStates,
            setFollowing = { mid, follow ->
                if (shouldRequireLogin) throw LoginRequiredException("请先登录")
                followStates.value = mapOf(mid to follow)
                follow
            },
        )
        advanceUntilIdle()
        assertFalse(viewModel.state.value.isFollowed)

        viewModel.toggleFollow()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.isFollowed)
        assertEquals(11L, viewModel.state.value.profile.followerCount)

        shouldRequireLogin = true
        viewModel.toggleFollow()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.followRequiresLogin)
        assertEquals("请先登录", viewModel.state.value.followError)
    }

    @Test
    fun `self mode preloads dynamics switches tab when no videos and ignores toggleFollow`() = runTest {
        var dynamicCalls = 0
        var followCalls = 0
        val viewModel = AuthorViewModel(
            mid = 999L,
            loadProfile = { mid, _ -> profile(mid).copy(videoCount = 0) },
            loadVideos = { mid, _, _, _, _ -> AuthorVideosPage(profile(mid), emptyList(), totalCount = 0) },
            loadDynamics = { _, _ ->
                dynamicCalls += 1
                AuthorDynamicsPage(listOf(dynamic("d-self")), false, "")
            },
            setFollowing = { _, follow ->
                followCalls += 1
                follow
            },
            isSelf = true,
        )
        advanceUntilIdle()

        assertTrue(viewModel.state.value.isSelf)
        assertEquals(1, dynamicCalls)
        assertEquals(AuthorTab.DYNAMICS, viewModel.state.value.selectedTab)
        assertEquals(listOf("d-self"), viewModel.state.value.dynamics.map { it.id })

        viewModel.toggleFollow()
        advanceUntilIdle()
        assertEquals(0, followCalls)
        assertFalse(viewModel.state.value.isFollowed)
    }

    @Test
    fun `collections tab lazy loads expands episodes and builds uploads or collection playlists`() = runTest {
        var collectionsCalls = 0
        var episodesCalls = 0
        val summary = AuthorCollectionSummary(
            id = 55L,
            mid = 10001L,
            title = "长篇合集",
            totalCount = 2,
            isSeries = false,
            previewVideos = listOf(
                PlaylistItem("BV1EP1", "第一集", "作者甲", 10001L, ""),
            ),
        )
        val viewModel = AuthorViewModel(
            mid = 10001L,
            loadProfile = { mid, _ -> profile(mid) },
            loadVideos = { mid, _, _, _, _ ->
                AuthorVideosPage(profile(mid), listOf(video("BV1UP1"), video("BV1UP2")), page = 1, totalCount = 2)
            },
            loadDynamics = { _, _ -> AuthorDynamicsPage(emptyList(), false, "") },
            loadCollections = { _, _, _ ->
                collectionsCalls += 1
                AuthorCollectionsPage(listOf(summary), hasMore = false)
            },
            loadCollectionVideos = { _, _, _, _ ->
                episodesCalls += 1
                listOf(
                    PlaylistItem("BV1EP1", "第一集", "作者甲", 10001L, ""),
                    PlaylistItem("BV1EP2", "第二集", "作者甲", 10001L, ""),
                )
            },
        )
        advanceUntilIdle()

        val uploadsPlaylist = viewModel.buildUploadsPlaylist("BV1UP2")
        assertEquals(PlaylistSourceType.AUTHOR_UPLOADS, uploadsPlaylist?.sourceType)
        assertEquals(1, uploadsPlaylist?.currentIndex)

        viewModel.selectTab(AuthorTab.COLLECTIONS)
        advanceUntilIdle()
        assertEquals(1, collectionsCalls)
        assertEquals(1, viewModel.state.value.collections.size)

        viewModel.toggleCollection(summary)
        advanceUntilIdle()
        assertEquals(1, episodesCalls)

        val colPlaylist = viewModel.buildCollectionPlaylist(summary, "BV1EP2")
        assertEquals(PlaylistSourceType.AUTHOR_COLLECTION, colPlaylist?.sourceType)
        assertTrue(colPlaylist?.reverseOrder == true)
        assertEquals(0, colPlaylist?.currentIndex)
        assertEquals("BV1EP2", colPlaylist?.currentItem()?.bvid)
        assertEquals(listOf("BV1EP1", "BV1EP2"), colPlaylist?.items?.map { it.bvid })
    }

    @Test
    fun `collections normalize by publish time and build playlist matching selected reverse or ascending order`() = runTest {
        val summary = AuthorCollectionSummary(
            id = 66L,
            mid = 10001L,
            title = "时间乱序系列",
            totalCount = 3,
            isSeries = true,
            previewVideos = emptyList(),
        )
        val viewModel = AuthorViewModel(
            mid = 10001L,
            loadProfile = { mid, _ -> profile(mid) },
            loadVideos = { mid, _, _, _, _ -> AuthorVideosPage(profile(mid), emptyList()) },
            loadDynamics = { _, _ -> AuthorDynamicsPage(emptyList(), false, "") },
            loadCollections = { _, _, _ -> AuthorCollectionsPage(listOf(summary), hasMore = false) },
            loadCollectionVideos = { _, _, _, _ ->
                // 模拟服务端按倒序/乱序返回
                listOf(
                    PlaylistItem("BV1EP3", "第三集", "作者甲", 10001L, "", publishedAtEpochSeconds = 300L),
                    PlaylistItem("BV1EP1", "第一集", "作者甲", 10001L, "", publishedAtEpochSeconds = 100L),
                    PlaylistItem("BV1EP2", "第二集", "作者甲", 10001L, "", publishedAtEpochSeconds = 200L),
                )
            },
        )
        advanceUntilIdle()
        viewModel.selectTab(AuthorTab.COLLECTIONS)
        advanceUntilIdle()
        viewModel.toggleCollection(summary)
        advanceUntilIdle()

        // 默认倒序（最新在前）：EP3 -> EP2 -> EP1
        assertTrue(viewModel.isCollectionReversed(summary))
        val descPlaylist = checkNotNull(viewModel.buildCollectionPlaylist(summary))
        assertEquals(PlaylistSourceType.AUTHOR_SERIES, descPlaylist.sourceType)
        assertEquals(listOf("BV1EP3", "BV1EP2", "BV1EP1"), descPlaylist.orderedItems().map { it.bvid })
        assertEquals("BV1EP3", descPlaylist.currentItem()?.bvid)

        // 切到正序（最早在前）：EP1 -> EP2 -> EP3，按当前顺序播放从 EP1 起播
        viewModel.toggleCollectionReverse(summary)
        assertFalse(viewModel.isCollectionReversed(summary))
        val ascPlaylist = checkNotNull(viewModel.buildCollectionPlaylist(summary))
        assertFalse(ascPlaylist.reverseOrder)
        assertEquals(listOf("BV1EP1", "BV1EP2", "BV1EP3"), ascPlaylist.orderedItems().map { it.bvid })
        assertEquals("BV1EP1", ascPlaylist.currentItem()?.bvid)
    }

    @Test
    fun `openCollection sets activeCollection loads episodes once and closeCollection clears it`() = runTest {
        var episodesCalls = 0
        val summary = AuthorCollectionSummary(
            id = 77L,
            mid = 10001L,
            title = "独立合集详情",
            totalCount = 2,
            isSeries = false,
            previewVideos = listOf(PlaylistItem("BV1C1", "第一集", "作者甲", 10001L, "")),
        )
        val viewModel = AuthorViewModel(
            mid = 10001L,
            loadProfile = { mid, _ -> profile(mid) },
            loadVideos = { mid, _, _, _, _ -> AuthorVideosPage(profile(mid), emptyList()) },
            loadDynamics = { _, _ -> AuthorDynamicsPage(emptyList(), false, "") },
            loadCollections = { _, _, _ -> AuthorCollectionsPage(listOf(summary), hasMore = false) },
            loadCollectionVideos = { _, _, _, _ ->
                episodesCalls += 1
                listOf(
                    PlaylistItem("BV1C1", "第一集", "作者甲", 10001L, "", publishedAtEpochSeconds = 100L),
                    PlaylistItem("BV1C2", "第二集", "作者甲", 10001L, "", publishedAtEpochSeconds = 200L),
                )
            },
        )
        advanceUntilIdle()

        assertNull(viewModel.state.value.activeCollection)

        viewModel.openCollection(summary)
        advanceUntilIdle()
        assertEquals(summary, viewModel.state.value.activeCollection)
        assertEquals(1, episodesCalls)
        assertEquals(
            listOf("BV1C1", "BV1C2"),
            viewModel.state.value.collectionVideosByKey[AuthorViewModel.collectionKey(summary)]?.map { it.bvid },
        )

        viewModel.closeCollection()
        assertNull(viewModel.state.value.activeCollection)

        viewModel.openCollection(summary)
        advanceUntilIdle()
        assertEquals(summary, viewModel.state.value.activeCollection)
        assertEquals(1, episodesCalls)
    }

    private fun profile(mid: Long) = AuthorProfile(
        mid = mid,
        name = "作者甲",
        avatarUrl = "https://example.invalid/avatar.jpg",
        sign = "简介",
    )

    private fun video(bvid: String) = SearchVideo(
        bvid = bvid,
        title = "视频",
        creatorName = "作者甲",
        creatorId = 10001L,
        coverUrl = "",
        durationText = "02:00",
        publishedAtEpochSeconds = 1700000000L,
        viewCount = 100L,
    )

    private fun dynamic(id: String) = AuthorDynamicItem(
        id = id,
        type = AuthorDynamicType.WORD,
        typeLabel = "文字动态",
        authorName = "作者甲",
        authorAvatar = "",
        publishedAtEpochSeconds = 1700000000L,
        publishedText = "刚刚",
        text = "动态 $id",
    )
}
