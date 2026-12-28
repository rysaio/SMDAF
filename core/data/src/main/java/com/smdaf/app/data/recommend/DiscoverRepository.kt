package com.smdaf.app.data.recommend

import com.smdaf.app.data.author.AuthorRepository
import com.smdaf.app.data.bilibili.AppFeedPage
import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.data.bilibili.BilibiliAppSearchClient
import com.smdaf.app.data.bilibili.BilibiliSearchRepository
import com.smdaf.app.data.bilibili.parseDurationSeconds
import com.smdaf.app.data.feed.CreatorGroupStore
import com.smdaf.app.data.feed.FollowingRepository
import com.smdaf.app.data.library.LibraryStore
import com.smdaf.app.data.local.WatchTelemetryDao
import com.smdaf.app.data.local.WatchTelemetryEntity
import com.smdaf.app.domain.BilibiliIdCodec
import com.smdaf.app.domain.DiscoverDropReason
import com.smdaf.app.domain.DiscoverFeedBatch
import com.smdaf.app.domain.DiscoverFeedItem
import com.smdaf.app.domain.GENERAL_DISCOVER_TOPIC_ID
import com.smdaf.app.domain.LocalDiscoverFeedback
import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.VideoStat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.exp
import kotlin.math.tanh

/**
 * 双模发现页推送仓库：
 * - 默认模式（`useAppPush = false`）：优先 Web WBI 首页推荐流（异常回退 App 推荐），叠加本机拉黑与不感兴趣过滤；
 * - 应用推送模式（`useAppPush = true`）：可插拔多路召回（主题与历史搜索、相关图扩散、官号投稿、Web 推荐、竖屏 Story）
 *   → 通用质量过滤 → 透明线性打分（融合本机喜欢/不喜欢反馈）→ 轻量多样性混排。
 */
