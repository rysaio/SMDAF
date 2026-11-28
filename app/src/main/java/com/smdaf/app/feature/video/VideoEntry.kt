package com.smdaf.app.feature.video

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.smdaf.app.di.AppContainer
import com.smdaf.app.di.SimpleViewModelFactory
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.navigation.VideoTransitionSeed

/** 视频详情与播放功能模块统一入口。 */
@Composable
fun VideoEntry(
    container: AppContainer,
    bvid: String,
    blockedAuthorMid: Long? = null,
    initialCoverUrl: String = "",
    autoPlay: Boolean = false,
    sharedTransitionKey: String = "",
    coverPlaceholderKey: String = "",
    transitionSeed: VideoTransitionSeed = VideoTransitionSeed(),
    bottomBarRestoredVisible: Boolean = true,
    onClosingStart: () -> Unit = {},
    onBack: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
    onOpenSettings: () -> Unit,
    onLogin: () -> Unit = {},
    onSwitchVideo: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onOpenVideo: (String, String) -> Unit = { id, cover -> onSwitchVideo(id, cover, false) },
    onOpenPlaylist: ((PlaybackPlaylist, Int, Boolean) -> Unit)? = null,
) {
    val videoViewModel: VideoViewModel = viewModel(
        key = "video-$bvid",
        factory = remember(container, bvid) {
            SimpleViewModelFactory { VideoViewModel(container, bvid) }
        },
    )
    VideoScreen(
        viewModel = videoViewModel,
        playbackRuntime = container.playbackRuntime,
        activePlayback = container.activePlayback,
        blockedAuthorMid = blockedAuthorMid,
        initialCoverUrl = initialCoverUrl,
        autoPlay = autoPlay,
        sharedTransitionKey = sharedTransitionKey,
        coverPlaceholderKey = coverPlaceholderKey,
        transitionSeed = transitionSeed,
        bottomBarRestoredVisible = bottomBarRestoredVisible,
        onClosingStart = onClosingStart,
        onBack = onBack,
        onOpenSettings = onOpenSettings,
        onOpenAuthor = onOpenAuthor,
        onLogin = onLogin,
        onOpenVideo = onOpenVideo,
        onSwitchVideo = onSwitchVideo,
        onOpenPlaylist = onOpenPlaylist,
    )
}
