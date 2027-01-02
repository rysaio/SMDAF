package com.smdaf.app.data.recommend

import com.smdaf.app.data.bilibili.normalizeBilibiliTagName
import com.smdaf.app.data.local.TagIdCacheEntity
import com.smdaf.app.data.local.VideoMetadataDao
import com.smdaf.app.data.local.VideoMetadataEntity
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.domain.VideoTag
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class CachedVideoMetadata(
    val bvid: String,
    val creatorId: Long = 0L,
    val creatorName: String = "",
    val title: String = "",
    val tname: String = "",
    val tags: List<String> = emptyList(),
    val tagIds: Map<String, Long> = emptyMap(),
    val isVertical: Boolean = false,
    val durationSec: Long = 0L,
    val updatedAtSec: Long = 0L,
)

interface VideoMetadataTracker {
    suspend fun recordDetail(detail: VideoDetail, nowSec: Long = System.currentTimeMillis() / 1000L)
    suspend fun recordCandidates(candidates: List<RecommendationCandidate>, nowSec: Long = System.currentTimeMillis() / 1000L)
    suspend fun getByBvids(bvids: List<String>): Map<String, CachedVideoMetadata>
    suspend fun recent(limit: Int = 200): List<CachedVideoMetadata>
    suspend fun recentVertical(limit: Int = 40): List<CachedVideoMetadata>
    suspend fun lookupTagIds(tagNames: List<String>): Map<String, Long>
    suspend fun saveTagIds(entries: List<Pair<VideoTag, Long>>, nowSec: Long = System.currentTimeMillis() / 1000L)
}

/** Room 持久化视频标签与横竖屏方向缓存（热内存镜像，合并写入保留已知标签与方向）。 */
class RoomVideoMetadataStore(private val dao: VideoMetadataDao) : VideoMetadataTracker {
    private val mutex = Mutex()
    private var loaded = false
    private val cache = LinkedHashMap<String, CachedVideoMetadata>()
    private val tagIds = HashMap<String, Long>()

    private suspend fun ensureLoaded() {
        if (loaded) return
        mutex.withLock {
            if (loaded) return
            dao.recent(MEM_LIMIT).forEach { e ->
                val m = e.toModel(); cache[m.bvid] = m
                m.tagIds.forEach { (k, id) -> if (id > 0L) tagIds[k.lowercase()] = id }
            }
            dao.recentTagIds(TAG_LIMIT).forEach { if (it.tagId > 0L) tagIds[it.tagName.lowercase()] = it.tagId }
            loaded = true
        }
    }

    override suspend fun recordDetail(detail: VideoDetail, nowSec: Long) {
        if (detail.bvid.isBlank()) return
        val ids = buildMap { detail.tags.forEach { val n = normalizeBilibiliTagName(it.name); if (n.isNotBlank() && it.id > 0L) put(n, it.id) } }
        upsertBatch(listOf(CachedVideoMetadata(detail.bvid, detail.creatorId, detail.creatorName, detail.title, detail.tname, detail.tagNames, ids, detail.resolvedIsVertical, detail.durationSeconds, nowSec)), nowSec)
    }

    override suspend fun recordCandidates(candidates: List<RecommendationCandidate>, nowSec: Long) {
        val batch = candidates.mapNotNull { c ->
            if (c.bvid.isBlank()) return@mapNotNull null
            val tags = c.resolvedTagNames.map(::normalizeBilibiliTagName).filter { it.isNotBlank() }
            if (tags.isEmpty() && !c.resolvedIsVertical && c.tname.isBlank()) return@mapNotNull null
            val ids = buildMap { c.tagEntries.forEach { val n = normalizeBilibiliTagName(it.name); if (n.isNotBlank() && it.id > 0L) put(n, it.id) } }
            CachedVideoMetadata(c.bvid, c.creatorId, c.creatorName, c.title, c.tname, tags, ids, c.resolvedIsVertical, c.durationSeconds, nowSec)
        }
        if (batch.isNotEmpty()) upsertBatch(batch, nowSec)
    }

    override suspend fun getByBvids(bvids: List<String>): Map<String, CachedVideoMetadata> {
        val ids = bvids.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (ids.isEmpty()) return emptyMap()
        ensureLoaded()
        val out = LinkedHashMap<String, CachedVideoMetadata>(ids.size); val miss = mutableListOf<String>()
        mutex.withLock { ids.forEach { id -> cache[id]?.let { out[id] = it } ?: miss.add(id) } }
        if (miss.isNotEmpty()) {
            val fromDb = miss.chunked(200).flatMap { dao.getByBvids(it) }.map { it.toModel() }
            mutex.withLock { fromDb.forEach { cache[it.bvid] = it; out[it.bvid] = it } }
        }
        return out
    }

    override suspend fun recent(limit: Int): List<CachedVideoMetadata> {
        ensureLoaded()
        return mutex.withLock { cache.values.sortedByDescending { it.updatedAtSec }.take(limit) }
    }

