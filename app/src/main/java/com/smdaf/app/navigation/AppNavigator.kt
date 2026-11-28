package com.smdaf.app.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/** 点击视频卡片或悬浮小窗时采集的屏幕坐标矩形，供独立视频画布从原位置平滑起势。 */
@Serializable
data class VideoLaunchRect(
    val leftPx: Float = 0f,
    val topPx: Float = 0f,
    val widthPx: Float = 0f,
    val heightPx: Float = 0f,
) {
    val isValid: Boolean
        get() = widthPx > 0f && heightPx > 0f
}

/**
 * 列表视频卡片或悬浮小窗到播放详情页的预填信息与起势坐标：
 * 让播放页在第 0 帧即渲染真实标题、UP 主与元信息，并由独立视频画布自原封面位置平滑平移到位。
 */
@Serializable
data class VideoTransitionSeed(
    val title: String = "",
    val creatorName: String = "",
    val creatorId: Long = 0L,
    val creatorAvatar: String = "",
    val publishedAtEpochSeconds: Long = 0L,
    val viewCount: Long = 0L,
    val cardTransitionKey: String = "",
    val coverTransitionKey: String = "",
    val coverPlaceholderKey: String = "",
    val launchRect: VideoLaunchRect = VideoLaunchRect(),
    val isFromMiniPlayer: Boolean = false,
) {
    val hasSharedTransition: Boolean
        get() = cardTransitionKey.isNotBlank() || coverTransitionKey.isNotBlank() || launchRect.isValid
}

@Serializable
sealed interface AppRoute : NavKey {
    @Serializable
    data object Following : AppRoute

    @Serializable
    data object Search : AppRoute

    @Serializable
    data class SearchResults(val query: String) : AppRoute

    @Serializable
    data object RecommendLab : AppRoute

    @Serializable
    data object Library : AppRoute

    @Serializable
    data object Settings : AppRoute

    @Serializable
    data object Login : AppRoute

    @Serializable
    data class Video(
        val bvid: String,
        val blockedAuthorMid: Long? = null,
        val initialCoverUrl: String = "",
        val autoPlay: Boolean = false,
        val sharedTransitionKey: String = "",
        val coverPlaceholderKey: String = "",
        val transitionSeed: VideoTransitionSeed = VideoTransitionSeed(),
    ) : AppRoute {
        val effectiveCoverTransitionKey: String
            get() = transitionSeed.coverTransitionKey.ifBlank { sharedTransitionKey }

        val effectiveCardTransitionKey: String
            get() = transitionSeed.cardTransitionKey

        val effectiveCoverPlaceholderKey: String
            get() = transitionSeed.coverPlaceholderKey.ifBlank { coverPlaceholderKey }

        val hasSharedBoundsTransition: Boolean
            get() = effectiveCardTransitionKey.isNotBlank() || effectiveCoverTransitionKey.isNotBlank()
    }

    @Serializable
    data class Author(
        val mid: Long,
        val initialName: String = "",
        val initialAvatar: String = "",
        val isSelf: Boolean = false,
    ) : AppRoute
}

private data class PendingVideoTransition(
    val bvid: String,
    val seed: VideoTransitionSeed,
)

class AppNavigator {
    private val backStack = MutableStateFlow<List<AppRoute>>(listOf(AppRoute.Following))
    val routes: StateFlow<List<AppRoute>> = backStack.asStateFlow()
    private var pendingVideoTransition: PendingVideoTransition? = null
    private var closingTopVideoBvid: String? = null

    val current: AppRoute
        get() = backStack.value.last()

    /** 标记当前栈顶视频进入关闭收尾动画；若用户在动画结束前提前触发新导航，可无痕丢弃该关闭中路由。 */
    fun markTopVideoClosing(bvid: String) {
        if ((current as? AppRoute.Video)?.bvid == bvid) {
            closingTopVideoBvid = bvid
        }
    }

    /** 关闭动画正常结束时弹出对应的关闭中视频路由（若已被提前导航替换则幂等返回 false）。 */
    fun finishTopVideoClosing(bvid: String): Boolean {
        val matches = (current as? AppRoute.Video)?.bvid == bvid && closingTopVideoBvid == bvid
        if (!matches) return false
        closingTopVideoBvid = null
        return back()
    }

    private fun dropClosingTopVideoIfNeeded() {
        val closing = closingTopVideoBvid ?: return
        closingTopVideoBvid = null
        if ((current as? AppRoute.Video)?.bvid == closing && backStack.value.size > 1) {
            backStack.value = backStack.value.dropLast(1)
        }
    }

    fun prepareVideoTransition(
        bvid: String,
        key: String,
        placeholderCacheKey: String = "",
    ) {
        val trimmedBvid = bvid.trim()
        val trimmedKey = key.trim()
        if (trimmedBvid.isBlank() || trimmedKey.isBlank()) {
            pendingVideoTransition = null
            return
        }
        pendingVideoTransition = PendingVideoTransition(
            bvid = trimmedBvid,
            seed = VideoTransitionSeed(
                coverTransitionKey = trimmedKey,
                coverPlaceholderKey = placeholderCacheKey.trim(),
            ),
        )
    }

    fun prepareVideoTransition(
        bvid: String,
        seed: VideoTransitionSeed,
    ) {
        val trimmedBvid = bvid.trim()
        val normalizedSeed = seed.copy(
            cardTransitionKey = seed.cardTransitionKey.trim(),
            coverTransitionKey = seed.coverTransitionKey.trim(),
            coverPlaceholderKey = seed.coverPlaceholderKey.trim(),
        )
        if (trimmedBvid.isBlank()) {
            pendingVideoTransition = null
            return
        }
        pendingVideoTransition = PendingVideoTransition(
            bvid = trimmedBvid,
            seed = normalizedSeed,
        )
    }

