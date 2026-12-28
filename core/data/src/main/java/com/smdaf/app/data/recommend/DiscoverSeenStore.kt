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
import com.smdaf.app.domain.GENERAL_DISCOVER_TOPIC_ID
import com.smdaf.app.domain.LocalDiscoverFeedback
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
private const val STATE_NONE = 0
private const val STATE_DISLIKE = 1
private const val STATE_LIKE = 2

internal fun pruneSeenEntries(entries: Map<String, Long>, nowSeconds: Long, ttlSeconds: Long = DEFAULT_SEEN_TTL_SECONDS): Map<String, Long> =
    entries.filterValues { it >= nowSeconds - ttlSeconds.coerceAtLeast(0L) && it <= nowSeconds + 60L }

data class DiscoverExposureRecord(val bvid: String, val creatorId: Long = 0L, val canonicalTitle: String = "", val topicId: String = "")
data class DiscoverTitleRecord(val canonical: String, val creatorId: Long)

/** 本机显式正负反馈聚合画像，直接驱动发现页加权、降权与相关种子选择。 */
data class LocalFeedbackProfile(
    val likedSeeds: List<Pair<String, String>> = emptyList(),
    val likedCreatorWeights: Map<Long, Float> = emptyMap(),
    val likedTopicWeights: Map<String, Float> = emptyMap(),
    val dislikedBvids: Set<String> = emptySet(),
    val dislikedCreatorWeights: Map<Long, Float> = emptyMap(),
    val dislikedTopicWeights: Map<String, Float> = emptyMap(),
)

interface DiscoverSeenTracker {
    suspend fun recentEntries(nowSeconds: Long, ttlSeconds: Long = DEFAULT_SEEN_TTL_SECONDS): Map<String, Long>
    suspend fun recentBvids(nowSeconds: Long, ttlSeconds: Long = DEFAULT_SEEN_TTL_SECONDS): Set<String> = recentEntries(nowSeconds, ttlSeconds).keys
    suspend fun record(bvids: List<String>, nowSeconds: Long)
    suspend fun clear()
    suspend fun recordExposures(records: List<DiscoverExposureRecord>, nowSeconds: Long) = record(records.map { it.bvid }, nowSeconds)
    suspend fun recentTitleSignatures(nowSeconds: Long, ttlSeconds: Long = DEFAULT_SEEN_TTL_SECONDS): List<DiscoverTitleRecord> = emptyList()
    suspend fun notInterestedBvids(): Set<String> = emptySet()
    suspend fun blockedCreatorIds(): Set<Long> = emptySet()
    suspend fun feedbackStateOf(bvid: String): LocalDiscoverFeedback =
        if (bvid in notInterestedBvids()) LocalDiscoverFeedback.DISLIKE else LocalDiscoverFeedback.NONE
    suspend fun setFeedback(record: DiscoverExposureRecord, feedback: LocalDiscoverFeedback, nowSeconds: Long) {
        if (feedback == LocalDiscoverFeedback.DISLIKE) markNotInterested(record, nowSeconds)
    }
    suspend fun localFeedbackProfile(): LocalFeedbackProfile = LocalFeedbackProfile(dislikedBvids = notInterestedBvids())
    suspend fun markNotInterested(record: DiscoverExposureRecord, nowSeconds: Long) = record(listOf(record.bvid), nowSeconds)
    suspend fun blockCreator(creatorId: Long, creatorName: String, nowSeconds: Long) = Unit
}

