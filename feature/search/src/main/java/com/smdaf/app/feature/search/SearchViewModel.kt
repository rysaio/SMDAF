package com.smdaf.app.feature.search

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.asLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.domain.SearchCreator
import com.smdaf.app.domain.SearchVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    val submittedQuery: String = "",
    val results: List<SearchVideo> = emptyList(),
    val creatorResults: List<SearchCreator> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val hasSearched: Boolean = false,
    val focusTrigger: Int = 0,
)

class SearchViewModel(
    private val searchVideos: suspend (String) -> List<SearchVideo>,
    private val searchCreators: suspend (String) -> List<SearchCreator>,
    searchHistoryFlow: Flow<List<String>>,
    private val recordSearchQuery: suspend (String) -> Unit,
    private val removeSearchQuery: suspend (String) -> Unit,
    private val clearSearchQueries: suspend () -> Unit,
    savedState: SavedStateHandle,
) : ViewModel() {
    private val savedQuery = savedState.get<Bundle>("searchQuery")
    private val mutableState = MutableStateFlow(
        SearchUiState(query = savedQuery?.getString("draft").orEmpty()),
    )
    val state: StateFlow<SearchUiState> = mutableState.asStateFlow()
    val searchHistory = searchHistoryFlow.asLiveData()
    private var searchJob: Job? = null
    private var searchGeneration = 0L

    init {
        savedState.setSavedStateProvider("searchQuery") {
            Bundle().apply {
                putString("draft", state.value.query)
                putString("submitted", state.value.submittedQuery)
            }
        }
    }

    fun showResults(query: String) {
        if (state.value.submittedQuery == query) return
        val restoring = savedQuery?.getString("submitted") == query
        if (!restoring) onQueryChange(query)
        launchUnifiedSearch(query, record = !restoring)
    }

    fun requestInputFocus() {
        mutableState.update { it.copy(focusTrigger = it.focusTrigger + 1) }
    }

    fun onQueryChange(value: String) {
        mutableState.update {
            if (value.isBlank() && !it.hasSearched) {
                SearchUiState(
                    focusTrigger = it.focusTrigger,
                )
            } else {
                it.copy(query = value)
            }
        }
    }

    fun clearQuery() {
        searchJob?.cancel()
        mutableState.update {
            SearchUiState(
                focusTrigger = it.focusTrigger,
            )
        }
    }

    fun search() {
        val query = mutableState.value.query.trim()
        if (query.isBlank()) {
            mutableState.update { it.copy(error = "请输入搜索关键词") }
            return
        }
        launchUnifiedSearch(query)
    }

    fun searchFromHistory(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        mutableState.update { it.copy(query = trimmed) }
        launchUnifiedSearch(trimmed)
    }

    fun recordDirectSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch { recordSearchQuery(trimmed) }
    }

    fun removeSearchHistory(query: String) {
        viewModelScope.launch { removeSearchQuery(query) }
    }

    fun clearSearchHistory() {
        viewModelScope.launch { clearSearchQueries() }
    }

    private fun launchUnifiedSearch(query: String, record: Boolean = true) {
        val generation = ++searchGeneration
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            if (record) launch { recordSearchQuery(query) }
            mutableState.update {
                it.copy(
                    loading = true,
                    hasSearched = true,
                    submittedQuery = query,
                    results = emptyList(),
                    creatorResults = emptyList(),
                    error = null,
                )
            }
            val creatorDeferred = async {
                try {
                    searchCreators(query)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
            }
            try {
                val results = searchVideos(query)
                val creators = creatorDeferred.await()
                ensureActive()
                if (generation != searchGeneration) return@launch
                mutableState.update {
                    it.copy(
                        loading = false,
                        results = results,
                        creatorResults = creators,
                        error = null,
                    )
                }
            } catch (error: CancellationException) {
                creatorDeferred.cancel()
                throw error
            } catch (error: Exception) {
                creatorDeferred.cancel()
                if (generation != searchGeneration) return@launch
                mutableState.update {
                    it.copy(loading = false, error = error.message ?: "搜索失败")
                }
            }
        }
    }

    companion object {
        const val DEFAULT_VISIBLE_HISTORY_COUNT = 6

        fun visibleHistory(history: List<String>, expanded: Boolean): List<String> =
            if (expanded || history.size <= DEFAULT_VISIBLE_HISTORY_COUNT) {
                history
            } else {
                history.take(DEFAULT_VISIBLE_HISTORY_COUNT)
            }
    }
}
