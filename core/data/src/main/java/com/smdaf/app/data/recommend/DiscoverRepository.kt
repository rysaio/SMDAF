package com.smdaf.app.data.recommend

import com.smdaf.app.data.author.AuthorRepository
import com.smdaf.app.data.bilibili.BilibiliApi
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.pow
import kotlin.math.tanh

/**
 * 发现页推送仓库（融合公开推荐系统实践）：
 * 1. 参考 Gorse 多路召回 + 在线探索思路：限定在 6 款游戏（原神/鸣潮/崩铁/绝区零/异环/终末地）范围内，
 *    通过上下文 UCB 多臂老虎机动态选源与轮转排序/翻页，不预设各游戏人工比例，也不强制单次刷新包含全部游戏；
 * 2. 参考 PiliPlus / PiliNara 本地规则净化：硬过滤引战、营销、切片、攻略杂谈与近似搬运标题，并对关注/喜爱 UP 主做正向豁免；
 * 3. 端侧残差 MLP（DiscoverNeuralScorer）结合双头标题模型与实时行为画像打分；
 * 4. 参考 X/Twitter 开源 `AuthorDiversityScorer` 指数衰减公式 `(1 - floor) * decay^n + floor` 实现自然多样性重排，
 *    配合内存热缓冲池与后台预取，支持连续下拉刷新不重样与触底无缝持续下滑。
 *
 * 召回严格走官方号空间投稿与限定主题词站内搜索，不消费首页推荐流。
 */
