package com.smdaf.app.feature.author

import androidx.compose.runtime.Composable
import com.smdaf.app.domain.PlaybackPlaylist

/** UP 主作者页功能模块统一入口。 */
@Composable
fun AuthorEntry(
    viewModel: AuthorViewModel,
    onBack: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenPlaylist: ((PlaybackPlaylist, Int) -> Unit)? = null,
    onLogin: () -> Unit = {},
) {
    AuthorScreen(
        viewModel = viewModel,
        onBack = onBack,
        onOpenVideo = onOpenVideo,
        onOpenPlaylist = onOpenPlaylist,
        onLogin = onLogin,
    )
}
