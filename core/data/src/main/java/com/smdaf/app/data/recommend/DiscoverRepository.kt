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
import com.smdaf.app.domain.DiscoverFormatBucket
import com.smdaf.app.domain.DiscoverSourceKind
import com.smdaf.app.domain.DiscoverTopic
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
import kotlin.math.pow
import kotlin.math.tanh

/**
 * 双模发现页推送仓库：
 * - 默认模式（`useAppPush = false`）：Web WBI 推荐流（自动兜底 App 推荐），叠加本地拉黑/不感兴趣过滤；
 * - 应用推送模式（`useAppPush = true`）：混入 Web 推荐流 + 关联图扩散 + App 空间游标 + 限频多域搜索 +
 *   竖屏 Story + 热门/每周必看/原创榜，结合 Room 21 天去重账本、两级反垃圾、分形态打分与自然多样性重排。
 */
class DiscoverRepository internal constructor(
    private val fetchOfficial: suspend (mid: Long, page: Int, pageSize: Int) -> List<RecommendationCandidate>,
    private val fetchSearch: suspend (query: String, order: String, page: Int, recallSource: RecallSource) -> List<RecommendationCandidate>,
    private val contextLoader: suspend (nowSeconds: Long) -> DiscoveryContext,
    private val seenStore: DiscoverSeenTracker,
    private val fetchAppFeed: (suspend (idx: Long, pull: Boolean, flush: Int) -> AppFeedPage)? = null,
    private val fetchWebFeed: (suspend (freshIdx: Int) -> List<RecommendationCandidate>)? = null,
    private val fetchRelated: (suspend (bvid: String) -> List<RecommendationCandidate>)? = null,
    private val fetchStory: (suspend (seedAid: Long, displayId: Int) -> List<RecommendationCandidate>)? = null,
    private val fetchChart: (suspend (rid: Int) -> List<RecommendationCandidate>)? = null,
    private val fetchSearchWithDuration: (suspend (query: String, order: String, page: Int, recallSource: RecallSource, duration: Int) -> List<RecommendationCandidate>)? = null,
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
        fetchOfficial = { mid, page, ps ->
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
                    )
                }
            }
        },
        fetchSearch = { q, o, p, s -> searchRepository?.searchRecommendationCandidates(q, o, p, s) ?: api.searchRecommendationCandidates(q, o, p, s) },
        contextLoader = { loadUserContext(library, following, authors, prefs, creatorGroups, watchTelemetryDao, it) },
        seenStore = seenStore,
        fetchAppFeed = appSearch?.let { c -> { idx, pull, flush -> c.fetchAppFeed(idx, pull, flush) } },
        fetchWebFeed = { api.webRecommendFeed(freshIdx = it, pageSize = 24) },
        fetchRelated = api::relatedVideos,
        fetchStory = appSearch?.let { c -> { aid, displayId -> c.fetchStoryFeed(aid, displayId) } },
        fetchChart = { rid -> when (rid) { 0 -> api.popularVideos(1, 30); -2 -> api.weeklyMustWatch(); else -> api.rankingVideos(rid, "origin") } },
        fetchSearchWithDuration = { q, o, p, s, dur ->
            searchRepository?.searchRecommendationCandidates(q, o, p, s, pageSize = 30, duration = dur) ?: api.searchRecommendationCandidates(q, o, p, s, pageSize = 30, duration = dur)
        },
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

    private val appDisplayed = mutableListOf<DiscoverFeedItem>()
    private val appBuffer = ArrayDeque<DiscoverFeedItem>()
    private val appShownBvids = LinkedHashSet<String>()
    private var appNextIdx = 0L; private var appFlush = 0; private var appWebIdx = 1; private var appCachedAt = 0L

    private val displayedPool = mutableListOf<DiscoverFeedItem>()
    private val reservePool = linkedMapOf<String, PreparedCandidate>()
    private val archivePool = linkedMapOf<String, PreparedCandidate>()
    private val sessionShownAt = linkedMapOf<String, Long>()
    private val sessionShownSigs = ArrayDeque<DiscoverDeduplicator.TitleSignature>()
    private val lastBatchBvids = HashSet<String>()
    private val sourcePullCounts = HashMap<String, Int>()
    private val sourceRewards = HashMap<String, Float>()
    private val sourceCursors = HashMap<String, SourceCursorState>()
    private val channelAlpha = HashMap<DiscoverChannel, Float>()
    private val channelBeta = HashMap<DiscoverChannel, Float>()
    private var cachedContext: DiscoveryContext? = null; private var contextCachedAt = 0L
    private var waveCursor = 0; private var refreshNonce = 0; private var cachedAt = 0L; private var lastWaveAt = 0L

    fun setUseAppPush(enabled: Boolean) {
        if (mutableUseAppPush.value == enabled) return
        mutableUseAppPush.value = enabled
        clearSession()
    }

    suspend fun refresh(force: Boolean = false): DiscoverFeedBatch {
        val now = nowSeconds()
        if (!mutableUseAppPush.value && (fetchAppFeed != null || fetchWebFeed != null)) return nextAppFeedBatch(now, append = false, force = force)
        synchronized(lock) {
            if (!force && displayedPool.isNotEmpty() && now - cachedAt < CACHE_TTL_SEC) return DiscoverFeedBatch(displayedPool.toList(), hasMore = true)
        }
        return nextCustomBatch(now, append = false)
    }

    suspend fun loadMore(): DiscoverFeedBatch {
        val now = nowSeconds()
        return if (!mutableUseAppPush.value && (fetchAppFeed != null || fetchWebFeed != null)) nextAppFeedBatch(now, append = true, force = true)
        else nextCustomBatch(now, append = true)
    }

    private fun evictFromPools(match: (RecommendationCandidate) -> Boolean) = synchronized(lock) {
        displayedPool.removeAll { match(it.candidate) }
        appDisplayed.removeAll { match(it.candidate) }
        reservePool.entries.removeIf { match(it.value.candidate) }
        archivePool.entries.removeIf { match(it.value.candidate) }
        appBuffer.removeAll { match(it.candidate) }
    }

    suspend fun markNotInterested(item: DiscoverFeedItem) {
        val c = item.candidate; if (c.bvid.isBlank()) return
        val sig = DiscoverDeduplicator.signature(c.title, c.creatorId)
        evictFromPools { it.bvid == c.bvid }
        seenStore.markNotInterested(DiscoverExposureRecord(c.bvid, c.creatorId, sig.canonical, sig.mask, item.topic.name), nowSeconds())
    }

    suspend fun blockCreator(creatorId: Long, creatorName: String) {
        if (creatorId <= 0L) return
        evictFromPools { it.creatorId == creatorId }
        seenStore.blockCreator(creatorId, creatorName, nowSeconds())
    }

    fun clearSession() = synchronized(lock) {
        prefetchJob?.cancel(); prefetchJob = null; sessionGeneration++
        feedInFlight.forEach { it?.result?.cancel() }; feedInFlight.fill(null)
        appDisplayed.clear(); appBuffer.clear(); appShownBvids.clear(); appNextIdx = 0L; appFlush = 0; appWebIdx = 1; appCachedAt = 0L
        displayedPool.clear(); reservePool.clear(); archivePool.clear(); sessionShownAt.clear(); sessionShownSigs.clear(); lastBatchBvids.clear()
        sourcePullCounts.clear(); sourceRewards.clear(); sourceCursors.clear(); channelAlpha.clear(); channelBeta.clear()
        cachedContext = null; contextCachedAt = 0L; waveCursor = 0; refreshNonce = 0; cachedAt = 0L; lastWaveAt = 0L
    }

    private fun isLocallySuppressed(bvid: String, creatorId: Long, disliked: Set<String>, blocked: Set<Long>): Boolean =
        bvid in disliked || (creatorId > 0L && creatorId in blocked)

    private suspend fun nextAppFeedBatch(now: Long, append: Boolean, force: Boolean): DiscoverFeedBatch {
        val target = if (append) 10 else 12
        val blocked = seenStore.blockedCreatorIds(); val disliked = seenStore.notInterestedBvids()
        val picked = ArrayList<DiscoverFeedItem>(target)
        val gen = synchronized(lock) {
            if (!append && !force && appDisplayed.isNotEmpty() && now - appCachedAt < CACHE_TTL_SEC) return DiscoverFeedBatch(appDisplayed.toList(), hasMore = true)
            while (picked.size < target && appBuffer.isNotEmpty()) {
                val next = appBuffer.removeFirst()
                if (!isLocallySuppressed(next.candidate.bvid, next.candidate.creatorId, disliked, blocked) && appShownBvids.add(next.candidate.bvid)) picked += next
            }
            sessionGeneration
        }
        val remote = if (picked.size < 6) {
            fetchAppFeedOnce(pull = !append, gen = gen).filterNot { isLocallySuppressed(it.candidate.bvid, it.candidate.creatorId, disliked, blocked) }
        } else emptyList()
        currentCoroutineContext().ensureActive()
        val prefetch = synchronized(lock) {
            if (gen != sessionGeneration) throw CancellationException("账号已切换")
            if (remote.isNotEmpty()) {
                val buffered = appBuffer.mapTo(HashSet()) { it.candidate.bvid }
                for (item in remote) {
                    if (item.candidate.bvid in appShownBvids) continue
                    if (picked.size < target) { appShownBvids.add(item.candidate.bvid); picked += item }
                    else if (appBuffer.size < 48 && buffered.add(item.candidate.bvid)) appBuffer.addLast(item)
                }
                if (picked.isEmpty()) remote.take(target).forEach { appShownBvids.add(it.candidate.bvid); picked += it }
                while (appShownBvids.size > 1000) appShownBvids.iterator().apply { next(); remove() }
            }
            if (!append && picked.isEmpty()) throw IllegalStateException("哔哩哔哩推荐流暂时无法连接，请稍后重试")
            if (!append) { appDisplayed.clear(); appCachedAt = now }
            appDisplayed.addAll(picked)
            while (appDisplayed.size > MAX_DISPLAYED_MEMORY) appDisplayed.removeAt(0)
            enableBackgroundPrefetch && appBuffer.size < 12
        }
        if (prefetch) launchPrefetch {
            val items = fetchAppFeedOnce(pull = false, gen = gen)
            if (items.isNotEmpty()) synchronized(lock) {
                if (gen != sessionGeneration) return@launchPrefetch
                val buffered = appBuffer.mapTo(HashSet()) { it.candidate.bvid }
                for (item in items) if (item.candidate.bvid !in appShownBvids && buffered.add(item.candidate.bvid) && appBuffer.size < 48) appBuffer.addLast(item)
            }
        }
        return DiscoverFeedBatch(picked, remote.size, hasMore = true)
    }

    private suspend fun fetchAppFeedOnce(pull: Boolean, gen: Long): List<DiscoverFeedItem> {
        val slot = if (pull) 1 else 0
        val req = synchronized(lock) {
            if (gen != sessionGeneration) throw CancellationException("账号已切换")
            (feedInFlight[slot]?.takeUnless { it.result.isCompleted } ?: FeedRequest(prefetchScope.async(start = CoroutineStart.LAZY) {
                fetchAppFeedUncoalesced(pull, gen)
            }).also { feedInFlight[slot] = it }).also { it.waiters++ }
        }
        return try { req.result.await() } finally {
            synchronized(lock) { if (--req.waiters == 0) { if (feedInFlight[slot] === req) feedInFlight[slot] = null; req.result.cancel() } }
        }
    }

    private suspend fun fetchAppFeedUncoalesced(pull: Boolean, gen: Long): List<DiscoverFeedItem> {
        val (idx, flush, webIdx) = synchronized(lock) {
            if (gen != sessionGeneration) throw CancellationException("账号已切换")
            Triple(if (pull) 0L else appNextIdx, appFlush++, appWebIdx++)
        }
        var lastError: Throwable? = null
        fetchWebFeed?.let { loader ->
            try {
                withTimeoutOrNull(webFeedTimeoutMs) { loader(webIdx) }?.takeIf { it.isNotEmpty() }?.let {
                    return it.map { c -> DiscoverFeedItem(c, sourceKind = DiscoverSourceKind.BILIBILI_WEB) }
                }
            } catch (c: CancellationException) { throw c } catch (e: Throwable) { lastError = e }
        }
        fetchAppFeed?.let { loader ->
            try {
                withTimeoutOrNull(appFeedTimeoutMs) { loader(idx, pull, flush) }?.takeIf { it.items.isNotEmpty() }?.let { page ->
                    synchronized(lock) { if (gen == sessionGeneration && page.nextIdx > 0L) appNextIdx = page.nextIdx }
                    return page.items.map { c -> DiscoverFeedItem(c, sourceKind = DiscoverSourceKind.BILIBILI_APP) }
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
        val persistentSigs = seenStore.recentTitleSignatures(now, SEEN_WINDOW_SEC).map { DiscoverDeduplicator.fromCanonical(it.canonical, it.mask, it.creatorId) }
        val disliked = seenStore.notInterestedBvids(); val blocked = seenStore.blockedCreatorIds()
        val drops = linkedMapOf<DiscoverDropReason, Int>()
        val salt = synchronized(lock) { ++refreshNonce }
        var fetched = 0; var wavesRun = 0

        // 估算有效多样性未见量（同 UP 最多按 2 条计，避免单官号 16 条误导跳拉）
        fun effectiveUnseenCount(): Int = synchronized(lock) {
            val perCreator = HashMap<Long, Int>()
            var total = 0
            for (p in reservePool.values) {
                if (p.bvid in sessionShownAt || p.bvid in persistentSeen || p.bvid in ctx.recentHistoryBvids ||
                    p.bvid in lastBatchBvids || isLocallySuppressed(p.bvid, p.candidate.creatorId, disliked, blocked)
                ) continue
                val mid = p.candidate.creatorId
                if (mid > 0L) {
                    val c = perCreator[mid] ?: 0; if (c >= 2) continue; perCreator[mid] = c + 1
                }
                total++
            }
            total
        }
        suspend fun pullOneWave(): Boolean {
            wavesRun++
            val specs = planWave(ctx, now)
            val outcome = fetchWaveFast(specs)
            fetched += outcome.raws.size
            ingestRaw(specs, outcome, now, persistentSeen, disliked, blocked, drops)
            if (outcome.raws.isNotEmpty()) synchronized(lock) { lastWaveAt = now }
            return outcome.raws.isNotEmpty()
        }

        if ((!append && synchronized(lock) { now - lastWaveAt >= 180L }) || effectiveUnseenCount() < limit + 6) {
            while (wavesRun < 2) {
                if (!pullOneWave() || effectiveUnseenCount() >= limit + 6) break
            }
        }

        fun buildSnapshot() = synchronized(lock) {
            Snapshot(
                reservePool.values.toList(), archivePool.values.toList(), sessionShownAt.toMap(), sessionShownSigs.toList(),
                if (append) displayedPool.mapTo(HashSet()) { it.candidate.bvid } else lastBatchBvids.toSet(),
                if (append) displayedPool.takeLast(8) else emptyList(),
            )
        }
        var snap = buildSnapshot()
        if (!append && snap.reserve.isEmpty() && snap.archive.isEmpty()) throw IllegalStateException("发现页暂时无法连接，请稍后重试")

        fun collectBlockedSigs(s: Snapshot): List<DiscoverDeduplicator.TitleSignature> {
            val seenCanon = s.sigs.mapTo(HashSet(s.sigs.size)) { it.canonical }
            return s.sigs + persistentSigs.filter { it.canonical.isNotEmpty() && it.canonical !in seenCanon }
        }
        fun filterUnseen(s: Snapshot) = s.reserve.filter {
            it.bvid !in s.shownAt && it.bvid !in persistentSeen && it.bvid !in ctx.recentHistoryBvids &&
                it.bvid !in s.excluded && !isLocallySuppressed(it.bvid, it.candidate.creatorId, disliked, blocked)
        }
        fun pick(pool: List<PreparedCandidate>, t: List<DiscoverFeedItem>, n: Int, off: Int, sigs: List<DiscoverDeduplicator.TitleSignature> = emptyList(), pen: Map<String, Float> = emptyMap()) =
            selectDiverse(scorePrepared(pool, ctx, now, salt + off, pen), ctx, t, sigs, n, drops)

        var unseen = filterUnseen(snap)
        var picked = pick(unseen, snap.tail, limit, if (append) 7 else 0, collectBlockedSigs(snap)).toMutableList()
        // 若去重/同作者错开后仍未凑满整屏且还有补拉预算，补拉一波新内容而非直接回收旧池
        if (picked.size < limit && wavesRun < 2 && pullOneWave()) {
            snap = buildSnapshot()
            unseen = filterUnseen(snap)
            picked = pick(unseen, snap.tail, limit, if (append) 7 else 0, collectBlockedSigs(snap)).toMutableList()
        }
        if (!append && unseen.size < snap.reserve.size) drops[DiscoverDropReason.SEEN] = (drops[DiscoverDropReason.SEEN] ?: 0) + snap.reserve.size - unseen.size

        if (picked.size < (if (append) 10 else 12)) {
            val pickedIds = picked.mapTo(HashSet()) { it.candidate.bvid }
            val eligible = (snap.reserve + snap.archive).distinctBy { it.bvid }.filter {
                it.bvid !in pickedIds && it.bvid !in snap.excluded && !isLocallySuppressed(it.bvid, it.candidate.creatorId, disliked, blocked)
            }
            val recycle = if (!append && eligible.isEmpty()) {
                snap.archive.filter { it.bvid !in pickedIds && !isLocallySuppressed(it.bvid, it.candidate.creatorId, disliked, blocked) }
            } else eligible
            val pen = buildMap(recycle.size) {
                for (c in recycle) {
                    val s = maxOf(snap.shownAt[c.bvid] ?: 0L, persistentSeen[c.bvid] ?: 0L)
                    if (s > 0L) put(c.bvid, 10f + (1f - (now - s).coerceAtLeast(0L) / SEEN_WINDOW_SEC.toFloat()).coerceIn(0f, 1f) * 38f)
                }
            }
            picked += pick(recycle, if (append) (snap.tail + picked).takeLast(8) else picked, limit - picked.size, if (append) 43 else 31, pen = pen)
        }

        val records = ArrayList<DiscoverExposureRecord>(picked.size)
        val jc = currentCoroutineContext()
        val canContinue: Boolean; val prefetch: Boolean
        synchronized(lock) {
            jc.ensureActive()
            if (!append) { displayedPool.clear(); lastBatchBvids.clear(); lastBatchBvids.addAll(picked.map { it.candidate.bvid }); cachedAt = now }
            displayedPool.addAll(picked)
            while (displayedPool.size > MAX_DISPLAYED_MEMORY) displayedPool.removeAt(0)
            for (item in picked) {
                val c = item.candidate
                val sig = reservePool.remove(c.bvid)?.signature ?: DiscoverDeduplicator.signature(c.title, c.creatorId)
                sessionShownAt[c.bvid] = now
                records += DiscoverExposureRecord(c.bvid, c.creatorId, sig.canonical, sig.mask, item.topic.name)
                if (sig.canonical.isNotEmpty()) { sessionShownSigs.addLast(sig); while (sessionShownSigs.size > 240) sessionShownSigs.removeFirst() }
            }
            while (sessionShownAt.size > 1500) sessionShownAt.remove(sessionShownAt.keys.firstOrNull() ?: break)
            canContinue = picked.isNotEmpty() || reservePool.isNotEmpty() || (if (append) fetched > 0 else archivePool.isNotEmpty())
            prefetch = enableBackgroundPrefetch && reservePool.size < 48
        }
        seenStore.recordExposures(records, now)
        if (prefetch) launchPrefetch {
            val t0 = nowSeconds(); val specs = planWave(ctx, t0); val outcome = fetchWaveFast(specs)
            if (outcome.raws.isNotEmpty()) {
                val t = nowSeconds()
                ingestRaw(specs, outcome, t, seenStore.recentEntries(t, SEEN_WINDOW_SEC), seenStore.notInterestedBvids(), seenStore.blockedCreatorIds(), linkedMapOf())
                synchronized(lock) { lastWaveAt = t }
            }
        }
        return DiscoverFeedBatch(picked, fetched, (fetched - picked.size).coerceAtLeast(0), drops, canContinue)
    }

    private fun launchPrefetch(block: suspend () -> Unit) = synchronized(lock) {
        if (prefetchJob?.isActive != true) prefetchJob = prefetchScope.launch { runCatching { block() } }
    }

    private fun planWave(ctx: DiscoveryContext, nowSec: Long): List<DiscoverFetchSpec> = synchronized(lock) {
        val wave = waveCursor++
        val channelScores = DiscoverChannel.entries.associateWith { ch ->
            val a = channelAlpha[ch] ?: 2.0f; (a / (a + (channelBeta[ch] ?: 2.0f))).coerceIn(0.2f, 0.9f)
        }
        val relSeeds = if (fetchRelated != null && ctx.relatedSeedCandidates.isNotEmpty()) {
            ctx.relatedSeedCandidates.drop((wave * 2) % ctx.relatedSeedCandidates.size).take(2).ifEmpty { ctx.relatedSeedCandidates.take(2) }
        } else emptyList()
        DiscoverSources.planBanditWave(
            waveIndex = wave, pullCounts = sourcePullCounts.toMap(), sourceRewards = sourceRewards.toMap(),
            topicAffinity = ctx.topicAffinityMap(), kindAffinity = ctx.kindAffinities, channelScores = channelScores,
            cursors = sourceCursors.toMap(), dynamicQueries = ctx.recentSearchQueries, relatedSeeds = relSeeds,
            storySeedAid = ctx.verticalSeedAid, includeWebFeed = fetchWebFeed != null, includePopular = fetchChart != null,
            includeStory = fetchStory != null && ctx.verticalSeedAid > 0L, nowSec = nowSec,
        ).also { specs -> specs.forEach { sourcePullCounts[it.source.id] = (sourcePullCounts[it.source.id] ?: 0) + 1 } }
    }

    private data class WaveFetchOutcome(val raws: List<RawCandidate>, val completedIds: Set<String>)

    private suspend fun fetchWaveFast(specs: List<DiscoverFetchSpec>): WaveFetchOutcome {
        if (specs.isEmpty()) return WaveFetchOutcome(emptyList(), emptySet())
        val start = nowMillis(); val ch = Channel<Pair<String, List<RawCandidate>>>(specs.size)
        val out = ArrayList<RawCandidate>(specs.size * 18); val completedIds = HashSet<String>(specs.size)
        val minReady = (specs.size / 2).coerceIn(1, 4)
        coroutineScope {
            val jobs = specs.map { spec ->
                launch(Dispatchers.IO) {
                    val batch = fetchSemaphore.withPermit {
                        withTimeoutOrNull(sourceTimeoutMs) {
                            try {
                                val s = spec.source
                                val list = when (s.channel) {
                                    DiscoverChannel.WEB_RECOMMEND -> fetchWebFeed?.invoke(spec.page).orEmpty()
                                    DiscoverChannel.RELATED_GRAPH -> fetchRelated?.invoke(s.seedBvid).orEmpty()
                                    DiscoverChannel.STORY_VERTICAL -> fetchStory?.invoke(s.seedAid, spec.page).orEmpty()
                                    DiscoverChannel.POPULAR_CHARTS -> fetchChart?.invoke(s.chartRid).orEmpty()
                                    DiscoverChannel.CREATOR_SPACE -> spaceSemaphore.withPermit { fetchOfficial(s.officialMid, spec.page, s.pageSize) }
                                    DiscoverChannel.TOPIC_SEARCH -> searchSemaphore.withPermit {
                                        val rs = when (s.kind) {
                                            DiscoverSourceKind.OFFICIAL -> RecallSource.OFFICIAL_TOPIC
                                            DiscoverSourceKind.MUSIC, DiscoverSourceKind.CLIP -> RecallSource.RELATED
                                            DiscoverSourceKind.DYNAMIC_INTEREST -> RecallSource.DYNAMIC_SEARCH
                                            else -> RecallSource.TAG_SEARCH
                                        }
                                        if (s.durationBucket > 0 && fetchSearchWithDuration != null) fetchSearchWithDuration.invoke(s.query, spec.order, spec.page, rs, s.durationBucket)
                                        else fetchSearch(s.query, spec.order, spec.page, rs)
                                    }
                                }
                                list.map { RawCandidate(s, spec.order, it) }
                            } catch (c: CancellationException) { throw c } catch (_: Exception) { emptyList() }
                        } ?: emptyList()
                    }
                    ch.trySend(spec.source.id to batch)
                }
            }
            try {
                var done = 0; var graceUntil = Long.MAX_VALUE
                while (done < specs.size) {
                    val elapsed = nowMillis() - start
                    if (done >= minReady && out.size >= 48 && graceUntil == Long.MAX_VALUE) graceUntil = minOf(elapsed + 150L, softDeadlineMs)
                    if (elapsed >= graceUntil || (out.isNotEmpty() && elapsed >= hardWaveDeadlineMs)) break
                    val deadline = when { graceUntil != Long.MAX_VALUE -> graceUntil; out.isNotEmpty() -> hardWaveDeadlineMs; else -> sourceTimeoutMs + 400L }
                    val pair = withTimeoutOrNull((deadline - elapsed).coerceAtLeast(1L)) { ch.receive() } ?: break
                    completedIds += pair.first; out.addAll(pair.second); done++
                }
            } finally { jobs.forEach { it.cancel() }; ch.close() }
        }
        return WaveFetchOutcome(out, completedIds)
    }

    private fun ingestRaw(
        specs: List<DiscoverFetchSpec>, outcome: WaveFetchOutcome, nowSec: Long, persistentSeen: Map<String, Long>,
        disliked: Set<String>, blocked: Set<Long>, drops: MutableMap<DiscoverDropReason, Int>,
    ) {
        val rawBy = HashMap<String, Int>(); val unseenKeptBy = HashMap<String, Int>(); val keptBy = HashMap<String, Int>(); val qualBy = HashMap<String, Float>()
        val byBvid = LinkedHashMap<String, RawCandidate>(outcome.raws.size); val channelHits = HashMap<String, Int>(outcome.raws.size)
        for (r in outcome.raws) {
            rawBy[r.source.id] = (rawBy[r.source.id] ?: 0) + 1
            val id = r.candidate.bvid
            if (id.isBlank()) { drops[DiscoverDropReason.DUPLICATE] = (drops[DiscoverDropReason.DUPLICATE] ?: 0) + 1; continue }
            channelHits[id] = (channelHits[id] ?: 0) or (1 shl r.source.channel.ordinal)
            val cur = byBvid[id]
            if (cur == null || (r.source.kind == DiscoverSourceKind.OFFICIAL && cur.source.kind != DiscoverSourceKind.OFFICIAL)) byBvid[id] = r
        }
        val accepted = ArrayList<PreparedCandidate>(byBvid.size)
        for (r in byBvid.values) {
            val c = r.candidate
            if (c.bvid in disliked) { drops[DiscoverDropReason.DISLIKED] = (drops[DiscoverDropReason.DISLIKED] ?: 0) + 1; continue }
            if (c.creatorId > 0L && c.creatorId in blocked) { drops[DiscoverDropReason.BLOCKED_CREATOR] = (drops[DiscoverDropReason.BLOCKED_CREATOR] ?: 0) + 1; continue }
            val off = r.source.kind == DiscoverSourceKind.OFFICIAL || c.isOfficialAccount
            val scan = DiscoverQualityFilter.scan(c.title, c.tags)
            val broad = r.source.channel != DiscoverChannel.TOPIC_SEARCH || r.source.kind == DiscoverSourceKind.DYNAMIC_INTEREST
            if (!off && !broad && r.source.topic.isSpecific) {
                val ok = (r.source.topic == DiscoverTopic.VERTICAL_FAN && c.resolvedIsVertical) ||
                    ((scan.titleTopicMask or scan.tagTopicMask) and (1L shl r.source.topic.ordinal)) != 0L
                if (!ok) { drops[DiscoverDropReason.OFF_TOPIC] = (drops[DiscoverDropReason.OFF_TOPIC] ?: 0) + 1; continue }
            }
            val v = DiscoverQualityFilter.evaluate(c, r.source.kind, nowSec, scan)
            if (v.dropped) { val dr = v.reason ?: DiscoverDropReason.SPAM; drops[dr] = (drops[dr] ?: 0) + 1; continue }
            val topic = if (r.source.topic.isSpecific) r.source.topic else DiscoverQualityFilter.inferTopic(c.title, c.tags, c.resolvedIsVertical) ?: DiscoverTopic.GENERAL
            val kind = if (c.resolvedIsVertical && r.source.kind == DiscoverSourceKind.BILIBILI_WEB) DiscoverSourceKind.VERTICAL_SHORT else r.source.kind
            accepted += PreparedCandidate(
                c.bvid, c, topic, kind, r.source.channel, r.source.weight, r.order, v.titleRisk, v.craftScore,
                if (off) 0.90f else DiscoverQualityFilter.topicMatchStrength(scan, topic),
                DiscoverDeduplicator.signature(c.title, c.creatorId), Integer.bitCount(channelHits[c.bvid] ?: 1),
            )
            keptBy[r.source.id] = (keptBy[r.source.id] ?: 0) + 1
            if (c.bvid !in persistentSeen) unseenKeptBy[r.source.id] = (unseenKeptBy[r.source.id] ?: 0) + 1
            qualBy[r.source.id] = (qualBy[r.source.id] ?: 0f) + 0.55f * v.craftScore + 0.45f * (1f - v.titleRisk)
        }
        synchronized(lock) {
            for (s in specs) {
                if (s.source.id !in outcome.completedIds) continue
                val f = rawBy[s.source.id] ?: 0; val k = keptBy[s.source.id] ?: 0; val uk = unseenKeptBy[s.source.id] ?: 0
                val yield = if (f > 0) uk.toFloat() / f else 0f
                val rew = if (f <= 0) 0.25f else (0.55f * yield.coerceIn(0f, 1f) + 0.45f * (if (k > 0) (qualBy[s.source.id] ?: 0f) / k else 0.3f)).coerceIn(0.15f, 1f)
                sourceRewards[s.source.id] = (sourceRewards[s.source.id] ?: 0.55f) * 0.65f + rew * 0.35f
                if (s.source.channel == DiscoverChannel.TOPIC_SEARCH || s.source.channel == DiscoverChannel.CREATOR_SPACE) {
                    sourceCursors[s.source.id] = DiscoverSources.advanceCursor(sourceCursors[s.source.id], yield, nowSec)
                }
                channelAlpha[s.source.channel] = (channelAlpha[s.source.channel] ?: 2.0f) * 0.96f + rew
                channelBeta[s.source.channel] = (channelBeta[s.source.channel] ?: 2.0f) * 0.96f + (1f - rew)
            }
            for (it in accepted) {
                fun MutableMap<String, PreparedCandidate>.keep() {
                    val cur = this[it.bvid]
                    if (cur == null || (it.kind == DiscoverSourceKind.OFFICIAL && cur.kind != it.kind)) this[it.bvid] = it
                    else if (it.multiChannelCount > cur.multiChannelCount) this[it.bvid] = cur.copy(multiChannelCount = it.multiChannelCount)
                }
                reservePool.keep(); archivePool.keep()
            }
            while (reservePool.size > 420) reservePool.remove(reservePool.keys.firstOrNull() ?: break)
            while (archivePool.size > 480) archivePool.remove(archivePool.keys.firstOrNull() ?: break)
        }
    }

    private fun scorePrepared(prepared: List<PreparedCandidate>, ctx: DiscoveryContext, nowSec: Long, salt: Int, pen: Map<String, Float>) =
        prepared.map { p ->
            val bonus = when (p.order) { "stow" -> 0.08f; "web", "related" -> 0.06f; "dm" -> 0.05f; "pubdate" -> 0.04f; else -> 0.02f }
            val out = DiscoverNeuralScorer.score(
                p.candidate, p.topic, p.kind, nowSec,
                DiscoverNeuralContext(
                    ctx.creatorAffinity(p.candidate.creatorId), ctx.topicAffinity(p.topic), ctx.kindAffinity(p.kind),
                    p.topicStrength, (p.sourceWeight / 1.30f + bonus).coerceIn(0f, 1f),
                    if (p.candidate.creatorId !in ctx.followedMids) 0.70f else 0.48f, p.titleRisk, p.craftScore, salt,
                    ctx.formatAffinity(DiscoverNeuralScorer.formatBucket(p.candidate)), p.multiChannelCount,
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
        val winFormats = tail.mapTo(ArrayList(tail.size + limit)) { DiscoverNeuralScorer.formatBucket(it.candidate) }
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
        val seriesCounts = HashMap<String, Int>(limit)

        fun pickNext(relaxed: Boolean): Boolean {
            if (picked.size >= limit || pool.isEmpty()) return false
            var bestIdx = -1; var bestScore = Float.NEGATIVE_INFINITY
            val tailStart = (winItems.size - 6).coerceAtLeast(0); val sigStart = (winSigs.size - 6).coerceAtLeast(0)
            val last = winItems.lastOrNull(); val lastFmt = winFormats.lastOrNull()
            var tS = 0; var kS = 0; var fS = 0
            if (last != null) {
                for (k in winItems.lastIndex downTo (winItems.size - 3).coerceAtLeast(0)) if (winItems[k].topic == last.topic) tS++ else break
                for (k in winItems.lastIndex downTo (winItems.size - 3).coerceAtLeast(0)) if (winItems[k].sourceKind == last.sourceKind) kS++ else break
                for (k in winFormats.lastIndex downTo (winFormats.size - 3).coerceAtLeast(0)) if (winFormats[k] == lastFmt) fS++ else break
            }
            val tPen = diversityMultiplier(0.86f, 0.62f, tS); val kPen = diversityMultiplier(0.88f, 0.65f, kS); val fPen = diversityMultiplier(0.90f, 0.72f, fS)
            for (i in pool.indices) {
                val c = pool[i]; val item = c.item; val mid = item.candidate.creatorId; val cnt = creatorCounts[mid] ?: 0
                if (mid > 0L) {
                    if (cnt >= (if (relaxed) 3 else 2)) continue
                    if (!relaxed && (tailStart until winItems.size).any { winItems[it].candidate.creatorId == mid }) continue
                }
                val sCnt = c.p.signature.seriesKey.takeIf { it.isNotEmpty() }?.let { seriesCounts[it] ?: 0 } ?: 0
                if (!relaxed && sCnt >= 1) continue
                val aMul = if (mid in ctx.followedMids || mid in ctx.favoriteCreatorMids) diversityMultiplier(0.68f, 0.30f, cnt) else diversityMultiplier(0.52f, 0.15f, cnt)
                var maxSim = 0f
                for (k in sigStart until winSigs.size) { val s = DiscoverDeduplicator.similarity(c.p.signature, winSigs[k]); if (s > maxSim) maxSim = s }
                val eff = item.score * aMul * diversityMultiplier(0.65f, 0.35f, sCnt) *
                    (if (item.topic == last?.topic) tPen else 1f) * (if (item.sourceKind == last?.sourceKind) kPen else 1f) *
                    (if (DiscoverNeuralScorer.formatBucket(item.candidate) == lastFmt) fPen else 1f) - maxSim * 18f
                if (eff > bestScore) { bestScore = eff; bestIdx = i }
            }
            if (bestIdx < 0) return false
            val chosen = pool.removeAt(bestIdx)
            picked.add(chosen.item); winItems.add(chosen.item); winSigs.add(chosen.p.signature); winFormats.add(DiscoverNeuralScorer.formatBucket(chosen.item.candidate))
            val mid = chosen.item.candidate.creatorId; if (mid > 0L) creatorCounts[mid] = (creatorCounts[mid] ?: 0) + 1
            chosen.p.signature.seriesKey.takeIf { it.isNotEmpty() }?.let { seriesCounts[it] = (seriesCounts[it] ?: 0) + 1 }
            return true
        }
        while (picked.size < limit && pickNext(false)) { /* 常规多样性挑选 */ }
        while (picked.size < limit && pickNext(true)) { /* 稀疏放宽 */ }
        return picked
    }

    private data class RawCandidate(val source: DiscoverSource, val order: String, val candidate: RecommendationCandidate)
    private data class PreparedCandidate(
        val bvid: String, val candidate: RecommendationCandidate, val topic: DiscoverTopic, val kind: DiscoverSourceKind,
        val channel: DiscoverChannel, val sourceWeight: Float, val order: String, val titleRisk: Float, val craftScore: Float,
        val topicStrength: Float, val signature: DiscoverDeduplicator.TitleSignature, val multiChannelCount: Int = 1,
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
        val formatAffinities: Map<DiscoverFormatBucket, Float> = emptyMap(),
        val recentHistoryBvids: Set<String> = emptySet(),
        val recentSearchQueries: List<String> = emptyList(),
        val relatedSeedCandidates: List<Pair<String, DiscoverTopic>> = emptyList(),
        val verticalSeedAid: Long = 0L,
    ) {
        fun creatorAffinity(mid: Long): Float = when { mid <= 0L -> 0f; mid in favoriteCreatorMids -> 1f; else -> maxOf(if (mid in followedMids) 0.72f else 0f, creatorAffinities[mid] ?: 0f).coerceIn(0f, 1f) }
        fun topicAffinity(topic: DiscoverTopic): Float = if (topicDistribution.isEmpty() || !topic.isSpecific) 0.5f else (0.28f + (topicDistribution[topic] ?: 0f) * 1.8f).coerceIn(0.22f, 1f)
        fun topicAffinityMap(): Map<DiscoverTopic, Float> = if (topicDistribution.isEmpty()) emptyMap() else DiscoverTopic.entries.filter { it.isSpecific }.associateWith { topicAffinity(it) }
        fun kindAffinity(kind: DiscoverSourceKind): Float = (kindAffinities[kind] ?: 0.5f).coerceIn(0.22f, 1f)
        fun formatAffinity(format: DiscoverFormatBucket): Float = (formatAffinities[format] ?: 0.5f).coerceIn(0.25f, 1f)
    }

    internal companion object {
        const val CACHE_TTL_SEC = 15L * 60L
        const val SEEN_WINDOW_SEC = DEFAULT_SEEN_TTL_SECONDS
        const val HISTORY_WINDOW_MS = 14L * 24L * 60L * 60L * 1000L
        private const val MAX_DISPLAYED_MEMORY = 240

        internal fun diversityMultiplier(decayFactor: Float, floor: Float, occurrences: Int): Float =
            if (occurrences <= 0) 1f else ((1f - floor) * decayFactor.toDouble().pow(occurrences.toDouble()).toFloat() + floor).coerceIn(floor, 1f)

        suspend fun loadUserContext(
            library: LibraryStore, following: FollowingRepository, authors: AuthorRepository, prefs: PreferenceProfileStore,
            creatorGroups: CreatorGroupStore?, watchTelemetryDao: WatchTelemetryDao?, nowSec: Long,
        ): DiscoveryContext {
            val config = prefs.config.first(); val history = library.history.first(); val favs = library.favorites.first(); val liked = library.likedVideos.first()
            val searches = runCatching { library.searchHistory.first() }.getOrDefault(emptyList())
            val groups = runCatching { creatorGroups?.groups?.first().orEmpty() }.getOrDefault(emptyList())
            val telemetry = runCatching { watchTelemetryDao?.recent(80).orEmpty() }.getOrDefault(emptyList())
            val telemetryByBvid = telemetry.associateBy { it.bvid }

            val followed = HashSet<Long>().apply {
                following.state.value.followedCreators.forEach { if (it.mid > 0L) add(it.mid) }
                following.state.value.videos.forEach { if (it.creatorId > 0L) add(it.creatorId) }
                authors.followStates.value.forEach { (mid, ok) -> if (ok && mid > 0L) add(mid) }
                groups.forEach { g -> g.memberMids.forEach { if (it > 0L) add(it) } }
                addAll(config.favoriteCreatorMids)
            }
            val cw = HashMap<Long, Float>(); val tw = HashMap<DiscoverTopic, Float>(); val kw = HashMap<DiscoverSourceKind, Float>(); val fw = HashMap<DiscoverFormatBucket, Float>()
            val nowMs = nowSec * 1000L
            fun decay(ts: Long) = if (ts <= 0L) 0.65f else exp(-((nowMs - ts).coerceAtLeast(0L) / 86_400_000f) / 21f).coerceIn(0.25f, 1f)
            fun acc(title: String, cid: Long, dur: String, w: Float) {
                if (cid > 0L) cw[cid] = (cw[cid] ?: 0f) + w
                DiscoverQualityFilter.inferTopic(title)?.let { tw[it] = (tw[it] ?: 0f) + w }
                inferKind(title)?.let { kw[it] = (kw[it] ?: 0f) + w }
                val sec = parseDurationSeconds(dur)
                if (sec > 0L) {
                    val b = when { title.contains("竖屏") && sec <= 150L -> DiscoverFormatBucket.VERTICAL_SHORT; sec <= 90L -> DiscoverFormatBucket.HORIZ_SHORT; sec > 600L -> DiscoverFormatBucket.LONG; else -> DiscoverFormatBucket.STANDARD }
                    fw[b] = (fw[b] ?: 0f) + w
                }
            }
            history.take(60).forEach { v -> acc(v.title, v.creatorId, v.durationText, decay(v.viewedAtEpochMillis) * watchMul(telemetryByBvid[v.bvid])) }
            liked.take(60).forEach { v -> acc(v.title, v.creatorId, v.durationText, 2.0f * decay(v.viewedAtEpochMillis)) }
            favs.take(80).forEach { v -> acc(v.title, v.creatorId, v.durationText, 3.0f * decay(v.viewedAtEpochMillis)) }
            groups.forEach { g -> g.memberMids.forEach { if (it > 0L) cw[it] = (cw[it] ?: 0f) + 2.2f } }

            val ts = tw.values.sum(); val ks = kw.values.sum(); val fs = fw.values.sum()
            val recent = history.asSequence().filter { it.viewedAtEpochMillis <= 0L || nowMs - it.viewedAtEpochMillis <= HISTORY_WINDOW_MS }.take(200).map { it.bvid }.toSet() +
                favs.asSequence().take(80).map { it.bvid } + liked.asSequence().take(80).map { it.bvid }
            val seeds = buildList {
                val seen = HashSet<String>()
                fun push(id: String, title: String) { if (id.isNotBlank() && seen.add(id)) add(id to (DiscoverQualityFilter.inferTopic(title) ?: DiscoverTopic.GENERAL)) }
                favs.take(6).forEach { push(it.bvid, it.title) }; liked.take(6).forEach { push(it.bvid, it.title) }
                telemetry.filter { it.completed || (it.durationMs > 0L && it.maxPositionMs >= it.durationMs * 0.65) }.take(6).forEach { push(it.bvid, it.title) }
                history.take(4).forEach { push(it.bvid, it.title) }
            }.take(10)
            val vSeed = (favs + liked + history).firstOrNull { it.title.contains("竖屏") || parseDurationSeconds(it.durationText) in 10L..90L }?.bvid.orEmpty()
            val validSearches = searches.map { it.trim() }
                .filter { it.length >= 2 && !it.startsWith("BV1", true) && !it.startsWith("http", true) }
                .filter { !DiscoverQualityFilter.evaluate(RecommendationCandidate("BV1TEST00000", title = it, creatorName = "", creatorId = 0L), DiscoverSourceKind.DYNAMIC_INTEREST, nowSec).dropped }
                .distinct().take(6)
            return DiscoveryContext(
                followedMids = followed, favoriteCreatorMids = config.favoriteCreatorMids.toSet(),
                creatorAffinities = cw.mapValues { (_, w) -> tanh(w / 4.5f).coerceIn(0f, 1f) },
                topicDistribution = if (ts > 0f) tw.mapValues { (_, w) -> w / ts } else emptyMap(),
                kindAffinities = if (ks > 0f) kw.mapValues { (_, w) -> (0.35f + (w / ks) * 1.4f).coerceIn(0.25f, 1f) } else emptyMap(),
                formatAffinities = if (fs > 0f) fw.mapValues { (_, w) -> (0.35f + (w / fs) * 1.2f).coerceIn(0.28f, 1f) } else emptyMap(),
                recentHistoryBvids = recent, recentSearchQueries = validSearches, relatedSeedCandidates = seeds,
                verticalSeedAid = BilibiliIdCodec.bvidToAid(vSeed),
            )
        }

        private fun watchMul(t: WatchTelemetryEntity?): Float {
            if (t == null) return 1f; if (t.completed) return 1.65f; if (t.durationMs <= 0L) return 1f
            val r = (t.maxPositionMs.toFloat() / t.durationMs).coerceIn(0f, 1f)
            return when { r >= 0.70f -> 1.50f; r >= 0.35f -> 1.15f; t.maxPositionMs < 8_000L && r < 0.20f -> 0.25f; else -> 0.85f }
        }

        private fun inferKind(title: String): DiscoverSourceKind? {
            val l = title.lowercase()
            return when {
                "竖屏" in l || "9:16" in l -> DiscoverSourceKind.VERTICAL_SHORT
                "ai小水怪" in l || "在这个小镇" in l || "ai动画" in l || "ai微电影" in l || "ai短片" in l -> DiscoverSourceKind.AI_FILM
                "pvp" in l || "起床战争" in l || "bedwars" in l || "空岛战争" in l -> DiscoverSourceKind.MC_PVP
                "我的世界" in l || "minecraft" in l || "mc动画" in l -> DiscoverSourceKind.MC_CRAFT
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
