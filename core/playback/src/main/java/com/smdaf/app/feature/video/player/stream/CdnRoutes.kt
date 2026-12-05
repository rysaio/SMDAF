package com.smdaf.app.feature.video.player.stream

import com.smdaf.app.data.bilibili.CdnClassifier

internal class CdnRoutes(
    groups: List<List<String>>,
    private val onHostFailed: (host: String, statusCode: Int?) -> Unit = { _, _ -> },
) {
    private class Route(val urls: List<String>, var index: Int = 0)

    private val routes = groups
        .filter { it.isNotEmpty() }
        .associate { it.first() to Route(it) }
    private val degradedHosts = HashSet<String>()

    @Synchronized
    fun current(primary: String): String {
        val route = routes[primary] ?: return primary
        skipDegradedIfPossible(route)
        return route.urls[route.index]
    }

    @Synchronized
    fun hasBackup(primary: String): Boolean {
        val route = routes[primary] ?: return false
        skipDegradedIfPossible(route)
        return route.index < route.urls.lastIndex
    }

    @Synchronized
    fun advance(primary: String, failed: String, statusCode: Int? = null): Boolean {
        val route = routes[primary] ?: return false
        val failedHost = CdnClassifier.hostOf(failed)
        if (failedHost.isNotEmpty() && degradedHosts.add(failedHost)) {
            onHostFailed(failedHost, statusCode)
        }
        if (route.urls[route.index] != failed) {
            return route.urls.indexOf(failed) in 0 until route.index
        }
        if (route.index == route.urls.lastIndex) return false
        route.index++
        skipDegradedIfPossible(route)
        return true
    }

    private fun skipDegradedIfPossible(route: Route) {
        if (degradedHosts.isEmpty()) return
        val currentHost = CdnClassifier.hostOf(route.urls[route.index])
        if (currentHost.isEmpty() || currentHost !in degradedHosts) return
        for (candidate in (route.index + 1)..route.urls.lastIndex) {
            val host = CdnClassifier.hostOf(route.urls[candidate])
            if (host.isEmpty() || host !in degradedHosts) {
                route.index = candidate
                return
            }
        }
    }
}
