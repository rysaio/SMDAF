package com.smdaf.app.data.recommend

import com.smdaf.app.data.author.AuthorRepository
import com.smdaf.app.data.bilibili.AppFeedPage
import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.data.bilibili.BilibiliAppSearchClient
import com.smdaf.app.data.bilibili.BilibiliSearchRepository
import com.smdaf.app.data.bilibili.parseDurationSeconds
import com.smdaf.app.data.feed.FollowingRepository
import com.smdaf.app.data.library.LibraryStore
import com.smdaf.app.domain.DiscoverDropReason
import com.smdaf.app.domain.DiscoverFeedBatch
import com.smdaf.app.domain.DiscoverFeedItem
import com.smdaf.app.domain.DiscoverSourceKind
import com.smdaf.app.domain.DiscoverTopic
import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.VideoStat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
import kotlin.math.pow
import kotlin.math.tanh

/**
 * 双模高速发现页推送仓库：
 * - 默认模式（`useAppPush = false`）：优先走 B 站 Web WBI 首页推荐流
 *   （失败或空数据时自动兜底 App 端签名 REST `x/v2/feed/index`），配合预取缓冲池实现首屏低延迟、后续亚毫秒级出图；
 * - 应用推送模式（`useAppPush = true`）：6 游戏多路召回 + 单遍 Aho-Corasick 净化 + 64-bit 去重 + 指数多样性重排。
 */
