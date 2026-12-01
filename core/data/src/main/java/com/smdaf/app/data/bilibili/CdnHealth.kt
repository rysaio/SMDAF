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

    internal fun classify(url: String): CdnTier {
        val parsed = url.toHttpUrlOrNull() ?: return CdnTier.STANDARD
        val host = parsed.host.trimEnd('.').lowercase()
        val osParam = parsed.queryParameter("os")?.lowercase().orEmpty()
        val hasMcdnId = !parsed.queryParameter("mcdnid").isNullOrBlank()
        if (isPcdn(host, osParam, hasMcdnId)) return CdnTier.PCDN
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
            isPcdn(host, osParam, hasMcdnId) -> "pcdn"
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

    private fun isPcdn(host: String, osParam: String, hasMcdnId: Boolean): Boolean {
        if (hasMcdnId || osParam == "mcdn" || osParam == "pcdn") return true
        if (host.contains(".mcdn.") || host.contains("pcdn") || host.endsWith(".szbdyd.com")) return true
        return isIpLiteral(host)
    }

    private fun isIpLiteral(host: String): Boolean =
        host.contains(':') ||
            (host.count { it == '.' } == 3 && host.all { it.isDigit() || it == '.' })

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

    private val statsByHost = HashMap<String, HostStats>()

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
                    { item -> CdnClassifier.classify(item.value).rank },
                    { item ->
                        val stats = statsByHost[CdnClassifier.hostOf(item.value)]
                        stats?.ewmaLatencyMs == null
                    },
                    { item ->
                        statsByHost[CdnClassifier.hostOf(item.value)]?.ewmaLatencyMs ?: Double.MAX_VALUE
                    },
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
