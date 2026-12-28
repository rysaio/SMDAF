package com.smdaf.app.data.recommend

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smdaf.app.data.local.DiscoverBlockedCreatorEntity
import com.smdaf.app.data.local.DiscoverExposureEntity
import com.smdaf.app.data.local.DiscoverLedgerDao
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.discoverSeenDataStore by preferencesDataStore(
    name = "smdaf_discover_seen",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

private val SEEN_KEY = stringPreferencesKey("seen_v1")
internal const val DEFAULT_SEEN_TTL_SECONDS = 21L * 24L * 60L * 60L
private const val LEGACY_MAX = 1200
private const val ROOM_MAX_ORDINARY = 12_000
private const val ROOM_MAX_SIGS = 400

internal fun pruneSeenEntries(entries: Map<String, Long>, nowSeconds: Long, ttlSeconds: Long = DEFAULT_SEEN_TTL_SECONDS): Map<String, Long> {
    val cutoff = nowSeconds - ttlSeconds.coerceAtLeast(0L)
    return entries.filterValues { it >= cutoff && it <= nowSeconds + 60L }
}

data class DiscoverExposureRecord(
    val bvid: String,
    val creatorId: Long = 0L,
    val canonicalTitle: String = "",
    val titleMask: Long = 0L,
    val topic: String = "",
)

data class DiscoverTitleRecord(val canonical: String, val mask: Long, val creatorId: Long)

interface DiscoverSeenTracker {
    suspend fun recentEntries(nowSeconds: Long, ttlSeconds: Long = DEFAULT_SEEN_TTL_SECONDS): Map<String, Long>
    suspend fun recentBvids(nowSeconds: Long, ttlSeconds: Long = DEFAULT_SEEN_TTL_SECONDS): Set<String> = recentEntries(nowSeconds, ttlSeconds).keys
    suspend fun record(bvids: List<String>, nowSeconds: Long)
    suspend fun clear()
    suspend fun recordExposures(records: List<DiscoverExposureRecord>, nowSeconds: Long) = record(records.map { it.bvid }, nowSeconds)
    suspend fun recentTitleSignatures(nowSeconds: Long, ttlSeconds: Long = DEFAULT_SEEN_TTL_SECONDS): List<DiscoverTitleRecord> = emptyList()
    suspend fun notInterestedBvids(): Set<String> = emptySet()
    suspend fun blockedCreatorIds(): Set<Long> = emptySet()
    suspend fun markNotInterested(record: DiscoverExposureRecord, nowSeconds: Long) = record(listOf(record.bvid), nowSeconds)
    suspend fun blockCreator(creatorId: Long, creatorName: String, nowSeconds: Long) = Unit
}

/** Room 持久化发现页去重与负反馈账本（21 天窗口、12,000 条容量，带热内存镜像与旧 DataStore 一次性迁移）。 */
class RoomDiscoverLedgerStore(
    private val dao: DiscoverLedgerDao,
    private val legacyStore: DiscoverSeenStore? = null,
) : DiscoverSeenTracker {
    private val mutex = Mutex()
    private var loaded = false
    private val exposures = LinkedHashMap<String, DiscoverExposureEntity>()
    private val blockedCreators = HashSet<Long>()

    private suspend fun ensureLoaded(nowSec: Long) {
        if (loaded) return
        mutex.withLock {
            if (loaded) return
            dao.recentExposures(nowSec - DEFAULT_SEEN_TTL_SECONDS, ROOM_MAX_ORDINARY + 500).forEach { exposures[it.bvid] = it }
            dao.allBlockedCreators().forEach { blockedCreators.add(it.creatorId) }
            if (exposures.isEmpty() && legacyStore != null) {
                val migrated = legacyStore.recentEntries(nowSec, DEFAULT_SEEN_TTL_SECONDS).map { (id, ts) ->
                    DiscoverExposureEntity(bvid = id, firstShownAtSec = ts, lastShownAtSec = ts)
                }
                if (migrated.isNotEmpty()) {
                    dao.upsertExposures(migrated)
                    migrated.forEach { exposures[it.bvid] = it }
                }
            }
            loaded = true
        }
    }

    override suspend fun recentEntries(nowSeconds: Long, ttlSeconds: Long): Map<String, Long> {
        ensureLoaded(nowSeconds)
        val cutoff = nowSeconds - ttlSeconds.coerceAtLeast(0L)
        return mutex.withLock {
            buildMap(exposures.size) {
                for ((id, e) in exposures) if (e.feedbackState != 0 || (e.lastShownAtSec >= cutoff && e.lastShownAtSec <= nowSeconds + 60L)) put(id, e.lastShownAtSec)
            }
        }
    }

    override suspend fun recentTitleSignatures(nowSeconds: Long, ttlSeconds: Long): List<DiscoverTitleRecord> {
        ensureLoaded(nowSeconds)
        val cutoff = nowSeconds - ttlSeconds.coerceAtLeast(0L)
        return mutex.withLock {
            exposures.values.asSequence()
                .filter { it.canonicalTitle.isNotEmpty() && (it.feedbackState != 0 || it.lastShownAtSec >= cutoff) }
                .sortedByDescending { it.lastShownAtSec }.take(ROOM_MAX_SIGS)
                .map { DiscoverTitleRecord(it.canonicalTitle, it.titleMask, it.creatorId) }.toList()
        }
    }

    override suspend fun notInterestedBvids(): Set<String> = mutex.withLock { exposures.values.filter { it.feedbackState != 0 }.mapTo(HashSet()) { it.bvid } }
    override suspend fun blockedCreatorIds(): Set<Long> = mutex.withLock { blockedCreators.toSet() }
    override suspend fun record(bvids: List<String>, nowSeconds: Long) = recordExposures(bvids.map { DiscoverExposureRecord(it) }, nowSeconds)
    override suspend fun recordExposures(records: List<DiscoverExposureRecord>, nowSeconds: Long) = saveBatch(records, nowSeconds, feedbackOverride = null)
    override suspend fun markNotInterested(record: DiscoverExposureRecord, nowSeconds: Long) = saveBatch(listOf(record), nowSeconds, feedbackOverride = 1)

    override suspend fun blockCreator(creatorId: Long, creatorName: String, nowSeconds: Long) {
        if (creatorId <= 0L) return
        ensureLoaded(nowSeconds)
        mutex.withLock { blockedCreators.add(creatorId) }
        dao.upsertBlockedCreator(DiscoverBlockedCreatorEntity(creatorId, creatorName.trim(), nowSeconds))
    }

    override suspend fun clear() {
        mutex.withLock { exposures.clear(); blockedCreators.clear(); loaded = true }
        dao.clearExposures(); dao.clearBlockedCreators(); legacyStore?.clear()
    }

    private suspend fun saveBatch(records: List<DiscoverExposureRecord>, nowSec: Long, feedbackOverride: Int?) {
        val valid = records.filter { it.bvid.isNotBlank() }
        if (valid.isEmpty()) return
        ensureLoaded(nowSec)
        val batch = mutex.withLock {
            val out = valid.map { r ->
                val cur = exposures[r.bvid]
                DiscoverExposureEntity(
                    bvid = r.bvid,
                    creatorId = r.creatorId.takeIf { it > 0L } ?: cur?.creatorId ?: 0L,
                    canonicalTitle = r.canonicalTitle.ifBlank { cur?.canonicalTitle.orEmpty() },
                    titleMask = r.titleMask.takeIf { it != 0L } ?: cur?.titleMask ?: 0L,
                    topic = r.topic.ifBlank { cur?.topic.orEmpty() },
                    firstShownAtSec = cur?.firstShownAtSec?.takeIf { it > 0L } ?: nowSec,
                    lastShownAtSec = nowSec,
                    impressionCount = (cur?.impressionCount ?: 0) + 1,
                    feedbackState = feedbackOverride ?: cur?.feedbackState ?: 0,
                ).also { exposures[r.bvid] = it }
            }
            if (feedbackOverride == null) {
                val cutoff = nowSec - DEFAULT_SEEN_TTL_SECONDS
                exposures.entries.removeIf { it.value.feedbackState == 0 && it.value.lastShownAtSec < cutoff }
            }
            out
        }
        dao.upsertExposures(batch)
        if (feedbackOverride == null) {
            dao.pruneOrdinaryBefore(nowSec - DEFAULT_SEEN_TTL_SECONDS)
            if (exposures.size > ROOM_MAX_ORDINARY) dao.trimOrdinaryToLimit(ROOM_MAX_ORDINARY)
        }
    }
}

/** 兼容旧版 DataStore 去重仓（用于升级首读迁移）。 */
class DiscoverSeenStore(
    private val context: Context,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) : DiscoverSeenTracker {
    @Volatile private var memoryCache: Map<String, Long>? = null

    override suspend fun recentEntries(nowSeconds: Long, ttlSeconds: Long): Map<String, Long> =
        pruneSeenEntries(memoryCache ?: decode(context.discoverSeenDataStore.data.first()[SEEN_KEY]).also { memoryCache = it }, nowSeconds, ttlSeconds)

    override suspend fun record(bvids: List<String>, nowSeconds: Long) {
        if (bvids.isEmpty()) return
        context.discoverSeenDataStore.edit { prefs ->
            val merged = (memoryCache ?: decode(prefs[SEEN_KEY])).toMutableMap()
            for (id in bvids) if (id.isNotBlank()) merged[id] = nowSeconds
            val pruned = pruneSeenEntries(merged, nowSeconds).toMutableMap()
            while (pruned.size > LEGACY_MAX) pruned.remove(pruned.minByOrNull { it.value }?.key ?: break)
            memoryCache = pruned.toMap()
            prefs[SEEN_KEY] = json.encodeToString(pruned)
        }
    }

    override suspend fun clear() {
        memoryCache = emptyMap()
        context.discoverSeenDataStore.edit { it.remove(SEEN_KEY) }
    }

    private fun decode(raw: String?): Map<String, Long> =
        if (raw.isNullOrBlank()) emptyMap() else runCatching { json.decodeFromString<Map<String, Long>>(raw) }.getOrDefault(emptyMap())
}