/** Room 持久化发现页去重与本机正负反馈账本（21 天窗口、12,000 条容量，带热内存镜像与旧 DataStore 迁移）。 */
class RoomDiscoverLedgerStore(
    private val dao: DiscoverLedgerDao,
    private val legacyStore: DiscoverSeenStore? = null,
) : DiscoverSeenTracker {
    private val mutex = Mutex()
    private var loaded = false
    private val exposures = LinkedHashMap<String, DiscoverExposureEntity>()
    private val blockedCreators = HashSet<Long>()

    private suspend fun ensureLoaded(nowSec: Long = System.currentTimeMillis() / 1000L) {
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
                for ((id, e) in exposures) if (e.feedbackState == STATE_DISLIKE || (e.lastShownAtSec >= cutoff && e.lastShownAtSec <= nowSeconds + 60L)) put(id, e.lastShownAtSec)
            }
        }
    }

    override suspend fun recentTitleSignatures(nowSeconds: Long, ttlSeconds: Long): List<DiscoverTitleRecord> {
        ensureLoaded(nowSeconds)
        val cutoff = nowSeconds - ttlSeconds.coerceAtLeast(0L)
        return mutex.withLock {
            exposures.values.asSequence()
                .filter { it.canonicalTitle.isNotEmpty() && (it.feedbackState == STATE_DISLIKE || it.lastShownAtSec >= cutoff) }
                .sortedByDescending { it.lastShownAtSec }.take(ROOM_MAX_SIGS)
                .map { DiscoverTitleRecord(it.canonicalTitle, it.creatorId) }.toList()
        }
    }

    override suspend fun notInterestedBvids(): Set<String> {
        ensureLoaded()
        return mutex.withLock { exposures.values.filter { it.feedbackState == STATE_DISLIKE }.mapTo(HashSet()) { it.bvid } }
    }

    override suspend fun blockedCreatorIds(): Set<Long> {
        ensureLoaded()
        return mutex.withLock { blockedCreators.toSet() }
    }

    override suspend fun feedbackStateOf(bvid: String): LocalDiscoverFeedback {
        if (bvid.isBlank()) return LocalDiscoverFeedback.NONE
        ensureLoaded()
        return mutex.withLock {
            when (exposures[bvid]?.feedbackState) { STATE_LIKE -> LocalDiscoverFeedback.LIKE; STATE_DISLIKE -> LocalDiscoverFeedback.DISLIKE; else -> LocalDiscoverFeedback.NONE }
        }
    }

    override suspend fun setFeedback(record: DiscoverExposureRecord, feedback: LocalDiscoverFeedback, nowSeconds: Long) =
        saveBatch(listOf(record), nowSeconds, when (feedback) { LocalDiscoverFeedback.NONE -> STATE_NONE; LocalDiscoverFeedback.DISLIKE -> STATE_DISLIKE; LocalDiscoverFeedback.LIKE -> STATE_LIKE })

    override suspend fun localFeedbackProfile(): LocalFeedbackProfile {
        ensureLoaded()
        return mutex.withLock {
            val liked = mutableListOf<DiscoverExposureEntity>()
            val dislikedIds = HashSet<String>()
            val likedC = HashMap<Long, Float>(); val likedT = HashMap<String, Float>()
            val dislikedC = HashMap<Long, Float>(); val dislikedT = HashMap<String, Float>()
            for (e in exposures.values) {
                val topic = e.topic.takeIf { it.isNotBlank() && it != GENERAL_DISCOVER_TOPIC_ID }
                when (e.feedbackState) {
                    STATE_LIKE -> { liked += e; if (e.creatorId > 0L) likedC[e.creatorId] = (likedC[e.creatorId] ?: 0f) + 1f; if (topic != null) likedT[topic] = (likedT[topic] ?: 0f) + 1f }
                    STATE_DISLIKE -> { dislikedIds += e.bvid; if (e.creatorId > 0L) dislikedC[e.creatorId] = (dislikedC[e.creatorId] ?: 0f) + 1f; if (topic != null) dislikedT[topic] = (dislikedT[topic] ?: 0f) + 1f }
                }
            }
            liked.sortByDescending { it.lastShownAtSec }
            LocalFeedbackProfile(liked.take(24).map { it.bvid to it.topic.ifBlank { GENERAL_DISCOVER_TOPIC_ID } }, likedC, likedT, dislikedIds, dislikedC, dislikedT)
        }
    }

    override suspend fun record(bvids: List<String>, nowSeconds: Long) = recordExposures(bvids.map { DiscoverExposureRecord(it) }, nowSeconds)
    override suspend fun recordExposures(records: List<DiscoverExposureRecord>, nowSeconds: Long) = saveBatch(records, nowSeconds, null)
    override suspend fun markNotInterested(record: DiscoverExposureRecord, nowSeconds: Long) = saveBatch(listOf(record), nowSeconds, STATE_DISLIKE)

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
        val valid = records.filter { it.bvid.isNotBlank() }; if (valid.isEmpty()) return
        ensureLoaded(nowSec)
        val batch = mutex.withLock {
            val out = valid.map { r ->
                val cur = exposures[r.bvid]
                DiscoverExposureEntity(
                    bvid = r.bvid, creatorId = r.creatorId.takeIf { it > 0L } ?: cur?.creatorId ?: 0L,
                    canonicalTitle = r.canonicalTitle.ifBlank { cur?.canonicalTitle.orEmpty() }, titleMask = 0L,
                    topic = r.topicId.ifBlank { cur?.topic.orEmpty() },
                    firstShownAtSec = cur?.firstShownAtSec?.takeIf { it > 0L } ?: nowSec, lastShownAtSec = nowSec,
                    impressionCount = (cur?.impressionCount ?: 0) + if (feedbackOverride == null) 1 else 0,
                    feedbackState = feedbackOverride ?: cur?.feedbackState ?: STATE_NONE,
                ).also { exposures[r.bvid] = it }
            }
            if (feedbackOverride == null) exposures.entries.removeIf { it.value.feedbackState == STATE_NONE && it.value.lastShownAtSec < nowSec - DEFAULT_SEEN_TTL_SECONDS }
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

    override suspend fun clear() { memoryCache = emptyMap(); context.discoverSeenDataStore.edit { it.remove(SEEN_KEY) } }

    private fun decode(raw: String?): Map<String, Long> =
        if (raw.isNullOrBlank()) emptyMap() else runCatching { json.decodeFromString<Map<String, Long>>(raw) }.getOrDefault(emptyMap())
}
