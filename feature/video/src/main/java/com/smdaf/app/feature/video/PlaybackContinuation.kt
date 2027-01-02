package com.smdaf.app.feature.video

import com.smdaf.app.data.playlist.PlaybackQueueStore
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.domain.VideoSeasonInfo
import com.smdaf.app.domain.normalizeChronologicalOrder
import com.smdaf.app.navigation.AppNavigator
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.navigation.isSettings
import com.smdaf.app.navigation.tab

fun VideoSeasonInfo.asPlaybackPlaylist(
    creatorName: String,
    currentBvid: String,
    reverseOrder: Boolean = true,
): PlaybackPlaylist? {
    if (episodes.none { it.bvid == currentBvid }) return null
    return PlaybackPlaylist(
        id = "season-$seasonId",
        title = title,
        subtitle = creatorName,
        sourceType = PlaylistSourceType.AUTHOR_COLLECTION,
        items = episodes.normalizeChronologicalOrder(),
        reverseOrder = reverseOrder,
    ).jumpTo(currentBvid)
}

fun PlaybackQueueStore.shouldPlaySuccessor(settings: SmdafSettings): Boolean =
    nextIsPlayNext || settings.playerListLoop ||
        activePlaylist.value?.sourceType?.isNativeCollectionOrSeries == true || settings.autoPlayOnOpen

/**
 * 判定当前起播是否属于在已激活的 `LOCAL_DOWNLOADS` 队列同视频页内切到在线其他分 P：
 * 此时 `downloadKey == null` 但当前队列项仍为同一 `bvid`，必须保留本地下载队列而不被单条在线 `SESSION_TRAIL` 覆盖。
 */
fun shouldPreserveLocalDownloadsQueue(
    activePlaylist: PlaybackPlaylist?,
    basePlaylist: PlaybackPlaylist?,
    bvid: String,
    downloadKey: String?,
): Boolean {
    if (!downloadKey.isNullOrBlank()) return false
    val isLocalQueue = activePlaylist?.sourceType == PlaylistSourceType.LOCAL_DOWNLOADS ||
        basePlaylist?.sourceType == PlaylistSourceType.LOCAL_DOWNLOADS
    return isLocalQueue &&
        (activePlaylist?.currentItem()?.bvid == bvid || basePlaylist?.currentItem()?.bvid == bvid)
}

/**
 * 判定在播放列表/合集内手动切换视频时是否自动起播：
 * - 全屏播放态切集直接起播以保持全屏连续观影；
 * - B 站原生合集或系列内，若上一视频正在播放，则无论「进入视频直接播放」是否开启均直接起播；
 * - 若上一视频未在播放，或属于非原生合集/系列的普通播放列表，则遵循「进入视频直接播放」设置。
 */
fun shouldAutoPlayOnPlaylistSwitch(
    sourceType: PlaylistSourceType?,
    wasPreviousPlaying: Boolean,
    autoPlayOnOpen: Boolean,
    inFullscreen: Boolean = false,
): Boolean = if (inFullscreen || (sourceType?.isNativeCollectionOrSeries == true && wasPreviousPlaying)) {
    true
} else {
    autoPlayOnOpen
}

/**
 * 判断当前播放队列是否存在可切换的下一视频（供系统媒体会话「下一首」按键使用）：
 * 队列须至少包含 2 个视频，且按当前顺序存在下一项（或开启列表循环时可回绕至队首且与当前视频不同）。
 */
fun canSkipToNextInPlaybackQueue(
    currentBvid: String,
    playlist: PlaybackPlaylist?,
    wrapAround: Boolean,
): Boolean {
    if (playlist == null) return false
    val ordered = playlist.orderedItems()
    if (ordered.size <= 1) return false
    val aligned = if (currentBvid.isNotBlank() && ordered.any { it.itemKey == currentBvid || it.bvid == currentBvid }) {
        playlist.jumpTo(currentBvid)
    } else {
        playlist
    }
    val nextIdx = aligned.nextIndex(wrapAround = wrapAround) ?: return false
    val nextItem = aligned.orderedItems()[nextIdx]
    return currentBvid.isBlank() || nextItem.itemKey != currentBvid
}

