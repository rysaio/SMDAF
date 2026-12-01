package com.smdaf.app.feature.search

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import com.smdaf.app.domain.PlaybackPlaylist

/** 主动发现页功能模块统一入口。 */
@Composable
fun SearchEntry(
    viewModel: SearchViewModel,
    contentPadding: PaddingValues,
    onOpenSearchResults: (String) -> Unit = {},
    onOpenRecommendLab: () -> Unit = {},
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
    onBack: () -> Unit,
) {
    SearchScreen(
        onBack = onBack,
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
