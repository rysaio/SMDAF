package com.smdaf.app.feature.library

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.asLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.data.library.LibraryStore
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.domain.FollowingsPage
import com.smdaf.app.domain.LibraryVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LibraryUiState(
    val history: List<LibraryVideo> = emptyList(),
    val favorites: List<LibraryVideo> = emptyList(),
    val favoriteCategories: List<String> = emptyList(),
    val likedVideos: List<LibraryVideo> = emptyList(),
    val selectedCategory: String? = null,
    val loggedIn: Boolean = false,
    val currentUserMid: Long = 0L,
    val accountName: String = "",
    val accountAvatar: String = "",
    val followingCreators: List<FollowedCreator> = emptyList(),
    val followingsLoading: Boolean = false,
    val followingsHasMore: Boolean = false,
    val followingsError: String? = null,
    val followingsFilterQuery: String = "",
) {
    val filteredFavorites: List<LibraryVideo>
        get() = when (val cat = selectedCategory) {
            null -> favorites
            else -> favorites.filter { it.category == cat }
        }

    val filteredFollowings: List<FollowedCreator>
        get() {
            val q = followingsFilterQuery.trim()
            return if (q.isBlank()) {
                followingCreators
            } else {
                followingCreators.filter {
                    it.name.contains(q, ignoreCase = true) ||
                        it.sign.contains(q, ignoreCase = true)
                }
            }
        }
}

internal interface LibraryGateway {
    val history: Flow<List<LibraryVideo>>
    val favorites: Flow<List<LibraryVideo>>
    val favoriteCategories: Flow<List<String>>
    val likedVideos: Flow<List<LibraryVideo>>
    val sessionCleared: Flow<Unit>

    suspend fun removeHistory(bvid: String)
    suspend fun clearHistory()
    suspend fun removeFavorite(bvid: String)
    suspend fun clearFavorites()
    suspend fun assignFavoriteCategory(bvid: String, category: String)
    suspend fun createCategory(name: String)
    suspend fun deleteCategory(name: String)
    suspend fun removeLiked(bvid: String)
    suspend fun clearLiked()
    suspend fun loadAccount(): NavData = NavData(isLogin = false)
    suspend fun cachedAccount(): NavData? = null
    suspend fun loadFollowings(vmid: Long, page: Int, pageSize: Int): FollowingsPage =
        FollowingsPage(emptyList(), page, 0, false)
}

private class StoreLibraryGateway(
    private val store: LibraryStore,
    private val api: BilibiliApi,
    override val sessionCleared: Flow<Unit>,
) : LibraryGateway {
    override val history: Flow<List<LibraryVideo>> = store.history
    override val favorites: Flow<List<LibraryVideo>> = store.favorites
    override val favoriteCategories: Flow<List<String>> = store.favoriteCategories
    override val likedVideos: Flow<List<LibraryVideo>> = store.likedVideos
    override suspend fun removeHistory(bvid: String) = store.removeHistory(bvid)
    override suspend fun clearHistory() = store.clearHistory()
    override suspend fun removeFavorite(bvid: String) = store.removeFavorite(bvid)
    override suspend fun clearFavorites() = store.clearFavorites()
    override suspend fun assignFavoriteCategory(bvid: String, category: String) =
        store.assignFavoriteCategory(bvid, category)
    override suspend fun createCategory(name: String) = store.createCategory(name)
    override suspend fun deleteCategory(name: String) = store.deleteCategory(name)
    override suspend fun removeLiked(bvid: String) = store.removeLiked(bvid)
    override suspend fun clearLiked() = store.clearLiked()
    override suspend fun loadAccount(): NavData = api.nav()
    override suspend fun cachedAccount(): NavData? = api.cachedAccount()
    override suspend fun loadFollowings(vmid: Long, page: Int, pageSize: Int): FollowingsPage =
        api.followings(vmid = vmid, page = page, pageSize = pageSize)
}

