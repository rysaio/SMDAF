package com.smdaf.app.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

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
    ) : AppRoute

    @Serializable
    data class Author(
        val mid: Long,
        val initialName: String = "",
        val initialAvatar: String = "",
        val isSelf: Boolean = false,
    ) : AppRoute
}

class AppNavigator {
    private val backStack = MutableStateFlow<List<AppRoute>>(listOf(AppRoute.Following))
    val routes: StateFlow<List<AppRoute>> = backStack.asStateFlow()

    val current: AppRoute
        get() = backStack.value.last()

    fun selectRoot(route: AppRoute) {
        require(
            route == AppRoute.Following ||
                route == AppRoute.Search ||
                route == AppRoute.Library ||
                route == AppRoute.Settings,
        )
        backStack.value = listOf(route)
    }

    fun push(route: AppRoute) {
        backStack.value = backStack.value + route
    }

    fun openVideo(bvid: String, coverUrl: String = "") {
        openVideo(bvid = bvid, coverUrl = coverUrl, autoPlay = false)
    }

    fun openVideo(
        bvid: String,
        coverUrl: String,
        autoPlay: Boolean,
    ) {
        val active = current
        if (active is AppRoute.Video && active.bvid == bvid) return
        val parentAuthorMid = (active as? AppRoute.Author)?.mid
        push(
            AppRoute.Video(
                bvid = bvid,
                blockedAuthorMid = parentAuthorMid,
                initialCoverUrl = coverUrl,
                autoPlay = autoPlay,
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
        replaceTopVideo(bvid = bvid, coverUrl = coverUrl, autoPlay = false)
    }

    fun replaceTopVideo(
        bvid: String,
        coverUrl: String,
        autoPlay: Boolean,
    ) {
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
        val active = current
        if (active is AppRoute.SearchResults) {
            if (active.query == trimmed) return
            backStack.value = backStack.value.dropLast(1) + AppRoute.SearchResults(trimmed)
        } else {
            push(AppRoute.SearchResults(trimmed))
        }
    }

    fun back(): Boolean {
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
