package com.smdaf.app.feature.video

import com.smdaf.app.data.playlist.PlaybackQueueStore
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.navigation.AppNavigator
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.navigation.isSettings
import com.smdaf.app.navigation.tab

internal sealed interface NextEpisodeTarget {
    data class QueueItem(val item: PlaylistItem) : NextEpisodeTarget
    data class CollectionItem(val collection: PlaybackPlaylist, val nextIndex: Int) : NextEpisodeTarget
}

/**
 * 解析播放器「下一集」按键目标：
 * - 优先从当前播放队列（`activePlaylist`）取下一条（开启列表循环时支持首尾回绕）；
 * - 若播放队列无下一条，再回退到当前视频所属的 B 站原生合集/系列下一集。
 */
internal fun resolveNextEpisodeTarget(
    currentBvid: String,
    activePlaylist: PlaybackPlaylist?,
    nativeCollection: PlaybackPlaylist?,
    wrapAround: Boolean,
): NextEpisodeTarget? {
    if (activePlaylist != null) {
        val ordered = activePlaylist.orderedItems()
        val aligned = if (ordered.any { it.bvid == currentBvid }) {
            activePlaylist.jumpTo(currentBvid)
        } else {
            activePlaylist
        }
        val nextIdx = aligned.nextIndex(wrapAround = wrapAround)
        if (nextIdx != null) {
            val nextItem = aligned.orderedItems()[nextIdx]
            if (nextItem.bvid != currentBvid) {
                return NextEpisodeTarget.QueueItem(nextItem)
            }
        }
    }
    if (nativeCollection != null) {
        val aligned = nativeCollection.jumpTo(currentBvid)
        val nextIdx = aligned.nextIndex(wrapAround = wrapAround)
        if (nextIdx != null) {
            val nextItem = aligned.orderedItems()[nextIdx]
            if (nextItem.bvid != currentBvid) {
                return NextEpisodeTarget.CollectionItem(aligned, nextIdx)
            }
        }
    }
    return null
}

/**
 * 判定在播放列表/合集内手动切换视频时是否自动起播：
 * - B 站原生合集或系列内，若上一视频正在播放，则无论「进入视频直接播放」是否开启均直接起播；
 * - 若上一视频未在播放，或属于非原生合集/系列的普通播放列表，则遵循「进入视频直接播放」设置。
 */
fun shouldAutoPlayOnPlaylistSwitch(
    sourceType: PlaylistSourceType?,
    wasPreviousPlaying: Boolean,
    autoPlayOnOpen: Boolean,
): Boolean = if (sourceType?.isNativeCollectionOrSeries == true && wasPreviousPlaying) {
    true
} else {
    autoPlayOnOpen
}

fun continuePlaybackQueue(
    endedBvid: String,
    settings: SmdafSettings,
    queue: PlaybackQueueStore,
    route: AppRoute?,
    openDetailItem: (PlaylistItem, Boolean) -> Unit,
    openMiniItem: (PlaylistItem, Boolean) -> Unit,
) {
    val playlist = queue.activePlaylist.value ?: return
    if (settings.playerSingleLoop || playlist.currentItem()?.bvid != endedBvid) return
    val autoPlayNext = settings.playerListLoop ||
        playlist.sourceType.isNativeCollectionOrSeries ||
        settings.autoPlayOnOpen
    when (route) {
        is AppRoute.Video -> {
            if (route.bvid != endedBvid) return
            val next = queue.advanceNext(wrapAround = settings.playerListLoop) ?: return
            openDetailItem(next, autoPlayNext)
        }
        AppRoute.Login, AppRoute.Settings, is AppRoute.SettingsPage -> Unit
        else -> {
            val canContinue = if (route == null) settings.backgroundPlayback else settings.miniPlayerOnExit
            if (!canContinue) return
            val next = queue.advanceNext(wrapAround = settings.playerListLoop) ?: return
            openMiniItem(next, autoPlayNext)
        }
    }
}

data class VideoCloseTarget(val toMiniPlayer: Boolean, val aboveBottomBar: Boolean)

/**
 * 判定关闭视频页时的收缩目标：
 * - 允许连续跳转视频退出到上一层 `AppRoute.Video` 时按 [keepMiniOnVideoParent] 决定是否保留内层 MiniPlayer；
 * - 若已存在另一个活跃的内层 MiniPlayer（`hasOtherPinnedMini == true`），则不再创建第二个 MiniPlayer，维持唯一小窗约束。
 */
internal fun videoCloseTarget(
    parent: AppRoute?,
    hasMini: Boolean,
    hasOtherPinnedMini: Boolean = false,
    keepMiniOnVideoParent: Boolean = false,
) = VideoCloseTarget(
    toMiniPlayer = hasMini && !hasOtherPinnedMini && parent != null &&
        !parent.isSettings && parent != AppRoute.Login &&
        (keepMiniOnVideoParent || parent !is AppRoute.Video),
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
    pinnedMiniBvid: String? = null,
    keepMiniOnVideoParent: Boolean = false,
    onPinMini: (String) -> Unit = {},
    freezeAndStop: (String) -> Frame?,
): VideoExit<Frame>? {
    val stack = navigator.routes.value
    val leaving = stack.last()
    val exit = if (leaving is AppRoute.Video) {
        val hasOtherPinnedMini = pinnedMiniBvid != null && pinnedMiniBvid != leaving.bvid
        val target = videoCloseTarget(
            parent = stack.getOrNull(stack.lastIndex - 1),
            hasMini = miniEnabled && canShowMini(leaving.bvid),
            hasOtherPinnedMini = hasOtherPinnedMini,
            keepMiniOnVideoParent = keepMiniOnVideoParent,
        )
        val frame = when {
            target.toMiniPlayer -> {
                onPinMini(leaving.bvid)
                null
            }
            hasOtherPinnedMini -> null
            else -> freezeAndStop(leaving.bvid)
        }
        VideoExit(leaving, stack.dropLast(1), target, frame)
    } else null
    navigator.back()
    return exit
}
