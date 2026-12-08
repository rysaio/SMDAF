package com.smdaf.app.data.recommend

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.discoverSeenDataStore by preferencesDataStore(
    name = "smdaf_discover_seen",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

private val SEEN_KEY = stringPreferencesKey("seen_v1")
internal const val DEFAULT_SEEN_TTL_SECONDS = 3L * 24L * 60L * 60L
private const val MAX_SEEN_ENTRIES = 1200

internal fun pruneSeenEntries(
    entries: Map<String, Long>,
    nowSeconds: Long,
    ttlSeconds: Long = DEFAULT_SEEN_TTL_SECONDS,
): Map<String, Long> {
    val cutoff = nowSeconds - ttlSeconds.coerceAtLeast(0L)
    return entries.filterValues { seenAt -> seenAt >= cutoff && seenAt <= nowSeconds + 60L }
}

interface DiscoverSeenTracker {
    suspend fun recentEntries(nowSeconds: Long, ttlSeconds: Long = DEFAULT_SEEN_TTL_SECONDS): Map<String, Long>
    suspend fun recentBvids(nowSeconds: Long, ttlSeconds: Long = DEFAULT_SEEN_TTL_SECONDS): Set<String> =
        recentEntries(nowSeconds, ttlSeconds).keys
    suspend fun record(bvids: List<String>, nowSeconds: Long)
    suspend fun clear()
}

/** 发现页跨进程去重持久化（带热内存镜像，读取零反序列化开销）。 */
class DiscoverSeenStore(
    private val context: Context,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) : DiscoverSeenTracker {
    @Volatile
    private var memoryCache: Map<String, Long>? = null

    override suspend fun recentEntries(nowSeconds: Long, ttlSeconds: Long): Map<String, Long> {
        val base = memoryCache ?: readFromDisk().also { memoryCache = it }
        return pruneSeenEntries(base, nowSeconds, ttlSeconds)
    }

    override suspend fun record(bvids: List<String>, nowSeconds: Long) {
        if (bvids.isEmpty()) return
        context.discoverSeenDataStore.edit { prefs ->
            val merged = (memoryCache ?: decode(prefs[SEEN_KEY])).toMutableMap()
            for (bvid in bvids) if (bvid.isNotBlank()) merged[bvid] = nowSeconds
            val pruned = pruneSeenEntries(merged, nowSeconds).toMutableMap()
            while (pruned.size > MAX_SEEN_ENTRIES) {
                val oldest = pruned.minByOrNull { it.value }?.key ?: break
                pruned.remove(oldest)
            }
            memoryCache = pruned.toMap()
            prefs[SEEN_KEY] = json.encodeToString(pruned)
        }
    }

    override suspend fun clear() {
        memoryCache = emptyMap()
        context.discoverSeenDataStore.edit { it.remove(SEEN_KEY) }
    }

    private suspend fun readFromDisk(): Map<String, Long> =
        decode(context.discoverSeenDataStore.data.first()[SEEN_KEY])

    private fun decode(raw: String?): Map<String, Long> =
        if (raw.isNullOrBlank()) emptyMap() else runCatching { json.decodeFromString<Map<String, Long>>(raw) }.getOrDefault(emptyMap())
}
