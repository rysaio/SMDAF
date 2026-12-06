package com.smdaf.app.feature.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.smdaf.app.ui.components.FeedChromeState

/** 首页关注页功能模块统一入口。 */
@Composable
fun HomeEntry(
    viewModel: HomeViewModel,
    contentPadding: PaddingValues,
    chromeState: FeedChromeState? = null,
    topChromeHeight: Dp = 0.dp,
    isActive: Boolean = true,
    horizontalPagerEnabled: Boolean = false,
    compactStripRevealEnabled: Boolean = true,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
    onLogin: () -> Unit,
    onOpenAllSubscriptions: () -> Unit,
) {
    FollowingScreen(
        viewModel = viewModel,
        contentPadding = contentPadding,
        chromeState = chromeState,
        topChromeHeight = topChromeHeight,
        isActive = isActive,
        horizontalPagerEnabled = horizontalPagerEnabled,
        compactStripRevealEnabled = compactStripRevealEnabled,
        onOpenVideo = onOpenVideo,
        onOpenAuthor = onOpenAuthor,
        onLogin = onLogin,
        onOpenAllSubscriptions = onOpenAllSubscriptions,
    )
}