class DiscoverRepository internal constructor(
    private val fetchOfficial: suspend (mid: Long, page: Int, pageSize: Int) -> List<RecommendationCandidate>,
    private val fetchSearch: suspend (query: String, order: String, page: Int, recallSource: RecallSource) -> List<RecommendationCandidate>,
    private val contextLoader: suspend (nowSeconds: Long) -> DiscoveryContext,
    private val seenStore: DiscoverSeenTracker,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val sourceTimeoutMs: Long = DEFAULT_SOURCE_TIMEOUT_MS,
    private val softDeadlineMs: Long = DEFAULT_SOFT_DEADLINE_MS,
    private val hardWaveDeadlineMs: Long = DEFAULT_HARD_WAVE_DEADLINE_MS,
    private val enableBackgroundPrefetch: Boolean = false,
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
    ) : this(
        fetchOfficial = { mid, page, pageSize ->
            val result = authors.videosPage(mid = mid, page = page, pageSize = pageSize)
            result.videos.map { video ->
                RecommendationCandidate(
                    bvid = video.bvid,
                    title = video.title,
                    creatorName = video.creatorName.ifBlank { result.profile.name },
                    creatorId = video.creatorId.takeIf { it > 0L } ?: mid,
                    creatorAvatar = video.creatorAvatar.ifBlank { result.profile.avatarUrl },
                    creatorOfficialTitle = result.profile.officialTitle,
                    isOfficialAccount = true,
                    coverUrl = video.coverUrl,
                    durationSeconds = parseDurationSeconds(video.durationText),
                    durationText = video.durationText,
                    publishedAtEpochSeconds = video.publishedAtEpochSeconds,
                    stat = VideoStat(view = video.viewCount),
                )
            }
        },
        fetchSearch = { query, order, page, recallSource ->
            if (searchRepository != null) {
                searchRepository.searchRecommendationCandidates(
                    query = query,
                    order = order,
                    page = page,
                    recallSource = recallSource,
                )
            } else {
                api.searchRecommendationCandidates(
                    query = query,
                    order = order,
                    page = page,
                    recallSource = recallSource,
                )
            }
        },
        contextLoader = { nowSec -> loadUserContext(library, following, prefs, nowSec) },
        seenStore = seenStore,
        enableBackgroundPrefetch = true,
    )

    private val lock = Any()
    private val displayedPool = mutableListOf<DiscoverFeedItem>()
    private val reservePool = linkedMapOf<String, PreparedCandidate>()
    private val archivePool = linkedMapOf<String, PreparedCandidate>()
    private val sessionShownAt = linkedMapOf<String, Long>()
    private val sessionShownSignatures = ArrayDeque<DiscoverDeduplicator.TitleSignature>()
    private val lastBatchBvids = mutableSetOf<String>()
    private val sourcePullCounts = mutableMapOf<String, Int>()
    private val sourceRewards = mutableMapOf<String, Float>()
    private val fetchSemaphore = Semaphore(FETCH_CONCURRENCY)

    private var waveCursor: Int = 0
    private var refreshNonce: Int = 0
    private var cachedAtSeconds: Long = 0L
    private var lastWaveFetchAtSeconds: Long = 0L
    private var prefetchJob: Job? = null

    suspend fun refresh(force: Boolean = false): DiscoverFeedBatch {
        val now = nowSeconds()
        synchronized(lock) {
            if (!force && displayedPool.isNotEmpty() && now - cachedAtSeconds < CACHE_TTL_SECONDS) {
                return DiscoverFeedBatch(items = displayedPool.toList(), hasMore = true)
            }
        }

        return nextBatch(now, append = false)
    }

    suspend fun loadMore(): DiscoverFeedBatch = nextBatch(nowSeconds(), append = true)

    private suspend fun nextBatch(now: Long, append: Boolean): DiscoverFeedBatch {
        val limit = if (append) LOAD_MORE_SIZE else BATCH_SIZE
        val context = contextLoader(now)
        currentCoroutineContext().ensureActive()
        val persistentSeen = seenStore.recentEntries(now, SEEN_WINDOW_SECONDS)
        val drops = linkedMapOf<DiscoverDropReason, Int>()
        val salt = synchronized(lock) { ++refreshNonce }
        var fetched = 0

        fun hasEnoughUnseen() = synchronized(lock) {
            reservePool.values.count { isStrictlyUnseen(it.bvid, persistentSeen, context.recentHistoryBvids) } >= limit
        }
        val fresh = synchronized(lock) { now - lastWaveFetchAtSeconds < RESERVE_FRESH_TTL_SECONDS }
        if ((!append && !fresh) || !hasEnoughUnseen()) {
            for (wave in 1..2) {
                val specs = planAndAdvanceWave(context)
                val raw = fetchWaveFast(specs)
                fetched += raw.size
                ingestRawCandidates(specs, raw, now, drops)
                if (raw.isEmpty()) break
                synchronized(lock) { lastWaveFetchAtSeconds = now }
                if (hasEnoughUnseen()) break
            }
        }

        val snapshot = synchronized(lock) {
            StateSnapshot(
                reservePool.values.toList(), archivePool.values.toList(), sessionShownAt.toMap(),
                sessionShownSignatures.toList(),
                if (append) displayedPool.mapTo(mutableSetOf()) { it.candidate.bvid } else lastBatchBvids.toSet(),
                if (append) displayedPool.takeLast(8) else emptyList(),
            )
        }
        if (!append && snapshot.reserve.isEmpty() && snapshot.archive.isEmpty()) {
            throw IllegalStateException("发现页暂时无法连接，请稍后重试")
        }
        val unseen = snapshot.reserve.filter { candidate ->
            val id = candidate.bvid
            id !in snapshot.shownAt && id !in persistentSeen && id !in context.recentHistoryBvids && id !in snapshot.excluded
        }
        if (!append && unseen.size < snapshot.reserve.size) {
            drops[DiscoverDropReason.SEEN] = (drops[DiscoverDropReason.SEEN] ?: 0) + snapshot.reserve.size - unseen.size
        }

        fun pick(
            pool: List<PreparedCandidate>, tail: List<DiscoverFeedItem>, count: Int, offset: Int,
            signatures: List<DiscoverDeduplicator.TitleSignature> = emptyList(), penalties: Map<String, Float> = emptyMap(),
        ) = selectWithExponentialDiversity(
            scorePrepared(pool, context, now, salt + offset, penalties), context, tail, signatures, count, drops,
        )

        val picked = pick(unseen, snapshot.tail, limit, if (append) 7 else 0, snapshot.shownSignatures).toMutableList()
        if (picked.size < (if (append) MIN_LOAD_MORE_BATCH else MIN_FALLBACK_BATCH)) {
            val pickedIds = picked.mapTo(mutableSetOf()) { it.candidate.bvid }
            val eligible = (snapshot.reserve + snapshot.archive).distinctBy { it.bvid }
                .filter { it.bvid !in pickedIds && it.bvid !in snapshot.excluded }
            val recycle = if (!append && eligible.isEmpty()) snapshot.archive.filter { it.bvid !in pickedIds } else eligible
            val tail = if (append) (snapshot.tail + picked).takeLast(8) else picked
            picked += pick(
                recycle, tail, limit - picked.size, if (append) 43 else 31,
                penalties = buildSeenDecayPenalties(recycle, snapshot.shownAt, persistentSeen, now),
            )
        }

        val ids = picked.map { it.candidate.bvid }
        val jobContext = currentCoroutineContext()
        val canContinue: Boolean
        val prefetch: Boolean
        synchronized(lock) {
            jobContext.ensureActive()
            if (!append) {
                displayedPool.clear()
                lastBatchBvids.clear()
                lastBatchBvids.addAll(ids)
                cachedAtSeconds = now
            }
            displayedPool.addAll(picked)
            for (item in picked) {
                val candidate = item.candidate
                reservePool.remove(candidate.bvid)
                sessionShownAt[candidate.bvid] = now
                appendShownSignatureLocked(DiscoverDeduplicator.signature(candidate.title, candidate.creatorId))
            }
            trimSessionShownLocked()
            val hasFallback = if (append) fetched > 0 else archivePool.isNotEmpty()
            canContinue = picked.isNotEmpty() || reservePool.isNotEmpty() || hasFallback
            prefetch = enableBackgroundPrefetch && reservePool.size < PREFETCH_THRESHOLD
        }
        seenStore.record(ids, now)
        if (prefetch) triggerBackgroundPrefetch(context)
        return DiscoverFeedBatch(
            items = picked, fetchedCount = fetched, filteredCount = (fetched - picked.size).coerceAtLeast(0),
            dropCounts = drops, hasMore = canContinue,
        )
    }

    fun clearSession() {
        synchronized(lock) {
            prefetchJob?.cancel()
            prefetchJob = null
            displayedPool.clear()
            reservePool.clear()
            archivePool.clear()
            sessionShownAt.clear()
            sessionShownSignatures.clear()
            lastBatchBvids.clear()
            sourcePullCounts.clear()
            sourceRewards.clear()
            waveCursor = 0
            refreshNonce = 0
            cachedAtSeconds = 0L
            lastWaveFetchAtSeconds = 0L
        }
    }

    private fun planAndAdvanceWave(context: DiscoveryContext): List<DiscoverFetchSpec> =
        synchronized(lock) {
            val idx = waveCursor
            waveCursor++
            val specs = DiscoverSources.planBanditWave(
                waveIndex = idx,
                pullCounts = sourcePullCounts.toMap(),
                sourceRewards = sourceRewards.toMap(),
                topicAffinity = context.topicAffinityMap(),
                kindAffinity = context.kindAffinities,
            )
            specs.forEach { spec ->
                sourcePullCounts[spec.source.id] = (sourcePullCounts[spec.source.id] ?: 0) + 1
            }
            specs
        }

    private fun triggerBackgroundPrefetch(context: DiscoveryContext) {
        synchronized(lock) {
            if (prefetchJob?.isActive == true) return
            val specs = planAndAdvanceWave(context)
            prefetchJob = prefetchScope.launch {
                runCatching {
                    val raws = fetchWaveFast(specs)
                    if (raws.isNotEmpty()) {
                        val now = nowSeconds()
                        ingestRawCandidates(specs, raws, now, linkedMapOf())
                        synchronized(lock) { lastWaveFetchAtSeconds = now }
                    }
                }
            }
        }
    }

    /**
     * 软截止并发抓取：并发启动本波次 12 路召回，收集达到足够候选且越过软截止时间即立刻返回，
     * 避免单个慢接口拖垮整屏响应速度；退出时立即取消长尾协程，杜绝泄漏。
     */
    private suspend fun fetchWaveFast(specs: List<DiscoverFetchSpec>): List<RawCandidate> {
        if (specs.isEmpty()) return emptyList()
        val startedAt = nowMillis()
        val channel = Channel<List<RawCandidate>>(capacity = specs.size)
        val collected = ArrayList<RawCandidate>(specs.size * 16)
        val minReadySources = (specs.size / 2).coerceIn(1, MIN_READY_SOURCES)

        coroutineScope {
            val jobs = specs.map { spec ->
                launch(Dispatchers.IO) {
                    val batch = fetchSpecSafe(spec)
                    channel.trySend(batch)
                }
            }
            try {
                var completed = 0
                while (completed < specs.size) {
                    val elapsed = nowMillis() - startedAt
                    val enoughReady = completed >= minReadySources && collected.size >= MIN_READY_RAW
                    if (enoughReady && elapsed >= softDeadlineMs) break
                    if (collected.isNotEmpty() && elapsed >= hardWaveDeadlineMs) break

                    val remaining = when {
                        enoughReady -> (softDeadlineMs - elapsed).coerceAtLeast(1L)
                        collected.isNotEmpty() -> (hardWaveDeadlineMs - elapsed).coerceAtLeast(1L)
                        else -> (sourceTimeoutMs + 600L - elapsed).coerceAtLeast(1L)
                    }
                    val next = withTimeoutOrNull(remaining) { channel.receive() } ?: break
                    completed++
                    collected.addAll(next)
                }
            } finally {
                jobs.forEach { it.cancel() }
                channel.close()
            }
        }
        return collected
    }

    private suspend fun fetchSpecSafe(spec: DiscoverFetchSpec): List<RawCandidate> =
        fetchSemaphore.withPermit {
            withTimeoutOrNull(sourceTimeoutMs) {
                try {
                    fetchSpec(spec)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    emptyList()
                }
            } ?: emptyList()
        }

    private suspend fun fetchSpec(spec: DiscoverFetchSpec): List<RawCandidate> {
        val source = spec.source
        if (source.officialMid > 0L) {
            return fetchOfficial(source.officialMid, spec.page, source.pageSize)
                .map { candidate -> RawCandidate(source = source, order = spec.order, candidate = candidate) }
        }
        val recallSource = when (source.kind) {
            DiscoverSourceKind.OFFICIAL -> RecallSource.OFFICIAL_TOPIC
            DiscoverSourceKind.FAN_ANIMATION,
            DiscoverSourceKind.MMD,
            DiscoverSourceKind.SHOWCASE,
            -> RecallSource.TAG_SEARCH
            DiscoverSourceKind.MUSIC,
            DiscoverSourceKind.CLIP,
            -> RecallSource.RELATED
        }
        return fetchSearch(source.query, spec.order, spec.page, recallSource)
            .map { candidate -> RawCandidate(source = source, order = spec.order, candidate = candidate) }
    }

    /** 过滤、去重、写入缓冲池，并在线更新各召回源的 Bandit 收益估计。 */
    private fun ingestRawCandidates(
        specs: List<DiscoverFetchSpec>,
        raws: List<RawCandidate>,
        nowSeconds: Long,
        dropCounts: MutableMap<DiscoverDropReason, Int>,
    ) {
        val rawCountBySource = mutableMapOf<String, Int>()
        val acceptedQualityBySource = mutableMapOf<String, Float>()
        val acceptedCountBySource = mutableMapOf<String, Int>()

        val byBvid = linkedMapOf<String, RawCandidate>()
        for (raw in raws) {
            rawCountBySource[raw.source.id] = (rawCountBySource[raw.source.id] ?: 0) + 1
            val bvid = raw.candidate.bvid
            if (bvid.isBlank()) {
                dropCounts[DiscoverDropReason.DUPLICATE] = (dropCounts[DiscoverDropReason.DUPLICATE] ?: 0) + 1
                continue
            }
            val current = byBvid[bvid]
            if (current == null ||
                (raw.source.kind == DiscoverSourceKind.OFFICIAL &&
                    current.source.kind != DiscoverSourceKind.OFFICIAL)
            ) {
                byBvid[bvid] = raw
            }
        }

        val accepted = mutableListOf<PreparedCandidate>()
        for (raw in byBvid.values) {
            val candidate = raw.candidate
            val official = raw.source.kind == DiscoverSourceKind.OFFICIAL
            if (!official && !DiscoverQualityFilter.matchesTopic(candidate, raw.source.topic)) {
                dropCounts[DiscoverDropReason.OFF_TOPIC] = (dropCounts[DiscoverDropReason.OFF_TOPIC] ?: 0) + 1
                continue
            }
            val verdict = DiscoverQualityFilter.evaluate(candidate, raw.source.kind, nowSeconds)
            if (verdict.dropped) {
                val reason = verdict.reason ?: DiscoverDropReason.SPAM
                dropCounts[reason] = (dropCounts[reason] ?: 0) + 1
                continue
            }
            val topicStrength = if (official) {
                0.92f
            } else {
                DiscoverQualityFilter.topicMatchStrength(candidate, raw.source.topic)
            }
            val prepared = PreparedCandidate(
                bvid = candidate.bvid,
                candidate = candidate,
                topic = raw.source.topic,
                kind = raw.source.kind,
                sourceWeight = raw.source.weight,
                order = raw.order,
                titleRisk = verdict.titleRisk,
                craftScore = verdict.craftScore,
                topicStrength = topicStrength,
                signature = DiscoverDeduplicator.signature(candidate.title, candidate.creatorId),
            )
            accepted += prepared
            acceptedCountBySource[raw.source.id] = (acceptedCountBySource[raw.source.id] ?: 0) + 1
            acceptedQualityBySource[raw.source.id] =
                (acceptedQualityBySource[raw.source.id] ?: 0f) + (0.6f * verdict.craftScore + 0.4f * (1f - verdict.titleRisk))
        }

        synchronized(lock) {
            // 在线 EMA 更新 UCB Bandit 单源收益：高质量净产出越高，后续被调度优先级越高
            for (spec in specs) {
                val id = spec.source.id
                val fetched = rawCountBySource[id] ?: 0
                val kept = acceptedCountBySource[id] ?: 0
                val observedReward = if (fetched <= 0) {
                    0.20f
                } else {
                    val yieldRate = (kept.toFloat() / fetched.toFloat()).coerceIn(0f, 1f)
                    val avgQual = if (kept > 0) (acceptedQualityBySource[id] ?: 0f) / kept else 0.3f
                    (0.55f * yieldRate + 0.45f * avgQual).coerceIn(0.15f, 1f)
                }
                val prev = sourceRewards[id] ?: 0.55f
                sourceRewards[id] = prev * 0.65f + observedReward * 0.35f
            }

            for (item in accepted) {
                fun MutableMap<String, PreparedCandidate>.keepPreferred() {
                    val current = this[item.bvid]
                    if (current == null || (item.kind == DiscoverSourceKind.OFFICIAL && current.kind != item.kind)) {
                        this[item.bvid] = item
                    }
                }
                reservePool.keepPreferred()
                archivePool.keepPreferred()
            }
            while (reservePool.size > MAX_RESERVE_POOL) {
                val oldestKey = reservePool.keys.firstOrNull() ?: break
                reservePool.remove(oldestKey)
            }
            while (archivePool.size > MAX_ARCHIVE_POOL) {
                val oldestKey = archivePool.keys.firstOrNull() ?: break
                archivePool.remove(oldestKey)
            }
        }
    }

    private fun scorePrepared(
        prepared: List<PreparedCandidate>,
        context: DiscoveryContext,
        nowSeconds: Long,
        refreshSalt: Int,
        seenAgePenaltyByBvid: Map<String, Float>,
    ): List<ScoredCandidate> {
        if (prepared.isEmpty()) return emptyList()
        return prepared.map { item ->
            val creatorAff = context.creatorAffinity(item.candidate.creatorId)
            val topicAff = context.topicAffinity(item.topic)
            val kindAff = context.kindAffinity(item.kind)
            val orderBonus = when (item.order) {
                "stow" -> 0.08f
                "pubdate" -> 0.04f
                "dm" -> 0.05f
                else -> 0.02f
            }
            val sourcePrior = ((item.sourceWeight / 1.30f) + orderBonus).coerceIn(0f, 1f)
            val novelty = if (item.candidate.creatorId !in context.followedMids) 0.70f else 0.45f

            val output = DiscoverNeuralScorer.score(
                candidate = item.candidate,
                topic = item.topic,
                kind = item.kind,
                nowSeconds = nowSeconds,
                ctx = DiscoverNeuralContext(
                    creatorAffinity = creatorAff,
                    topicAffinity = topicAff,
                    kindAffinity = kindAff,
                    topicStrength = item.topicStrength,
                    sourcePrior = sourcePrior,
                    noveltyScore = novelty,
                    titleRisk = item.titleRisk,
                    craftScore = item.craftScore,
                    refreshSalt = refreshSalt,
                ),
            )
            val seenPenalty = seenAgePenaltyByBvid[item.bvid] ?: 0f
            val finalScore = (output.score - seenPenalty).coerceIn(0f, 100f)
            ScoredCandidate(
                prepared = item,
                feedItem = DiscoverFeedItem(
                    candidate = item.candidate,
                    topic = item.topic,
                    sourceKind = item.kind,
                    score = finalScore,
                    qualityScore = output.qualityScore,
                ),
            )
        }
    }

    /**
     * 参考 X/Twitter 开源 `AuthorDiversityScorer` 的指数衰减多样性重排：
     * - 彻底移除人工游戏比例与强制全游戏覆盖，纯靠内容质量、用户兴趣与自然多样性驱动；
     * - 强去重：同 BV、近似标题（4K/60帧/转发变体）严格去重，优先保留官方原版；
     * - 作者指数衰减：`(1 - floor) * decay^n + floor`，且关注/喜爱 UP 主享有更温和衰减；
     * - 温和滑动窗口：只对连续重复游戏/形态/高相似标题施加轻量指数衰减，防止连续刷屏。
     */
    private fun selectWithExponentialDiversity(
        scored: List<ScoredCandidate>,
        context: DiscoveryContext,
        existingTail: List<DiscoverFeedItem>,
        blockedSignatures: List<DiscoverDeduplicator.TitleSignature>,
        limit: Int,
        dropCounts: MutableMap<DiscoverDropReason, Int>,
    ): List<DiscoverFeedItem> {
        if (scored.isEmpty() || limit <= 0) return emptyList()

        val windowItems = existingTail.toMutableList()
        val windowSigs = existingTail.mapTo(mutableListOf()) {
            DiscoverDeduplicator.signature(it.candidate.title, it.candidate.creatorId)
        }

        // 先做一轮严格近似标题去重（官方优先，其次按神经网络分）
        val dedupedPool = mutableListOf<ScoredCandidate>()
        val signatures = (blockedSignatures + windowSigs).toMutableList()
        val preOrdered = scored.sortedWith(
            compareByDescending<ScoredCandidate> { it.prepared.kind == DiscoverSourceKind.OFFICIAL }
                .thenByDescending { it.feedItem.score },
        )
        for (cand in preOrdered) {
            val sig = cand.prepared.signature
            if (signatures.any { DiscoverDeduplicator.isNearDuplicate(sig, it) }) {
                dropCounts[DiscoverDropReason.DUPLICATE] = (dropCounts[DiscoverDropReason.DUPLICATE] ?: 0) + 1
                continue
            }
            dedupedPool += cand
            signatures += sig
        }

        val pool = dedupedPool.sortedByDescending { it.feedItem.score }.toMutableList()
        val picked = mutableListOf<DiscoverFeedItem>()
        val creatorCounts = mutableMapOf<Long, Int>()

        fun pickNext(relaxed: Boolean): Boolean {
            if (picked.size >= limit || pool.isEmpty()) return false
            var bestIdx = -1
            var bestScore = Float.NEGATIVE_INFINITY

            val recentCreators = windowItems.takeLast(CREATOR_MIN_GAP).map { it.candidate.creatorId }
            val recent = windowItems.takeLast(3).asReversed()
            val last = recent.firstOrNull()
            val topicPenalty = diversityMultiplier(0.86f, 0.62f, recent.takeWhile { it.topic == last?.topic }.size)
            val kindPenalty = diversityMultiplier(0.88f, 0.65f, recent.takeWhile { it.sourceKind == last?.sourceKind }.size)
            val recentSignatures = windowSigs.takeLast(6)

            for (i in pool.indices) {
                val cand = pool[i]
                val item = cand.feedItem
                val mid = item.candidate.creatorId

                val authorCount = creatorCounts[mid] ?: 0
                if (mid > 0 && (authorCount >= (if (relaxed) 3 else 2) || (!relaxed && mid in recentCreators))) continue

                val isWhitelistedCreator = mid in context.followedMids || mid in context.favoriteCreatorMids
                val authorMultiplier = if (isWhitelistedCreator) {
                    diversityMultiplier(decayFactor = 0.68f, floor = 0.30f, occurrences = authorCount)
                } else {
                    diversityMultiplier(decayFactor = 0.52f, floor = 0.15f, occurrences = authorCount)
                }

                val topicStreakMultiplier = if (item.topic == last?.topic) topicPenalty else 1f
                val kindStreakMultiplier = if (item.sourceKind == last?.sourceKind) kindPenalty else 1f
                val maxTitleSim = recentSignatures
                    .maxOfOrNull { DiscoverDeduplicator.similarity(cand.prepared.signature, it) }
                    ?: 0f

                val effectiveScore =
                    item.score * authorMultiplier * topicStreakMultiplier * kindStreakMultiplier -
                        maxTitleSim * 18f

                if (effectiveScore > bestScore) {
                    bestScore = effectiveScore
                    bestIdx = i
                }
            }

            if (bestIdx < 0) return false
            val chosen = pool.removeAt(bestIdx)
            val item = chosen.feedItem
            picked += item
            windowItems += item
            windowSigs += chosen.prepared.signature
            val mid = item.candidate.creatorId
            if (mid > 0L) creatorCounts[mid] = (creatorCounts[mid] ?: 0) + 1
            return true
        }

        while (picked.size < limit && pickNext(relaxed = false)) {
            // 常规指数衰减多样性挑选
        }
        while (picked.size < limit && pickNext(relaxed = true)) {
            // 候选稀疏时放宽同作者间距补足批次
        }
        return picked
    }

    private fun buildSeenDecayPenalties(
        candidates: List<PreparedCandidate>,
        sessionShownAt: Map<String, Long>,
        persistentSeen: Map<String, Long>,
        nowSeconds: Long,
    ): Map<String, Float> {
        val out = HashMap<String, Float>(candidates.size)
        for (cand in candidates) {
            val seenAt = maxOf(sessionShownAt[cand.bvid] ?: 0L, persistentSeen[cand.bvid] ?: 0L)
            if (seenAt > 0L) {
                val ageSeconds = (nowSeconds - seenAt).coerceAtLeast(0L)
                val recencyRatio = (1f - (ageSeconds / SEEN_WINDOW_SECONDS.toFloat())).coerceIn(0f, 1f)
                out[cand.bvid] = 6f + recencyRatio * 34f
            }
        }
        return out
    }

    private fun isStrictlyUnseen(
        bvid: String,
        persistentSeen: Map<String, Long>,
        recentHistoryBvids: Set<String>,
    ): Boolean = bvid !in sessionShownAt &&
        bvid !in persistentSeen &&
        bvid !in recentHistoryBvids &&
        bvid !in lastBatchBvids

    private fun appendShownSignatureLocked(signature: DiscoverDeduplicator.TitleSignature) {
        if (signature.canonical.isBlank()) return
        sessionShownSignatures.addLast(signature)
        while (sessionShownSignatures.size > MAX_SHOWN_SIGNATURES) {
            sessionShownSignatures.removeFirst()
        }
    }

    private fun trimSessionShownLocked() {
        while (sessionShownAt.size > MAX_SESSION_SHOWN) {
            val oldest = sessionShownAt.keys.firstOrNull() ?: break
            sessionShownAt.remove(oldest)
        }
    }

    private data class RawCandidate(
        val source: DiscoverSource,
        val order: String,
        val candidate: RecommendationCandidate,
    )

    private data class PreparedCandidate(
        val bvid: String,
        val candidate: RecommendationCandidate,
        val topic: DiscoverTopic,
        val kind: DiscoverSourceKind,
        val sourceWeight: Float,
        val order: String,
        val titleRisk: Float,
        val craftScore: Float,
        val topicStrength: Float,
        val signature: DiscoverDeduplicator.TitleSignature,
    )

    private data class ScoredCandidate(
        val prepared: PreparedCandidate,
        val feedItem: DiscoverFeedItem,
    )

    private data class StateSnapshot(
        val reserve: List<PreparedCandidate>,
        val archive: List<PreparedCandidate>,
        val shownAt: Map<String, Long>,
        val shownSignatures: List<DiscoverDeduplicator.TitleSignature>,
        val excluded: Set<String>,
        val tail: List<DiscoverFeedItem>,
    )

    internal data class DiscoveryContext(
        val followedMids: Set<Long> = emptySet(),
        val favoriteCreatorMids: Set<Long> = emptySet(),
        val creatorAffinities: Map<Long, Float> = emptyMap(),
        val topicDistribution: Map<DiscoverTopic, Float> = emptyMap(),
        val kindAffinities: Map<DiscoverSourceKind, Float> = emptyMap(),
        val recentHistoryBvids: Set<String> = emptySet(),
    ) {
        fun creatorAffinity(mid: Long): Float {
            if (mid <= 0L) return 0f
            if (mid in favoriteCreatorMids) return 1.0f
            val base = if (mid in followedMids) 0.72f else 0f
            val hist = creatorAffinities[mid] ?: 0f
            return maxOf(base, hist).coerceIn(0f, 1f)
        }

        fun topicAffinity(topic: DiscoverTopic): Float {
            if (topicDistribution.isEmpty()) return 0.5f
            return (0.25f + (topicDistribution[topic] ?: 0f) * 1.8f).coerceIn(0.20f, 1f)
        }

        fun topicAffinityMap(): Map<DiscoverTopic, Float> =
            if (topicDistribution.isEmpty()) {
                emptyMap()
            } else {
                DiscoverTopic.entries.associateWith { topicAffinity(it) }
            }

        fun kindAffinity(kind: DiscoverSourceKind): Float =
            (kindAffinities[kind] ?: 0.5f).coerceIn(0.20f, 1f)
    }

    internal companion object {
        const val CACHE_TTL_SECONDS = 15L * 60L
        const val RESERVE_FRESH_TTL_SECONDS = 3L * 60L
        const val SEEN_WINDOW_SECONDS = 3L * 24L * 60L * 60L
        const val HISTORY_WINDOW_MS = 7L * 24L * 60L * 60L * 1000L

        const val FETCH_CONCURRENCY = 8
        const val DEFAULT_SOURCE_TIMEOUT_MS = 3_800L
        const val DEFAULT_SOFT_DEADLINE_MS = 1_800L
        const val DEFAULT_HARD_WAVE_DEADLINE_MS = 3_900L
        const val MIN_READY_SOURCES = 5
        const val MIN_READY_RAW = 48

        const val BATCH_SIZE = 24
        const val LOAD_MORE_SIZE = 20
        const val MIN_FALLBACK_BATCH = 12
        const val MIN_LOAD_MORE_BATCH = 10
        const val PREFETCH_THRESHOLD = 48
        const val CREATOR_MIN_GAP = 6

        const val MAX_RESERVE_POOL = 360
        const val MAX_ARCHIVE_POOL = 480
        const val MAX_SESSION_SHOWN = 720
        const val MAX_SHOWN_SIGNATURES = 140

        /**
         * X / Twitter 开源 `AuthorDiversityScorer` 指数衰减公式：
         * `(1 - floor) * decay^occurrences + floor`
         */
        internal fun diversityMultiplier(
            decayFactor: Float,
            floor: Float,
            occurrences: Int,
        ): Float {
            if (occurrences <= 0) return 1f
            return ((1f - floor) * decayFactor.toDouble().pow(occurrences.toDouble()).toFloat() + floor)
                .coerceIn(floor, 1f)
        }

        suspend fun loadUserContext(
            library: LibraryStore,
            following: FollowingRepository,
            prefs: PreferenceProfileStore,
            nowSeconds: Long,
        ): DiscoveryContext {
            val config = prefs.config.first()
            val history = library.history.first()
            val favorites = library.favorites.first()
            val liked = library.likedVideos.first()
            val followedMids = following.state.value.followedCreators.mapTo(mutableSetOf()) { it.mid }
            followedMids += config.favoriteCreatorMids
            val nowMs = nowSeconds * 1000L

            val creatorWeights = mutableMapOf<Long, Float>()
            val topicWeights = mutableMapOf<DiscoverTopic, Float>()
            val kindWeights = mutableMapOf<DiscoverSourceKind, Float>()

            fun accumulate(title: String, creatorId: Long, weight: Float) {
                if (creatorId > 0L) {
                    creatorWeights[creatorId] = (creatorWeights[creatorId] ?: 0f) + weight
                }
                DiscoverQualityFilter.inferTopic(title)?.let { topic ->
                    topicWeights[topic] = (topicWeights[topic] ?: 0f) + weight
                }
                inferKind(title)?.let { kind ->
                    kindWeights[kind] = (kindWeights[kind] ?: 0f) + weight
                }
            }

            history.take(50).forEachIndexed { idx, video ->
                val decay = (1f - idx * 0.015f).coerceAtLeast(0.3f)
                accumulate(video.title, video.creatorId, 1.0f * decay)
            }
            liked.take(50).forEach { video -> accumulate(video.title, video.creatorId, 2.0f) }
            favorites.take(60).forEach { video -> accumulate(video.title, video.creatorId, 3.0f) }

            val totalTopicWeight = topicWeights.values.sum()
            val topicDist = if (totalTopicWeight > 0f) {
                topicWeights.mapValues { (_, w) -> w / totalTopicWeight }
            } else {
                emptyMap()
            }
            val totalKindWeight = kindWeights.values.sum()
            val kindAff = if (totalKindWeight > 0f) {
                kindWeights.mapValues { (_, w) -> (0.35f + (w / totalKindWeight) * 1.4f).coerceIn(0.25f, 1f) }
            } else {
                emptyMap()
            }
            val creatorAff = creatorWeights.mapValues { (_, w) -> tanh(w / 4.5f).coerceIn(0f, 1f) }

            val recentBvids = history.asSequence()
                .filter {
                    it.viewedAtEpochMillis <= 0L ||
                        nowMs - it.viewedAtEpochMillis <= HISTORY_WINDOW_MS
                }
                .take(180)
                .map { it.bvid }
                .toSet() +
                favorites.asSequence().take(80).map { it.bvid } +
                liked.asSequence().take(80).map { it.bvid }

            return DiscoveryContext(
                followedMids = followedMids,
                favoriteCreatorMids = config.favoriteCreatorMids.toSet(),
                creatorAffinities = creatorAff,
                topicDistribution = topicDist,
                kindAffinities = kindAff,
                recentHistoryBvids = recentBvids,
            )
        }

        private fun inferKind(title: String): DiscoverSourceKind? {
            val lower = title.lowercase()
            return when {
                lower.contains("mmd") || lower.contains("blender") -> DiscoverSourceKind.MMD
                lower.contains("同人动画") || lower.contains("手书") || lower.contains("动画短片") ->
                    DiscoverSourceKind.FAN_ANIMATION
                lower.contains("音乐") || lower.contains("交响") || lower.contains("钢琴") ||
                    lower.contains("演奏") || lower.contains("翻唱") || lower.contains("ep") ||
                    lower.contains("ost") || lower.contains("mv") -> DiscoverSourceKind.MUSIC
                lower.contains("实机") || lower.contains("无伤") || lower.contains("尘歌壶") ||
                    lower.contains("延时") || lower.contains("漫游") || lower.contains("基建") ->
                    DiscoverSourceKind.SHOWCASE
                lower.contains("混剪") || lower.contains("剪辑") || lower.contains("amv") ||
                    lower.contains("mad") -> DiscoverSourceKind.CLIP
                lower.contains("角色演示") || lower.contains("官方") || lower.contains("pv") ->
                    DiscoverSourceKind.OFFICIAL
                else -> null
            }
        }
    }
}
