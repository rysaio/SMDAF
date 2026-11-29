package com.smdaf.app.feature.library

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.smdaf.app.navigation.LibrarySubPage
import com.smdaf.app.di.AppContainer
import com.smdaf.app.di.SimpleViewModelFactory

/** 创建并缓存片库（历史记录与收藏夹）ViewModel。 */
@Composable
fun rememberLibraryViewModel(container: AppContainer): LibraryViewModel = viewModel(
    key = "library",
    factory = remember(container) { SimpleViewModelFactory { LibraryViewModel(container) } },
)

/** 我的片库（历史记录、收藏夹与个人中心）功能模块统一入口。 */
@Composable
fun LibraryEntry(
    viewModel: LibraryViewModel,
    contentPadding: PaddingValues,
    page: LibrarySubPage?,
    onOpenPage: (LibrarySubPage) -> Unit,
    onBack: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String, Boolean) -> Unit = { _, _, _, _ -> },
    onLogin: () -> Unit = {},
    onSettings: () -> Unit,
) {
    LibraryScreen(
        viewModel = viewModel,
        contentPadding = contentPadding,
        page = page,
        onOpenPage = onOpenPage,
        onBack = onBack,
        onOpenVideo = onOpenVideo,
        onOpenAuthor = onOpenAuthor,
        onLogin = onLogin,
        onSettings = onSettings,
    )
}
