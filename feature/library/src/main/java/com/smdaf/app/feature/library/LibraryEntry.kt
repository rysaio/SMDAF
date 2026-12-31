package com.smdaf.app.feature.library

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import com.smdaf.app.domain.BilibiliFavoriteFolder
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.navigation.LibrarySubPage

/** 我的片库（历史记录、收藏夹、下载与个人中心）功能模块统一入口。 */
@Composable
fun LibraryEntry(
    viewModel: LibraryViewModel,
    contentPadding: PaddingValues,
    page: LibrarySubPage?,
    onOpenPage: (LibrarySubPage) -> Unit,
    onBack: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String, Boolean) -> Unit = { _, _, _, _ -> },
    onOpenFavoriteFolder: (BilibiliFavoriteFolder) -> Unit = {},
    onLogin: () -> Unit = {},
    onSettings: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    LibraryScreen(
        viewModel = viewModel,
        contentPadding = contentPadding,
        page = page,
        onOpenPage = onOpenPage,
        onBack = onBack,
        onOpenVideo = onOpenVideo,
        onOpenAuthor = onOpenAuthor,
        onOpenFavoriteFolder = onOpenFavoriteFolder,
        onLogin = onLogin,
        onSettings = onSettings,
        onOpenDownloads = onOpenDownloads,
    )
}

/** 单个收藏夹内部视频与批量管理入口。 */
@Composable
fun FavoriteFolderEntry(
    viewModel: FavoriteFolderViewModel,
    onBack: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onOpenPlaylist: ((PlaybackPlaylist, Int) -> Unit)? = null,
) {
    FavoriteFolderScreen(
        viewModel = viewModel,
        onBack = onBack,
        onOpenVideo = onOpenVideo,
        onOpenAuthor = onOpenAuthor,
        onOpenPlaylist = onOpenPlaylist,
    )
}
