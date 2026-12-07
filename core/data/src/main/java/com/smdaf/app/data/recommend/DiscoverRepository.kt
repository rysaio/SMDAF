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
import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.VideoStat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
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
            api.searchRecommendationCandidates(
                query = query,
                order = order,
                page = page,
                recallSource = recallSource,
            )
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

        val context = contextLoader(now)
        val persistentSeen = seenStore.recentEntries(now, SEEN_WINDOW_SECONDS)
        val dropCounts = linkedMapOf<DiscoverDropReason, Int>()
        var totalFetched = 0

        val currentRefreshNonce = synchronized(lock) {
            refreshNonce++
            refreshNonce
        }

        val canServeWarm = synchronized(lock) {
            if (reservePool.isEmpty() || now - lastWaveFetchAtSeconds >= RESERVE_FRESH_TTL_SECONDS) {
                false
            } else {
                val unseenCount = reservePool.values.count { cand ->
                    isStrictlyUnseen(cand.bvid, persistentSeen, context.recentHistoryBvids)
                }
                unseenCount >= BATCH_SIZE
            }
        }

        if (!canServeWarm) {
            var wavesFetched = 0
            while (wavesFetched < 2) {
                val specs = planAndAdvanceWave(context)
                val raws = fetchWaveFast(specs)
                totalFetched += raws.size
                wavesFetched++
                ingestRawCandidates(specs, raws, now, dropCounts)
                synchronized(lock) {
                    if (raws.isNotEmpty()) lastWaveFetchAtSeconds = now
                }
                val unseenCount = synchronized(lock) {
                    reservePool.values.count { cand ->
                        isStrictlyUnseen(cand.bvid, persistentSeen, context.recentHistoryBvids)
                    }
                }
                if (unseenCount >= BATCH_SIZE || raws.isEmpty()) break
            }
        }

        val snapshot = synchronized(lock) {
            StateSnapshot(
                reserve = reservePool.values.toList(),
                archive = archivePool.values.toList(),
                shownAt = sessionShownAt.toMap(),
                shownSignatures = sessionShownSignatures.toList(),
                previousBatchBvids = lastBatchBvids.toSet(),
            )
        }

        if (snapshot.reserve.isEmpty() && snapshot.archive.isEmpty()) {
            throw IllegalStateException("发现页暂时无法连接，请稍后重试")
        }

        // 第一阶段：严格从未曝光候选中按神经分 + X-Algorithm 指数多样性挑选
        val unseenCandidates = snapshot.reserve.filter { cand ->
            val excluded = cand.bvid in snapshot.shownAt ||
                cand.bvid in persistentSeen ||
                cand.bvid in context.recentHistoryBvids ||
                cand.bvid in snapshot.previousBatchBvids
            if (excluded) {
                dropCounts[DiscoverDropReason.SEEN] = (dropCounts[DiscoverDropReason.SEEN] ?: 0) + 1
                false
            } else {
                true
            }
        }

        val scoredUnseen = scorePrepared(
            prepared = unseenCandidates,
            context = context,
            nowSeconds = now,
            refreshSalt = currentRefreshNonce,
            seenAgePenaltyByBvid = emptyMap(),
        )
        var picked = selectWithExponentialDiversity(
            scored = scoredUnseen,
            context = context,
            existingTail = emptyList(),
            blockedSignatures = snapshot.shownSignatures,
            limit = BATCH_SIZE,
            dropCounts = dropCounts,
        )

        // 第二阶段：极端耗尽时，按“最久未看优先”软衰减回填，严格排除上一屏
        if (picked.size < MIN_FALLBACK_BATCH) {
            val pickedBvids = picked.mapTo(mutableSetOf()) { it.candidate.bvid }
            val fallbackPool = (snapshot.reserve + snapshot.archive)
                .distinctBy { it.bvid }
                .filter { it.bvid !in pickedBvids && it.bvid !in snapshot.previousBatchBvids }
            val effectivePool = if (fallbackPool.isNotEmpty()) {
                fallbackPool
            } else {
                snapshot.archive.filter { it.bvid !in pickedBvids }
            }
            if (effectivePool.isNotEmpty()) {
                val seenPenalty = buildSeenDecayPenalties(
                    candidates = effectivePool,
                    sessionShownAt = snapshot.shownAt,
                    persistentSeen = persistentSeen,
                    nowSeconds = now,
                )
                val scoredFallback = scorePrepared(
                    prepared = effectivePool,
                    context = context,
                    nowSeconds = now,
                    refreshSalt = currentRefreshNonce + 31,
                    seenAgePenaltyByBvid = seenPenalty,
                )
                val extra = selectWithExponentialDiversity(
                    scored = scoredFallback,
                    context = context,
                    existingTail = picked,
                    blockedSignatures = emptyList(),
                    limit = BATCH_SIZE - picked.size,
                    dropCounts = dropCounts,
                )
                picked = picked + extra
            }
        }

        val shouldPrefetch: Boolean
        synchronized(lock) {
            displayedPool.clear()
            displayedPool.addAll(picked)
            lastBatchBvids.clear()
            picked.forEach { item ->
                val bvid = item.candidate.bvid
                reservePool.remove(bvid)
                lastBatchBvids += bvid
                sessionShownAt[bvid] = now
                appendShownSignatureLocked(
                    DiscoverDeduplicator.signature(item.candidate.title, item.candidate.creatorId),
                )
            }
            trimSessionShownLocked()
            cachedAtSeconds = now
            shouldPrefetch = enableBackgroundPrefetch && reservePool.size < PREFETCH_THRESHOLD
        }

        seenStore.record(picked.map { it.candidate.bvid }, now)
        if (shouldPrefetch) {
            triggerBackgroundPrefetch(context)
        }

        return DiscoverFeedBatch(
            items = picked,
            fetchedCount = totalFetched,
            filteredCount = (totalFetched - picked.size).coerceAtLeast(0),
            dropCounts = dropCounts,
            hasMore = picked.isNotEmpty() || synchronized(lock) { reservePool.isNotEmpty() || archivePool.isNotEmpty() },
        )
    }

    /**
     * 触底自动续载：
     * - 优先直接从内存热缓冲池秒出下一批（零网络等待）；
     * - 余量不足时快速拉取下一波次（最多 2 波）；
     * - 极端深滑耗尽未看池时自动按“最久未看优先”软衰减回填（排除当前列表已有项），保证可持续下滑不断流。
     */
    suspend fun loadMore(): DiscoverFeedBatch {
        val now = nowSeconds()
        val context = contextLoader(now)
        val persistentSeen = seenStore.recentEntries(now, SEEN_WINDOW_SECONDS)
        val dropCounts = linkedMapOf<DiscoverDropReason, Int>()
        var totalFetched = 0

        val currentSalt = synchronized(lock) {
            refreshNonce++
            refreshNonce
        }

        val reserveUnseenNow = synchronized(lock) {
            reservePool.values.count { cand ->
                isStrictlyUnseen(cand.bvid, persistentSeen, context.recentHistoryBvids)
            }
        }

        if (reserveUnseenNow < LOAD_MORE_SIZE) {
            var wavesFetched = 0
            while (wavesFetched < 2) {
                val specs = planAndAdvanceWave(context)
                val raws = fetchWaveFast(specs)
                totalFetched += raws.size
                wavesFetched++
                ingestRawCandidates(specs, raws, now, dropCounts)
                synchronized(lock) {
                    if (raws.isNotEmpty()) lastWaveFetchAtSeconds = now
                }
                val unseenNow = synchronized(lock) {
                    reservePool.values.count { cand ->
                        isStrictlyUnseen(cand.bvid, persistentSeen, context.recentHistoryBvids)
                    }
                }
                if (unseenNow >= LOAD_MORE_SIZE || raws.isEmpty()) break
            }
        }

        val snapshot = synchronized(lock) {
            LoadMoreSnapshot(
                reserve = reservePool.values.toList(),
                archive = archivePool.values.toList(),
                displayedBvids = displayedPool.mapTo(mutableSetOf()) { it.candidate.bvid },
                tail = displayedPool.takeLast(8),
                shownAt = sessionShownAt.toMap(),
                shownSignatures = sessionShownSignatures.toList(),
            )
        }

        val unseen = snapshot.reserve.filter { cand ->
            cand.bvid !in snapshot.displayedBvids &&
                cand.bvid !in snapshot.shownAt &&
                cand.bvid !in persistentSeen &&
                cand.bvid !in context.recentHistoryBvids
        }

        val scored = scorePrepared(
            prepared = unseen,
            context = context,
            nowSeconds = now,
            refreshSalt = currentSalt + 7,
            seenAgePenaltyByBvid = emptyMap(),
        )
        var accepted = selectWithExponentialDiversity(
            scored = scored,
            context = context,
            existingTail = snapshot.tail,
            blockedSignatures = snapshot.shownSignatures,
            limit = LOAD_MORE_SIZE,
            dropCounts = dropCounts,
        )

        // 持续深滑兜底：若当前波次新内容仍不足，按最久未看优先补齐（严禁与当前已展示列表重复）
        if (accepted.size < MIN_LOAD_MORE_BATCH) {
            val alreadyPicked = snapshot.displayedBvids + accepted.map { it.candidate.bvid }
            val recyclePool = (snapshot.reserve + snapshot.archive)
                .distinctBy { it.bvid }
                .filter { it.bvid !in alreadyPicked }
            if (recyclePool.isNotEmpty()) {
                val seenPenalty = buildSeenDecayPenalties(
                    candidates = recyclePool,
                    sessionShownAt = snapshot.shownAt,
                    persistentSeen = persistentSeen,
                    nowSeconds = now,
                )
                val scoredRecycle = scorePrepared(
                    prepared = recyclePool,
                    context = context,
                    nowSeconds = now,
                    refreshSalt = currentSalt + 43,
                    seenAgePenaltyByBvid = seenPenalty,
                )
                val extra = selectWithExponentialDiversity(
                    scored = scoredRecycle,
                    context = context,
                    existingTail = (snapshot.tail + accepted).takeLast(8),
                    blockedSignatures = emptyList(),
                    limit = LOAD_MORE_SIZE - accepted.size,
                    dropCounts = dropCounts,
                )
                accepted = accepted + extra
            }
        }

        val shouldPrefetch: Boolean
        val canContinue: Boolean
        synchronized(lock) {
            displayedPool.addAll(accepted)
            accepted.forEach { item ->
                val bvid = item.candidate.bvid
                reservePool.remove(bvid)
                sessionShownAt[bvid] = now
                appendShownSignatureLocked(
                    DiscoverDeduplicator.signature(item.candidate.title, item.candidate.creatorId),
                )
            }
            trimSessionShownLocked()
            shouldPrefetch = enableBackgroundPrefetch && reservePool.size < PREFETCH_THRESHOLD
            canContinue = accepted.isNotEmpty() || reservePool.isNotEmpty() || totalFetched > 0
        }

        seenStore.record(accepted.map { it.candidate.bvid }, now)
        if (shouldPrefetch) {
            triggerBackgroundPrefetch(context)
        }

        return DiscoverFeedBatch(
            items = accepted,
            fetchedCount = totalFetched,
            filteredCount = (totalFetched - accepted.size).coerceAtLeast(0),
            dropCounts = dropCounts,
            hasMore = canContinue,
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
            val specs = DiscoverSources.planBanditWave(
                waveIndex = waveCursor,
                pullCounts = sourcePullCounts.toMap(),
                sourceRewards = sourceRewards.toMap(),
                topicAffinity = context.topicAffinityMap(),
                kindAffinity = context.kindAffinities,
            )
            waveCursor++
            specs.forEach { spec ->
                sourcePullCounts[spec.source.id] = (sourcePullCounts[spec.source.id] ?: 0) + 1
            }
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
                val existingReserve = reservePool[item.bvid]
                if (existingReserve == null ||
                    (item.kind == DiscoverSourceKind.OFFICIAL &&
                        existingReserve.kind != DiscoverSourceKind.OFFICIAL)
                ) {
                    reservePool[item.bvid] = item
                }
                val existingArchive = archivePool[item.bvid]
                if (existingArchive == null ||
                    (item.kind == DiscoverSourceKind.OFFICIAL &&
                        existingArchive.kind != DiscoverSourceKind.OFFICIAL)
                ) {
                    archivePool[item.bvid] = item
                }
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
        val localSigs = mutableListOf<DiscoverDeduplicator.TitleSignature>()
        val preOrdered = scored.sortedWith(
            compareByDescending<ScoredCandidate> { it.prepared.kind == DiscoverSourceKind.OFFICIAL }
                .thenByDescending { it.feedItem.score },
        )
        for (cand in preOrdered) {
            val sig = cand.prepared.signature
            val dupHistorical = blockedSignatures.any { DiscoverDeduplicator.isNearDuplicate(sig, it) } ||
                windowSigs.any { DiscoverDeduplicator.isNearDuplicate(sig, it) }
            val dupLocal = localSigs.any { DiscoverDeduplicator.isNearDuplicate(sig, it) }
            if (dupHistorical || dupLocal) {
                dropCounts[DiscoverDropReason.DUPLICATE] = (dropCounts[DiscoverDropReason.DUPLICATE] ?: 0) + 1
                continue
            }
            dedupedPool += cand
            localSigs += sig
        }

        val pool = dedupedPool.sortedByDescending { it.feedItem.score }.toMutableList()
        val picked = mutableListOf<DiscoverFeedItem>()
        val creatorCounts = mutableMapOf<Long, Int>()

        fun pickNext(relaxed: Boolean): Boolean {
            if (picked.size >= limit || pool.isEmpty()) return false
            var bestIdx = -1
            var bestScore = Float.NEGATIVE_INFINITY

            for (i in pool.indices) {
                val cand = pool[i]
                val item = cand.feedItem
                val mid = item.candidate.creatorId

                if (mid > 0L) {
                    val creatorCount = creatorCounts[mid] ?: 0
                    val maxPerBatch = if (relaxed) 3 else 2
                    if (creatorCount >= maxPerBatch) continue
                    val recentlyShown = windowItems.takeLast(CREATOR_MIN_GAP)
                        .any { it.candidate.creatorId == mid }
                    if (!relaxed && recentlyShown) continue
                }

                // 1. X-Algorithm AuthorDiversityScorer 指数衰减乘子
                val authorCount = if (mid > 0L) creatorCounts[mid] ?: 0 else 0
                val isWhitelistedCreator = mid in context.followedMids || mid in context.favoriteCreatorMids
                val authorMultiplier = if (isWhitelistedCreator) {
                    diversityMultiplier(decayFactor = 0.68f, floor = 0.30f, occurrences = authorCount)
                } else {
                    diversityMultiplier(decayFactor = 0.52f, floor = 0.15f, occurrences = authorCount)
                }

                // 2. 温和的连续同形态 / 同游戏衰减（仅防连续扎堆，不做任何全局占比配额）
                val recentWindow = windowItems.takeLast(3)
                var topicStreak = 0
                var kindStreak = 0
                for (w in recentWindow.asReversed()) {
                    if (w.topic == item.topic) topicStreak++ else break
                }
                for (w in recentWindow.asReversed()) {
                    if (w.sourceKind == item.sourceKind) kindStreak++ else break
                }
                val topicStreakMultiplier = diversityMultiplier(
                    decayFactor = 0.86f,
                    floor = 0.62f,
                    occurrences = topicStreak,
                )
                val kindStreakMultiplier = diversityMultiplier(
                    decayFactor = 0.88f,
                    floor = 0.65f,
                    occurrences = kindStreak,
                )

                // 3. 邻近标题语义相似轻度排斥（MMR）
                val maxTitleSim = windowSigs.takeLast(6)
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
        val previousBatchBvids: Set<String>,
    )

    private data class LoadMoreSnapshot(
        val reserve: List<PreparedCandidate>,
        val archive: List<PreparedCandidate>,
        val displayedBvids: Set<String>,
        val tail: List<DiscoverFeedItem>,
        val shownAt: Map<String, Long>,
        val shownSignatures: List<DiscoverDeduplicator.TitleSignature>,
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