    override suspend fun recentVertical(limit: Int): List<CachedVideoMetadata> {
        ensureLoaded()
        return mutex.withLock { cache.values.asSequence().filter { it.isVertical }.sortedByDescending { it.updatedAtSec }.take(limit).toList() }
    }

    override suspend fun lookupTagIds(tagNames: List<String>): Map<String, Long> {
        val cleaned = tagNames.map(::normalizeBilibiliTagName).filter { it.isNotBlank() }.distinctBy { it.lowercase() }
        if (cleaned.isEmpty()) return emptyMap()
        ensureLoaded()
        val out = LinkedHashMap<String, Long>(); val miss = mutableListOf<String>()
        mutex.withLock { cleaned.forEach { n -> tagIds[n.lowercase()]?.takeIf { it > 0L }?.let { out[n] = it } ?: miss.add(n) } }
        if (miss.isNotEmpty()) {
            val hits = dao.getTagIds(miss.map { it.lowercase() })
            mutex.withLock {
                hits.forEach { if (it.tagId > 0L) tagIds[it.tagName.lowercase()] = it.tagId }
                miss.forEach { n -> tagIds[n.lowercase()]?.let { out[n] = it } }
            }
        }
        return out
    }

    override suspend fun saveTagIds(entries: List<Pair<VideoTag, Long>>, nowSec: Long) {
        val valid = entries.mapNotNull { (t, cnt) ->
            val n = normalizeBilibiliTagName(t.name)
            if (n.isBlank() || t.id <= 0L) null else TagIdCacheEntity(n.lowercase(), t.id, cnt.coerceAtLeast(0L), nowSec)
        }
        if (valid.isEmpty()) return
        ensureLoaded()
        mutex.withLock { valid.forEach { tagIds[it.tagName] = it.tagId } }
        dao.upsertTagIds(valid); dao.trimTagIds(TAG_LIMIT)
    }

    private suspend fun upsertBatch(incoming: List<CachedVideoMetadata>, nowSec: Long) {
        ensureLoaded()
        val entities = mutableListOf<VideoMetadataEntity>(); val newTagIds = mutableListOf<TagIdCacheEntity>()
        mutex.withLock {
            for (item in incoming) {
                val prev = cache[item.bvid]
                val mergedTags = (item.tags + prev?.tags.orEmpty()).map(::normalizeBilibiliTagName).filter { it.isNotBlank() }.distinctBy { it.lowercase() }.take(16)
                val mergedIds = LinkedHashMap<String, Long>().apply { prev?.tagIds?.let(::putAll); item.tagIds.forEach { (k, v) -> if (v > 0L) put(k, v) } }
                val m = CachedVideoMetadata(
                    item.bvid, item.creatorId.takeIf { it > 0L } ?: prev?.creatorId ?: 0L, item.creatorName.ifBlank { prev?.creatorName.orEmpty() },
                    item.title.ifBlank { prev?.title.orEmpty() }, item.tname.ifBlank { prev?.tname.orEmpty() }, mergedTags, mergedIds,
                    item.isVertical || (prev?.isVertical == true), item.durationSec.takeIf { it > 0L } ?: prev?.durationSec ?: 0L, maxOf(item.updatedAtSec, nowSec),
                )
                cache[m.bvid] = m; entities += m.toEntity()
                mergedIds.forEach { (k, id) -> if (id > 0L && tagIds[k.lowercase()] != id) { tagIds[k.lowercase()] = id; newTagIds += TagIdCacheEntity(k.lowercase(), id, 0L, nowSec) } }
            }
            while (cache.size > MEM_LIMIT) cache.remove(cache.keys.firstOrNull() ?: break)
        }
        dao.upsertAll(entities)
        if (entities.size >= 8) dao.trimToLimit(DB_LIMIT)
        if (newTagIds.isNotEmpty()) { dao.upsertTagIds(newTagIds); dao.trimTagIds(TAG_LIMIT) }
    }

    private companion object {
        const val MEM_LIMIT = 1_000; const val DB_LIMIT = 3_000; const val TAG_LIMIT = 1_000; const val SEP = "\u001F"
        fun VideoMetadataEntity.toModel() = CachedVideoMetadata(
            bvid, creatorId, creatorName, title, tname,
            tagsCsv.split(SEP).map { it.trim() }.filter { it.isNotEmpty() },
            buildMap { tagIdsCsv.split(SEP).forEach { p -> val i = p.lastIndexOf('='); if (i > 0) p.substring(i + 1).toLongOrNull()?.takeIf { it > 0L }?.let { put(p.substring(0, i), it) } } },
            isVertical, durationSec, updatedAtSec,
        )
        fun CachedVideoMetadata.toEntity() = VideoMetadataEntity(
            bvid, creatorId, creatorName, title, tname,
            tags.joinToString(SEP), tagIds.entries.joinToString(SEP) { "${it.key}=${it.value}" },
            isVertical, durationSec, updatedAtSec,
        )
    }
}
