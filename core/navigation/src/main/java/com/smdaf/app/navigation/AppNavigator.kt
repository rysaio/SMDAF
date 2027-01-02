package com.smdaf.app.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement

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
    val preferBottomReveal: Boolean = false,
    val skipExpandAnimation: Boolean = false,
) {
    val hasSharedTransition: Boolean
        get() = cardTransitionKey.isNotBlank() || coverTransitionKey.isNotBlank() || launchRect.isValid
}

@Serializable
enum class LibrarySubPage { HISTORY, FAVORITES }

@Serializable
enum class SettingsCategory {
    ACCOUNT,
    PLAYBACK,
    STORAGE,
    NETWORK,
    APPEARANCE,
    DISCOVER,
    AI,
    NOTIFICATIONS,
    DIAGNOSTICS,
    PLAYER_DIAGNOSTICS,
    ABOUT,
}

@Serializable
sealed interface AppRoute : NavKey {
    @Serializable
    data object Following : AppRoute

    @Serializable
    data object AllSubscriptions : AppRoute

    @Serializable
    data class LibraryPage(val page: LibrarySubPage) : AppRoute

    @Serializable
    data object Search : AppRoute

    @Serializable
    data class SearchResults(val query: String) : AppRoute

    @Serializable
    data object RecommendLab : AppRoute

    @Serializable
    data object Library : AppRoute

    @Serializable
    data object Downloads : AppRoute

    @Serializable
    data object Settings : AppRoute

    @Serializable
    data class SettingsPage(val category: SettingsCategory) : AppRoute

    @Serializable
    data object Login : AppRoute

    @Serializable
    data class Video(
        val bvid: String,
        val blockedAuthorMid: Long? = null,
        val initialCoverUrl: String = "",
        val autoPlay: Boolean? = null,
        val sharedTransitionKey: String = "",
        val coverPlaceholderKey: String = "",
        val transitionSeed: VideoTransitionSeed = VideoTransitionSeed(),
        val visit: Long = 0,
        val downloadKey: String? = null,
    ) : AppRoute {
        val mediaKey: String
            get() = downloadKey?.takeIf { it.isNotBlank() } ?: bvid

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

    @Serializable
    data class FavoriteFolder(
        val folderId: Long,
        val title: String = "",
        val isCollected: Boolean = false,
        val isSeason: Boolean = false,
        val creatorName: String = "",
    ) : AppRoute
}

val AppRoute.tab: AppRoute?
    get() = when (this) {
        AppRoute.Following, AppRoute.AllSubscriptions -> AppRoute.Following
        AppRoute.Library, is AppRoute.LibraryPage -> AppRoute.Library
        else -> null
    }

val AppRoute.isSettings: Boolean
    get() = this == AppRoute.Settings || this is AppRoute.SettingsPage

private data class PendingVideoTransition(
    val bvid: String,
    val seed: VideoTransitionSeed,
)

class AppNavigator(savedStack: String? = null) {
    private val backStack = MutableStateFlow(restoreSavedStack(savedStack))
    val routes: StateFlow<List<AppRoute>> = backStack.asStateFlow()
    private var pendingVideoTransition: PendingVideoTransition? = null
    private var videoVisit = backStack.value.filterIsInstance<AppRoute.Video>().maxOfOrNull { it.visit } ?: 0L

    fun saveStack(): String = Json.encodeToString(
        backStack.value.map { route ->
            if (route is AppRoute.Video) {
                route.copy(sharedTransitionKey = "", coverPlaceholderKey = "", transitionSeed = VideoTransitionSeed())
            } else {
                route
            }
        },
    )

    val current: AppRoute
        get() = backStack.value.last()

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
                preferBottomReveal = true,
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
        require(route.tab == route)
        pendingVideoTransition = null
        val stack = backStack.value
        val previous = stack.indexOfLast { it.tab == route }
        backStack.value = if (previous >= 0) stack.take(previous + 1) else stack + route
    }

    fun push(route: AppRoute) {
        backStack.value = backStack.value + route
    }

    fun openVideo(bvid: String, coverUrl: String = "") {
        openVideo(bvid = bvid, coverUrl = coverUrl, autoPlay = null)
    }

