package com.smdaf.app.feature.video.player.stream

import com.smdaf.app.data.bilibili.CdnClassifier

internal class CdnRoutes(
    groups: List<List<String>>,
    private val onHostFailed: (host: String, statusCode: Int?) -> Unit = { _, _ -> },
) {
    private class Route(var urls: List<String>, var index: Int = 0, val retired: MutableSet<String> = HashSet())

    private val routes = groups.filter { it.isNotEmpty() }.associate { it.first() to Route(it) }
    private val degradedHosts = HashSet<String>()

    /** 零中断原位热替换签名 URL，并记录旧代地址以便在途旧请求晚到报错时直接无感重试新地址。 */
    @Synchronized
    fun replaceGroupsByStreamKey(
        freshGroups: List<List<String>>,
        keyOf: (String) -> String,
        onUpdatedPrimary: ((String) -> Unit)? = null,
    ): Int {
        val freshByKey = LinkedHashMap<String, List<String>>()
        for (group in freshGroups) {
            val key = group.firstOrNull()?.takeIf(String::isNotBlank)?.let(keyOf).orEmpty()
            if (key.isNotBlank()) freshByKey.putIfAbsent(key, group)
        }
        if (freshByKey.isEmpty()) return 0
        var updated = 0
        for ((primary, route) in routes) {
            val replacement = freshByKey[keyOf(primary)] ?: continue
            if (route.retired.size > 24) route.retired.clear()
            route.retired.addAll(route.urls)
            route.retired.removeAll(replacement.toSet())
            route.urls = replacement
            route.index = 0
            updated += 1
            onUpdatedPrimary?.invoke(primary)
        }
        if (updated > 0) degradedHosts.clear()
        return updated
    }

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
        if (route.urls[route.index] != failed) {
            if (failed in route.retired) return true
            return route.urls.indexOf(failed) in 0 until route.index
        }
        val failedHost = CdnClassifier.hostOf(failed)
        if (failedHost.isNotEmpty() && degradedHosts.add(failedHost)) onHostFailed(failedHost, statusCode)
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
