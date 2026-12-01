package com.smdaf.app.feature.library

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.Observer
import androidx.lifecycle.SavedStateHandle
import com.smdaf.app.data.bilibili.NavData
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

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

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
        val viewModel = LibraryViewModel(gateway, SavedStateHandle())
        val observer = Observer<LibraryUiState> {}
        viewModel.libraryState.observeForever(observer)
        try {
            advanceUntilIdle()

            assertTrue(viewModel.state.value.loggedIn)
            assertEquals(999L, viewModel.state.value.currentUserMid)
            assertEquals(listOf("BV1", "BV2"), checkNotNull(viewModel.libraryState.value).history.map { it.bvid })
            assertEquals(listOf("BV3", "BV4"), checkNotNull(viewModel.libraryState.value).filteredFavorites.map { it.bvid })
            assertEquals(listOf("BV5"), checkNotNull(viewModel.libraryState.value).likedVideos.map { it.bvid })

            viewModel.selectCategory("教程")
            advanceUntilIdle()
            assertEquals(listOf("BV3"), checkNotNull(viewModel.libraryState.value).filteredFavorites.map { it.bvid })

            viewModel.createCategory("音乐")
            advanceUntilIdle()
            assertEquals("音乐", viewModel.state.value.selectedCategory)
            viewModel.assignFavoriteCategory("BV4", "音乐")
            advanceUntilIdle()
            assertEquals(listOf("BV4"), checkNotNull(viewModel.libraryState.value).filteredFavorites.map { it.bvid })

            viewModel.deleteCategory("音乐")
            advanceUntilIdle()
            assertNull(viewModel.state.value.selectedCategory)
            viewModel.ensureFollowingsLoaded()
            advanceUntilIdle()
            assertEquals(listOf("关注作者1"), viewModel.state.value.filteredFollowings.map { it.name })

            viewModel.onFollowingsFilterChange("不存在")
            assertTrue(viewModel.state.value.filteredFollowings.isEmpty())
            viewModel.onFollowingsFilterChange("")
            assertEquals(1, viewModel.state.value.filteredFollowings.size)

            viewModel.removeLiked("BV5")
            viewModel.removeHistory("BV1")
            viewModel.clearFavorites()
            advanceUntilIdle()
            assertTrue(checkNotNull(viewModel.libraryState.value).likedVideos.isEmpty())
            assertEquals(listOf("BV2"), checkNotNull(viewModel.libraryState.value).history.map { it.bvid })
            assertTrue(checkNotNull(viewModel.libraryState.value).favorites.isEmpty())
        } finally {
            viewModel.libraryState.removeObserver(observer)
        }
    }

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
            favorites.value = favorites.value.map { if (it.bvid == bvid) it.copy(category = category) else it }
        }

        override suspend fun createCategory(name: String) {
            favoriteCategories.value = (favoriteCategories.value + name).distinct()
        }

        override suspend fun deleteCategory(name: String) {
            favoriteCategories.value = favoriteCategories.value - name
            favorites.value = favorites.value.map { if (it.category == name) it.copy(category = "") else it }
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
