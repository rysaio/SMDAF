package com.smdaf.app.feature.video

import com.smdaf.app.data.playlist.PlaybackQueueStore
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.navigation.AppNavigator
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.navigation.tab

fun continuePlaybackQueue(
    endedBvid: String,
    settings: SmdafSettings,
    queue: PlaybackQueueStore,
    route: AppRoute?,
    openDetailItem: (PlaylistItem, Boolean) -> Unit,
    openMiniItem: (PlaylistItem, Boolean) -> Unit,
) {
    if (settings.playerSingleLoop || queue.activePlaylist.value?.currentItem()?.bvid != endedBvid) return
    when (route) {
        is AppRoute.Video -> {
            if (route.bvid != endedBvid) return
            val next = queue.advanceNext() ?: return
            openDetailItem(next, settings.autoPlayPlaylistSwitch)
        }
        AppRoute.Login, AppRoute.Settings -> Unit
        else -> {
            val canContinue = if (route == null) settings.backgroundPlayback else settings.miniPlayerOnExit
            if (!canContinue) return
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

data class VideoExit<Frame>(
    val route: AppRoute.Video,
    val parents: List<AppRoute>,
    val target: VideoCloseTarget,
    val frame: Frame?,
) {
    fun displayStack(routes: List<AppRoute>): List<AppRoute> =
        if (routes == parents) routes + route else routes
}

fun <Frame : Any> popWithVideoFrame(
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
