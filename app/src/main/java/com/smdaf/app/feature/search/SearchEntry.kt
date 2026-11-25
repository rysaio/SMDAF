package com.smdaf.app.feature.search

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.smdaf.app.di.AppContainer
import com.smdaf.app.di.SimpleViewModelFactory

/** 创建并缓存主动搜索页 ViewModel。 */
@Composable
fun rememberSearchViewModel(container: AppContainer): SearchViewModel = viewModel(
    key = "search",
    factory = remember(container) { SimpleViewModelFactory { SearchViewModel(container) } },
)

/** 主动搜索功能模块统一入口。 */
@Composable
fun SearchEntry(
    viewModel: SearchViewModel,
    contentPadding: PaddingValues,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
    @Suppress("UNUSED_PARAMETER") onSettings: () -> Unit = {},
) {
    SearchScreen(
        viewModel = viewModel,
        contentPadding = contentPadding,
        onOpenVideo = onOpenVideo,
        onOpenAuthor = onOpenAuthor,
    )
}
