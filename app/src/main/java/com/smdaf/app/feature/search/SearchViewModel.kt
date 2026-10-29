package com.smdaf.app.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.di.AppContainer
import com.smdaf.app.domain.SearchVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    val submittedQuery: String = "",
    val results: List<SearchVideo> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val hasSearched: Boolean = false,
)

class SearchViewModel(
    private val searchVideos: suspend (String) -> List<SearchVideo>,
) : ViewModel() {
    constructor(container: AppContainer) : this({ query ->
        container.bilibiliApi.search(query)
    })

    private val mutableState = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = mutableState.asStateFlow()
    private var searchJob: Job? = null
    private var searchGeneration = 0L

    fun onQueryChange(value: String) {
        mutableState.update {
            if (value.isBlank() && !it.hasSearched) {
                SearchUiState()
            } else {
                it.copy(query = value)
            }
        }
    }

    fun search() {
        val query = mutableState.value.query.trim()
        if (query.isBlank()) {
            mutableState.update { it.copy(error = "请输入搜索关键词") }
            return
        }
        val generation = ++searchGeneration
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            mutableState.update {
                it.copy(
                    loading = true,
                    hasSearched = true,
                    submittedQuery = query,
                    results = emptyList(),
                    error = null,
                )
            }
            try {
                val results = searchVideos(query)
                ensureActive()
                if (generation != searchGeneration) return@launch
                mutableState.update {
                    it.copy(loading = false, results = results, error = null)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (generation != searchGeneration) return@launch
                mutableState.update {
                    it.copy(loading = false, error = error.message ?: "搜索失败")
                }
            }
        }
    }
}

