package com.smdaf.app.feature.search

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.data.bilibili.LoginRequiredException
import com.smdaf.app.domain.SearchAllPage
import com.smdaf.app.domain.SearchCreator
import com.smdaf.app.domain.SearchUserSort
import com.smdaf.app.domain.SearchUsersPage
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.domain.SearchVideoSort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SearchResultTab(val label: String) {
    ALL("综合"),
    USERS("用户"),
}

data class SearchPageState(
    val hasLoaded: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val nextCursor: String = "",
    val nextPage: Int = 1,
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
    val appendError: String? = null,
    val refreshing: Boolean = false,
) {
    fun showSkeleton(submittedQuery: String, routeQuery: String): Boolean =
        submittedQuery != routeQuery.trim() || (!hasLoaded && error == null) || loading
}

data class SearchAllTabState(
    val sort: SearchVideoSort = SearchVideoSort.DEFAULT,
    val videos: List<SearchVideo> = emptyList(),
    val inlineCreators: List<SearchCreator> = emptyList(),
    val totalUserCount: Int = 0,
    val page: SearchPageState = SearchPageState(),
)

data class SearchUsersTabState(
    val sort: SearchUserSort = SearchUserSort.DEFAULT,
    val creators: List<SearchCreator> = emptyList(),
    val page: SearchPageState = SearchPageState(),
)

data class SearchResultsUiState(
    val query: String = "",
    val submittedQuery: String = "",
    val selectedTab: SearchResultTab = SearchResultTab.ALL,
    val allTab: SearchAllTabState = SearchAllTabState(),
    val usersTab: SearchUsersTabState = SearchUsersTabState(),
    val followLoadingMids: Set<Long> = emptySet(),
    val followError: String? = null,
    val followRequiresLogin: Boolean = false,
)