class DiscoverRepository internal constructor(
    private val fetchOfficial: suspend (mid: Long, page: Int, pageSize: Int) -> List<RecommendationCandidate>,
    private val fetchSearch: suspend (query: String, order: String, page: Int, recallSource: RecallSource) -> List<RecommendationCandidate>,
    private val contextLoader: suspend (nowSeconds: Long) -> DiscoveryContext,
    private val seenStore: DiscoverSeenTracker,
    private val fetchAppFeed: (suspend (idx: Long, pull: Boolean, flush: Int) -> AppFeedPage)? = null,
    private val fetchWebFeed: (suspend (freshIdx: Int) -> List<RecommendationCandidate>)? = null,
    initialUseAppPush: Boolean = true,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val sourceTimeoutMs: Long = 3_800L,
    private val softDeadlineMs: Long = 1_400L,
    private val hardWaveDeadlineMs: Long = 3_200L,
    private val contextCacheTtlSeconds: Long = 0L,
    private val enableBackgroundPrefetch: Boolean = false,
    private val webFeedTimeoutMs: Long = 2_500L,
    private val appFeedTimeoutMs: Long = 3_000L,
    private val prefetchScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    constructor(
        api: BilibiliApi,
        authors: AuthorRepository,
        library: LibraryStore,
        following: FollowingRepository,
        prefs: PreferenceProfileStore,
        seenStore: DiscoverSeenStore,
        searchRepository: BilibiliSearchRepository? = null,
        appSearch: BilibiliAppSearchClient? = null,
        initialUseAppPush: Boolean = false,
    ) : this(
        fetchOfficial = { mid, page, ps ->
            val r = authors.videosPage(mid = mid, page = page, pageSize = ps)
            r.videos.map { v ->
                RecommendationCandidate(
                    bvid = v.bvid, title = v.title, creatorName = v.creatorName.ifBlank { r.profile.name },
                    creatorId = v.creatorId.takeIf { it > 0L } ?: mid,
                    creatorAvatar = v.creatorAvatar.ifBlank { r.profile.avatarUrl },
                    creatorOfficialTitle = r.profile.officialTitle, isOfficialAccount = true,
                    coverUrl = v.coverUrl, durationSeconds = parseDurationSeconds(v.durationText),
                    durationText = v.durationText, publishedAtEpochSeconds = v.publishedAtEpochSeconds,
                    stat = VideoStat(view = v.viewCount),
                )
            }
        },
        fetchSearch = { q, o, p, s -> searchRepository?.searchRecommendationCandidates(q, o, p, s) ?: api.searchRecommendationCandidates(q, o, p, s) },
        contextLoader = { loadUserContext(library, following, prefs, it) },
        seenStore = seenStore,
        fetchAppFeed = appSearch?.let { c -> { idx, pull, flush -> c.fetchAppFeed(idx, pull, flush) } },
        fetchWebFeed = { api.webRecommendFeed(freshIdx = it) },
        initialUseAppPush = initialUseAppPush,
        contextCacheTtlSeconds = 60L,
        enableBackgroundPrefetch = true,
    )

    private val mutableUseAppPush = MutableStateFlow(initialUseAppPush)
    val useAppPushFlow: StateFlow<Boolean> = mutableUseAppPush.asStateFlow()

    private val lock = Any()
    private val fetchSemaphore = Semaphore(8)
    private var prefetchJob: Job? = null
    private val feedInFlight = arrayOfNulls<CompletableDeferred<List<DiscoverFeedItem>>>(2)
    private var sessionGeneration = 0L

    // 默认模式：B 站 App 端推送状态
    private val appDisplayed = mutableListOf<DiscoverFeedItem>()
    private val appBuffer = ArrayDeque<DiscoverFeedItem>()
    private val appShownBvids = LinkedHashSet<String>()
    private var appNextIdx = 0L; private var appFlush = 0; private var appWebIdx = 1; private var appCachedAt = 0L

    // 应用推送模式状态
    private val displayedPool = mutableListOf<DiscoverFeedItem>()
    private val reservePool = linkedMapOf<String, PreparedCandidate>()
    private val archivePool = linkedMapOf<String, PreparedCandidate>()
    private val sessionShownAt = linkedMapOf<String, Long>()
    private val sessionShownSigs = ArrayDeque<DiscoverDeduplicator.TitleSignature>()
    private val lastBatchBvids = HashSet<String>()
    private val sourcePullCounts = HashMap<String, Int>()
    private val sourceRewards = HashMap<String, Float>()
    private var cachedContext: DiscoveryContext? = null; private var contextCachedAt = 0L
    private var waveCursor = 0; private var refreshNonce = 0; private var cachedAt = 0L; private var lastWaveAt = 0L

    fun setUseAppPush(enabled: Boolean) {
        if (mutableUseAppPush.value == enabled) return
        mutableUseAppPush.value = enabled
        clearSession()
    }

    suspend fun refresh(force: Boolean = false): DiscoverFeedBatch {
        val now = nowSeconds()
        if (!mutableUseAppPush.value && (fetchAppFeed != null || fetchWebFeed != null)) {
            return nextAppFeedBatch(now, append = false, force = force)
        }
        synchronized(lock) {
            if (!force && displayedPool.isNotEmpty() && now - cachedAt < CACHE_TTL_SEC) {
                return DiscoverFeedBatch(items = displayedPool.toList(), hasMore = true)
            }
        }
        return nextCustomBatch(now, append = false)
    }

    suspend fun loadMore(): DiscoverFeedBatch {
        val now = nowSeconds()
        return if (!mutableUseAppPush.value && (fetchAppFeed != null || fetchWebFeed != null)) {
            nextAppFeedBatch(now, append = true, force = true)
        } else {
            nextCustomBatch(now, append = true)
        }
    }

    fun clearSession() = synchronized(lock) {
        prefetchJob?.cancel(); prefetchJob = null
        sessionGeneration++
        feedInFlight.fill(null)
        appDisplayed.clear(); appBuffer.clear(); appShownBvids.clear()
        appNextIdx = 0L; appFlush = 0; appWebIdx = 1; appCachedAt = 0L
        displayedPool.clear(); reservePool.clear(); archivePool.clear()
        sessionShownAt.clear(); sessionShownSigs.clear(); lastBatchBvids.clear()
        sourcePullCounts.clear(); sourceRewards.clear()
        cachedContext = null; contextCachedAt = 0L
        waveCursor = 0; refreshNonce = 0; cachedAt = 0L; lastWaveAt = 0L
    }

    private suspend fun nextAppFeedBatch(now: Long, append: Boolean, force: Boolean): DiscoverFeedBatch {
        synchronized(lock) {
            if (!append && !force && appDisplayed.isNotEmpty() && now - appCachedAt < CACHE_TTL_SEC) {
                return DiscoverFeedBatch(items = appDisplayed.toList(), hasMore = true)
            }
        }
        val gen = synchronized(lock) { sessionGeneration }
        val target = if (append) 10 else 12
        val picked = ArrayList<DiscoverFeedItem>(target)
        var fetched = 0
        synchronized(lock) {
            while (picked.size < target && appBuffer.isNotEmpty()) {
                val next = appBuffer.removeFirst()
                if (appShownBvids.add(next.candidate.bvid)) picked += next
            }
        }
        if (picked.size < 6) {
            val remote = fetchAppFeedOnce(pull = !append)
            fetched = remote.size
            currentCoroutineContext().ensureActive()
            if (synchronized(lock) { gen != sessionGeneration }) {
                return DiscoverFeedBatch(items = emptyList(), fetchedCount = fetched, hasMore = true)
            }
            synchronized(lock) {
                for (item in remote) {
                    if (item.candidate.bvid in appShownBvids) continue
                    if (picked.size < target) { appShownBvids.add(item.candidate.bvid); picked += item }
                    else if (appBuffer.size < 48) appBuffer.addLast(item)
                }
                if (picked.isEmpty() && remote.isNotEmpty()) {
                    remote.take(target).forEach { appShownBvids.add(it.candidate.bvid); picked += it }
                }
                while (appShownBvids.size > 1000) appShownBvids.iterator().apply { next(); remove() }
            }
        }
        if (!append && picked.isEmpty()) throw IllegalStateException("哔哩哔哩推荐流暂时无法连接，请稍后重试")
        val prefetch = synchronized(lock) {
            if (!append) { appDisplayed.clear(); appCachedAt = now }
            appDisplayed.addAll(picked)
            enableBackgroundPrefetch && appBuffer.size < 12
        }
        if (prefetch) launchPrefetch {
            val items = fetchAppFeedOnce(pull = false)
            if (items.isNotEmpty()) synchronized(lock) {
                if (gen != sessionGeneration) return@launchPrefetch
                val buffered = appBuffer.mapTo(HashSet()) { it.candidate.bvid }
                for (item in items) {
                    val id = item.candidate.bvid
                    if (id !in appShownBvids && id !in buffered && appBuffer.size < 48) { appBuffer.addLast(item); buffered.add(id) }
                }
            }
        }
        return DiscoverFeedBatch(items = picked, fetchedCount = fetched, hasMore = true)
    }

    private suspend fun fetchAppFeedOnce(pull: Boolean): List<DiscoverFeedItem> {
        val slot = if (pull) 1 else 0
        val owned: CompletableDeferred<List<DiscoverFeedItem>>
        val owner: Boolean
        synchronized(lock) {
            val existing = feedInFlight[slot]?.takeIf { !it.isCompleted }
            if (existing != null) {
                owned = existing
                owner = false
            } else {
                owned = CompletableDeferred()
                feedInFlight[slot] = owned
                owner = true
            }
        }
        if (owner) {
            val gen = synchronized(lock) { sessionGeneration }
            val job = prefetchScope.launch {
                try {
                    owned.complete(fetchAppFeedUncoalesced(pull, gen))
                } catch (t: Throwable) {
                    owned.completeExceptionally(t)
                } finally {
                    synchronized(lock) { if (feedInFlight[slot] === owned) feedInFlight[slot] = null }
                }
            }
            job.invokeOnCompletion { cause -> if (cause != null) owned.completeExceptionally(cause) }
        }
        return owned.await()
    }

    private suspend fun fetchAppFeedUncoalesced(pull: Boolean, gen: Long): List<DiscoverFeedItem> {
        val (idx, flush, webIdx) = synchronized(lock) { Triple(if (pull) 0L else appNextIdx, appFlush++, appWebIdx++) }
        var lastError: Throwable? = null
        fetchWebFeed?.let { loader ->
            try {
                val items = withTimeoutOrNull(webFeedTimeoutMs) { loader(webIdx) }
                if (!items.isNullOrEmpty()) return items.map { DiscoverFeedItem(candidate = it) }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Throwable) {
                lastError = e
            }
        }
        fetchAppFeed?.let { loader ->
            try {
                val page = withTimeoutOrNull(appFeedTimeoutMs) { loader(idx, pull, flush) }
                if (page != null && page.items.isNotEmpty()) {
                    synchronized(lock) { if (gen == sessionGeneration && page.nextIdx > 0L) appNextIdx = page.nextIdx }
                    return page.items.map { DiscoverFeedItem(candidate = it) }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Throwable) {
                lastError = e
            }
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
        val drops = linkedMapOf<DiscoverDropReason, Int>()
        val salt = synchronized(lock) { ++refreshNonce }
        var fetched = 0

        fun enoughUnseen() = synchronized(lock) {
            reservePool.values.count { it.bvid !in sessionShownAt && it.bvid !in persistentSeen && it.bvid !in ctx.recentHistoryBvids && it.bvid !in lastBatchBvids } >= limit
        }
        if ((!append && synchronized(lock) { now - lastWaveAt >= 180L }) || !enoughUnseen()) {
            for (wave in 1..2) {
                val specs = planWave(ctx)
                val raw = fetchWaveFast(specs)
                fetched += raw.size
                ingestRaw(specs, raw, now, drops)
                if (raw.isEmpty()) break
                synchronized(lock) { lastWaveAt = now }
                if (enoughUnseen()) break
            }
        }

        val (reserve, archive, shownAt, shownSigs, excluded, tail) = synchronized(lock) {
            Snapshot(
                reservePool.values.toList(), archivePool.values.toList(), sessionShownAt.toMap(), sessionShownSigs.toList(),
                if (append) displayedPool.mapTo(HashSet()) { it.candidate.bvid } else lastBatchBvids.toSet(),
                if (append) displayedPool.takeLast(8) else emptyList(),
            )
        }
        if (!append && reserve.isEmpty() && archive.isEmpty()) throw IllegalStateException("发现页暂时无法连接，请稍后重试")
        val unseen = reserve.filter { it.bvid !in shownAt && it.bvid !in persistentSeen && it.bvid !in ctx.recentHistoryBvids && it.bvid !in excluded }
        if (!append && unseen.size < reserve.size) drops[DiscoverDropReason.SEEN] = (drops[DiscoverDropReason.SEEN] ?: 0) + reserve.size - unseen.size

        fun pick(pool: List<PreparedCandidate>, t: List<DiscoverFeedItem>, n: Int, off: Int, sigs: List<DiscoverDeduplicator.TitleSignature> = emptyList(), pen: Map<String, Float> = emptyMap()) =
            selectDiverse(scorePrepared(pool, ctx, now, salt + off, pen), ctx, t, sigs, n, drops)

        val picked = pick(unseen, tail, limit, if (append) 7 else 0, shownSigs).toMutableList()
        if (picked.size < (if (append) 10 else 12)) {
            val pickedIds = picked.mapTo(HashSet()) { it.candidate.bvid }
            val eligible = (reserve + archive).distinctBy { it.bvid }.filter { it.bvid !in pickedIds && it.bvid !in excluded }
            val recycle = if (!append && eligible.isEmpty()) archive.filter { it.bvid !in pickedIds } else eligible
            val pen = HashMap<String, Float>(recycle.size).apply {
                for (c in recycle) {
                    val s = maxOf(shownAt[c.bvid] ?: 0L, persistentSeen[c.bvid] ?: 0L)
                    if (s > 0L) this[c.bvid] = 6f + (1f - (now - s).coerceAtLeast(0L) / SEEN_WINDOW_SEC.toFloat()).coerceIn(0f, 1f) * 34f
                }
            }
            picked += pick(recycle, if (append) (tail + picked).takeLast(8) else picked, limit - picked.size, if (append) 43 else 31, pen = pen)
        }

        val ids = picked.map { it.candidate.bvid }
        val jc = currentCoroutineContext()
        val canContinue: Boolean; val prefetch: Boolean
        synchronized(lock) {
            jc.ensureActive()
            if (!append) { displayedPool.clear(); lastBatchBvids.clear(); lastBatchBvids.addAll(ids); cachedAt = now }
            displayedPool.addAll(picked)
            for (item in picked) {
                val c = item.candidate
                reservePool.remove(c.bvid); sessionShownAt[c.bvid] = now
                DiscoverDeduplicator.signature(c.title, c.creatorId).takeIf { it.canonical.isNotEmpty() }?.let {
                    sessionShownSigs.addLast(it); while (sessionShownSigs.size > 140) sessionShownSigs.removeFirst()
                }
            }
            while (sessionShownAt.size > 720) sessionShownAt.remove(sessionShownAt.keys.firstOrNull() ?: break)
            canContinue = picked.isNotEmpty() || reservePool.isNotEmpty() || (if (append) fetched > 0 else archivePool.isNotEmpty())
            prefetch = enableBackgroundPrefetch && reservePool.size < 48
        }
        seenStore.record(ids, now)
        if (prefetch) launchPrefetch {
            val specs = planWave(ctx)
            val raws = fetchWaveFast(specs)
            if (raws.isNotEmpty()) { val t = nowSeconds(); ingestRaw(specs, raws, t, linkedMapOf()); synchronized(lock) { lastWaveAt = t } }
        }
        return DiscoverFeedBatch(picked, fetched, (fetched - picked.size).coerceAtLeast(0), drops, canContinue)
    }

    private fun launchPrefetch(block: suspend () -> Unit) {
        synchronized(lock) {
            if (prefetchJob?.isActive == true) return
            prefetchJob = prefetchScope.launch { runCatching { block() } }
        }
    }

    private fun planWave(ctx: DiscoveryContext): List<DiscoverFetchSpec> = synchronized(lock) {
        DiscoverSources.planBanditWave(waveCursor++, sourcePullCounts.toMap(), sourceRewards.toMap(), ctx.topicAffinityMap(), ctx.kindAffinities)
            .also { specs -> specs.forEach { sourcePullCounts[it.source.id] = (sourcePullCounts[it.source.id] ?: 0) + 1 } }
    }

    private suspend fun fetchWaveFast(specs: List<DiscoverFetchSpec>): List<RawCandidate> {
        if (specs.isEmpty()) return emptyList()
        val start = nowMillis()
        val ch = Channel<List<RawCandidate>>(specs.size)
        val out = ArrayList<RawCandidate>(specs.size * 16)
        val minReady = (specs.size / 2).coerceIn(1, 5)
        coroutineScope {
            val jobs = specs.map { spec ->
                launch(Dispatchers.IO) {
                    val batch = fetchSemaphore.withPermit {
                        withTimeoutOrNull(sourceTimeoutMs) {
                            try {
                                val s = spec.source
                                if (s.officialMid > 0L) fetchOfficial(s.officialMid, spec.page, s.pageSize).map { RawCandidate(s, spec.order, it) }
                                else fetchSearch(s.query, spec.order, spec.page, when (s.kind) {
                                    DiscoverSourceKind.OFFICIAL -> RecallSource.OFFICIAL_TOPIC
                                    DiscoverSourceKind.MUSIC, DiscoverSourceKind.CLIP -> RecallSource.RELATED
                                    else -> RecallSource.TAG_SEARCH
                                }).map { RawCandidate(s, spec.order, it) }
                            } catch (c: CancellationException) { throw c } catch (_: Exception) { emptyList() }
                        } ?: emptyList()
                    }
                    ch.trySend(batch)
                }
            }
            try {
                var done = 0
                var graceUntil = Long.MAX_VALUE
                while (done < specs.size) {
                    val elapsed = nowMillis() - start
                    if (done >= minReady && out.size >= 48 && graceUntil == Long.MAX_VALUE) {
                        graceUntil = minOf(elapsed + 120L, softDeadlineMs)
                    }
                    if (elapsed >= graceUntil || (out.isNotEmpty() && elapsed >= hardWaveDeadlineMs)) break
                    val deadline = when {
                        graceUntil != Long.MAX_VALUE -> graceUntil
                        out.isNotEmpty() -> hardWaveDeadlineMs
                        else -> sourceTimeoutMs + 400L
                    }
                    val rem = (deadline - elapsed).coerceAtLeast(1L)
                    out.addAll(withTimeoutOrNull(rem) { ch.receive() } ?: break)
                    done++
                }
            } finally { jobs.forEach { it.cancel() }; ch.close() }
        }
        return out
    }

    private fun ingestRaw(specs: List<DiscoverFetchSpec>, raws: List<RawCandidate>, nowSec: Long, drops: MutableMap<DiscoverDropReason, Int>) {
        val rawBy = HashMap<String, Int>(); val keptBy = HashMap<String, Int>(); val qualBy = HashMap<String, Float>()
        val byBvid = LinkedHashMap<String, RawCandidate>(raws.size)
        for (r in raws) {
            rawBy[r.source.id] = (rawBy[r.source.id] ?: 0) + 1
            val id = r.candidate.bvid
            if (id.isBlank()) { drops[DiscoverDropReason.DUPLICATE] = (drops[DiscoverDropReason.DUPLICATE] ?: 0) + 1; continue }
            val cur = byBvid[id]
            if (cur == null || (r.source.kind == DiscoverSourceKind.OFFICIAL && cur.source.kind != DiscoverSourceKind.OFFICIAL)) byBvid[id] = r
        }
        val accepted = ArrayList<PreparedCandidate>(byBvid.size)
        for (r in byBvid.values) {
            val c = r.candidate; val off = r.source.kind == DiscoverSourceKind.OFFICIAL
            val scan = DiscoverQualityFilter.scan(c.title, c.tags)
            if (!off && r.source.topic.ordinal < 6 && ((scan.titleTopicMask or scan.tagTopicMask) and (1 shl r.source.topic.ordinal)) == 0) {
                drops[DiscoverDropReason.OFF_TOPIC] = (drops[DiscoverDropReason.OFF_TOPIC] ?: 0) + 1; continue
            }
            val v = DiscoverQualityFilter.evaluate(c, r.source.kind, nowSec, scan)
            if (v.dropped) { val dr = v.reason ?: DiscoverDropReason.SPAM; drops[dr] = (drops[dr] ?: 0) + 1; continue }
            accepted += PreparedCandidate(
                c.bvid, c, r.source.topic, r.source.kind, r.source.weight, r.order, v.titleRisk, v.craftScore,
                if (off) 0.92f else DiscoverQualityFilter.topicMatchStrength(scan, r.source.topic),
                DiscoverDeduplicator.signature(c.title, c.creatorId),
            )
            keptBy[r.source.id] = (keptBy[r.source.id] ?: 0) + 1
            qualBy[r.source.id] = (qualBy[r.source.id] ?: 0f) + 0.6f * v.craftScore + 0.4f * (1f - v.titleRisk)
        }
        synchronized(lock) {
            for (s in specs) {
                val f = rawBy[s.source.id] ?: 0; val k = keptBy[s.source.id] ?: 0
                val rew = if (f <= 0) 0.20f else (0.55f * (k.toFloat() / f).coerceIn(0f, 1f) + 0.45f * (if (k > 0) (qualBy[s.source.id] ?: 0f) / k else 0.3f)).coerceIn(0.15f, 1f)
                sourceRewards[s.source.id] = (sourceRewards[s.source.id] ?: 0.55f) * 0.65f + rew * 0.35f
            }
            for (it in accepted) {
                fun MutableMap<String, PreparedCandidate>.keep() {
                    val cur = this[it.bvid]
                    if (cur == null || (it.kind == DiscoverSourceKind.OFFICIAL && cur.kind != it.kind)) this[it.bvid] = it
                }
                reservePool.keep(); archivePool.keep()
            }
            while (reservePool.size > 360) reservePool.remove(reservePool.keys.firstOrNull() ?: break)
            while (archivePool.size > 480) archivePool.remove(archivePool.keys.firstOrNull() ?: break)
        }
    }

    private fun scorePrepared(prepared: List<PreparedCandidate>, ctx: DiscoveryContext, nowSec: Long, salt: Int, pen: Map<String, Float>) =
        prepared.map { p ->
            val bonus = when (p.order) { "stow" -> 0.08f; "dm" -> 0.05f; "pubdate" -> 0.04f; else -> 0.02f }
            val out = DiscoverNeuralScorer.score(
                p.candidate, p.topic, p.kind, nowSec,
                DiscoverNeuralContext(
                    ctx.creatorAffinity(p.candidate.creatorId), ctx.topicAffinity(p.topic), ctx.kindAffinity(p.kind),
                    p.topicStrength, (p.sourceWeight / 1.30f + bonus).coerceIn(0f, 1f),
                    if (p.candidate.creatorId !in ctx.followedMids) 0.70f else 0.45f, p.titleRisk, p.craftScore, salt,
                ),
            )
            ScoredCandidate(p, DiscoverFeedItem(p.candidate, p.topic, p.kind, (out.score - (pen[p.bvid] ?: 0f)).coerceIn(0f, 100f), out.qualityScore))
        }

    private fun selectDiverse(
        scored: List<ScoredCandidate>, ctx: DiscoveryContext, tail: List<DiscoverFeedItem>,
        blocked: List<DiscoverDeduplicator.TitleSignature>, limit: Int, drops: MutableMap<DiscoverDropReason, Int>,
    ): List<DiscoverFeedItem> {
        if (scored.isEmpty() || limit <= 0) return emptyList()
        val winItems = tail.toMutableList()
        val winSigs = tail.mapTo(ArrayList(tail.size + limit)) { DiscoverDeduplicator.signature(it.candidate.title, it.candidate.creatorId) }
        val canonSeen = HashSet<String>(blocked.size + scored.size)
        val sigs = ArrayList<DiscoverDeduplicator.TitleSignature>(blocked.size + winSigs.size + scored.size)
        for (s in blocked) { if (s.canonical.isNotEmpty()) canonSeen.add(s.canonical); sigs.add(s) }
        for (s in winSigs) { if (s.canonical.isNotEmpty()) canonSeen.add(s.canonical); sigs.add(s) }

        val deduped = ArrayList<ScoredCandidate>(scored.size)
        for (c in scored.sortedWith(compareByDescending<ScoredCandidate> { it.p.kind == DiscoverSourceKind.OFFICIAL }.thenByDescending { it.item.score })) {
            val sig = c.p.signature
            if ((sig.canonical.isNotEmpty() && sig.canonical in canonSeen) || sigs.any { DiscoverDeduplicator.isNearDuplicate(sig, it) }) {
                drops[DiscoverDropReason.DUPLICATE] = (drops[DiscoverDropReason.DUPLICATE] ?: 0) + 1; continue
            }
            deduped.add(c); if (sig.canonical.isNotEmpty()) canonSeen.add(sig.canonical); sigs.add(sig)
        }
        val pool = deduped.sortedByDescending { it.item.score }.toMutableList()
        val picked = ArrayList<DiscoverFeedItem>(limit)
        val creatorCounts = HashMap<Long, Int>(limit)

        fun pickNext(relaxed: Boolean): Boolean {
            if (picked.size >= limit || pool.isEmpty()) return false
            var bestIdx = -1; var bestScore = Float.NEGATIVE_INFINITY
            val tailStart = (winItems.size - 6).coerceAtLeast(0)
            val last = winItems.lastOrNull()
            var tStreak = 0; var kStreak = 0
            if (last != null) {
                for (k in winItems.lastIndex downTo (winItems.size - 3).coerceAtLeast(0)) if (winItems[k].topic == last.topic) tStreak++ else break
                for (k in winItems.lastIndex downTo (winItems.size - 3).coerceAtLeast(0)) if (winItems[k].sourceKind == last.sourceKind) kStreak++ else break
            }
            val tPen = diversityMultiplier(0.86f, 0.62f, tStreak)
            val kPen = diversityMultiplier(0.88f, 0.65f, kStreak)
            val sigStart = (winSigs.size - 6).coerceAtLeast(0)
            for (i in pool.indices) {
                val c = pool[i]; val item = c.item; val mid = item.candidate.creatorId
                val cnt = creatorCounts[mid] ?: 0
                if (mid > 0L) {
                    if (cnt >= (if (relaxed) 3 else 2)) continue
                    if (!relaxed && (tailStart until winItems.size).any { winItems[it].candidate.creatorId == mid }) continue
                }
                val aMul = if (mid in ctx.followedMids || mid in ctx.favoriteCreatorMids) diversityMultiplier(0.68f, 0.30f, cnt) else diversityMultiplier(0.52f, 0.15f, cnt)
                var maxSim = 0f
                for (k in sigStart until winSigs.size) { val s = DiscoverDeduplicator.similarity(c.p.signature, winSigs[k]); if (s > maxSim) maxSim = s }
                val eff = item.score * aMul * (if (item.topic == last?.topic) tPen else 1f) * (if (item.sourceKind == last?.sourceKind) kPen else 1f) - maxSim * 18f
                if (eff > bestScore) { bestScore = eff; bestIdx = i }
            }
            if (bestIdx < 0) return false
            val chosen = pool.removeAt(bestIdx)
            picked.add(chosen.item); winItems.add(chosen.item); winSigs.add(chosen.p.signature)
            val mid = chosen.item.candidate.creatorId
            if (mid > 0L) creatorCounts[mid] = (creatorCounts[mid] ?: 0) + 1
            return true
        }
        while (picked.size < limit && pickNext(false)) {
            // 常规指数衰减多样性挑选
        }
        while (picked.size < limit && pickNext(true)) {
            // 候选稀疏时放宽同作者间距
        }
        return picked
    }

    private data class RawCandidate(val source: DiscoverSource, val order: String, val candidate: RecommendationCandidate)
    private data class PreparedCandidate(
        val bvid: String, val candidate: RecommendationCandidate, val topic: DiscoverTopic, val kind: DiscoverSourceKind,
        val sourceWeight: Float, val order: String, val titleRisk: Float, val craftScore: Float,
        val topicStrength: Float, val signature: DiscoverDeduplicator.TitleSignature,
    )
    private data class ScoredCandidate(val p: PreparedCandidate, val item: DiscoverFeedItem)
    private data class Snapshot(
        val reserve: List<PreparedCandidate>, val archive: List<PreparedCandidate>, val shownAt: Map<String, Long>,
        val sigs: List<DiscoverDeduplicator.TitleSignature>, val excluded: Set<String>, val tail: List<DiscoverFeedItem>,
    )

    internal data class DiscoveryContext(
        val followedMids: Set<Long> = emptySet(),
        val favoriteCreatorMids: Set<Long> = emptySet(),
        val creatorAffinities: Map<Long, Float> = emptyMap(),
        val topicDistribution: Map<DiscoverTopic, Float> = emptyMap(),
        val kindAffinities: Map<DiscoverSourceKind, Float> = emptyMap(),
        val recentHistoryBvids: Set<String> = emptySet(),
    ) {
        fun creatorAffinity(mid: Long): Float = when {
            mid <= 0L -> 0f
            mid in favoriteCreatorMids -> 1.0f
            else -> maxOf(if (mid in followedMids) 0.72f else 0f, creatorAffinities[mid] ?: 0f).coerceIn(0f, 1f)
        }
        fun topicAffinity(topic: DiscoverTopic): Float =
            if (topicDistribution.isEmpty()) 0.5f else (0.25f + (topicDistribution[topic] ?: 0f) * 1.8f).coerceIn(0.20f, 1f)
        fun topicAffinityMap(): Map<DiscoverTopic, Float> =
            if (topicDistribution.isEmpty()) emptyMap() else DiscoverTopic.entries.take(6).associateWith { topicAffinity(it) }
        fun kindAffinity(kind: DiscoverSourceKind): Float = (kindAffinities[kind] ?: 0.5f).coerceIn(0.20f, 1f)
    }

    internal companion object {
        const val CACHE_TTL_SEC = 15L * 60L
        const val SEEN_WINDOW_SEC = 3L * 24L * 60L * 60L
        const val HISTORY_WINDOW_MS = 7L * 24L * 60L * 60L * 1000L

        internal fun diversityMultiplier(decayFactor: Float, floor: Float, occurrences: Int): Float =
            if (occurrences <= 0) 1f else ((1f - floor) * decayFactor.toDouble().pow(occurrences.toDouble()).toFloat() + floor).coerceIn(floor, 1f)

        suspend fun loadUserContext(library: LibraryStore, following: FollowingRepository, prefs: PreferenceProfileStore, nowSec: Long): DiscoveryContext {
            val config = prefs.config.first(); val history = library.history.first(); val favs = library.favorites.first(); val liked = library.likedVideos.first()
            val followed = following.state.value.followedCreators.mapTo(HashSet()) { it.mid }.apply { addAll(config.favoriteCreatorMids) }
            val cw = HashMap<Long, Float>(); val tw = HashMap<DiscoverTopic, Float>(); val kw = HashMap<DiscoverSourceKind, Float>()
            fun acc(title: String, cid: Long, w: Float) {
                if (cid > 0L) cw[cid] = (cw[cid] ?: 0f) + w
                DiscoverQualityFilter.inferTopic(title)?.let { tw[it] = (tw[it] ?: 0f) + w }
                inferKind(title)?.let { kw[it] = (kw[it] ?: 0f) + w }
            }
            history.take(50).forEachIndexed { i, v -> acc(v.title, v.creatorId, (1f - i * 0.015f).coerceAtLeast(0.3f)) }
            liked.take(50).forEach { acc(it.title, it.creatorId, 2.0f) }
            favs.take(60).forEach { acc(it.title, it.creatorId, 3.0f) }
            val ts = tw.values.sum(); val ks = kw.values.sum(); val nowMs = nowSec * 1000L
            val recent = history.asSequence().filter { it.viewedAtEpochMillis <= 0L || nowMs - it.viewedAtEpochMillis <= HISTORY_WINDOW_MS }.take(180).map { it.bvid }.toSet() +
                favs.asSequence().take(80).map { it.bvid } + liked.asSequence().take(80).map { it.bvid }
            return DiscoveryContext(
                followedMids = followed, favoriteCreatorMids = config.favoriteCreatorMids.toSet(),
                creatorAffinities = cw.mapValues { (_, w) -> tanh(w / 4.5f).coerceIn(0f, 1f) },
                topicDistribution = if (ts > 0f) tw.mapValues { (_, w) -> w / ts } else emptyMap(),
                kindAffinities = if (ks > 0f) kw.mapValues { (_, w) -> (0.35f + (w / ks) * 1.4f).coerceIn(0.25f, 1f) } else emptyMap(),
                recentHistoryBvids = recent,
            )
        }

        private fun inferKind(title: String): DiscoverSourceKind? {
            val l = title.lowercase()
            return when {
                "mmd" in l || "blender" in l -> DiscoverSourceKind.MMD
                "同人动画" in l || "手书" in l || "动画短片" in l -> DiscoverSourceKind.FAN_ANIMATION
                "音乐" in l || "交响" in l || "钢琴" in l || "演奏" in l || "翻唱" in l || "ost" in l -> DiscoverSourceKind.MUSIC
                "实机" in l || "无伤" in l || "尘歌壶" in l || "延时" in l || "漫游" in l || "基建" in l -> DiscoverSourceKind.SHOWCASE
                "混剪" in l || "剪辑" in l || "amv" in l || "mad" in l -> DiscoverSourceKind.CLIP
                "角色演示" in l || "官方" in l || "pv" in l -> DiscoverSourceKind.OFFICIAL
                else -> null
            }
        }
    }
}
