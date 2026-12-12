package com.smdaf.app.feature.video.player.stream

import com.smdaf.app.data.bilibili.CdnClassifier

internal class CdnRoutes(
    groups: List<List<String>>,
    private val onHostFailed: (host: String, statusCode: Int?) -> Unit = { _, _ -> },
) {
    private class Route(var urls: List<String>, var index: Int = 0)

    private val routes = groups
        .filter { it.isNotEmpty() }
        .associate { it.first() to Route(it) }
    private val degradedHosts = HashSet<String>()

    /**
     * 零中断原位热替换签名 URL：
     * 按稳定流标识 [keyOf]（如 B 站 `.m4s` 文件名）匹配新旧轨道，直接更新 `Route.urls` 并重置索引与降级黑名单，
     * 使 ExoPlayer 后续分片 Range 请求自动切到最新签名地址，无需重建 `MediaSource` 或中断播放。
     */
    @Synchronized
    fun replaceGroupsByStreamKey(
        freshGroups: List<List<String>>,
        keyOf: (String) -> String,
    ): Int {
        val freshByKey = LinkedHashMap<String, List<String>>()
        for (group in freshGroups) {
            val first = group.firstOrNull()?.takeIf { it.isNotBlank() } ?: continue
            val key = keyOf(first)
            if (key.isNotBlank() && key !in freshByKey) {
                freshByKey[key] = group
            }
        }
        if (freshByKey.isEmpty()) return 0
        var updated = 0
        for ((primary, route) in routes) {
            val key = keyOf(primary)
            val replacement = freshByKey[key] ?: continue
            route.urls = replacement
            route.index = 0
            updated += 1
        }
        if (updated > 0) {
            degradedHosts.clear()
        }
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
