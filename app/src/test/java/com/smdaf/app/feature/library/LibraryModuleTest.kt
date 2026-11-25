package com.smdaf.app.feature.library

import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.data.library.LibraryListOps
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.domain.FollowingsPage
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 片库模块归口测试：历史/点赞/收藏分类操作及 LibraryViewModel 状态流。 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryModuleTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `upsertVideo deduplicates moves item to front and caps max size`() {
        val initial = listOf(
            video("BV1", 100L),
            video("BV2", 200L),
            video("BV3", 300L),
        )
        val updated = LibraryListOps.upsertVideo(initial, video("BV2", 999L), maxSize = 3)
        assertEquals(listOf("BV2", "BV1", "BV3"), updated.map { it.bvid })
        assertEquals(999L, updated.first().viewedAtEpochMillis)

        val capped = LibraryListOps.upsertVideo(updated, video("BV4", 1000L), maxSize = 3)
        assertEquals(listOf("BV4", "BV2", "BV1"), capped.map { it.bvid })
    }

    @Test
    fun `removeVideo drops matching bvid only`() {
        val initial = listOf(video("BV1", 1L), video("BV2", 2L))
        val updated = LibraryListOps.removeVideo(initial, "BV1")
        assertEquals(listOf("BV2"), updated.map { it.bvid })
    }

    @Test
    fun `category helpers create remove and clear video category safely`() {
        val cats = LibraryListOps.upsertCategory(listOf("教程"), "  音乐  ")
        assertEquals(listOf("教程", "音乐"), cats)
        assertEquals(listOf("教程", "音乐"), LibraryListOps.upsertCategory(cats, "音乐"))

        val videos = listOf(
            video("BV1", 1L, "教程"),
            video("BV2", 2L, "音乐"),
        )
        val reassigned = LibraryListOps.assignVideoCategory(videos, "BV1", "音乐")
        assertEquals(listOf("音乐", "音乐"), reassigned.map { it.category })

        val cleared = LibraryListOps.clearCategoryFromVideos(reassigned, "音乐")
        assertEquals(listOf("", ""), cleared.map { it.category })
        assertEquals(listOf("教程"), LibraryListOps.removeCategoryFromList(cats, "音乐"))
    }

    @Test
    fun `upsertSearch trims blanks deduplicates to front and removes cleanly`() {
        val step1 = LibraryListOps.upsertSearch(listOf("Kotlin", "Android"), "   ")
        assertEquals(listOf("Kotlin", "Android"), step1)

        val step2 = LibraryListOps.upsertSearch(step1, "  Android  ", maxSize = 2)
        assertEquals(listOf("Android", "Kotlin"), step2)

        val step3 = LibraryListOps.upsertSearch(step2, "Compose", maxSize = 2)
        assertEquals(listOf("Compose", "Android"), step3)

        assertEquals(listOf("Compose"), LibraryListOps.removeSearch(step3, "Android"))
    }

    @Test
    fun `collects history favorites likes categories and loads followings subpage`() = runTest {
        val gateway = FakeLibraryGateway(
            initialHistory = listOf(sampleVideo("BV1"), sampleVideo("BV2")),
            initialFavorites = listOf(
                sampleVideo("BV3", category = "教程"),
                sampleVideo("BV4", category = ""),
            ),
            initialCategories = listOf("教程"),
            initialLiked = listOf(sampleVideo("BV5")),
        )
        val viewModel = LibraryViewModel(gateway)
        advanceUntilIdle()

        assertTrue(viewModel.state.value.loggedIn)
        assertEquals(999L, viewModel.state.value.currentUserMid)
        assertEquals(listOf("BV1", "BV2"), viewModel.state.value.history.map { it.bvid })
        assertEquals(listOf("BV3", "BV4"), viewModel.state.value.filteredFavorites.map { it.bvid })
        assertEquals(listOf("BV5"), viewModel.state.value.likedVideos.map { it.bvid })

        viewModel.selectCategory("教程")
        assertEquals(listOf("BV3"), viewModel.state.value.filteredFavorites.map { it.bvid })

        viewModel.createCategory("音乐")
        advanceUntilIdle()
        assertEquals("音乐", viewModel.state.value.selectedCategory)
        viewModel.assignFavoriteCategory("BV4", "音乐")
        advanceUntilIdle()
        assertEquals(listOf("BV4"), viewModel.state.value.filteredFavorites.map { it.bvid })

        viewModel.deleteCategory("音乐")
        advanceUntilIdle()
        assertNull(viewModel.state.value.selectedCategory)

        viewModel.openSubPage(LibrarySubPage.FOLLOWINGS)
        advanceUntilIdle()
        assertEquals(LibrarySubPage.FOLLOWINGS, viewModel.state.value.activeSubPage)
        assertEquals(listOf("关注作者1"), viewModel.state.value.filteredFollowings.map { it.name })

        viewModel.onFollowingsFilterChange("不存在")
        assertTrue(viewModel.state.value.filteredFollowings.isEmpty())
        viewModel.closeSubPage()
        assertNull(viewModel.state.value.activeSubPage)

        viewModel.removeLiked("BV5")
        viewModel.removeHistory("BV1")
        viewModel.clearFavorites()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.likedVideos.isEmpty())
        assertEquals(listOf("BV2"), viewModel.state.value.history.map { it.bvid })
        assertTrue(viewModel.state.value.favorites.isEmpty())
    }

    private fun video(bvid: String, viewedAt: Long, category: String = "") = LibraryVideo(
        bvid = bvid,
        title = "Title $bvid",
        creatorName = "Creator",
        creatorId = 1L,
        coverUrl = "",
        viewedAtEpochMillis = viewedAt,
        category = category,
    )

    private fun sampleVideo(bvid: String, category: String = "") = LibraryVideo(
        bvid = bvid,
        title = "视频 $bvid",
        creatorName = "UP",
        creatorId = 10L,
        coverUrl = "",
        durationText = "01:00",
        viewedAtEpochMillis = 1_000L,
        category = category,
    )

    private class FakeLibraryGateway(
        initialHistory: List<LibraryVideo>,
        initialFavorites: List<LibraryVideo>,
        initialCategories: List<String> = emptyList(),
        initialLiked: List<LibraryVideo> = emptyList(),
    ) : LibraryGateway {
        override val history = MutableStateFlow(initialHistory)
        override val favorites = MutableStateFlow(initialFavorites)
        override val favoriteCategories = MutableStateFlow(initialCategories)
        override val likedVideos = MutableStateFlow(initialLiked)
        override val sessionCleared = MutableSharedFlow<Unit>()

        override suspend fun removeHistory(bvid: String) {
            history.value = history.value.filterNot { it.bvid == bvid }
        }

        override suspend fun clearHistory() {
            history.value = emptyList()
        }

        override suspend fun removeFavorite(bvid: String) {
            favorites.value = favorites.value.filterNot { it.bvid == bvid }
        }

        override suspend fun clearFavorites() {
            favorites.value = emptyList()
        }

        override suspend fun assignFavoriteCategory(bvid: String, category: String) {
            favorites.value = LibraryListOps.assignVideoCategory(favorites.value, bvid, category)
        }

        override suspend fun createCategory(name: String) {
            favoriteCategories.value = LibraryListOps.upsertCategory(favoriteCategories.value, name)
        }

        override suspend fun deleteCategory(name: String) {
            favoriteCategories.value = LibraryListOps.removeCategoryFromList(favoriteCategories.value, name)
            favorites.value = LibraryListOps.clearCategoryFromVideos(favorites.value, name)
        }

        override suspend fun removeLiked(bvid: String) {
            likedVideos.value = likedVideos.value.filterNot { it.bvid == bvid }
        }

        override suspend fun clearLiked() {
            likedVideos.value = emptyList()
        }

        override suspend fun loadAccount(): NavData =
            NavData(isLogin = true, uname = "测试号", mid = 999L, face = "")

        override suspend fun loadFollowings(vmid: Long, page: Int, pageSize: Int): FollowingsPage =
            FollowingsPage(
                creators = listOf(FollowedCreator(mid = 101L, name = "关注作者1", avatarUrl = "", sign = "签名")),
                page = page,
                total = 1,
                hasMore = false,
            )
    }
}
