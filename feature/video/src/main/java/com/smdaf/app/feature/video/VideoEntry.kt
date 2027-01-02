package com.smdaf.app.feature.video

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.VideoTransitionStyle
import com.smdaf.app.feature.video.player.ActivePlaybackHost
import com.smdaf.app.feature.video.player.PlaybackRuntime
import com.smdaf.app.feature.video.player.ui.PlayerFullscreenMode
import com.smdaf.app.navigation.VideoTransitionSeed

/** 视频详情与播放功能模块统一入口。 */
@Composable
fun VideoEntry(
    viewModel: VideoViewModel,
    playbackRuntime: PlaybackRuntime,
    activePlayback: ActivePlaybackHost,
    blockedAuthorMid: Long? = null,
    initialCoverUrl: String = "",
    autoPlay: Boolean = false,
    ownsDisplay: Boolean = true,
    blockedByMiniPlayer: Boolean = false,
    deferPlaybackTakeover: Boolean = false,
    allowMinimizeOnBack: Boolean = true,
    fullscreenMode: PlayerFullscreenMode? = null,
    fullscreenExitNonce: Int = 0,
    onEnterFullscreen: ((Boolean) -> Unit)? = null,
    onExitFullscreen: (() -> Unit)? = null,
    onExpandSettled: () -> Unit = {},
    onRequestManualTakeover: () -> Unit = {},
    exitFrame: ImageBitmap? = null,
    closeTarget: VideoCloseTarget? = null,
    onFolded: () -> Unit = {},
    sharedTransitionKey: String = "",
    coverPlaceholderKey: String = "",
    transitionSeed: VideoTransitionSeed = VideoTransitionSeed(),
    videoTransitionStyle: VideoTransitionStyle = VideoTransitionStyle.DEFAULT,
    onBack: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
    onOpenSettings: () -> Unit,
    onLogin: () -> Unit = {},
    onOpenSearch: (String) -> Unit = {},
    onSwitchVideo: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onOpenVideo: (String, String) -> Unit = { id, cover -> onSwitchVideo(id, cover, false) },
    onOpenPlaylist: ((PlaybackPlaylist, Int, Boolean) -> Unit)? = null,
    onSelectQueueItem: ((PlaylistItem, Boolean) -> Unit)? = null,
    onDownloadKeyChanged: (String?) -> Unit = {},
) {
    VideoScreen(
        viewModel = viewModel,
        playbackRuntime = playbackRuntime,
        activePlayback = activePlayback,
        blockedAuthorMid = blockedAuthorMid,
        initialCoverUrl = initialCoverUrl,
        autoPlay = autoPlay,
        ownsDisplay = ownsDisplay,
        blockedByMiniPlayer = blockedByMiniPlayer,
        deferPlaybackTakeover = deferPlaybackTakeover,
        allowMinimizeOnBack = allowMinimizeOnBack,
        fullscreenMode = fullscreenMode,
        fullscreenExitNonce = fullscreenExitNonce,
        onEnterFullscreen = onEnterFullscreen,
        onExitFullscreen = onExitFullscreen,
        onExpandSettled = onExpandSettled,
        onRequestManualTakeover = onRequestManualTakeover,
        exitFrame = exitFrame,
        closeTarget = closeTarget,
        onFolded = onFolded,
        sharedTransitionKey = sharedTransitionKey,
        coverPlaceholderKey = coverPlaceholderKey,
        transitionSeed = transitionSeed,
        videoTransitionStyle = videoTransitionStyle,
        onBack = onBack,
        onOpenSettings = onOpenSettings,
        onOpenAuthor = onOpenAuthor,
        onLogin = onLogin,
        onOpenSearch = onOpenSearch,
        onOpenVideo = onOpenVideo,
        onSwitchVideo = onSwitchVideo,
        onOpenPlaylist = onOpenPlaylist,
        onSelectQueueItem = onSelectQueueItem,
        onDownloadKeyChanged = onDownloadKeyChanged,
    )
}
