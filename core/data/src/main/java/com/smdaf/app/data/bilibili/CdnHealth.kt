package com.smdaf.app.data.bilibili

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal enum class CdnTier(val rank: Int) {
    PREFERRED(0),
    STANDARD(1),
    PCDN(2),
}

object CdnClassifier {
    private val preferredHostMarkers = listOf(
        "upos-",
        "mirrorali",
        "mirrorcos",
        "mirrorhw",
        "mirrorws",
        "mirrorbd",
        "bda2",
        "alibv",
        "cosbv",
        "hwbv",
        "wsbv",
        "bdbv",
    )

    private val preferredOsValues = setOf(
        "alibv",
        "cosbv",
        "hwbv",
        "wsbv",
        "bdbv",
        "upos",
        "ali",
        "tx",
        "hw",
        "ws",
        "bda2",
    )

    fun hostOf(url: String): String =
        url.toHttpUrlOrNull()?.host?.trimEnd('.')?.lowercase().orEmpty()

    internal fun isTrustedMediaHost(host: String): Boolean {
        val normalized = host.trim().trimEnd('.').lowercase()
        if (normalized.isEmpty() || normalized.length > 253) return false
        val labels = normalized.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 || it.startsWith('-') || it.endsWith('-') }) return false
        return trustedMediaHostSuffixes.any { normalized == it || normalized.endsWith(".$it") }
    }

    internal fun classify(url: String): CdnTier {
        val parsed = url.toHttpUrlOrNull() ?: return CdnTier.STANDARD
        val host = parsed.host.trimEnd('.').lowercase()
        val osParam = parsed.queryParameter("os")?.lowercase().orEmpty()
        val hasMcdnId = !parsed.queryParameter("mcdnid").isNullOrBlank()
        if (isPcdn(host, osParam, hasMcdnId, parsed.port)) return CdnTier.PCDN
        if (preferredOsValues.contains(osParam) || preferredHostMarkers.any(host::contains)) {
            return CdnTier.PREFERRED
        }
        return CdnTier.STANDARD
    }

    internal fun vendorTag(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return "other"
        val host = parsed.host.trimEnd('.').lowercase()
        val osParam = parsed.queryParameter("os")?.lowercase().orEmpty()
        val hasMcdnId = !parsed.queryParameter("mcdnid").isNullOrBlank()
        return when {
            isPcdn(host, osParam, hasMcdnId, parsed.port) -> "pcdn"
            host.contains("ali") || osParam.startsWith("ali") -> "ali"
            host.contains("cos") || host.contains("tx") || osParam.startsWith("cos") -> "tx"
            host.contains("hw") || osParam.startsWith("hw") -> "hw"
            host.contains("ws") || host.contains("wangsu") || osParam.startsWith("ws") -> "ws"
            host.contains("bda2") || host.contains("mirrorbd") || osParam.startsWith("bd") -> "bda2"
            host.startsWith("upos-") -> "upos"
            else -> "other"
        }
    }

    internal fun extractDeadlineEpochSeconds(url: String): Long? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        val raw = parsed.queryParameter("deadline") ?: parsed.queryParameter("e") ?: return null
        return raw.toLongOrNull()?.takeIf { it > MIN_VALID_EPOCH_SECONDS }
    }

    /**
     * 为已授权的 B 站官方 UPOS `/upgcxcode/` 流补充同厂商官方边缘镜像候选节点（绝不删除原始签名 URL）：
     * - 供「优选官方 UPOS 线路」开关启用后由 [CdnRouteOptimizer] 并发 1 字节探测，
     *   更快更稳的官方镜像自动胜出，若某镜像返回 403/404 则立刻回退至原签名地址。
     */
    internal fun expandOfficialUposMirrors(urls: List<String>): List<String> {
        if (urls.isEmpty()) return urls
        val result = ArrayList<String>(urls.size + 4)
        val seenUrls = LinkedHashSet<String>()
        val seenHosts = HashSet<String>()
        for (url in urls) {
            if (seenUrls.add(url)) {
                result.add(url)
                val host = hostOf(url)
                if (host.isNotEmpty()) seenHosts.add(host)
            }
        }
        val seed = urls.firstOrNull { url ->
            val parsed = url.toHttpUrlOrNull() ?: return@firstOrNull false
            val host = parsed.host.trimEnd('.').lowercase()
            classify(url) == CdnTier.PREFERRED &&
                isTrustedMediaHost(host) &&
                host.endsWith(".bilivideo.com") &&
                parsed.encodedPath.contains("/upgcxcode/")
        } ?: return result

        val parsedSeed = seed.toHttpUrlOrNull() ?: return result
        val osParam = parsedSeed.queryParameter("os")?.lowercase().orEmpty()
        val mirrorHosts = when {
            osParam.startsWith("cos") -> COS_UPOS_MIRRORS
            osParam.startsWith("ali") -> ALI_UPOS_MIRRORS
            osParam.startsWith("hw") -> HW_UPOS_MIRRORS
            osParam == "upos" || osParam.isBlank() -> GENERAL_UPOS_MIRRORS
            else -> emptyList()
        }
        for (mirrorHost in mirrorHosts) {
            if (mirrorHost in seenHosts || !isTrustedMediaHost(mirrorHost)) continue
            val candidate = replaceHostLiteral(seed, mirrorHost) ?: parsedSeed.newBuilder()
                .host(mirrorHost)
                .build()
                .toString()
            if (seenUrls.add(candidate)) {
                result.add(candidate)
                seenHosts.add(mirrorHost)
            }
        }
        return result
    }

    private fun replaceHostLiteral(url: String, host: String): String? {
        val schemeEnd = url.indexOf("://").takeIf { it > 0 } ?: return null
        val authorityStart = schemeEnd + 3
        val authorityEnd = url.indexOfAny(charArrayOf('/', '?', '#'), authorityStart)
            .let { if (it < 0) url.length else it }
        val authority = url.substring(authorityStart, authorityEnd)
        if (authority.contains('@') || authority.contains(':')) return null
        return url.substring(0, authorityStart) + host + url.substring(authorityEnd)
    }

    private fun isPcdn(host: String, osParam: String, hasMcdnId: Boolean, port: Int): Boolean {
        if (port != 80 && port != 443) return true
        if (hasMcdnId || osParam == "mcdn" || osParam == "pcdn") return true
        if (host.contains(".mcdn.") || host.contains("pcdn") || host.contains("gotcha")) return true
        if (riskyHostSuffixes.any { host == it || host.endsWith(".$it") }) return true
        return isIpLiteral(host)
    }

    private val trustedMediaHostSuffixes = listOf(
        "bilivideo.com",
        "bilivideo.cn",
        "bilivideo.net",
        "akamaized.net",
    )

    private val riskyHostSuffixes = listOf(
        "szbdyd.com",
        "mountaintoys.cn",
        "qrstuvwxyzab.com",
        "zhenidc.cn",
    )

    private fun isIpLiteral(host: String): Boolean =
        host.contains(':') ||
            (host.count { it == '.' } == 3 && host.all { it.isDigit() || it == '.' })

    private val COS_UPOS_MIRRORS = listOf(
        "upos-sz-mirrorcos.bilivideo.com",
        "upos-sz-mirrorcosb.bilivideo.com",
        "upos-sz-estgcos.bilivideo.com",
    )
    private val ALI_UPOS_MIRRORS = listOf(
        "upos-sz-mirrorali.bilivideo.com",
        "upos-sz-mirroralib.bilivideo.com",
        "upos-sz-mirroraliov.bilivideo.com",
    )
    private val HW_UPOS_MIRRORS = listOf(
        "upos-sz-mirrorhw.bilivideo.com",
        "upos-sz-mirrorhwb.bilivideo.com",
        "upos-sz-mirror08c.bilivideo.com",
    )
    private val GENERAL_UPOS_MIRRORS = listOf(
        "upos-sz-mirror08c.bilivideo.com",
        "upos-sz-mirrorcos.bilivideo.com",
        "upos-sz-mirrorali.bilivideo.com",
        "upos-sz-mirrorhw.bilivideo.com",
    )
    private const val MIN_VALID_EPOCH_SECONDS = 1_600_000_000L
}

