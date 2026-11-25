package com.smdaf.app.feature.author

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.smdaf.app.di.AppContainer
import com.smdaf.app.di.SimpleViewModelFactory
import com.smdaf.app.domain.PlaybackPlaylist

/** UP 主作者页功能模块统一入口。 */
@Composable
fun AuthorEntry(
    container: AppContainer,
    mid: Long,
    initialName: String = "",
    initialAvatar: String = "",
    isSelf: Boolean = false,
    onBack: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenPlaylist: ((PlaybackPlaylist, Int) -> Unit)? = null,
    onLogin: () -> Unit = {},
) {
    val authorViewModel: AuthorViewModel = viewModel(
        key = "author-$mid-$isSelf",
        factory = remember(container, mid, isSelf) {
            SimpleViewModelFactory {
                AuthorViewModel(
                    container = container,
                    mid = mid,
                    initialName = initialName,
                    initialAvatar = initialAvatar,
                    isSelf = isSelf,
                )
            }
        },
    )
    AuthorScreen(
        viewModel = authorViewModel,
        onBack = onBack,
        onOpenVideo = onOpenVideo,
        onOpenPlaylist = onOpenPlaylist,
        onLogin = onLogin,
    )
}