    private fun consumePendingVideoTransition(bvid: String): VideoTransitionSeed? {
        val pending = pendingVideoTransition
        pendingVideoTransition = null
        return pending?.takeIf { it.bvid == bvid.trim() }?.seed
    }

    fun selectRoot(route: AppRoute) {
        require(
            route == AppRoute.Following ||
                route == AppRoute.Search ||
                route == AppRoute.Library ||
                route == AppRoute.Settings,
        )
        pendingVideoTransition = null
        closingTopVideoBvid = null
        backStack.value = listOf(route)
    }

    fun push(route: AppRoute) {
        dropClosingTopVideoIfNeeded()
        backStack.value = backStack.value + route
    }

    fun openVideo(bvid: String, coverUrl: String = "") {
        openVideo(bvid = bvid, coverUrl = coverUrl, autoPlay = false)
    }

    fun openVideo(
        bvid: String,
        coverUrl: String,
        autoPlay: Boolean,
        sharedTransitionKey: String = "",
        coverPlaceholderKey: String = "",
        transitionSeed: VideoTransitionSeed? = null,
    ) {
        dropClosingTopVideoIfNeeded()
        val pending = consumePendingVideoTransition(bvid)
        val active = current
        if (active is AppRoute.Video && active.bvid == bvid) return
        val parentAuthorMid = (active as? AppRoute.Author)?.mid
        val baseSeed = transitionSeed ?: pending ?: VideoTransitionSeed()
        val resolvedCoverKey = sharedTransitionKey.ifBlank { baseSeed.coverTransitionKey }
        val resolvedPlaceholder = coverPlaceholderKey.ifBlank { baseSeed.coverPlaceholderKey }
        val mergedSeed = baseSeed.copy(
            coverTransitionKey = resolvedCoverKey,
            coverPlaceholderKey = resolvedPlaceholder,
        )
        push(
            AppRoute.Video(
                bvid = bvid,
                blockedAuthorMid = parentAuthorMid,
                initialCoverUrl = coverUrl,
                autoPlay = autoPlay,
                sharedTransitionKey = resolvedCoverKey,
                coverPlaceholderKey = resolvedPlaceholder,
                transitionSeed = mergedSeed,
            ),
        )
    }

    fun openAuthor(
        mid: Long,
        name: String = "",
        avatar: String = "",
        isSelf: Boolean = false,
    ) {
        if (mid <= 0L) return
        dropClosingTopVideoIfNeeded()
        val active = current
        if (active is AppRoute.Author && active.mid == mid && active.isSelf == isSelf) return
        if (!isSelf && blockedAuthorMidForCurrentVideo() == mid) return
        push(
            AppRoute.Author(
                mid = mid,
                initialName = name,
                initialAvatar = avatar,
                isSelf = isSelf,
            ),
        )
    }

    fun blockedAuthorMidForCurrentVideo(): Long? =
        (current as? AppRoute.Video)?.blockedAuthorMid

    fun openLogin() {
        dropClosingTopVideoIfNeeded()
        if (current == AppRoute.Login) return
        push(AppRoute.Login)
    }

    fun openRecommendLab() {
        dropClosingTopVideoIfNeeded()
        if (current == AppRoute.RecommendLab) return
        push(AppRoute.RecommendLab)
    }

    fun replaceTopVideo(bvid: String, coverUrl: String = "") {
        replaceTopVideo(bvid = bvid, coverUrl = coverUrl, autoPlay = false)
    }

    fun replaceTopVideo(
        bvid: String,
        coverUrl: String,
        autoPlay: Boolean,
    ) {
        dropClosingTopVideoIfNeeded()
        pendingVideoTransition = null
        val active = current
        if (active is AppRoute.Video) {
            if (active.bvid == bvid) return
            backStack.value = backStack.value.dropLast(1) + AppRoute.Video(
                bvid = bvid,
                blockedAuthorMid = active.blockedAuthorMid,
                initialCoverUrl = coverUrl,
                autoPlay = autoPlay,
            )
        } else {
            openVideo(bvid, coverUrl, autoPlay = autoPlay)
        }
    }

    fun openSearchResults(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        dropClosingTopVideoIfNeeded()
        val active = current
        if (active is AppRoute.SearchResults) {
            if (active.query == trimmed) return
            backStack.value = backStack.value.dropLast(1) + AppRoute.SearchResults(trimmed)
        } else {
            push(AppRoute.SearchResults(trimmed))
        }
    }

    fun back(): Boolean {
        pendingVideoTransition = null
        closingTopVideoBvid = null
        if (backStack.value.size <= 1) return false
        backStack.value = backStack.value.dropLast(1)
        return true
    }

    fun routeLabel(): String = when (current) {
        AppRoute.Following -> "following"
        AppRoute.Search -> "search"
        is AppRoute.SearchResults -> "search_results"
        AppRoute.RecommendLab -> "recommend_lab"
        AppRoute.Library -> "library"
        AppRoute.Settings -> "settings"
        AppRoute.Login -> "login"
        is AppRoute.Video -> "video"
        is AppRoute.Author -> "author"
    }

    fun currentVideoBvid(): String? = (current as? AppRoute.Video)?.bvid
}
