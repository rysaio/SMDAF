package com.smdaf.app.feature.search

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.smdaf.app.di.AppContainer
import com.smdaf.app.di.SimpleViewModelFactory
import com.smdaf.app.domain.PlaybackPlaylist

/** 创建并缓存主动搜索页 ViewModel。 */
@Composable
fun rememberSearchViewModel(container: AppContainer): SearchViewModel = viewModel(
    key = "search",
    factory = remember(container) { SimpleViewModelFactory { SearchViewModel(container) } },
)

/** 创建并缓存画像推送测试 ViewModel。 */
@Composable
fun rememberRecommendLabViewModel(container: AppContainer): RecommendLabViewModel = viewModel(
    key = "recommend_lab",
    factory = remember(container) { SimpleViewModelFactory { RecommendLabViewModel(container) } },
)

/** 主动发现页功能模块统一入口。 */
@Composable
fun SearchEntry(
    viewModel: SearchViewModel,
    contentPadding: PaddingValues,
    onOpenSearchResults: (String) -> Unit = {},
    onOpenRecommendLab: () -> Unit = {},
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
    @Suppress("UNUSED_PARAMETER") onSettings: () -> Unit = {},
) {
    SearchScreen(
        viewModel = viewModel,
        contentPadding = contentPadding,
        onOpenSearchResults = onOpenSearchResults,
        onOpenRecommendLab = onOpenRecommendLab,
        onOpenVideo = onOpenVideo,
        onOpenAuthor = onOpenAuthor,
    )
}

/** 独立搜索结果页功能模块统一入口。 */
@Composable
fun SearchResultsEntry(
    viewModel: SearchViewModel,
    query: String,
    onBack: () -> Unit,
    onUpdateQueryRoute: (String) -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
) {
    SearchResultsScreen(
        viewModel = viewModel,
        query = query,
        onBack = onBack,
        onUpdateQueryRoute = onUpdateQueryRoute,
        onOpenVideo = onOpenVideo,
        onOpenAuthor = onOpenAuthor,
    )
}

/** 推送画像测试实验室统一入口。 */
@Composable
fun RecommendLabEntry(
    viewModel: RecommendLabViewModel,
    onBack: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenPlaylist: ((PlaybackPlaylist, Int) -> Unit)? = null,
) {
    RecommendLabScreen(
        viewModel = viewModel,
        onBack = onBack,
        onOpenVideo = onOpenVideo,
        onOpenPlaylist = onOpenPlaylist,
    )
}