    fun openVideo(
        bvid: String,
        coverUrl: String,
        autoPlay: Boolean?,
        sharedTransitionKey: String = "",
        coverPlaceholderKey: String = "",
        transitionSeed: VideoTransitionSeed? = null,
        downloadKey: String? = null,
    ) {
        val pending = consumePendingVideoTransition(bvid)
        val active = current
        if (active is AppRoute.Video && active.bvid == bvid && active.downloadKey == downloadKey) return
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
                visit = ++videoVisit,
                blockedAuthorMid = parentAuthorMid,
                initialCoverUrl = coverUrl,
                autoPlay = autoPlay,
                sharedTransitionKey = resolvedCoverKey,
                coverPlaceholderKey = resolvedPlaceholder,
                transitionSeed = mergedSeed,
                downloadKey = downloadKey,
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

    fun openFavoriteFolder(route: AppRoute.FavoriteFolder) {
        if (route.folderId <= 0L) return
        val active = current
        if (active is AppRoute.FavoriteFolder &&
            active.folderId == route.folderId &&
            active.isSeason == route.isSeason
        ) {
            return
        }
        push(route)
    }

    fun blockedAuthorMidForCurrentVideo(): Long? =
        (current as? AppRoute.Video)?.blockedAuthorMid

    fun openLogin() {
        if (current == AppRoute.Login) return
        push(AppRoute.Login)
    }

    fun openRecommendLab() {
        if (current == AppRoute.RecommendLab) return
        push(AppRoute.RecommendLab)
    }

    fun replaceTopVideo(bvid: String, coverUrl: String = "") {
        replaceTopVideo(bvid = bvid, coverUrl = coverUrl, autoPlay = null)
    }

    fun replaceTopVideo(
        bvid: String,
        coverUrl: String,
        autoPlay: Boolean?,
        transitionSeed: VideoTransitionSeed = VideoTransitionSeed(),
        downloadKey: String? = null,
    ) {
        pendingVideoTransition = null
        val active = current
        if (active is AppRoute.Video) {
            if (active.bvid == bvid && active.downloadKey == downloadKey) return
            val settledSeed = transitionSeed.copy(
                cardTransitionKey = "",
                coverTransitionKey = "",
                coverPlaceholderKey = "",
                launchRect = VideoLaunchRect(),
                isFromMiniPlayer = false,
                preferBottomReveal = false,
                skipExpandAnimation = true,
            )
            backStack.value = backStack.value.dropLast(1) + AppRoute.Video(
                bvid = bvid,
                visit = ++videoVisit,
                blockedAuthorMid = active.blockedAuthorMid,
                initialCoverUrl = coverUrl,
                autoPlay = autoPlay,
                transitionSeed = settledSeed,
                downloadKey = downloadKey,
            )
        } else {
            openVideo(bvid, coverUrl, autoPlay = autoPlay, downloadKey = downloadKey)
        }
    }

    /** 同视频页内在本地下载分 P 与在线分 P 间切换时，原地同步该访问条目的 downloadKey 而不变更 visit。 */
    fun updateVideoDownloadKey(visit: Long, downloadKey: String?) {
        val stack = backStack.value
        val index = stack.indexOfLast { it is AppRoute.Video && it.visit == visit }
        if (index < 0) return
        val target = stack[index] as AppRoute.Video
        if (target.downloadKey == downloadKey) return
        backStack.value = stack.toMutableList().apply {
            this[index] = target.copy(downloadKey = downloadKey)
        }
    }

    fun openSearchResults(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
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
        if (backStack.value.size <= 1) return false
        backStack.value = backStack.value.dropLast(1)
        return true
    }

    fun routeLabel(): String = when (val active = current) {
        AppRoute.Following -> "following"
        AppRoute.Search -> "search"
        is AppRoute.SearchResults -> "search_results"
        AppRoute.RecommendLab -> "recommend_lab"
        AppRoute.AllSubscriptions -> "all_subscriptions"
        is AppRoute.LibraryPage -> "library_page"
        AppRoute.Library -> "library"
        AppRoute.Downloads -> "downloads"
        AppRoute.Settings -> "settings"
        is AppRoute.SettingsPage -> "settings_${active.category.name.lowercase()}"
        AppRoute.Login -> "login"
        is AppRoute.Video -> "video"
        is AppRoute.Author -> "author"
        is AppRoute.FavoriteFolder -> "favorite_folder"
    }

    fun currentVideoBvid(): String? = (current as? AppRoute.Video)?.bvid

    private companion object {
        /** 兼容旧版返回栈：逐项反序列化并自动跳过已下线的子页路由（如旧 LIKED/FOLLOWINGS），防止升级崩溃。 */
        fun restoreSavedStack(raw: String?): List<AppRoute> {
            if (raw.isNullOrBlank()) return listOf(AppRoute.Following)
            val parsed = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonArray
                ?: return listOf(AppRoute.Following)
            val restored = parsed.mapNotNull { element ->
                runCatching { Json.decodeFromJsonElement<AppRoute>(element) }.getOrNull()
            }
            return restored.ifEmpty { listOf(AppRoute.Following) }
        }
    }
}
