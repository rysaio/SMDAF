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

/** 清理过期推送记录，保留时间窗口内最近看过的视频。 */
internal fun pruneSeenEntries(
    entries: Map<String, Long>,
    nowSeconds: Long,
    ttlSeconds: Long = DEFAULT_SEEN_TTL_SECONDS,
): Map<String, Long> {
    val cutoff = nowSeconds - ttlSeconds.coerceAtLeast(0L)
    return entries.filterValues { seenAt ->
        seenAt >= cutoff && seenAt <= nowSeconds + 60L
    }
}

/** 发现页跨进程去重持久化抽象，便于纯 JVM 单元测试注入内存替身。 */
interface DiscoverSeenTracker {
    suspend fun recentEntries(
        nowSeconds: Long,
        ttlSeconds: Long = DEFAULT_SEEN_TTL_SECONDS,
    ): Map<String, Long>

    suspend fun recentBvids(
        nowSeconds: Long,
        ttlSeconds: Long = DEFAULT_SEEN_TTL_SECONDS,
    ): Set<String> = recentEntries(nowSeconds, ttlSeconds).keys

    suspend fun record(bvids: List<String>, nowSeconds: Long)

    suspend fun clear()
}

/** 发现页跨进程推送去重记录：三天内抑制重复推送同一 BV，并记录曝光时间供兜底软衰减。 */
class DiscoverSeenStore(
    private val context: Context,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    },
) : DiscoverSeenTracker {
    override suspend fun recentEntries(
        nowSeconds: Long,
        ttlSeconds: Long,
    ): Map<String, Long> {
        val entries = readEntries()
        return pruneSeenEntries(entries, nowSeconds, ttlSeconds)
    }

    override suspend fun record(bvids: List<String>, nowSeconds: Long) {
        if (bvids.isEmpty()) return
        context.discoverSeenDataStore.edit { prefs ->
            val merged = readEntries(prefs[SEEN_KEY]).toMutableMap()
            bvids.forEach { bvid ->
                if (bvid.isNotBlank()) merged[bvid] = nowSeconds
            }
            val pruned = pruneSeenEntries(merged, nowSeconds).toMutableMap()
            while (pruned.size > MAX_SEEN_ENTRIES) {
                val oldest = pruned.minByOrNull { it.value }?.key ?: break
                pruned.remove(oldest)
            }
            prefs[SEEN_KEY] = json.encodeToString(pruned)
        }
    }

    override suspend fun clear() {
        context.discoverSeenDataStore.edit { it.remove(SEEN_KEY) }
    }

    private suspend fun readEntries(): Map<String, Long> =
        readEntries(context.discoverSeenDataStore.data.first()[SEEN_KEY])

    private fun readEntries(raw: String?): Map<String, Long> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { json.decodeFromString<Map<String, Long>>(raw) }.getOrDefault(emptyMap())
    }
}