class DiscoverRepository internal constructor(
    private val fetchCreator: suspend (mid: Long, page: Int, pageSize: Int) -> List<RecommendationCandidate>,
    private val fetchSearch: suspend (query: String, order: String, page: Int, recallSource: RecallSource, duration: Int) -> List<RecommendationCandidate>,
    private val contextLoader: suspend (nowSeconds: Long) -> DiscoveryContext,
    private val seenStore: DiscoverSeenTracker,
    private val fetchAppFeed: (suspend (idx: Long, pull: Boolean, flush: Int) -> AppFeedPage)? = null,
    private val fetchWebFeed: (suspend (freshIdx: Int) -> List<RecommendationCandidate>)? = null,
    private val fetchRelated: (suspend (bvid: String) -> List<RecommendationCandidate>)? = null,
    private val fetchStory: (suspend (seedAid: Long, displayId: Int) -> List<RecommendationCandidate>)? = null,
    private val topicSeeds: List<DiscoverTopicSeed> = DiscoverSources.defaultTopicSeeds,
    private val extraSources: List<DiscoverCandidateSource> = emptyList(),
    initialUseAppPush: Boolean = true,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val sourceTimeoutMs: Long = 3_800L,
    private val softDeadlineMs: Long = 1_500L,
    private val hardWaveDeadlineMs: Long = 3_200L,
    private val contextCacheTtlSeconds: Long = 0L,
    private val enableBackgroundPrefetch: Boolean = false,
    private val webFeedTimeoutMs: Long = 2_500L,
    private val appFeedTimeoutMs: Long = 8_000L,
    private val prefetchScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    constructor(
        api: BilibiliApi,
        authors: AuthorRepository,
        library: LibraryStore,
        following: FollowingRepository,
        prefs: PreferenceProfileStore,
        seenStore: DiscoverSeenTracker,
        searchRepository: BilibiliSearchRepository? = null,
        appSearch: BilibiliAppSearchClient? = null,
        creatorGroups: CreatorGroupStore? = null,
        watchTelemetryDao: WatchTelemetryDao? = null,
        initialUseAppPush: Boolean = false,
    ) : this(
        fetchCreator = { mid, page, ps ->
            val fromCursor = if (page == 1 && appSearch != null) {
                runCatching { appSearch.fetchSpaceArchiveCursor(mid, pageSize = ps, isOfficial = true).items }.getOrNull()?.takeIf { it.isNotEmpty() }
            } else null
            fromCursor ?: authors.videosPage(mid, page, ps).let { r ->
                r.videos.map { v ->
                    RecommendationCandidate(
                        bvid = v.bvid, title = v.title, creatorName = v.creatorName.ifBlank { r.profile.name },
                        creatorId = v.creatorId.takeIf { it > 0L } ?: mid, creatorAvatar = v.creatorAvatar.ifBlank { r.profile.avatarUrl },
                        creatorOfficialTitle = r.profile.officialTitle, isOfficialAccount = true, coverUrl = v.coverUrl,
                        durationSeconds = parseDurationSeconds(v.durationText), durationText = v.durationText,
                        publishedAtEpochSeconds = v.publishedAtEpochSeconds, stat = VideoStat(view = v.viewCount, danmaku = v.danmakuCount),
                        recallSource = RecallSource.OFFICIAL_TOPIC,
                    )
                }
            }
        },
        fetchSearch = { q, o, p, s, dur ->
            searchRepository?.searchRecommendationCandidates(q, o, p, s, pageSize = 30, duration = dur)
                ?: api.searchRecommendationCandidates(q, o, p, s, pageSize = 30, duration = dur)
        },
        contextLoader = { loadUserContext(library, following, authors, prefs, seenStore, creatorGroups, watchTelemetryDao, DiscoverSources.defaultTopicSeeds, it) },
        seenStore = seenStore,
        fetchAppFeed = appSearch?.let { c -> { idx, pull, flush -> c.fetchAppFeed(idx, pull, flush) } },
        fetchWebFeed = { api.webRecommendFeed(freshIdx = it, pageSize = 24) },
        fetchRelated = api::relatedVideos,
        fetchStory = appSearch?.let { c -> { aid, displayId -> c.fetchStoryFeed(aid, displayId) } },
        initialUseAppPush = initialUseAppPush,
        contextCacheTtlSeconds = 60L,
        enableBackgroundPrefetch = true,
    )

    private val mutableUseAppPush = MutableStateFlow(initialUseAppPush)
    val useAppPushFlow: StateFlow<Boolean> = mutableUseAppPush.asStateFlow()

    private val lock = Any()
    private val fetchSemaphore = Semaphore(6)
    private val searchSemaphore = Semaphore(2)
    private val spaceSemaphore = Semaphore(2)
    private var prefetchJob: Job? = null
    private class FeedRequest(val result: Deferred<List<DiscoverFeedItem>>, var waiters: Int = 0)
    private val feedInFlight = arrayOfNulls<FeedRequest>(2)
    private var sessionGeneration = 0L

    private val defaultDisplayed = mutableListOf<DiscoverFeedItem>()
    private val defaultBuffer = ArrayDeque<DiscoverFeedItem>()
    private val defaultShownBvids = LinkedHashSet<String>()
    private var appNextIdx = 0L; private var appFlush = 0; private var webIdx = 1; private var defaultCachedAt = 0L

    private val displayedPool = mutableListOf<DiscoverFeedItem>()
    private val candidatePool = linkedMapOf<String, PreparedCandidate>()
    private val sessionShownAt = linkedMapOf<String, Long>()
    private val sessionShownSigs = ArrayDeque<DiscoverDeduplicator.TitleSignature>()
    private val lastBatchBvids = HashSet<String>()
    private val sourcePullCounts = HashMap<String, Int>()
    private val sourceCursors = HashMap<String, SourceCursor>()
    private var cachedContext: DiscoveryContext? = null; private var contextCachedAt = 0L
    private var waveCursor = 0; private var refreshNonce = 0; private var cachedAt = 0L; private var lastWaveAt = 0L

    fun setUseAppPush(enabled: Boolean) { if (mutableUseAppPush.value != enabled) { mutableUseAppPush.value = enabled; clearSession() } }

    suspend fun refresh(force: Boolean = false): DiscoverFeedBatch {
        val now = nowSeconds()
        if (!mutableUseAppPush.value && (fetchAppFeed != null || fetchWebFeed != null)) return nextDefaultFeedBatch(now, append = false, force = force)
        synchronized(lock) { if (!force && displayedPool.isNotEmpty() && now - cachedAt < CACHE_TTL_SEC) return DiscoverFeedBatch(displayedPool.toList(), hasMore = true) }
        return nextCustomBatch(now, append = false)
    }

    suspend fun loadMore(): DiscoverFeedBatch {
        val now = nowSeconds()
        return if (!mutableUseAppPush.value && (fetchAppFeed != null || fetchWebFeed != null)) nextDefaultFeedBatch(now, append = true, force = true)
        else nextCustomBatch(now, append = true)
    }

    suspend fun localFeedbackOf(bvid: String): LocalDiscoverFeedback = seenStore.feedbackStateOf(bvid)

    suspend fun setLocalFeedback(
        bvid: String,
        title: String,
        creatorId: Long,
        isVertical: Boolean = false,
        topicId: String = "",
        feedback: LocalDiscoverFeedback,
    ) {
        if (bvid.isBlank()) return
        val sig = DiscoverDeduplicator.signature(title, creatorId)
        val resolvedTopic = topicId.takeIf { it.isNotBlank() && it != GENERAL_DISCOVER_TOPIC_ID }
            ?: DiscoverSources.inferTopicId(title, isVertical = isVertical, seeds = topicSeeds)
        if (feedback == LocalDiscoverFeedback.DISLIKE) evictFromPools { it.bvid == bvid }
        synchronized(lock) { cachedContext = null; contextCachedAt = 0L }
        seenStore.setFeedback(DiscoverExposureRecord(bvid, creatorId, sig.canonical, resolvedTopic), feedback, nowSeconds())
    }

    suspend fun markInterested(item: DiscoverFeedItem) = with(item.candidate) { setLocalFeedback(bvid, title, creatorId, resolvedIsVertical, item.topicId, LocalDiscoverFeedback.LIKE) }
    suspend fun markNotInterested(item: DiscoverFeedItem) = with(item.candidate) { setLocalFeedback(bvid, title, creatorId, resolvedIsVertical, item.topicId, LocalDiscoverFeedback.DISLIKE) }

    suspend fun blockCreator(creatorId: Long, creatorName: String) {
        if (creatorId <= 0L) return
        evictFromPools { it.creatorId == creatorId }
        synchronized(lock) { cachedContext = null; contextCachedAt = 0L }
        seenStore.blockCreator(creatorId, creatorName, nowSeconds())
    }

    fun clearSession() = synchronized(lock) {
        prefetchJob?.cancel(); prefetchJob = null; sessionGeneration++
        feedInFlight.forEach { it?.result?.cancel() }; feedInFlight.fill(null)
        defaultDisplayed.clear(); defaultBuffer.clear(); defaultShownBvids.clear(); appNextIdx = 0L; appFlush = 0; webIdx = 1; defaultCachedAt = 0L
        displayedPool.clear(); candidatePool.clear(); sessionShownAt.clear(); sessionShownSigs.clear(); lastBatchBvids.clear()
        sourcePullCounts.clear(); sourceCursors.clear(); cachedContext = null; contextCachedAt = 0L; waveCursor = 0; refreshNonce = 0; cachedAt = 0L; lastWaveAt = 0L
    }

    private fun evictFromPools(match: (RecommendationCandidate) -> Boolean) = synchronized(lock) {
        displayedPool.removeAll { match(it.candidate) }
        defaultDisplayed.removeAll { match(it.candidate) }
        candidatePool.entries.removeIf { match(it.value.candidate) }
        defaultBuffer.removeAll { match(it.candidate) }
    }

    private fun isSuppressed(bvid: String, creatorId: Long, disliked: Set<String>, blocked: Set<Long>): Boolean =
        bvid in disliked || (creatorId > 0L && creatorId in blocked)

    private suspend fun nextDefaultFeedBatch(now: Long, append: Boolean, force: Boolean): DiscoverFeedBatch {
        val target = if (append) 10 else 12
        val blocked = seenStore.blockedCreatorIds(); val disliked = seenStore.notInterestedBvids()
        val picked = ArrayList<DiscoverFeedItem>(target)
        val gen = synchronized(lock) {
            if (!append && !force && defaultDisplayed.isNotEmpty() && now - defaultCachedAt < CACHE_TTL_SEC) return DiscoverFeedBatch(defaultDisplayed.toList(), hasMore = true)
            while (picked.size < target && defaultBuffer.isNotEmpty()) {
                val next = defaultBuffer.removeFirst()
                if (!isSuppressed(next.candidate.bvid, next.candidate.creatorId, disliked, blocked) && defaultShownBvids.add(next.candidate.bvid)) picked += next
            }
            sessionGeneration
        }
        val remote = if (picked.size < 6) {
            fetchDefaultFeedCoalesced(pull = !append, gen = gen).filterNot { isSuppressed(it.candidate.bvid, it.candidate.creatorId, disliked, blocked) }
        } else emptyList()
        currentCoroutineContext().ensureActive()
        val shouldPrefetch = synchronized(lock) {
            if (gen != sessionGeneration) throw CancellationException("账号已切换")
            if (remote.isNotEmpty()) {
                val buffered = defaultBuffer.mapTo(HashSet()) { it.candidate.bvid }
                for (item in remote) {
                    if (item.candidate.bvid in defaultShownBvids) continue
                    if (picked.size < target) { defaultShownBvids.add(item.candidate.bvid); picked += item }
                    else if (defaultBuffer.size < 48 && buffered.add(item.candidate.bvid)) defaultBuffer.addLast(item)
                }
                if (picked.isEmpty()) remote.take(target).forEach { defaultShownBvids.add(it.candidate.bvid); picked += it }
                while (defaultShownBvids.size > 1000) defaultShownBvids.iterator().apply { next(); remove() }
            }
            if (!append && picked.isEmpty()) throw IllegalStateException("哔哩哔哩推荐流暂时无法连接，请稍后重试")
            if (!append) { defaultDisplayed.clear(); defaultCachedAt = now }
            defaultDisplayed.addAll(picked)
            while (defaultDisplayed.size > MAX_DISPLAYED_MEMORY) defaultDisplayed.removeAt(0)
            enableBackgroundPrefetch && defaultBuffer.size < 12
        }
        if (shouldPrefetch) launchPrefetch {
            val items = fetchDefaultFeedCoalesced(pull = false, gen = gen)
            if (items.isNotEmpty()) synchronized(lock) {
                if (gen != sessionGeneration) return@launchPrefetch
                val buffered = defaultBuffer.mapTo(HashSet()) { it.candidate.bvid }
                for (item in items) if (item.candidate.bvid !in defaultShownBvids && buffered.add(item.candidate.bvid) && defaultBuffer.size < 48) defaultBuffer.addLast(item)
            }
        }
        return DiscoverFeedBatch(picked, remote.size, hasMore = true)
    }

    private suspend fun fetchDefaultFeedCoalesced(pull: Boolean, gen: Long): List<DiscoverFeedItem> {
        val slot = if (pull) 1 else 0
        val req = synchronized(lock) {
            if (gen != sessionGeneration) throw CancellationException("账号已切换")
            (feedInFlight[slot]?.takeUnless { it.result.isCompleted } ?: FeedRequest(prefetchScope.async(start = CoroutineStart.LAZY) {
                fetchDefaultFeedOnce(pull, gen)
            }).also { feedInFlight[slot] = it }).also { it.waiters++ }
        }
        return try { req.result.await() } finally {
            synchronized(lock) { if (--req.waiters == 0) { if (feedInFlight[slot] === req) feedInFlight[slot] = null; req.result.cancel() } }
        }
    }

    private suspend fun fetchDefaultFeedOnce(pull: Boolean, gen: Long): List<DiscoverFeedItem> {
        val (idx, flush, nextWebIdx) = synchronized(lock) {
            if (gen != sessionGeneration) throw CancellationException("账号已切换")
            Triple(if (pull) 0L else appNextIdx, appFlush++, webIdx++)
        }
        var lastError: Throwable? = null
        fetchWebFeed?.let { loader ->
            try { withTimeoutOrNull(webFeedTimeoutMs) { loader(nextWebIdx) }?.takeIf { it.isNotEmpty() }?.let { return it.map(::DiscoverFeedItem) } }
            catch (c: CancellationException) { throw c } catch (e: Throwable) { lastError = e }
        }
        fetchAppFeed?.let { loader ->
            try {
                withTimeoutOrNull(appFeedTimeoutMs) { loader(idx, pull, flush) }?.takeIf { it.items.isNotEmpty() }?.let { page ->
                    synchronized(lock) { if (gen == sessionGeneration && page.nextIdx > 0L) appNextIdx = page.nextIdx }
                    return page.items.map(::DiscoverFeedItem)
                }
            } catch (c: CancellationException) { throw c } catch (e: Throwable) { lastError = e }
        }
        lastError?.let { throw it }
        return emptyList()
    }

    private suspend fun nextCustomBatch(now: Long, append: Boolean): DiscoverFeedBatch {
        val limit = if (append) 20 else 24
        val ctx = synchronized(lock) { cachedContext?.takeIf { contextCacheTtlSeconds > 0L && now - contextCachedAt < contextCacheTtlSeconds } }
            ?: contextLoader(now).also { synchronized(lock) { cachedContext = it; contextCachedAt = now } }
        currentCoroutineContext().ensureActive()
        val persistentSeen = seenStore.recentEntries(now, SEEN_WINDOW_SEC)
        val persistentSigs = seenStore.recentTitleSignatures(now, SEEN_WINDOW_SEC).map { DiscoverDeduplicator.fromCanonical(it.canonical, it.creatorId) }
        val disliked = seenStore.notInterestedBvids(); val blocked = seenStore.blockedCreatorIds()
        val drops = linkedMapOf<DiscoverDropReason, Int>()
        val salt = synchronized(lock) { ++refreshNonce }
        var fetched = 0; var wavesRun = 0

        fun isUnseen(p: PreparedCandidate, shownAt: Map<String, Long>, excluded: Set<String>) =
            p.bvid !in shownAt && p.bvid !in persistentSeen && p.bvid !in ctx.recentHistoryBvids && p.bvid !in excluded &&
                !isSuppressed(p.bvid, p.candidate.creatorId, disliked, blocked)

        fun unseenDiverseCount(): Int = synchronized(lock) {
            val perCreator = HashMap<Long, Int>(); var total = 0
            for (p in candidatePool.values) {
                if (!isUnseen(p, sessionShownAt, lastBatchBvids)) continue
                val mid = p.candidate.creatorId
                if (mid > 0L) { val c = perCreator[mid] ?: 0; if (c >= 2) continue; perCreator[mid] = c + 1 }
                total++
            }
            total
        }

        suspend fun pullOneWave(): Boolean {
            wavesRun++
            val (waveIdx, plans) = planWave(ctx)
            val outcome = fetchWave(plans)
            fetched += outcome.raws.size
            ingest(plans, outcome, waveIdx, now, persistentSeen, disliked, blocked, drops)
            if (outcome.raws.isNotEmpty()) synchronized(lock) { lastWaveAt = now }
            return outcome.raws.isNotEmpty()
        }

        if ((!append && synchronized(lock) { now - lastWaveAt >= 180L }) || unseenDiverseCount() < limit + 6) {
            while (wavesRun < 2) if (!pullOneWave() || unseenDiverseCount() >= limit + 6) break
        }

        fun pickFromPool(): Pair<Int, MutableList<DiscoverFeedItem>> {
            val (pool, shownAt, sigs, excluded, tail) = synchronized(lock) {
                PoolSnapshot(
                    candidatePool.values.toList(), sessionShownAt.toMap(), sessionShownSigs.toList(),
                    if (append) displayedPool.mapTo(HashSet()) { it.candidate.bvid } else lastBatchBvids.toSet(),
                    if (append) displayedPool.takeLast(8) else emptyList(),
                )
            }
            if (!append && pool.isEmpty()) throw IllegalStateException("发现页暂时无法连接，请稍后重试")
            val seenCanon = sigs.mapTo(HashSet(sigs.size)) { it.canonical }
            val blockedSigs = sigs + persistentSigs.filter { it.canonical.isNotEmpty() && it.canonical !in seenCanon }
            val unseen = pool.filter { isUnseen(it, shownAt, excluded) }
            val picked = DiscoverRanker.selectDiverse(scorePrepared(unseen, ctx, now, salt + if (append) 7 else 0), tail, blockedSigs, limit, drops).toMutableList()
            return (pool.size - unseen.size) to picked
        }

        var (seenDropped, picked) = pickFromPool()
        if (picked.size < limit && wavesRun < 2 && pullOneWave()) pickFromPool().let { seenDropped = it.first; picked = it.second }
        if (!append && seenDropped > 0) drops[DiscoverDropReason.SEEN] = (drops[DiscoverDropReason.SEEN] ?: 0) + seenDropped

        if (picked.size < if (append) 10 else 12) {
            val (pool, shownAt, _, excluded, tail) = synchronized(lock) {
                PoolSnapshot(candidatePool.values.toList(), sessionShownAt.toMap(), emptyList(),
                    if (append) displayedPool.mapTo(HashSet()) { it.candidate.bvid } else lastBatchBvids.toSet(),
                    if (append) displayedPool.takeLast(8) else emptyList())
            }
            val pickedIds = picked.mapTo(HashSet()) { it.candidate.bvid }
            val eligible = pool.filter { it.bvid !in pickedIds && it.bvid !in excluded && !isSuppressed(it.bvid, it.candidate.creatorId, disliked, blocked) }
            val recycle = if (!append && eligible.isEmpty()) pool.filter { it.bvid !in pickedIds && !isSuppressed(it.bvid, it.candidate.creatorId, disliked, blocked) } else eligible
            val penalties = buildMap(recycle.size) {
                for (c in recycle) {
                    val s = maxOf(shownAt[c.bvid] ?: 0L, persistentSeen[c.bvid] ?: 0L)
                    if (s > 0L) put(c.bvid, 10f + (1f - (now - s).coerceAtLeast(0L) / SEEN_WINDOW_SEC.toFloat()).coerceIn(0f, 1f) * 38f)
                }
            }
            picked += DiscoverRanker.selectDiverse(
                scorePrepared(recycle, ctx, now, salt + if (append) 43 else 31, penalties),
                if (append) (tail + picked).takeLast(8) else picked, emptyList(), limit - picked.size, drops,
            )
        }

        val records = ArrayList<DiscoverExposureRecord>(picked.size)
        val jc = currentCoroutineContext()
        val hasMore: Boolean; val shouldPrefetch: Boolean
        synchronized(lock) {
            jc.ensureActive()
            if (!append) { displayedPool.clear(); lastBatchBvids.clear(); lastBatchBvids.addAll(picked.map { it.candidate.bvid }); cachedAt = now }
            displayedPool.addAll(picked)
            while (displayedPool.size > MAX_DISPLAYED_MEMORY) displayedPool.removeAt(0)
            for (item in picked) {
                val c = item.candidate
                val sig = candidatePool[c.bvid]?.signature ?: DiscoverDeduplicator.signature(c.title, c.creatorId)
                sessionShownAt[c.bvid] = now
                records += DiscoverExposureRecord(c.bvid, c.creatorId, sig.canonical, item.topicId)
                if (sig.canonical.isNotEmpty()) { sessionShownSigs.addLast(sig); while (sessionShownSigs.size > 240) sessionShownSigs.removeFirst() }
            }
            while (sessionShownAt.size > 1500) sessionShownAt.remove(sessionShownAt.keys.firstOrNull() ?: break)
            hasMore = picked.isNotEmpty() || candidatePool.isNotEmpty() || fetched > 0
            shouldPrefetch = enableBackgroundPrefetch && candidatePool.values.count { isUnseen(it, sessionShownAt, emptySet()) } < 48
        }
        seenStore.recordExposures(records, now)
        if (shouldPrefetch) launchPrefetch {
            val (waveIdx, plans) = planWave(ctx); val outcome = fetchWave(plans)
            if (outcome.raws.isNotEmpty()) {
                val t = nowSeconds()
                ingest(plans, outcome, waveIdx, t, seenStore.recentEntries(t, SEEN_WINDOW_SEC), seenStore.notInterestedBvids(), seenStore.blockedCreatorIds(), linkedMapOf())
                synchronized(lock) { lastWaveAt = t }
            }
        }
        return DiscoverFeedBatch(picked, fetched, (fetched - picked.size).coerceAtLeast(0), drops, hasMore)
    }

    private fun launchPrefetch(block: suspend () -> Unit) = synchronized(lock) {
        if (prefetchJob?.isActive != true) prefetchJob = prefetchScope.launch { runCatching { block() } }
    }

    private fun buildSources(ctx: DiscoveryContext, waveIndex: Int): List<DiscoverCandidateSource> = buildList {
        fetchWebFeed?.let { loader -> add(DiscoverCandidateSource("web_feed", GENERAL_DISCOVER_TOPIC_ID, DiscoverSourceGroup.WEB_FEED, 1.00f, "web") { p, _ -> loader(p) }) }
        fetchRelated?.let { loader ->
            val seeds = ctx.relatedSeedBvids
            if (seeds.isNotEmpty()) {
                val off = (waveIndex * 2) % seeds.size
                (seeds.drop(off) + seeds.take(off)).take(2).forEach { (bvid, topicId) ->
                    add(DiscoverCandidateSource("related_$bvid", topicId, DiscoverSourceGroup.RELATED, 1.12f, "related") { _, _ -> loader(bvid) })
                }
            }
        }
        if (fetchStory != null && ctx.verticalSeedAid > 0L) {
            val aid = ctx.verticalSeedAid
            add(DiscoverCandidateSource("story_$aid", DiscoverSources.VERTICAL_TOPIC_ID, DiscoverSourceGroup.STORY, 1.00f, "story") { p, _ -> fetchStory.invoke(aid, p) })
        }
        for (seed in topicSeeds) {
            if (seed.officialMid > 0L) add(DiscoverCandidateSource("creator_${seed.id}", seed.id, DiscoverSourceGroup.CREATOR, 1.08f, "pubdate") { p, _ -> spaceSemaphore.withPermit { fetchCreator(seed.officialMid, p, 16) } })
            seed.queries.forEachIndexed { i, q -> add(DiscoverCandidateSource("search_${seed.id}_$i", seed.id, DiscoverSourceGroup.SEARCH, 1.04f, q.order) { p, o -> searchSemaphore.withPermit { fetchSearch(q.query, o, p, RecallSource.TAG_SEARCH, q.duration) } }) }
        }
        ctx.recentSearchQueries.take(4).forEachIndexed { i, q ->
            add(DiscoverCandidateSource("dyn_${q.hashCode()}_$i", DiscoverSources.inferTopicId(q, seeds = topicSeeds), DiscoverSourceGroup.SEARCH, 1.10f, "totalrank") { p, o -> searchSemaphore.withPermit { fetchSearch(q, o, p, RecallSource.DYNAMIC_SEARCH, 0) } })
        }
        addAll(extraSources)
    }

    private fun planWave(ctx: DiscoveryContext): Pair<Int, List<DiscoverFetchPlan>> = synchronized(lock) {
        val wave = waveCursor++
        val plans = DiscoverSources.planWave(wave, buildSources(ctx, wave), sourcePullCounts.toMap(), ctx.topicScores, sourceCursors.toMap())
        plans.forEach { sourcePullCounts[it.source.id] = (sourcePullCounts[it.source.id] ?: 0) + 1 }
        wave to plans
    }

    private data class WaveOutcome(val raws: List<RawCandidate>, val completedIds: Set<String>)

    private suspend fun fetchWave(plans: List<DiscoverFetchPlan>): WaveOutcome {
        if (plans.isEmpty()) return WaveOutcome(emptyList(), emptySet())
        val start = nowMillis(); val ch = Channel<Pair<String, List<RawCandidate>>>(plans.size)
        val out = ArrayList<RawCandidate>(plans.size * 18); val completedIds = HashSet<String>(plans.size)
        val minReady = (plans.size / 2).coerceIn(1, 4)
        coroutineScope {
            val jobs = plans.map { plan ->
                launch(Dispatchers.IO) {
                    val batch = fetchSemaphore.withPermit {
                        withTimeoutOrNull(sourceTimeoutMs) {
                            try { plan.source.fetch(plan.page, plan.order).map { RawCandidate(plan.source, it) } }
                            catch (c: CancellationException) { throw c } catch (_: Exception) { emptyList() }
                        } ?: emptyList()
                    }
                    ch.trySend(plan.source.id to batch)
                }
            }
            try {
                var done = 0; var graceUntil = Long.MAX_VALUE
                while (done < plans.size) {
                    val elapsed = nowMillis() - start
                    if (done >= minReady && out.size >= 48 && graceUntil == Long.MAX_VALUE) graceUntil = minOf(elapsed + 150L, softDeadlineMs)
                    if (elapsed >= graceUntil || (out.isNotEmpty() && elapsed >= hardWaveDeadlineMs)) break
                    val deadline = when { graceUntil != Long.MAX_VALUE -> graceUntil; out.isNotEmpty() -> hardWaveDeadlineMs; else -> sourceTimeoutMs + 400L }
                    val pair = withTimeoutOrNull((deadline - elapsed).coerceAtLeast(1L)) { ch.receive() } ?: break
                    completedIds += pair.first; out.addAll(pair.second); done++
                }
            } finally { jobs.forEach { it.cancel() }; ch.close() }
        }
        return WaveOutcome(out, completedIds)
    }

    private fun ingest(
        plans: List<DiscoverFetchPlan>, outcome: WaveOutcome, waveIndex: Int, nowSec: Long,
        persistentSeen: Map<String, Long>, disliked: Set<String>, blocked: Set<Long>, drops: MutableMap<DiscoverDropReason, Int>,
    ) {
        val rawBy = HashMap<String, Int>(); val unseenKeptBy = HashMap<String, Int>()
        val byBvid = LinkedHashMap<String, RawCandidate>(outcome.raws.size); val sourceHits = HashMap<String, Int>(outcome.raws.size)
        for (r in outcome.raws) {
            rawBy[r.source.id] = (rawBy[r.source.id] ?: 0) + 1
            val id = r.candidate.bvid
            if (id.isBlank()) { drops[DiscoverDropReason.DUPLICATE] = (drops[DiscoverDropReason.DUPLICATE] ?: 0) + 1; continue }
            sourceHits[id] = (sourceHits[id] ?: 0) or (1 shl r.source.group.ordinal)
            val cur = byBvid[id]
            if (cur == null || (r.candidate.isOfficialAccount && !cur.candidate.isOfficialAccount)) byBvid[id] = r
        }
        val accepted = ArrayList<PreparedCandidate>(byBvid.size)
        for (r in byBvid.values) {
            val c = r.candidate
            if (c.bvid in disliked) { drops[DiscoverDropReason.DISLIKED] = (drops[DiscoverDropReason.DISLIKED] ?: 0) + 1; continue }
            if (c.creatorId > 0L && c.creatorId in blocked) { drops[DiscoverDropReason.BLOCKED_CREATOR] = (drops[DiscoverDropReason.BLOCKED_CREATOR] ?: 0) + 1; continue }
            val v = DiscoverQualityFilter.evaluate(c, nowSec)
            if (v.dropped) { val dr = v.reason ?: DiscoverDropReason.SPAM; drops[dr] = (drops[dr] ?: 0) + 1; continue }
            val topicId = if (r.source.topicId != GENERAL_DISCOVER_TOPIC_ID) r.source.topicId else DiscoverSources.inferTopicId(c.title, c.tags, c.resolvedIsVertical, topicSeeds)
            accepted += PreparedCandidate(c.bvid, c, topicId, r.source.weight, v.craftDelta, DiscoverDeduplicator.signature(c.title, c.creatorId), Integer.bitCount(sourceHits[c.bvid] ?: 1))
            if (c.bvid !in persistentSeen) unseenKeptBy[r.source.id] = (unseenKeptBy[r.source.id] ?: 0) + 1
        }
        synchronized(lock) {
            for (plan in plans) {
                if (plan.source.id !in outcome.completedIds) continue
                if (plan.source.group == DiscoverSourceGroup.SEARCH || plan.source.group == DiscoverSourceGroup.CREATOR) {
                    val f = rawBy[plan.source.id] ?: 0
                    sourceCursors[plan.source.id] = DiscoverSources.advanceCursor(sourceCursors[plan.source.id], if (f > 0) (unseenKeptBy[plan.source.id] ?: 0).toFloat() / f else 0f, waveIndex)
                }
            }
            for (item in accepted) {
                val cur = candidatePool[item.bvid]
                if (cur == null || (item.candidate.isOfficialAccount && !cur.candidate.isOfficialAccount)) candidatePool[item.bvid] = item
                else if (item.multiSourceCount > cur.multiSourceCount) candidatePool[item.bvid] = cur.copy(multiSourceCount = item.multiSourceCount)
            }
            while (candidatePool.size > MAX_POOL_SIZE) candidatePool.remove(candidatePool.keys.firstOrNull() ?: break)
        }
    }

    private fun scorePrepared(prepared: List<PreparedCandidate>, ctx: DiscoveryContext, nowSec: Long, salt: Int, penalties: Map<String, Float> = emptyMap()) =
        prepared.map { p ->
            val out = DiscoverRanker.score(p.candidate, nowSec, DiscoverRankSignals(ctx.creatorAffinity(p.candidate.creatorId), ctx.topicAffinity(p.topicId), ctx.verticalAffinity, p.sourceWeight, p.craftDelta, p.multiSourceCount, salt))
            RankedCandidate(DiscoverFeedItem(p.candidate, p.topicId, (out.score - (penalties[p.bvid] ?: 0f)).coerceIn(0f, 100f), out.qualityScore), p.signature)
        }

    private data class RawCandidate(val source: DiscoverCandidateSource, val candidate: RecommendationCandidate)
    private data class PreparedCandidate(
        val bvid: String, val candidate: RecommendationCandidate, val topicId: String, val sourceWeight: Float,
        val craftDelta: Float, val signature: DiscoverDeduplicator.TitleSignature, val multiSourceCount: Int = 1,
    )
    private data class PoolSnapshot(
        val pool: List<PreparedCandidate>, val shownAt: Map<String, Long>, val sigs: List<DiscoverDeduplicator.TitleSignature>,
        val excluded: Set<String>, val tail: List<DiscoverFeedItem>,
    )

    internal data class DiscoveryContext(
        val followedMids: Set<Long> = emptySet(),
        val favoriteCreatorMids: Set<Long> = emptySet(),
        val creatorAffinities: Map<Long, Float> = emptyMap(),
        val topicScores: Map<String, Float> = emptyMap(),
        val verticalAffinity: Float = 0f,
        val recentHistoryBvids: Set<String> = emptySet(),
        val recentSearchQueries: List<String> = emptyList(),
        val relatedSeedBvids: List<Pair<String, String>> = emptyList(),
        val verticalSeedAid: Long = 0L,
    ) {
        fun creatorAffinity(mid: Long): Float {
            if (mid <= 0L) return 0f
            val explicit = creatorAffinities[mid] ?: 0f
            val base = when { mid in favoriteCreatorMids -> 0.85f; mid in followedMids -> 0.55f; else -> 0f }
            return (if (explicit < 0f) explicit else maxOf(base, explicit)).coerceIn(-1f, 1f)
        }
        fun topicAffinity(topicId: String): Float = if (topicId == GENERAL_DISCOVER_TOPIC_ID) 0f else (topicScores[topicId] ?: 0f).coerceIn(-1f, 1f)
    }

    internal companion object {
        const val CACHE_TTL_SEC = 15L * 60L
        const val SEEN_WINDOW_SEC = DEFAULT_SEEN_TTL_SECONDS
        const val HISTORY_WINDOW_MS = 14L * 24L * 60L * 60L * 1000L
        private const val MAX_DISPLAYED_MEMORY = 240
        private const val MAX_POOL_SIZE = 480

        suspend fun loadUserContext(
            library: LibraryStore, following: FollowingRepository, authors: AuthorRepository, prefs: PreferenceProfileStore,
            seenStore: DiscoverSeenTracker, creatorGroups: CreatorGroupStore?, watchTelemetryDao: WatchTelemetryDao?,
            topicSeeds: List<DiscoverTopicSeed>, nowSec: Long,
        ): DiscoveryContext {
            val config = prefs.config.first(); val history = library.history.first(); val favs = library.favorites.first(); val liked = library.likedVideos.first()
            val searches = runCatching { library.searchHistory.first() }.getOrDefault(emptyList())
            val groups = runCatching { creatorGroups?.groups?.first().orEmpty() }.getOrDefault(emptyList())
            val telemetry = runCatching { watchTelemetryDao?.recent(80).orEmpty() }.getOrDefault(emptyList())
            val feedback = runCatching { seenStore.localFeedbackProfile() }.getOrDefault(LocalFeedbackProfile())
            val telemetryByBvid = telemetry.associateBy { it.bvid }

            val followed = HashSet<Long>().apply {
                following.state.value.followedCreators.forEach { if (it.mid > 0L) add(it.mid) }
                following.state.value.videos.forEach { if (it.creatorId > 0L) add(it.creatorId) }
                authors.followStates.value.forEach { (mid, ok) -> if (ok && mid > 0L) add(mid) }
                groups.forEach { g -> g.memberMids.forEach { if (it > 0L) add(it) } }
                addAll(config.favoriteCreatorMids)
            }
            val creatorRaw = HashMap<Long, Float>(); val topicRaw = HashMap<String, Float>()
            var verticalWeight = 0f; var totalFormatWeight = 0f; val nowMs = nowSec * 1000L

            fun decay(ts: Long) = if (ts <= 0L) 0.65f else exp(-((nowMs - ts).coerceAtLeast(0L) / 86_400_000f) / 21f).coerceIn(0.25f, 1f)
            fun accumulate(title: String, cid: Long, durText: String, weight: Float) {
                if (cid > 0L) creatorRaw[cid] = (creatorRaw[cid] ?: 0f) + weight
                DiscoverSources.inferTopicId(title, seeds = topicSeeds).takeIf { it != GENERAL_DISCOVER_TOPIC_ID }?.let { topicRaw[it] = (topicRaw[it] ?: 0f) + weight }
                val sec = parseDurationSeconds(durText)
                if (sec > 0L) { totalFormatWeight += weight; if (title.contains("竖屏") && sec <= 150L) verticalWeight += weight }
            }
            history.take(60).forEach { v -> accumulate(v.title, v.creatorId, v.durationText, decay(v.viewedAtEpochMillis) * watchMultiplier(telemetryByBvid[v.bvid])) }
            liked.take(60).forEach { v -> accumulate(v.title, v.creatorId, v.durationText, 2.0f * decay(v.viewedAtEpochMillis)) }
            favs.take(80).forEach { v -> accumulate(v.title, v.creatorId, v.durationText, 3.0f * decay(v.viewedAtEpochMillis)) }
            groups.forEach { g -> g.memberMids.forEach { if (it > 0L) creatorRaw[it] = (creatorRaw[it] ?: 0f) + 2.2f } }
            feedback.likedCreatorWeights.forEach { (mid, w) -> creatorRaw[mid] = (creatorRaw[mid] ?: 0f) + w * 4.0f }
            feedback.dislikedCreatorWeights.forEach { (mid, w) -> creatorRaw[mid] = (creatorRaw[mid] ?: 0f) - w * 4.5f }
            feedback.likedTopicWeights.forEach { (t, w) -> topicRaw[t] = (topicRaw[t] ?: 0f) + w * 3.5f }
            feedback.dislikedTopicWeights.forEach { (t, w) -> topicRaw[t] = (topicRaw[t] ?: 0f) - w * 3.5f }

            val recent = history.asSequence().filter { it.viewedAtEpochMillis <= 0L || nowMs - it.viewedAtEpochMillis <= HISTORY_WINDOW_MS }.take(200).map { it.bvid }.toSet() +
                favs.asSequence().take(80).map { it.bvid } + liked.asSequence().take(80).map { it.bvid }
            val seeds = buildList {
                val seen = HashSet<String>()
                fun push(id: String, topic: String) { if (id.isNotBlank() && id !in feedback.dislikedBvids && seen.add(id)) add(id to topic) }
                feedback.likedSeeds.take(4).forEach { (id, topic) -> push(id, topic) }
                favs.take(6).forEach { push(it.bvid, DiscoverSources.inferTopicId(it.title, seeds = topicSeeds)) }
                liked.take(6).forEach { push(it.bvid, DiscoverSources.inferTopicId(it.title, seeds = topicSeeds)) }
                telemetry.filter { it.completed || (it.durationMs > 0L && it.maxPositionMs >= it.durationMs * 0.65) }.take(6).forEach { push(it.bvid, DiscoverSources.inferTopicId(it.title, seeds = topicSeeds)) }
                history.take(4).forEach { push(it.bvid, DiscoverSources.inferTopicId(it.title, seeds = topicSeeds)) }
            }.take(10)

            val verticalSeedBvid = (favs + liked + history).firstOrNull { it.bvid !in feedback.dislikedBvids && (it.title.contains("竖屏") || parseDurationSeconds(it.durationText) in 10L..90L) }?.bvid.orEmpty()
            val validSearches = searches.map { it.trim() }
                .filter { it.length >= 2 && !it.startsWith("BV1", true) && !it.startsWith("http", true) }
                .filter { !DiscoverQualityFilter.evaluate(RecommendationCandidate("BV1TEST00000", title = it, creatorName = "", creatorId = 0L), nowSec).dropped }
                .distinct().take(6)

            return DiscoveryContext(
                followedMids = followed, favoriteCreatorMids = config.favoriteCreatorMids.toSet(),
                creatorAffinities = creatorRaw.mapValues { (_, w) -> tanh(w / 4.5f).coerceIn(-1f, 1f) },
                topicScores = topicRaw.mapValues { (_, w) -> tanh(w / 5.0f).coerceIn(-1f, 1f) },
                verticalAffinity = if (totalFormatWeight > 0f) ((verticalWeight / totalFormatWeight) * 2f - 0.3f).coerceIn(-0.4f, 1f) else 0f,
                recentHistoryBvids = recent, recentSearchQueries = validSearches, relatedSeedBvids = seeds,
                verticalSeedAid = BilibiliIdCodec.bvidToAid(verticalSeedBvid),
            )
        }

        private fun watchMultiplier(t: WatchTelemetryEntity?): Float {
            if (t == null) return 1f; if (t.completed) return 1.65f; if (t.durationMs <= 0L) return 1f
            val r = (t.maxPositionMs.toFloat() / t.durationMs).coerceIn(0f, 1f)
            return when { r >= 0.70f -> 1.50f; r >= 0.35f -> 1.15f; t.maxPositionMs < 8_000L && r < 0.20f -> 0.25f; else -> 0.85f }
        }
    }
}