/**
 * 判定 Media3 原生播放列表切集（系统弹窗下一集/上一集、后台或前台自动续播）时，是否应同步替换当前栈顶视频详情页：
 * - 独立全屏播放层活跃时不触发详情路由重建（播放层原地无缝切集，退出全屏时一次性追齐路由）；
 * - 当前栈顶必须是另一个视频详情页（`bvid != nextBvid` 或 `downloadKey != nextDownloadKey`）；
 * - 若开启「进入新视频保持小窗」且存在属于其他视频的活跃悬浮小窗，则不劫持当前未播放的新视频详情页。
 */
fun shouldReplaceVideoRouteOnQueueTransition(
    currentRoute: AppRoute?,
    pinnedMiniBvid: String?,
    nextBvid: String,
    inFullscreen: Boolean = false,
    nextDownloadKey: String? = null,
): Boolean {
    if (inFullscreen || nextBvid.isBlank()) return false
    val videoRoute = currentRoute as? AppRoute.Video ?: return false
    if (videoRoute.bvid == nextBvid && videoRoute.downloadKey == nextDownloadKey) return false
    val blockedByOtherMini = pinnedMiniBvid != null && pinnedMiniBvid != videoRoute.mediaKey
    return !blockedByOtherMini
}

/**
 * 供系统媒体弹窗/锁屏/线控「播放下一个」接口调用的播放队列切集逻辑：
 * - 严格按当前播放队列顺序推进（开启列表循环时末集回绕队首）；
 * - 无论前台详情页、前台小窗或后台播放，均切至下一视频并立即起播，同时保持视频详情路由同步。
 */
fun skipToNextInPlaybackQueue(
    currentBvid: String,
    settings: SmdafSettings,
    queue: PlaybackQueueStore,
    route: AppRoute?,
    openDetailItem: (PlaylistItem, Boolean) -> Unit,
    openMiniItem: (PlaylistItem, Boolean) -> Unit,
    inBackground: Boolean = false,
): PlaylistItem? {
    val playlist = queue.activePlaylist.value ?: return null
    val ordered = playlist.orderedItems()
    if (ordered.size <= 1) return null
    if (currentBvid.isNotBlank() &&
        playlist.currentItem()?.let { it.itemKey != currentBvid && it.bvid != currentBvid } != false &&
        ordered.any { it.itemKey == currentBvid || it.bvid == currentBvid }
    ) {
        queue.jumpTo(currentBvid)
    }
    val aligned = queue.activePlaylist.value ?: return null
    val nextIdx = aligned.nextIndex(wrapAround = settings.playerListLoop) ?: return null
    val candidate = aligned.orderedItems()[nextIdx]
    if (currentBvid.isNotBlank() && candidate.itemKey == currentBvid) return null
    val next = queue.advanceNext(wrapAround = settings.playerListLoop) ?: return null
    val routeKey = (route as? AppRoute.Video)?.let { it.downloadKey?.takeIf { k -> k.isNotBlank() } ?: it.bvid }
    val onSameVideoRoute = route is AppRoute.Video && (currentBvid.isBlank() || routeKey == currentBvid || route.bvid == currentBvid)
    if (inBackground) {
        openMiniItem(next, true)
        if (onSameVideoRoute) {
            openDetailItem(next, true)
        }
    } else if (onSameVideoRoute) {
        openDetailItem(next, true)
    } else {
        openMiniItem(next, true)
    }
    return next
}

