package com.smdaf.app.feature.search

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SearchInputViewModel(
    searchHistoryFlow: Flow<List<String>>,
    private val recordSearchQuery: suspend (String) -> Unit,
    private val removeSearchQuery: suspend (String) -> Unit,
    private val clearSearchQueries: suspend () -> Unit,
    private val savedState: SavedStateHandle,
) : ViewModel() {
    val query = savedState.getStateFlow(
        "searchDraft",
        savedState.get<Bundle>("searchQuery")?.getString("draft").orEmpty(),
    )
    val searchHistory = searchHistoryFlow.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    fun onQueryChange(value: String) {
        savedState["searchDraft"] = value
    }

    fun recordDirectSearch(query: String) {
        val keyword = query.trim()
        if (keyword.isNotEmpty()) viewModelScope.launch { recordSearchQuery(keyword) }
    }

    fun removeSearchHistory(query: String) {
        viewModelScope.launch { removeSearchQuery(query) }
    }

    fun clearSearchHistory() {
        viewModelScope.launch { clearSearchQueries() }
    }

    companion object {
        const val DEFAULT_VISIBLE_HISTORY_COUNT = 6

        fun visibleHistory(history: List<String>, expanded: Boolean): List<String> =
            if (expanded) history else history.take(DEFAULT_VISIBLE_HISTORY_COUNT)
    }
}
