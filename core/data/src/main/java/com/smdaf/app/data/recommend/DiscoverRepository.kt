package com.smdaf.app.data.recommend

import com.smdaf.app.data.author.AuthorRepository
import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.data.bilibili.parseDurationSeconds
import com.smdaf.app.data.feed.FollowingRepository
import com.smdaf.app.data.library.LibraryStore
import com.smdaf.app.domain.DiscoverDropReason
import com.smdaf.app.domain.DiscoverFeedBatch
import com.smdaf.app.domain.DiscoverFeedItem
import com.smdaf.app.domain.DiscoverSourceKind
import com.smdaf.app.domain.DiscoverTopic
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.VideoStat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ln

/**
 * 发现页推送仓库：限定主题召回、本地质量过滤、兴趣加权与作者/主题多样性重排。
 *
 * 召回只走官方号空间投稿与主题词站内搜索，不消费首页推荐流。
 */
class DiscoverRepository internal constructor(
    private val api: BilibiliApi,
    private val authors: AuthorRepository,
    private val library: LibraryStore,
    private val following: FollowingRepository,
    private val prefs: PreferenceProfileStore,
    private val seenStore: DiscoverSeenStore,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
) {
    constructor(
        api: BilibiliApi,
        authors: AuthorRepository,
        library: LibraryStore,
        following: FollowingRepository,
        prefs: PreferenceProfileStore,
        seenStore: DiscoverSeenStore,
    ) : this(api, authors, library, following, prefs, seenStore, { System.currentTimeMillis() / 1000L })

    private val lock = Any()
    private val pool = mutableListOf<DiscoverFeedItem>()
    private val shownBvids = mutableSetOf<String>()
    private val sourcePages = mutableMapOf<String, Int>()
    private val fetchSemaphore = Semaphore(6)
    private val titleNoisePattern = Regex("[\\s\\p{Punct}，。！？、：；「」『』（）【】《》·—…]+")
    private var cachedAtSeconds: Long = 0L
    private var exhausted = false

    suspend fun refresh(force: Boolean = false): DiscoverFeedBatch {
        val now = nowSeconds()
        synchronized(lock) {
            if (!force && pool.isNotEmpty() && now - cachedAtSeconds < CACHE_TTL_SECONDS) {
                return DiscoverFeedBatch(items = pool.toList(), hasMore = !exhausted)
            }
        }
        val context = loadContext()
        val raws = fetch(DiscoverSources.all, page = 1)
        if (raws.isEmpty()) throw IllegalStateException("发现页暂时无法连接，请稍后重试")
        val alreadyShown = synchronized(lock) { shownBvids.toSet() }
        val persistentSeen = seenStore.recentBvids(now, SEEN_WINDOW_SECONDS)
        val excluded = alreadyShown + persistentSeen + context.recentHistoryBvids
        var ranked = rank(raws, context, existing = emptyList(), excluded = excluded)
        if (ranked.isEmpty() && excluded.isNotEmpty()) {
            synchronized(lock) { shownBvids.clear() }
            ranked = rank(raws, context, existing = emptyList())
        }
        synchronized(lock) {
            pool.clear()
            pool.addAll(ranked)
            shownBvids.addAll(ranked.map { it.candidate.bvid })
            if (shownBvids.size > MAX_SESSION_SHOWN) {
                shownBvids.clear()
                shownBvids.addAll(ranked.map { it.candidate.bvid })
            }
            sourcePages.clear()
            DiscoverSources.all.forEach { sourcePages[it.id] = 1 }
            cachedAtSeconds = now
            exhausted = ranked.isEmpty()
        }
        seenStore.record(ranked.map { it.candidate.bvid }, now)
        return DiscoverFeedBatch(
            items = ranked.toList(),
            fetchedCount = raws.size,
            filteredCount = (raws.size - ranked.size).coerceAtLeast(0),
            hasMore = !exhausted,
        )
    }

    fun clearSession() {
        synchronized(lock) {
            pool.clear()
            shownBvids.clear()
            sourcePages.clear()
            cachedAtSeconds = 0L
            exhausted = false
        }
    }

    suspend fun loadMore(): DiscoverFeedBatch {
        val context = loadContext()
        val nextPages = synchronized(lock) {
            DiscoverSources.all
                .filter { (sourcePages[it.id] ?: 1) < MAX_SOURCE_PAGE }
                .associateWith { (sourcePages[it.id] ?: 1) + 1 }
        }
        if (nextPages.isEmpty()) {
            synchronized(lock) { exhausted = true }
            return DiscoverFeedBatch(items = emptyList(), hasMore = false)
        }
        val raws = coroutineScope {
            nextPages.entries.map { (source, page) ->
                async(Dispatchers.IO) { fetchSourceSafe(source, page) }
            }.awaitAll().flatten()
        }
        val known = synchronized(lock) { shownBvids.toSet() } +
            seenStore.recentBvids(nowSeconds(), SEEN_WINDOW_SECONDS) +
            context.recentHistoryBvids
        val fresh = raws.filterNot { it.candidate.bvid in known }
        val ranked = rank(fresh, context, existing = synchronized(lock) { pool.toList() })
        val accepted = ranked.filterNot { it.candidate.bvid in known }
        synchronized(lock) {
            nextPages.forEach { (source, page) -> sourcePages[source.id] = page }
            pool.addAll(accepted)
            shownBvids.addAll(accepted.map { it.candidate.bvid })
            if (fresh.isEmpty() || accepted.isEmpty() && nextPages.size == DiscoverSources.all.size) {
                exhausted = true
            }
        }
        seenStore.record(accepted.map { it.candidate.bvid }, nowSeconds())
        return DiscoverFeedBatch(
            items = accepted,
            fetchedCount = raws.size,
            filteredCount = (raws.size - accepted.size).coerceAtLeast(0),
            hasMore = !exhausted,
        )
    }

    private suspend fun fetch(
        sources: List<DiscoverSource>,
        page: Int,
    ): List<RawCandidate> = coroutineScope {
        sources.map { source ->
            async(Dispatchers.IO) { fetchSourceSafe(source, page) }
        }.awaitAll().flatten()
    }

    private suspend fun fetchSourceSafe(source: DiscoverSource, page: Int): List<RawCandidate> =
        fetchSemaphore.withPermit {
            withTimeoutOrNull(SOURCE_TIMEOUT_MS) {
                runCatching { fetchSource(source, page) }.getOrDefault(emptyList())
            } ?: emptyList()
        }

    private suspend fun fetchSource(source: DiscoverSource, page: Int): List<RawCandidate> {
        if (source.officialMid > 0L) {
            val result = authors.videosPage(
                mid = source.officialMid,
                page = page,
                pageSize = source.pageSize,
            )
            return result.videos.map { video ->
                RawCandidate(
                    source = source,
                    candidate = RecommendationCandidate(
                        bvid = video.bvid,
                        title = video.title,
                        creatorName = video.creatorName.ifBlank { result.profile.name },
                        creatorId = video.creatorId.takeIf { it > 0L } ?: source.officialMid,
                        creatorAvatar = video.creatorAvatar.ifBlank { result.profile.avatarUrl },
                        creatorOfficialTitle = result.profile.officialTitle,
                        isOfficialAccount = true,
                        coverUrl = video.coverUrl,
                        durationSeconds = parseDurationSeconds(video.durationText),
                        durationText = video.durationText,
                        publishedAtEpochSeconds = video.publishedAtEpochSeconds,
                        stat = VideoStat(view = video.viewCount),
                    ),
                )
            }
        }
        return api.searchRecommendationCandidates(
            query = source.query,
            order = if (page <= 1) "totalrank" else "pubdate",
            page = page,
            recallSource = when (source.kind) {
                DiscoverSourceKind.OFFICIAL -> com.smdaf.app.domain.RecallSource.OFFICIAL_TOPIC
                DiscoverSourceKind.FAN_ANIMATION,
                DiscoverSourceKind.MMD,
                -> com.smdaf.app.domain.RecallSource.TAG_SEARCH
                DiscoverSourceKind.MUSIC,
                DiscoverSourceKind.CLIP,
                -> com.smdaf.app.domain.RecallSource.RELATED
            },
        ).map { candidate -> RawCandidate(source = source, candidate = candidate) }
    }

    private fun rank(
        raws: List<RawCandidate>,
        context: DiscoveryContext,
        existing: List<DiscoverFeedItem>,
        excluded: Set<String> = emptySet(),
    ): List<DiscoverFeedItem> {
        val dropCounts = linkedMapOf<DiscoverDropReason, Int>()
        val byBvid = linkedMapOf<String, RawCandidate>()
        raws.forEach { raw ->
            val current = byBvid[raw.candidate.bvid]
            if (current == null ||
                (raw.source.kind == DiscoverSourceKind.OFFICIAL &&
                    current.source.kind != DiscoverSourceKind.OFFICIAL)
            ) {
                byBvid[raw.candidate.bvid] = raw
            }
        }
        val now = nowSeconds()
        val existingTitles = existing.map { normalizeTitle(it.candidate.title) }.toSet()
        val scored = mutableListOf<DiscoverFeedItem>()
        for (raw in byBvid.values) {
            val candidate = raw.candidate
            if (candidate.bvid.isBlank()) {
                dropCounts[DiscoverDropReason.DUPLICATE] = (dropCounts[DiscoverDropReason.DUPLICATE] ?: 0) + 1
                continue
            }
            if (candidate.bvid in excluded) {
                dropCounts[DiscoverDropReason.SEEN] = (dropCounts[DiscoverDropReason.SEEN] ?: 0) + 1
                continue
            }
            val official = raw.source.kind == DiscoverSourceKind.OFFICIAL
            if (!official && !DiscoverQualityFilter.matchesTopic(candidate, raw.source.topic)) {
                dropCounts[DiscoverDropReason.OFF_TOPIC] = (dropCounts[DiscoverDropReason.OFF_TOPIC] ?: 0) + 1
                continue
            }
            val verdict = DiscoverQualityFilter.evaluate(candidate, raw.source.kind, now)
            if (verdict.dropped) {
                val reason = verdict.reason ?: DiscoverDropReason.SPAM
                dropCounts[reason] = (dropCounts[reason] ?: 0) + 1
                continue
            }
            if (normalizeTitle(candidate.title) in existingTitles) {
                dropCounts[DiscoverDropReason.DUPLICATE] = (dropCounts[DiscoverDropReason.DUPLICATE] ?: 0) + 1
                continue
            }
            val score = score(raw, verdict, context, now)
            scored += DiscoverFeedItem(
                candidate = candidate,
                topic = raw.source.topic,
                sourceKind = raw.source.kind,
                score = score,
                qualityScore = (100f - verdict.qualityPenalty).coerceIn(0f, 100f),
            )
        }
        return selectDiverse(scored)
    }

    private fun score(
        raw: RawCandidate,
        verdict: DiscoverVerdict,
        context: DiscoveryContext,
        nowSeconds: Long,
    ): Float {
        val candidate = raw.candidate
        val stat = candidate.stat
        val view = stat.view.coerceAtLeast(0L).toFloat()
        val ageDays = ((nowSeconds - candidate.publishedAtEpochSeconds).coerceAtLeast(0L) / 86_400f)
        val freshness = (22f - ageDays * 0.45f).coerceIn(0f, 22f)
        val popularity = (ln(view + 2f) * 1.6f).coerceAtMost(18f)
        val likeRatio = if (stat.view > 0L) (stat.like / stat.view.toFloat()) else 0f
        val saveRatio = if (stat.view > 0L) {
            ((stat.coin + stat.favorite) / stat.view.toFloat())
        } else {
            0f
        }
        val engagement = (likeRatio * 260f).coerceAtMost(12f) +
            (saveRatio * 420f).coerceAtMost(12f)
        val official = raw.source.kind == DiscoverSourceKind.OFFICIAL
        val followed = candidate.creatorId in context.followedMids
        val favorite = candidate.creatorId in context.favoriteCreatorMids
        val affinity = if (favorite) 14f else if (followed) 10f else 0f
        val seenPenalty = if (candidate.bvid in context.recentHistoryBvids) 70f else 0f
        val topicBoost = if (DiscoverQualityFilter.matchesTopic(candidate, raw.source.topic)) 6f else 0f
        return (
            56f * raw.source.weight +
                freshness +
                popularity +
                engagement +
                if (official) 12f else 0f +
                affinity +
                topicBoost -
                verdict.qualityPenalty -
                seenPenalty
            ).coerceAtLeast(0f)
    }

    private fun selectDiverse(scored: List<DiscoverFeedItem>): List<DiscoverFeedItem> {
        if (scored.isEmpty()) return emptyList()
        val sorted = scored.sortedByDescending { it.score }
        val picked = mutableListOf<DiscoverFeedItem>()
        val pickedBvids = mutableSetOf<String>()
        val creatorCounts = mutableMapOf<Long, Int>()
        val titleKeys = mutableSetOf<String>()
        val topicCounts = mutableMapOf<DiscoverTopic, Int>()
        val topicQuota = mapOf(
            DiscoverTopic.STAR_RAIL to (POOL_LIMIT * 0.38f).toInt(),
            DiscoverTopic.GENSHIN to (POOL_LIMIT * 0.24f).toInt(),
            DiscoverTopic.ZZZ to (POOL_LIMIT * 0.20f).toInt(),
            DiscoverTopic.WUTHERING_WAVES to (POOL_LIMIT * 0.12f).toInt(),
            DiscoverTopic.NTE to (POOL_LIMIT * 0.06f).toInt(),
        )

        fun tryAdd(item: DiscoverFeedItem, ignoreTopicQuota: Boolean): Boolean {
            if (picked.size >= POOL_LIMIT) return false
            val bvid = item.candidate.bvid
            if (!pickedBvids.add(bvid)) return false
            val mid = item.candidate.creatorId
            val currentCreator = if (mid > 0L) creatorCounts[mid] ?: 0 else 0
            if (mid > 0L && currentCreator >= MAX_PER_CREATOR) {
                pickedBvids.remove(bvid)
                return false
            }
            val titleKey = normalizeTitle(item.candidate.title)
            if (!titleKeys.add(titleKey)) {
                pickedBvids.remove(bvid)
                return false
            }
            val currentTopic = topicCounts[item.topic] ?: 0
            if (!ignoreTopicQuota && currentTopic >= (topicQuota[item.topic] ?: POOL_LIMIT)) {
                pickedBvids.remove(bvid)
                titleKeys.remove(titleKey)
                return false
            }
            picked += item
            if (mid > 0L) creatorCounts[mid] = currentCreator + 1
            topicCounts[item.topic] = currentTopic + 1
            return true
        }

        sorted.forEach { if (tryAdd(it, ignoreTopicQuota = false)) Unit }
        if (picked.size < POOL_LIMIT) {
            sorted.forEach { if (tryAdd(it, ignoreTopicQuota = true)) Unit }
        }
        return picked
    }

    private suspend fun loadContext(): DiscoveryContext {
        val config = prefs.config.first()
        val history = library.history.first()
        val favorites = library.favorites.first()
        val liked = library.likedVideos.first()
        val followedMids = following.state.value.followedCreators.mapTo(mutableSetOf()) { it.mid }
        followedMids += config.favoriteCreatorMids
        val nowMs = nowSeconds() * 1000L
        return DiscoveryContext(
            followedMids = followedMids,
            favoriteCreatorMids = config.favoriteCreatorMids.toSet(),
            recentHistoryBvids = history.asSequence()
                .filter {
                    it.viewedAtEpochMillis <= 0L ||
                        nowMs - it.viewedAtEpochMillis <= HISTORY_WINDOW_MS
                }
                .take(160)
                .map { it.bvid }
                .toSet() +
                favorites.asSequence().take(80).map { it.bvid } +
                liked.asSequence().take(80).map { it.bvid },
        )
    }

    private fun normalizeTitle(title: String): String =
        title.lowercase().replace(titleNoisePattern, "")

    private data class RawCandidate(
        val source: DiscoverSource,
        val candidate: RecommendationCandidate,
    )

    private data class DiscoveryContext(
        val followedMids: Set<Long>,
        val favoriteCreatorMids: Set<Long>,
        val recentHistoryBvids: Set<String>,
    )

    private companion object {
        const val CACHE_TTL_SECONDS = 15L * 60L
        const val SEEN_WINDOW_SECONDS = 3L * 24L * 60L * 60L
        const val HISTORY_WINDOW_MS = 7L * 24L * 60L * 60L * 1000L
        const val SOURCE_TIMEOUT_MS = 8_000L
        const val MAX_SOURCE_PAGE = 3
        const val POOL_LIMIT = 120
        const val MAX_PER_CREATOR = 2
        const val MAX_SESSION_SHOWN = 360
    }
}