fun continuePlaybackQueue(
    endedBvid: String,
    settings: SmdafSettings,
    queue: PlaybackQueueStore,
    route: AppRoute?,
    openDetailItem: (PlaylistItem, Boolean) -> Unit,
    openMiniItem: (PlaylistItem, Boolean) -> Unit,
    inBackground: Boolean = false,
    replayCurrent: () -> Unit = {},
    inFullscreen: Boolean = false,
    openFullscreenItem: ((PlaylistItem, Boolean) -> Unit)? = null,
) {
    val playlist = queue.activePlaylist.value ?: return
    val currentItem = playlist.currentItem() ?: return
    if (settings.playerSingleLoop || (currentItem.itemKey != endedBvid && currentItem.bvid != endedBvid)) return
    val endedKey = currentItem.itemKey
    val autoPlayNext = inBackground ||
        route?.isSettings == true ||
        inFullscreen ||
        queue.shouldPlaySuccessor(settings)
    val routeKey = (route as? AppRoute.Video)?.let { it.downloadKey?.takeIf { k -> k.isNotBlank() } ?: it.bvid }
    if (inBackground) {
        // 退入后台（ON_STOP）时 Compose 路由层停止重组，必须由 ActivePlaybackHost 直接加载并续播下一集，
        // 同时若栈顶为当前视频页则同步推进导航栈，确保回到前台时无缝承接新剧集。
        if (!settings.backgroundPlayback) return
        if (route == AppRoute.Login) return
        val next = queue.advanceNext(wrapAround = settings.playerListLoop) ?: return
        if (next.itemKey == endedKey) {
            replayCurrent()
            return
        }
        openMiniItem(next, autoPlayNext)
        if (!inFullscreen && route is AppRoute.Video && (routeKey == endedKey || route.bvid == endedBvid)) {
            openDetailItem(next, autoPlayNext)
        }
        return
    }
    if (inFullscreen && route is AppRoute.Video) {
        // 独立全屏播放层活跃时直接在播放层切集，不重建详情路由
        val next = queue.advanceNext(wrapAround = settings.playerListLoop) ?: return
        if (next.itemKey == endedKey) {
            replayCurrent()
        } else {
            (openFullscreenItem ?: openMiniItem)(next, autoPlayNext)
        }
        return
    }
    when (route) {
        is AppRoute.Video -> {
            if (routeKey != endedKey && route.bvid != endedBvid) return
            val next = queue.advanceNext(wrapAround = settings.playerListLoop) ?: return
            if (next.itemKey == endedKey) {
                replayCurrent()
            } else {
                openDetailItem(next, autoPlayNext)
            }
        }
        AppRoute.Login -> Unit
        else -> {
            val canContinue = if (route == null) settings.backgroundPlayback else route.isSettings || settings.miniPlayerOnExit
            if (!canContinue) return
            val next = queue.advanceNext(wrapAround = settings.playerListLoop) ?: return
            if (next.itemKey == endedKey) {
                replayCurrent()
            } else {
                openMiniItem(next, autoPlayNext)
            }
        }
    }
}

data class VideoCloseTarget(val toMiniPlayer: Boolean, val aboveBottomBar: Boolean)

/**
 * 判定打开新视频时是否应先关闭当前悬浮小窗：
 * - 无小窗或目标视频即当前小窗视频时不关闭（复用原小窗无缝展开）；
 * - 关闭「持久小窗」时始终关闭旧小窗；
 * - 开启「绝对持久小窗」时（与持久小窗同时开启），无论外层或视频页内打开新视频均保持小窗，直到手动起播或关闭；
 * - 普通「持久小窗」模式下：若从外层页面（非视频详情页）进入新视频且开启「进入视频直接播放」，
 *   则不阻止新视频起播，直接关闭旧小窗并开始播放新视频；其余情况保持小窗。
 */
fun shouldDismissMiniPlayerOnVideoOpen(
    fromVideo: Boolean,
    activeMiniBvid: String?,
    targetBvid: String,
    keepMiniPlayerOnNewVideo: Boolean,
    autoPlayOnOpen: Boolean,
    absoluteKeepMiniPlayer: Boolean = false,
): Boolean {
    if (activeMiniBvid == null || activeMiniBvid == targetBvid) return false
    if (!keepMiniPlayerOnNewVideo) return true
    if (absoluteKeepMiniPlayer) return false
    return !fromVideo && autoPlayOnOpen
}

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
        val leavingKey = leaving.mediaKey
        val hasOtherPinnedMini = pinnedMiniBvid != null && pinnedMiniBvid != leavingKey
        val target = videoCloseTarget(
            parent = stack.getOrNull(stack.lastIndex - 1),
            hasMini = miniEnabled && canShowMini(leavingKey),
            hasOtherPinnedMini = hasOtherPinnedMini,
            keepMiniOnVideoParent = keepMiniOnVideoParent,
        )
        val frame = when {
            target.toMiniPlayer -> {
                onPinMini(leavingKey)
                null
            }
            hasOtherPinnedMini -> null
            else -> freezeAndStop(leavingKey)
        }
        VideoExit(leaving, stack.dropLast(1), target, frame)
    } else null
    navigator.back()
    return exit
}
