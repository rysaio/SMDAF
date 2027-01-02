package com.smdaf.app.feature.search

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.smdaf.app.ui.components.FeedChromeState

/** 发现页功能模块统一入口。 */
@Composable
fun DiscoverEntry(
    viewModel: DiscoverViewModel,
    contentPadding: PaddingValues,
    topContentPadding: Dp = 0.dp,
    chromeState: FeedChromeState? = null,
    isActive: Boolean = true,
    dualColumn: Boolean = false,
    scrollToTopNonce: Int = 0,
    bottomReselectNonce: Int = 0,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
    onLogin: () -> Unit = {},
) {
    DiscoverScreen(
        viewModel = viewModel,
        contentPadding = contentPadding,
        topContentPadding = topContentPadding,
        chromeState = chromeState,
        isActive = isActive,
        dualColumn = dualColumn,
        scrollToTopNonce = scrollToTopNonce,
        bottomReselectNonce = bottomReselectNonce,
        onOpenVideo = onOpenVideo,
        onOpenAuthor = onOpenAuthor,
        onLogin = onLogin,
    )
}
