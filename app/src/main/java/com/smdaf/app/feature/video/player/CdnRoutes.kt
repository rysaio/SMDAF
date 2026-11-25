package com.smdaf.app.feature.video.player

internal class CdnRoutes(groups: List<List<String>>) {
    private class Route(val urls: List<String>, var index: Int = 0)

    private val routes = groups.associate { it.first() to Route(it) }

    @Synchronized
    fun current(primary: String): String {
        val route = routes[primary] ?: return primary
        return route.urls[route.index]
    }

    @Synchronized
    fun hasBackup(primary: String): Boolean {
        val route = routes[primary] ?: return false
        return route.index < route.urls.lastIndex
    }

    @Synchronized
    fun advance(primary: String, failed: String): Boolean {
        val route = routes[primary] ?: return false
        if (route.urls[route.index] != failed) return route.urls.indexOf(failed) in 0 until route.index
        if (route.index == route.urls.lastIndex) return false
        route.index++
        return true
    }
}
