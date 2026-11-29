package com.smdaf.app.feature.video

import com.smdaf.app.data.playlist.PlaybackQueueStore
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.navigation.AppNavigator
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.navigation.tab

internal fun continuePlaybackQueue(
    endedBvid: String,
    settings: SmdafSettings,
    queue: PlaybackQueueStore,
    navigator: AppNavigator,
    openMiniItem: (PlaylistItem, Boolean) -> Unit,
) {
    if (settings.playerSingleLoop || queue.activePlaylist.value?.currentItem()?.bvid != endedBvid) return
    when (val page = navigator.current) {
        is AppRoute.Video -> {
            if (page.bvid != endedBvid) return
            val next = queue.advanceNext() ?: return
            navigator.replaceTopVideo(next.bvid, next.coverUrl, autoPlay = settings.autoPlayPlaylistSwitch)
        }
        AppRoute.Login, AppRoute.Settings -> Unit
        else -> {
            if (!settings.miniPlayerOnExit) return
            val next = queue.advanceNext() ?: return
            openMiniItem(next, settings.autoPlayPlaylistSwitch)
        }
    }
}

data class VideoCloseTarget(val toMiniPlayer: Boolean, val aboveBottomBar: Boolean)

internal fun videoCloseTarget(parent: AppRoute?, hasMini: Boolean) = VideoCloseTarget(
    toMiniPlayer = hasMini && parent != null && parent !is AppRoute.Video &&
        parent != AppRoute.Settings && parent != AppRoute.Login,
    aboveBottomBar = parent?.tab != null,
)

internal data class VideoExit<Frame>(
    val route: AppRoute.Video,
    val parents: List<AppRoute>,
    val target: VideoCloseTarget,
    val frame: Frame?,
) {
    fun displayStack(routes: List<AppRoute>): List<AppRoute> =
        if (routes == parents) routes + route else routes
}

internal fun <Frame : Any> popWithVideoFrame(
    navigator: AppNavigator,
    miniEnabled: Boolean,
    canShowMini: (String) -> Boolean,
    freezeAndStop: (String) -> Frame?,
): VideoExit<Frame>? {
    val stack = navigator.routes.value
    val leaving = stack.last()
    val exit = if (leaving is AppRoute.Video) {
        val target = videoCloseTarget(stack.getOrNull(stack.lastIndex - 1), miniEnabled && canShowMini(leaving.bvid))
        val frame = if (target.toMiniPlayer) null else freezeAndStop(leaving.bvid)
        VideoExit(leaving, stack.dropLast(1), target, frame)
    } else null
    navigator.back()
    return exit
}