class CdnHealthTracker(
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val probeTtlMs: Long = DEFAULT_PROBE_TTL_MS,
    private val baseCooldownMs: Long = DEFAULT_BASE_COOLDOWN_MS,
    private val maxCooldownMs: Long = DEFAULT_MAX_COOLDOWN_MS,
) {
    private data class HostStats(
        var ewmaLatencyMs: Double? = null,
        var lastProbedAtMs: Long = 0L,
        var consecutiveFailures: Int = 0,
        var cooldownUntilMs: Long = 0L,
    )

    private val statsByHost = object : LinkedHashMap<String, HostStats>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, HostStats>?): Boolean = size > 256
    }

    @Synchronized
    fun recordSuccess(host: String, latencyMs: Long) {
        val normalized = host.trimEnd('.').lowercase()
        if (normalized.isEmpty()) return
        val sample = latencyMs.coerceAtLeast(1L).toDouble()
        val entry = statsByHost.getOrPut(normalized) { HostStats() }
        entry.ewmaLatencyMs = entry.ewmaLatencyMs?.let { old ->
            EWMA_ALPHA * sample + (1.0 - EWMA_ALPHA) * old
        } ?: sample
        entry.lastProbedAtMs = nowMs()
        entry.consecutiveFailures = 0
        entry.cooldownUntilMs = 0L
    }

    @Synchronized
    fun recordFailure(host: String, statusCode: Int? = null) {
        val normalized = host.trimEnd('.').lowercase()
        if (normalized.isEmpty()) return
        val entry = statsByHost.getOrPut(normalized) { HostStats() }
        entry.consecutiveFailures += 1
        val shift = (entry.consecutiveFailures - 1).coerceIn(0, 4)
        val multiplier = if (statusCode == 429) 2L else 1L
        val duration = (baseCooldownMs * (1L shl shift) * multiplier).coerceAtMost(maxCooldownMs)
        entry.cooldownUntilMs = nowMs() + duration
    }

    @Synchronized
    fun isCoolingDown(host: String): Boolean {
        val normalized = host.trimEnd('.').lowercase()
        val entry = statsByHost[normalized] ?: return false
        return entry.cooldownUntilMs > nowMs()
    }

    @Synchronized
    fun isFresh(host: String): Boolean {
        val normalized = host.trimEnd('.').lowercase()
        val entry = statsByHost[normalized] ?: return false
        val now = nowMs()
        return entry.ewmaLatencyMs != null &&
            entry.cooldownUntilMs <= now &&
            (now - entry.lastProbedAtMs) in 0L..probeTtlMs
    }

    @Synchronized
    fun latencyMs(host: String): Long? {
        val normalized = host.trimEnd('.').lowercase()
        return statsByHost[normalized]?.ewmaLatencyMs?.toLong()
    }

    @Synchronized
    fun rankUrls(urls: List<String>): List<String> {
        if (urls.size <= 1) return urls
        val now = nowMs()
        return urls.withIndex()
            .sortedWith(
                compareBy<IndexedValue<String>>(
                    { item ->
                        val stats = statsByHost[CdnClassifier.hostOf(item.value)]
                        stats != null && stats.cooldownUntilMs > now
                    },
                    { item -> CdnClassifier.classify(item.value) == CdnTier.PCDN },
                    { item ->
                        val stats = statsByHost[CdnClassifier.hostOf(item.value)]
                        stats?.ewmaLatencyMs == null
                    },
                    { item ->
                        statsByHost[CdnClassifier.hostOf(item.value)]?.ewmaLatencyMs ?: Double.MAX_VALUE
                    },
                    { item -> CdnClassifier.classify(item.value).rank },
                    { item -> item.index },
                ),
            )
            .map { it.value }
    }

    @Synchronized
    fun clear() {
        statsByHost.clear()
    }

    companion object {
        private const val EWMA_ALPHA = 0.65
        const val DEFAULT_PROBE_TTL_MS = 5 * 60_000L
        const val DEFAULT_BASE_COOLDOWN_MS = 30_000L
        const val DEFAULT_MAX_COOLDOWN_MS = 300_000L
    }
}