class SearchResultsViewModel(
    private val searchAll: suspend (String, Int, String, SearchVideoSort) -> SearchAllPage,
    private val searchUsers: suspend (String, Int, String, SearchUserSort) -> SearchUsersPage,
    private val recordSearchQuery: suspend (String) -> Unit,
    private val savedState: SavedStateHandle,
    val followStates: StateFlow<Map<Long, Boolean>> = MutableStateFlow(emptyMap()),
    private val setCreatorFollowing: (suspend (Long, Boolean) -> Boolean)? = null,
) : ViewModel() {
    private val legacyQuery = savedState.get<Bundle>("searchQuery")
    private var lastSubmitted = savedState.get<String>("submittedSearchQuery")
        ?: legacyQuery?.getString("submitted").orEmpty()
    private val mutableState = MutableStateFlow(
        SearchResultsUiState(
            query = savedState.get<String>("searchDraft") ?: legacyQuery?.getString("draft").orEmpty(),
            selectedTab = SearchResultTab.entries[savedState.get<Int>("searchTab") ?: 0],
        ),
    )
    val state: StateFlow<SearchResultsUiState> = mutableState.asStateFlow()
    private var allJob: Job? = null
    private var usersJob: Job? = null
    private var queryGeneration = 0L

    fun showResults(routeQuery: String) {
        val query = routeQuery.trim()
        if (query.isEmpty() || query == state.value.submittedQuery) return
        val restoring = state.value.submittedQuery.isEmpty() && query == lastSubmitted
        queryGeneration++
        allJob?.cancel()
        usersJob?.cancel()
        mutableState.update {
            it.copy(
                query = if (restoring && it.query.isNotBlank()) it.query else query,
                submittedQuery = query,
                allTab = SearchAllTabState(),
                usersTab = SearchUsersTabState(),
                followError = null,
                followRequiresLogin = false,
            )
        }
        lastSubmitted = query
        savedState["submittedSearchQuery"] = query
        savedState["searchDraft"] = state.value.query
        if (!restoring) recordDirectSearch(query)
        loadFirstPage(state.value.selectedTab)
    }

    fun onQueryChange(query: String) {
        savedState["searchDraft"] = query
        mutableState.update { it.copy(query = query) }
    }

    fun selectTab(tab: SearchResultTab) {
        savedState["searchTab"] = tab.ordinal
        mutableState.update { it.copy(selectedTab = tab) }
        val page = when (tab) {
            SearchResultTab.ALL -> state.value.allTab.page
            SearchResultTab.USERS -> state.value.usersTab.page
        }
        if (!page.hasLoaded && !page.loading && page.error == null) loadFirstPage(tab)
    }

    fun selectVideoSort(sort: SearchVideoSort) {
        if (sort == state.value.allTab.sort) return
        mutableState.update { it.copy(allTab = SearchAllTabState(sort = sort)) }
        loadAll(SearchLoad.FIRST)
    }

    fun selectUserSort(sort: SearchUserSort) {
        if (sort == state.value.usersTab.sort) return
        mutableState.update { it.copy(usersTab = SearchUsersTabState(sort = sort)) }
        loadUsers(SearchLoad.FIRST)
    }

    fun refresh(tab: SearchResultTab) = loadFirstPage(tab, SearchLoad.REFRESH)

    fun retry(tab: SearchResultTab, routeQuery: String) {
        if (state.value.submittedQuery.isEmpty()) {
            showResults(routeQuery)
        } else {
            refresh(tab)
        }
    }

    fun loadMoreAll() = loadAll(SearchLoad.APPEND)

    fun loadMoreUsers() = loadUsers(SearchLoad.APPEND)

    fun recordDirectSearch(query: String) {
        val keyword = query.trim()
        if (keyword.isNotEmpty()) viewModelScope.launch { recordSearchQuery(keyword) }
    }

    fun toggleFollowing(mid: Long) {
        val setFollowing = setCreatorFollowing ?: return
        if (mid in state.value.followLoadingMids) return
        val follow = followStates.value[mid] != true
        val generation = queryGeneration
        mutableState.update {
            it.copy(
                followLoadingMids = it.followLoadingMids + mid,
                followError = null,
                followRequiresLogin = false,
            )
        }
        viewModelScope.launch {
            try {
                setFollowing(mid, follow)
            } catch (error: CancellationException) {
                throw error
            } catch (_: LoginRequiredException) {
                if (generation == queryGeneration) {
                    mutableState.update { it.copy(followRequiresLogin = true) }
                }
            } catch (error: Exception) {
                if (generation == queryGeneration) {
                    mutableState.update { it.copy(followError = error.message ?: "更新关注失败") }
                }
            } finally {
                mutableState.update { it.copy(followLoadingMids = it.followLoadingMids - mid) }
            }
        }
    }

    fun dismissFollowMessage() {
        mutableState.update { it.copy(followError = null, followRequiresLogin = false) }
    }

    private fun loadFirstPage(tab: SearchResultTab, load: SearchLoad = SearchLoad.FIRST) {
        when (tab) {
            SearchResultTab.ALL -> loadAll(load)
            SearchResultTab.USERS -> loadUsers(load)
        }
    }

    private fun loadAll(load: SearchLoad) {
        val tab = state.value.allTab
        allJob = requestPage(
            load = load,
            page = tab.page,
            previousJob = allJob,
            updatePage = { page -> mutableState.update { it.copy(allTab = it.allTab.copy(page = page)) } },
            fetch = { query, page, cursor -> searchAll(query, page, cursor, tab.sort) },
            onResult = { result ->
                val append = load == SearchLoad.APPEND
                val showInline = !append && tab.sort == SearchVideoSort.DEFAULT
                val videos = if (append) tab.videos + result.videos else result.videos
                mutableState.update {
                    it.copy(
                        allTab = tab.copy(
                            videos = videos.distinctBy(SearchVideo::bvid),
                            inlineCreators = when {
                                append -> tab.inlineCreators
                                showInline -> result.inlineCreators.distinctBy(SearchCreator::mid)
                                else -> emptyList()
                            },
                            totalUserCount = when {
                                append -> tab.totalUserCount
                                showInline -> result.totalUserCount
                                else -> 0
                            },
                            page = loadedPage(result.nextPage, result.nextCursor, result.hasMore),
                        ),
                    )
                }
            },
        )
    }

    private fun loadUsers(load: SearchLoad) {
        val tab = state.value.usersTab
        usersJob = requestPage(
            load = load,
            page = tab.page,
            previousJob = usersJob,
            updatePage = { page -> mutableState.update { it.copy(usersTab = it.usersTab.copy(page = page)) } },
            fetch = { query, page, cursor -> searchUsers(query, page, cursor, tab.sort) },
            onResult = { result ->
                val creators = if (load == SearchLoad.APPEND) tab.creators + result.creators else result.creators
                mutableState.update {
                    it.copy(
                        usersTab = tab.copy(
                            creators = creators.distinctBy(SearchCreator::mid),
                            page = loadedPage(result.nextPage, result.nextCursor, result.hasMore),
                        ),
                    )
                }
            },
        )
    }

    private fun <Result> requestPage(
        load: SearchLoad,
        page: SearchPageState,
        previousJob: Job?,
        updatePage: (SearchPageState) -> Unit,
        fetch: suspend (String, Int, String) -> Result,
        onResult: (Result) -> Unit,
    ): Job? {
        val query = state.value.submittedQuery
        val append = load == SearchLoad.APPEND
        if (query.isEmpty() || page.loading || page.refreshing ||
            (append && (!page.hasMore || page.loadingMore))
        ) return previousJob
        val generation = queryGeneration
        previousJob?.cancel()
        updatePage(
            page.copy(
                loading = !append && !page.hasLoaded,
                refreshing = load == SearchLoad.REFRESH && page.hasLoaded,
                loadingMore = append,
                error = null,
                appendError = null,
            ),
        )
        return viewModelScope.launch {
            try {
                val result = fetch(query, if (append) page.nextPage else 1, if (append) page.nextCursor else "")
                ensureActive()
                if (generation == queryGeneration) onResult(result)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                if (generation != queryGeneration) return@launch
                val message = error.message ?: "搜索失败"
                updatePage(
                    if (append) page.copy(loadingMore = false, appendError = message)
                    else page.copy(error = message, loadingMore = false),
                )
            }
        }
    }

    private fun loadedPage(nextPage: Int, nextCursor: String, hasMore: Boolean) = SearchPageState(
        hasLoaded = true,
        nextCursor = nextCursor,
        nextPage = nextPage,
        hasMore = hasMore,
    )
}

private enum class SearchLoad { FIRST, REFRESH, APPEND }