class LibraryViewModel internal constructor(
    private val gateway: LibraryGateway,
    savedState: SavedStateHandle,
) : ViewModel() {
    constructor(
        store: LibraryStore,
        api: BilibiliApi,
        sessionCleared: Flow<Unit>,
        savedState: SavedStateHandle,
    ) : this(StoreLibraryGateway(store, api, sessionCleared), savedState)

    private val savedFilters = savedState.get<Bundle>("libraryFilters")
    internal val initialState = LibraryUiState(
        selectedCategory = savedFilters?.getString("category"),
        followingsFilterQuery = savedFilters?.getString("followingsQuery").orEmpty(),
    )
    private val mutableState = MutableStateFlow(initialState)
    val state: StateFlow<LibraryUiState> = mutableState.asStateFlow()
    val libraryState = combine(
        state,
        gateway.history,
        gateway.favorites,
        gateway.favoriteCategories,
        gateway.likedVideos,
    ) { controls, history, favorites, categories, liked ->
        controls.copy(
            history = history,
            favorites = favorites,
            favoriteCategories = categories,
            likedVideos = liked,
            selectedCategory = controls.selectedCategory?.takeIf { it.isEmpty() || it in categories },
        )
    }.asLiveData()
    private var accountJob: Job? = null
    private var followingsJob: Job? = null
    private var nextFollowingsPage = 1

    init {
        savedState.setSavedStateProvider("libraryFilters") {
            Bundle().apply {
                putString("category", state.value.selectedCategory)
                putString("followingsQuery", state.value.followingsFilterQuery)
            }
        }
        viewModelScope.launch {
            gateway.sessionCleared.collect {
                accountJob?.cancel()
                followingsJob?.cancel()
                nextFollowingsPage = 1
                mutableState.update {
                    it.copy(
                        loggedIn = false,
                        currentUserMid = 0L,
                        accountName = "",
                        accountAvatar = "",
                        followingCreators = emptyList(),
                        followingsLoading = false,
                        followingsHasMore = false,
                        followingsError = null,
                    )
                }
            }
        }
        refreshAccount()
    }

    fun refreshAccount() {
        if (accountJob?.isActive == true) return
        accountJob = viewModelScope.launch {
            gateway.cachedAccount()?.let(::showAccount)
            val nav = runCatching { gateway.loadAccount() }.getOrNull() ?: return@launch
            showAccount(nav)
        }
    }

    private fun showAccount(nav: NavData) {
        val mid = if (nav.isLogin) nav.mid else 0L
        if (mid != mutableState.value.currentUserMid) {
            followingsJob?.cancel()
            nextFollowingsPage = 1
            mutableState.update { it.copy(followingCreators = emptyList(), followingsHasMore = false, followingsLoading = false, followingsError = null) }
        }
        mutableState.update {
            it.copy(loggedIn = nav.isLogin, currentUserMid = mid, accountName = nav.uname, accountAvatar = nav.face)
        }
    }

    fun ensureFollowingsLoaded() {
        if (nextFollowingsPage == 1 && followingsJob?.isActive != true &&
            mutableState.value.followingsError == null
        ) loadFollowings(reset = true)
    }

    fun selectCategory(category: String?) {
        mutableState.update { it.copy(selectedCategory = category) }
    }

    fun assignFavoriteCategory(bvid: String, category: String) {
        viewModelScope.launch { gateway.assignFavoriteCategory(bvid, category) }
    }

    fun createCategory(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            gateway.createCategory(trimmed)
            mutableState.update { it.copy(selectedCategory = trimmed) }
        }
    }

    fun deleteCategory(name: String) {
        viewModelScope.launch {
            gateway.deleteCategory(name)
            mutableState.update { state ->
                if (state.selectedCategory == name) state.copy(selectedCategory = null) else state
            }
        }
    }

    fun removeHistory(bvid: String) {
        viewModelScope.launch { gateway.removeHistory(bvid) }
    }

    fun clearHistory() {
        viewModelScope.launch { gateway.clearHistory() }
    }

    fun removeFavorite(bvid: String) {
        viewModelScope.launch { gateway.removeFavorite(bvid) }
    }

    fun clearFavorites() {
        viewModelScope.launch { gateway.clearFavorites() }
    }

    fun removeLiked(bvid: String) {
        viewModelScope.launch { gateway.removeLiked(bvid) }
    }

    fun clearLiked() {
        viewModelScope.launch { gateway.clearLiked() }
    }

    fun onFollowingsFilterChange(query: String) {
        mutableState.update { it.copy(followingsFilterQuery = query) }
    }

    fun loadFollowings(reset: Boolean = false) {
        val current = mutableState.value
        val mid = current.currentUserMid
        if (!current.loggedIn || mid <= 0L) return
        if (!reset && (current.followingsLoading || !current.followingsHasMore)) return
        if (reset) {
            followingsJob?.cancel()
            nextFollowingsPage = 1
        } else if (followingsJob?.isActive == true) {
            return
        }

        val targetPage = if (reset) 1 else nextFollowingsPage
        followingsJob = viewModelScope.launch {
            mutableState.update {
                it.copy(followingsLoading = true, followingsError = null)
            }
            try {
                val page = gateway.loadFollowings(mid, targetPage, FOLLOWINGS_PAGE_SIZE)
                nextFollowingsPage = targetPage + 1
                mutableState.update { state ->
                    val merged = if (reset) {
                        page.creators
                    } else {
                        (state.followingCreators + page.creators).distinctBy { it.mid }
                    }
                    state.copy(
                        followingCreators = merged,
                        followingsLoading = false,
                        followingsHasMore = page.hasMore && page.creators.isNotEmpty(),
                        followingsError = null,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        followingsLoading = false,
                        followingsError = error.message ?: "关注列表加载失败",
                    )
                }
            }
        }
    }

    private companion object {
        const val FOLLOWINGS_PAGE_SIZE = 50
    }
}
