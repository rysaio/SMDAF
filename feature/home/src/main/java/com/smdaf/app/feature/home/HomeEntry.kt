package com.smdaf.app.feature.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import com.smdaf.app.ui.components.FeedChromeState

/** 首页关注页功能模块统一入口。 */
@Composable
fun HomeEntry(
    viewModel: HomeViewModel,
    contentPadding: PaddingValues,
    chromeState: FeedChromeState? = null,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
    onLogin: () -> Unit,
    onOpenAllSubscriptions: () -> Unit,
) {
    FollowingScreen(
        viewModel = viewModel,
        contentPadding = contentPadding,
        chromeState = chromeState,
        onOpenVideo = onOpenVideo,
        onOpenAuthor = onOpenAuthor,
        onLogin = onLogin,
        onOpenAllSubscriptions = onOpenAllSubscriptions,
    )
}
