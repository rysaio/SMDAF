package com.smdaf.app.feature.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.smdaf.app.di.AppContainer
import com.smdaf.app.di.SimpleViewModelFactory

/** 创建并缓存首页关注页 ViewModel。 */
@Composable
fun rememberHomeViewModel(container: AppContainer): HomeViewModel = viewModel(
    key = "home",
    factory = remember(container) { SimpleViewModelFactory { HomeViewModel(container) } },
)

/** 首页关注页功能模块统一入口。 */
@Composable
fun HomeEntry(
    viewModel: HomeViewModel,
    contentPadding: PaddingValues,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
    onLogin: () -> Unit,
    onSettings: () -> Unit,
) {
    FollowingScreen(
        viewModel = viewModel,
        contentPadding = contentPadding,
        onOpenVideo = onOpenVideo,
        onOpenAuthor = onOpenAuthor,
        onLogin = onLogin,
        onSettings = onSettings,
    )
}
