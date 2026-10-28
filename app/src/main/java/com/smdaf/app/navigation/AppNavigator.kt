package com.smdaf.app.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface AppRoute {
    data object Following : AppRoute
    data object Search : AppRoute
    data object Settings : AppRoute
    data object Login : AppRoute
    data class Video(val bvid: String) : AppRoute
}

class AppNavigator {
    private val backStack = MutableStateFlow<List<AppRoute>>(listOf(AppRoute.Following))
    val routes: StateFlow<List<AppRoute>> = backStack.asStateFlow()

    val current: AppRoute
        get() = backStack.value.last()

    fun selectRoot(route: AppRoute) {
        require(route == AppRoute.Following || route == AppRoute.Search || route == AppRoute.Settings)
        backStack.value = listOf(route)
    }

    fun push(route: AppRoute) {
        backStack.value = backStack.value + route
    }

    fun openVideo(bvid: String) {
        if (current == AppRoute.Video(bvid)) return
        push(AppRoute.Video(bvid))
    }

    fun openLogin() {
        if (current == AppRoute.Login) return
        push(AppRoute.Login)
    }

    fun back(): Boolean {
        if (backStack.value.size <= 1) return false
        backStack.value = backStack.value.dropLast(1)
        return true
    }

    fun routeLabel(): String = when (val route = current) {
        AppRoute.Following -> "following"
        AppRoute.Search -> "search"
        AppRoute.Settings -> "settings"
        AppRoute.Login -> "login"
        is AppRoute.Video -> "video"
    }

    fun currentVideoBvid(): String? = (current as? AppRoute.Video)?.bvid
}

