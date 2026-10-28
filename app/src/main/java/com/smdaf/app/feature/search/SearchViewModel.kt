package com.smdaf.app.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.di.AppContainer
import com.smdaf.app.domain.SearchVideo
import kotlinx.coroutines.Job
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
    private val container: AppContainer,
) : ViewModel() {
    private val mutableState = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = mutableState.asStateFlow()
    private var searchJob: Job? = null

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
            runCatching { container.bilibiliApi.search(query) }
                .onSuccess { results ->
                    mutableState.update {
                        it.copy(loading = false, results = results, error = null)
                    }
                }
                .onFailure { error ->
                    mutableState.update {
                        it.copy(loading = false, error = error.message ?: "搜索失败")
                    }
                }
        }
    }
}

