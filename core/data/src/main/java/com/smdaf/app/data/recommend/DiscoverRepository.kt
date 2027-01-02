package com.smdaf.app.data.recommend

import com.smdaf.app.data.author.AuthorRepository
import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.data.bilibili.BilibiliAppSearchClient
import com.smdaf.app.data.bilibili.BilibiliSearchRepository
import com.smdaf.app.data.bilibili.LoginRequiredException
import com.smdaf.app.data.bilibili.WebRecommendPage
import com.smdaf.app.data.bilibili.parseDurationSeconds
import com.smdaf.app.data.feed.CreatorGroupStore
import com.smdaf.app.data.feed.FollowingRepository
import com.smdaf.app.data.library.LibraryStore
import com.smdaf.app.data.local.WatchTelemetryDao
import com.smdaf.app.data.local.WatchTelemetryEntity
import com.smdaf.app.domain.DiscoverDropReason
import com.smdaf.app.domain.DiscoverFeedBatch
import com.smdaf.app.domain.DiscoverFeedItem
import com.smdaf.app.domain.DiscoverFeedMode
import com.smdaf.app.domain.GENERAL_DISCOVER_TOPIC_ID
import com.smdaf.app.domain.LocalDiscoverFeedback
import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.UserPreferenceConfig
import com.smdaf.app.domain.VideoStat
import com.smdaf.app.domain.VideoTag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.tanh
import kotlin.random.Random

/**
 * 发现页双模式推送仓库：
 * - 关闭应用内推送：直连 B 站网页端登录首页推荐（不附加任何心跳/完播上报）；
 * - 开启应用内推送：严格零 B 站推流依赖，采用广域搜索(42/页) + 联想词 + 标签扩散(tag/top & tag/detail)
 *   + 多跳相关视频与多源竖屏扩散 -> 局部图谱 PPR/IDF/NPMI -> 端侧轻量混合神经网 + OOD 门控 + 滑窗 DPP 重排。
 */
class DiscoverRepository internal constructor(
    private val fetchSearch: suspend (query: String, order: String, page: Int, recallSource: RecallSource, pageSize: Int) -> List<RecommendationCandidate>,
    private val contextLoader: suspend (nowSec: Long) -> DiscoveryContext,
    private val seenStore: DiscoverSeenTracker,
    private val modeProvider: () -> DiscoverFeedMode = { DiscoverFeedMode.LOCAL_ENGINE },
    private val hasWebLogin: () -> Boolean = { false },
    private val fetchWebRecommend: (suspend (freshIdx: Int, freshIdx1h: Int, pageSize: Int, freshType: Int, brush: Int, fetchRow: Int, uniqId: String, lastShowlist: List<String>) -> WebRecommendPage)? = null,
    private val fetchRelated: (suspend (bvid: String) -> List<RecommendationCandidate>)? = null,
    private val fetchTagTop: (suspend (tagId: Long, tagName: String, page: Int, pageSize: Int) -> List<RecommendationCandidate>)? = null,
    private val fetchTagLatest: (suspend (tagId: Long, tagName: String, page: Int, pageSize: Int) -> List<RecommendationCandidate>)? = null,
    private val resolveTagInfo: (suspend (tagName: String) -> Pair<VideoTag, Long>?)? = null,
    private val fetchSuggestTerms: (suspend (term: String) -> List<String>)? = null,
    private val fetchCreator: (suspend (mid: Long, page: Int, pageSize: Int) -> List<RecommendationCandidate>)? = null,
    private val metadataStore: VideoMetadataTracker? = null,
    internal val neuralRanker: LocalNeuralRanker = LocalNeuralRanker(),
    private val modelFile: File? = null,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val sourceTimeoutMs: Long = 3_600L,
    private val softDeadlineMs: Long = 1_500L,
    private val hardWaveDeadlineMs: Long = 3_200L,
    private val contextCacheTtlSeconds: Long = 0L,
    private val enableBackgroundPrefetch: Boolean = false,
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
        metadataStore: VideoMetadataTracker? = null,
        neuralRanker: LocalNeuralRanker = LocalNeuralRanker(),
        modelFile: File? = null,
        modeProvider: () -> DiscoverFeedMode = { DiscoverFeedMode.LOCAL_ENGINE },
    ) : this(
        fetchSearch = { q, o, p, s, ps ->
            searchRepository?.searchRecommendationCandidates(q, o, p, s, pageSize = ps)
                ?: api.searchRecommendationCandidates(q, o, p, s, pageSize = ps)
        },
        contextLoader = { loadUserContext(library, following, authors, prefs, seenStore, creatorGroups, watchTelemetryDao, metadataStore, it) },
        seenStore = seenStore,
        modeProvider = modeProvider,
        hasWebLogin = api::hasSessionCookie,
        fetchWebRecommend = api::webRecommendFeed,
        fetchRelated = api::relatedVideos,
        fetchTagTop = api::tagTopVideos,
        fetchTagLatest = api::tagDetailLatestVideos,
        resolveTagInfo = api::resolveTagInfo,
        fetchSuggestTerms = api::searchSuggestTerms,
        fetchCreator = { mid, page, ps ->
            val fromCursor = if (page == 1 && appSearch != null) {
                runCatching { appSearch.fetchSpaceArchiveCursor(mid, pageSize = ps).items }.getOrNull()?.takeIf { it.isNotEmpty() }
            } else null
            fromCursor ?: authors.videosPage(mid, page, ps).let { r ->
                r.videos.map { v ->
                    RecommendationCandidate(
                        bvid = v.bvid, title = v.title, creatorName = v.creatorName.ifBlank { r.profile.name },
                        creatorId = v.creatorId.takeIf { it > 0L } ?: mid, creatorAvatar = v.creatorAvatar.ifBlank { r.profile.avatarUrl },
                        creatorOfficialTitle = r.profile.officialTitle, isOfficialAccount = r.profile.officialTitle.contains("官方"),
                        coverUrl = v.coverUrl, durationSeconds = parseDurationSeconds(v.durationText), durationText = v.durationText,
                        publishedAtEpochSeconds = v.publishedAtEpochSeconds, stat = VideoStat(view = v.viewCount, danmaku = v.danmakuCount),
                        recallSource = RecallSource.CREATOR_SPACE,
                    )
                }
            }
        },
        metadataStore = metadataStore,
        neuralRanker = neuralRanker,
        modelFile = modelFile,
        contextCacheTtlSeconds = 60L,
        enableBackgroundPrefetch = true,
    )

    private data class RecallSourceSpec(
        val id: String,
        val channel: RecallChannel,
        val queryKey: String = "",
        val fetch: suspend (page: Int, order: String) -> List<RecommendationCandidate>,
    )
    private data class Cursor(val orderIdx: Int = 0, val page: Int = 1, val lowYield: Int = 0, val skipUntil: Int = 0)
    private data class Prepared(
        val candidate: RecommendationCandidate,
        val channel: RecallChannel,
        val primaryTag: String,
        val craftDelta: Float,
        val sig: DiscoverDeduplicator.TitleSignature,
        val hitMask: Int,
    ) { val multiHitCount: Int get() = Integer.bitCount(hitMask) }

    private val lock = Any()
    private val modelIoMutex = Mutex()
    private val fetchSem = Semaphore(7)
    private val searchSem = Semaphore(3)
    private val graph = LocalInterestGraph()
    private val oodGate = MultiPrototypeOodGate()
    private val bandit = ChannelBandit()
    @Volatile private var modelLoaded = false
    private var updatesSinceSave = 0
    private var prefetchJob: Job? = null

    // Local engine state
    private val displayedPool = mutableListOf<DiscoverFeedItem>()
    private val candidatePool = linkedMapOf<String, Prepared>()
    private val sessionShownAt = linkedMapOf<String, Long>()
    private val sessionShownSigs = ArrayDeque<DiscoverDeduplicator.TitleSignature>()
    private val lastBatchBvids = HashSet<String>()
    private val sourceCursors = HashMap<String, Cursor>()
    private val queryPulls = HashMap<String, Int>()
    private val discoveredVerticalSeeds = ArrayDeque<Pair<String, Long>>() // bvid to creatorId
    private val itemChannels = HashMap<String, RecallChannel>()
    private var cachedContext: DiscoveryContext? = null; private var contextCachedAt = 0L
    private var lastPrefConfig: UserPreferenceConfig? = null; private var waveCursor = 0; private var cachedAt = 0L; private var lastWaveAt = 0L

    // Web feed state (Bilibili logged-in home feed)
    private var webFreshIdx = 1; private var webFreshIdx1h = 1; private var webFetchRow = 1; private var webHourAnchor = 0L
    private var webUniqId = randomUniqId(); private var webLastShowlist = emptyList<String>()
    private val webSeenBvids = LinkedHashSet<String>()
    private val webDisplayed = mutableListOf<DiscoverFeedItem>()
    private var webEmptyStreak = 0

    suspend fun refresh(force: Boolean = false, mode: DiscoverFeedMode = modeProvider()): DiscoverFeedBatch = withContext(Dispatchers.Default) {
        ensureModelLoaded()
        val now = nowSeconds()
        if (mode == DiscoverFeedMode.BILIBILI_WEB) return@withContext nextWebBatch(now, append = false, force = force)
        synchronized(lock) { if (!force && displayedPool.isNotEmpty() && now - cachedAt < CACHE_TTL_SEC) return@withContext DiscoverFeedBatch(displayedPool.toList(), hasMore = true) }
        nextLocalBatch(now, append = false, force = force)
    }

    suspend fun loadMore(mode: DiscoverFeedMode = modeProvider()): DiscoverFeedBatch = withContext(Dispatchers.Default) {
        ensureModelLoaded()
        val now = nowSeconds()
        if (mode == DiscoverFeedMode.BILIBILI_WEB) return@withContext nextWebBatch(now, append = true, force = false)
        nextLocalBatch(now, append = true, force = false)
    }

    /** 设置页偏好/关键词变更后立即清空上下文与候选池，避免 60s 缓存延迟生效。 */
    fun invalidatePreferenceContext() = synchronized(lock) {
        prefetchJob?.cancel(); prefetchJob = null
        cachedContext = null; contextCachedAt = 0L
        candidatePool.clear(); sourceCursors.clear(); queryPulls.clear()
        cachedAt = 0L; lastWaveAt = 0L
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
        if (feedback == LocalDiscoverFeedback.DISLIKE) evictFromPools { it.bvid == bvid }
        synchronized(lock) { cachedContext = null; contextCachedAt = 0L }
        seenStore.setFeedback(DiscoverExposureRecord(bvid, creatorId, sig.canonical, topicId.ifBlank { GENERAL_DISCOVER_TOPIC_ID }), feedback, nowSeconds())
        if (feedback != LocalDiscoverFeedback.NONE) {
            observeExplicitSignal(bvid, creatorId, title, isPositive = feedback == LocalDiscoverFeedback.LIKE, weight = 1.6f)
        }
    }

    suspend fun markInterested(item: DiscoverFeedItem) = with(item.candidate) { setLocalFeedback(bvid, title, creatorId, resolvedIsVertical, item.topicId, LocalDiscoverFeedback.LIKE) }
    suspend fun markNotInterested(item: DiscoverFeedItem) = with(item.candidate) { setLocalFeedback(bvid, title, creatorId, resolvedIsVertical, item.topicId, LocalDiscoverFeedback.DISLIKE) }

    suspend fun blockCreator(creatorId: Long, creatorName: String) {
        if (creatorId <= 0L) return
        evictFromPools { it.creatorId == creatorId }
        synchronized(lock) { cachedContext = null; contextCachedAt = 0L }
        seenStore.blockCreator(creatorId, creatorName, nowSeconds())
    }

    /** 接入观看进度遥测（D2Q 时长去偏 + 神经网在线学习 + 渠道/格式 Bandit 更新，纯本机不上报）。 */
    suspend fun observeWatchProgress(bvid: String, creatorId: Long, title: String, watchedMs: Long, durationMs: Long, completed: Boolean) {
        if (bvid.isBlank() || durationMs <= 0L) return
        ensureModelLoaded()
        val meta = metadataStore?.getByBvids(listOf(bvid))?.get(bvid)
        val durSec = (durationMs / 1000L).coerceAtLeast(meta?.durationSec ?: 0L)
        val isVert = meta?.isVertical == true
        val tags = meta?.tags.orEmpty()
        val reward = neuralRanker.computeD2qReward(
            watchedSec = if (completed) durSec.toFloat() else (watchedMs / 1000f),
            durationSec = durSec,
        )
        applyOnlineUpdate(bvid, creatorId, title.ifBlank { meta?.title.orEmpty() }, tags, meta?.tname.orEmpty(), isVert, durSec, reward, explicitDislike = false, weight = if (completed) 1.3f else 0.85f)
    }

    /** 接入点赞/收藏/本机显式正负反馈，并按级联曝光规则对上方被跳过条目施加成对 BPR。 */
    suspend fun observeExplicitSignal(bvid: String, creatorId: Long, title: String, isPositive: Boolean, weight: Float = 1.4f) {
        if (bvid.isBlank()) return
        ensureModelLoaded()
        val meta = metadataStore?.getByBvids(listOf(bvid))?.get(bvid)
        val cand = synchronized(lock) { candidatePool[bvid]?.candidate ?: displayedPool.firstOrNull { it.candidate.bvid == bvid }?.candidate }
        val tags = meta?.tags?.takeIf { it.isNotEmpty() } ?: cand?.resolvedTagNames.orEmpty()
        val isVert = meta?.isVertical == true || cand?.resolvedIsVertical == true
        val durSec = meta?.durationSec?.takeIf { it > 0L } ?: cand?.durationSeconds ?: 0L
        applyOnlineUpdate(bvid, creatorId, title.ifBlank { cand?.title ?: meta?.title.orEmpty() }, tags, meta?.tname ?: cand?.tname.orEmpty(), isVert, durSec, if (isPositive) 1f else 0f, !isPositive, weight)
    }

    fun clearSession() = synchronized(lock) {
        prefetchJob?.cancel(); prefetchJob = null
        displayedPool.clear(); candidatePool.clear(); sessionShownAt.clear(); sessionShownSigs.clear()
        lastBatchBvids.clear(); sourceCursors.clear(); queryPulls.clear(); discoveredVerticalSeeds.clear(); itemChannels.clear()
        cachedContext = null; contextCachedAt = 0L; waveCursor = 0; cachedAt = 0L; lastWaveAt = 0L
        webDisplayed.clear(); webSeenBvids.clear(); webLastShowlist = emptyList(); webFetchRow = 1; webEmptyStreak = 0
    }

    private suspend fun nextWebBatch(now: Long, append: Boolean, force: Boolean): DiscoverFeedBatch {
        if (!hasWebLogin()) {
            synchronized(lock) { webDisplayed.clear(); webSeenBvids.clear(); webLastShowlist = emptyList() }
            return DiscoverFeedBatch(items = emptyList(), hasMore = false, requiresLogin = true)
        }
        val fetcher = fetchWebRecommend ?: return DiscoverFeedBatch(items = emptyList(), hasMore = false)
        synchronized(lock) {
            if (!append && !force && webDisplayed.isNotEmpty()) return DiscoverFeedBatch(webDisplayed.toList(), hasMore = webEmptyStreak < 3)
            if (webHourAnchor == 0L || now - webHourAnchor >= 3_600L) { webHourAnchor = now; webFreshIdx1h = 1 }
            if (!append) { webFetchRow = 1; webEmptyStreak = 0 }
        }
        val (idx, idx1h, row, uniq, showlist) = synchronized(lock) {
            WebCursor(webFreshIdx, webFreshIdx1h, webFetchRow, webUniqId, webLastShowlist)
        }
        val page = try {
            fetcher(idx, idx1h, 24, if (append) 4 else 3, idx, row, uniq, showlist)
        } catch (_: LoginRequiredException) {
            synchronized(lock) { webDisplayed.clear(); webSeenBvids.clear(); webLastShowlist = emptyList(); webEmptyStreak = 0 }
            return DiscoverFeedBatch(items = emptyList(), hasMore = false, requiresLogin = true)
        }
        val blocked = seenStore.blockedCreatorIds(); val disliked = seenStore.notInterestedBvids()
        val picked = synchronized(lock) {
            webFreshIdx++; webFreshIdx1h++; webFetchRow += 3
            if (page.showlistTokens.isNotEmpty()) webLastShowlist = page.showlistTokens.take(24)
            if (!append) { webDisplayed.clear(); webSeenBvids.clear() }
            val fresh = page.items.filter { c ->
                c.bvid !in disliked && (c.creatorId <= 0L || c.creatorId !in blocked) && webSeenBvids.add(c.bvid)
            }.map { c -> DiscoverFeedItem(c, c.tname.ifBlank { GENERAL_DISCOVER_TOPIC_ID }, 50f, 50f) }
            webDisplayed.addAll(fresh)
            while (webDisplayed.size > MAX_DISPLAYED) webDisplayed.removeAt(0)
            webEmptyStreak = if (fresh.isEmpty()) webEmptyStreak + 1 else 0
            fresh
        }
        return DiscoverFeedBatch(picked, fetchedCount = page.items.size, hasMore = webEmptyStreak < 3, requiresLogin = false)
    }

    private suspend fun nextLocalBatch(now: Long, append: Boolean, force: Boolean): DiscoverFeedBatch {
        val limit = if (append) 20 else 24
        val ctx = synchronized(lock) { if (force) null else cachedContext?.takeIf { contextCacheTtlSeconds > 0L && now - contextCachedAt < contextCacheTtlSeconds } }
            ?: contextLoader(now).also { synchronized(lock) { cachedContext = it; contextCachedAt = now } }
        currentCoroutineContext().ensureActive()

        val strategy = PresetStrategies.resolve(ctx.config)
        synchronized(lock) {
            val prevCfg = lastPrefConfig
            if (prevCfg != null && (prevCfg.selectedPresets != ctx.config.selectedPresets ||
                    prevCfg.customKeywords != ctx.config.customKeywords ||
                    prevCfg.excludedKeywords != ctx.config.excludedKeywords ||
                    prevCfg.topicRules != ctx.config.topicRules)
            ) {
                candidatePool.clear(); sourceCursors.clear(); queryPulls.clear()
            }
            lastPrefConfig = ctx.config
        }
        val ppr = hydrateGraphAndGate(ctx, strategy, now)
        val persistentSeen = seenStore.recentEntries(now, SEEN_WINDOW_SEC)
        val persistentSigs = seenStore.recentTitleSignatures(now, SEEN_WINDOW_SEC).map { DiscoverDeduplicator.fromCanonical(it.canonical, it.creatorId) }
        val disliked = seenStore.notInterestedBvids(); val blocked = seenStore.blockedCreatorIds()
        val drops = linkedMapOf<DiscoverDropReason, Int>()
        var fetched = 0; var wavesRun = 0

        fun isUnseen(p: Prepared, shownAt: Map<String, Long>, excl: Set<String>) =
            p.candidate.bvid !in shownAt && p.candidate.bvid !in persistentSeen && p.candidate.bvid !in ctx.recentHistoryBvids &&
                p.candidate.bvid !in excl && p.candidate.bvid !in disliked && (p.candidate.creatorId <= 0L || p.candidate.creatorId !in blocked)

        fun unseenCount(): Int = synchronized(lock) { candidatePool.values.count { isUnseen(it, sessionShownAt, lastBatchBvids) } }

        suspend fun pullWave(): Boolean {
            wavesRun++
            val waveIdx = synchronized(lock) { waveCursor++ }
            val sources = buildWaveSources(ctx, strategy, ppr, waveIdx)
            val (raws, completedIds) = executeWave(sources, waveIdx)
            fetched += raws.size
            ingestWave(sources, raws, completedIds, waveIdx, now, persistentSeen, disliked, blocked, drops)
            if (raws.isNotEmpty()) synchronized(lock) { lastWaveAt = now }
            return raws.isNotEmpty()
        }

        if ((!append && synchronized(lock) { now - lastWaveAt >= 180L }) || unseenCount() < limit + 8) {
            while (wavesRun < 2) if (!pullWave() || unseenCount() >= limit + 8) break
        }

        val conceptVecs = strategy.allPositiveConcepts.map { neuralRanker.hybridEmbedding(FeatureHasher.encodeConcept(it)) }
        val batchExploreVec = neuralRanker.sampleExplorationVector()
        val targetVertRatio = bandit.sampleVerticalRatio(strategy.verticalRatioBounds)

        fun rankAndSelect(items: List<Prepared>, tail: List<DiscoverFeedItem>, blockedSigs: List<DiscoverDeduplicator.TitleSignature>, maxOut: Int, penalties: Map<String, Float> = emptyMap()): List<DiscoverFeedItem> {
            val dppIn = ArrayList<DppItem<DiscoverFeedItem>>(items.size)
            var explorePasses = 0
            val maxExplore = (maxOut / 8).coerceAtLeast(1)
            for (p in items) {
                val c = p.candidate
                val feat = FeatureHasher.extract(c, graph::idf)
                val hybrid = neuralRanker.hybridEmbedding(feat)
                val pprV = ppr.videoScores[c.bvid] ?: 0f
                val pprT = c.resolvedTagNames.maxOfOrNull { ppr.tagScores[FeatureHasher.normalizeTag(it)] ?: 0f } ?: 0f
                val pprU = ppr.creatorScores[c.creatorId] ?: 0f
                val graphProx = maxOf(pprV, pprT * 0.8f, pprU * 0.6f)
                val verdict = oodGate.evaluate(
                    vec = hybrid, title = c.title, tags = c.resolvedTagNames, excludedKeywords = strategy.excludedKeywords,
                    recallSource = c.recallSource, isFollowed = c.isFollowed || c.creatorId in ctx.followedMids,
                    multiHit = p.multiHitCount, graphProximity = graphProx, nowSec = now, allowExplore = explorePasses < maxExplore,
                )
                if (verdict.rejected) {
                    val dr = verdict.reason ?: DiscoverDropReason.OUT_OF_PROFILE
                    drops[dr] = (drops[dr] ?: 0) + 1
                    continue
                }
                if (verdict.posSim < 0.11f && !c.isFollowed && p.multiHitCount < 2) explorePasses++

                val conceptCos = conceptVecs.maxOfOrNull { FeatureHasher.cosine(hybrid, it) } ?: 0f
                val quality = computeQuality(c, strategy, now, p.craftDelta)
                val dense = buildDense(c, quality, strategy, now, pprV, pprT, pprU, p.multiHitCount, verdict.posSim, verdict.negSim, conceptCos, ctx.creatorAffinity(c.creatorId))
                val scored = neuralRanker.score(feat, dense, conceptCosine = conceptCos, explorationVec = batchExploreVec)
                val blended = (scored.score * 0.52f + quality * 0.36f + (p.multiHitCount - 1).coerceIn(0, 3) * 4.5f +
                    ctx.creatorAffinity(c.creatorId) * 10f + (if (c.isOfficialAccount) strategy.officialPrior * 35f else 0f) - (penalties[c.bvid] ?: 0f)).coerceIn(0f, 100f)
                val feedItem = DiscoverFeedItem(c, p.primaryTag.ifBlank { GENERAL_DISCOVER_TOPIC_ID }, blended, quality)
                dppIn += DppItem(feedItem, c.bvid, c.creatorId, p.primaryTag, c.resolvedIsVertical, blended, hybrid, p.sig)
            }
            val tailDpp = tail.map { it ->
                val f = FeatureHasher.extract(it.candidate, graph::idf)
                DppItem(it, it.candidate.bvid, it.candidate.creatorId, it.topicId, it.candidate.resolvedIsVertical, it.score, neuralRanker.hybridEmbedding(f), DiscoverDeduplicator.signature(it.candidate.title, it.candidate.creatorId))
            }
            return SlidingWindowDppReranker.select(dppIn, maxOut, tailDpp, blockedSigs, targetVertRatio, strategy.verticalRatioBounds, drops)
        }

        fun pickFromPool(): Pair<Int, MutableList<DiscoverFeedItem>> {
            val (pool, shownAt, sigs, excl, tail) = synchronized(lock) {
                PoolSnap(candidatePool.values.toList(), sessionShownAt.toMap(), sessionShownSigs.toList(),
                    if (append) displayedPool.mapTo(HashSet()) { it.candidate.bvid } else lastBatchBvids.toSet(),
                    if (append) displayedPool.takeLast(8) else emptyList())
            }
            if (!append && pool.isEmpty()) throw IllegalStateException("发现页暂时无法连接，请稍后重试")
            val seenCanon = sigs.mapTo(HashSet(sigs.size)) { it.canonical }
            val unseen = pool.filter { isUnseen(it, shownAt, excl) }
            val picked = rankAndSelect(unseen, tail, sigs + persistentSigs.filter { it.canonical.isNotEmpty() && it.canonical !in seenCanon }, limit).toMutableList()
            return (pool.size - unseen.size) to picked
        }

        var (seenDropped, picked) = pickFromPool()
        if (picked.size < limit && wavesRun < 2 && pullWave()) pickFromPool().let { seenDropped = it.first; picked = it.second }
        if (!append && seenDropped > 0) drops[DiscoverDropReason.SEEN] = (drops[DiscoverDropReason.SEEN] ?: 0) + seenDropped

        if (picked.size < if (append) 10 else 12) {
            val (pool, shownAt, _, excl, tail) = synchronized(lock) {
                PoolSnap(candidatePool.values.toList(), sessionShownAt.toMap(), emptyList(),
                    if (append) displayedPool.mapTo(HashSet()) { it.candidate.bvid } else lastBatchBvids.toSet(),
                    if (append) displayedPool.takeLast(8) else emptyList())
            }
            val pickedIds = picked.mapTo(HashSet()) { it.candidate.bvid }
            val recycle = pool.filter { it.candidate.bvid !in pickedIds && it.candidate.bvid !in excl && it.candidate.bvid !in disliked && (it.candidate.creatorId <= 0L || it.candidate.creatorId !in blocked) }
                .ifEmpty { if (!append) pool.filter { it.candidate.bvid !in pickedIds && it.candidate.bvid !in disliked && (it.candidate.creatorId <= 0L || it.candidate.creatorId !in blocked) } else emptyList() }
            val penalties = recycle.associate { p ->
                val s = maxOf(shownAt[p.candidate.bvid] ?: 0L, persistentSeen[p.candidate.bvid] ?: 0L)
                p.candidate.bvid to if (s > 0L) 12f + (1f - (now - s).coerceAtLeast(0L) / SEEN_WINDOW_SEC.toFloat()).coerceIn(0f, 1f) * 35f else 0f
            }
            picked += rankAndSelect(recycle, if (append) (tail + picked).takeLast(8) else picked, emptyList(), limit - picked.size, penalties)
        }

        val records = ArrayList<DiscoverExposureRecord>(picked.size)
        val jc = currentCoroutineContext()
        val shouldPrefetch: Boolean; val hasMore: Boolean
        synchronized(lock) {
            jc.ensureActive()
            if (!append) { displayedPool.clear(); lastBatchBvids.clear(); lastBatchBvids.addAll(picked.map { it.candidate.bvid }); cachedAt = now }
            displayedPool.addAll(picked)
            while (displayedPool.size > MAX_DISPLAYED) displayedPool.removeAt(0)
            for (item in picked) {
                val c = item.candidate
                val sig = candidatePool[c.bvid]?.sig ?: DiscoverDeduplicator.signature(c.title, c.creatorId)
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
            val wIdx = synchronized(lock) { waveCursor++ }
            val srcs = buildWaveSources(ctx, strategy, ppr, wIdx)
            val (raws, done) = executeWave(srcs, wIdx)
            if (raws.isNotEmpty()) {
                val t = nowSeconds()
                ingestWave(srcs, raws, done, wIdx, t, seenStore.recentEntries(t, SEEN_WINDOW_SEC), seenStore.notInterestedBvids(), seenStore.blockedCreatorIds(), linkedMapOf())
                synchronized(lock) { lastWaveAt = t }
            }
        }
        return DiscoverFeedBatch(picked, fetched, (fetched - picked.size).coerceAtLeast(0), drops, hasMore, requiresLogin = false)
    }

    private fun hydrateGraphAndGate(ctx: DiscoveryContext, strategy: PreferenceStrategy, nowSec: Long): PprResult {
        ctx.observedMeta.forEach { m -> graph.observeVideo(m.bvid, m.creatorId, m.tags, m.tagIds, m.tname) }
        graph.registerConcepts(strategy.allPositiveConcepts)
        val vSeeds = HashMap<String, Float>()
        ctx.positiveVideos.forEach { (id, w) -> vSeeds[id] = maxOf(vSeeds[id] ?: 0f, w) }
        val cSeeds = HashMap<Long, Float>()
        ctx.creatorAffinities.forEach { (mid, aff) -> if (aff > 0.15f) cSeeds[mid] = aff }
        val conceptSeeds = strategy.allPositiveConcepts.associateWith { 1.0f }
        val ppr = graph.computePpr(PprSeeds(vSeeds, cSeeds, emptyMap(), conceptSeeds))

        oodGate.syncConcepts(strategy.allPositiveConcepts.map { neuralRanker.hybridEmbedding(FeatureHasher.encodeConcept(it)) }, nowSec)
        ctx.positiveSamples.take(24).forEach { s ->
            val f = FeatureHasher.extract(s.title, s.tags, s.tname, s.creatorId, s.isVertical, s.durationSec, graph::idf)
            oodGate.observePositive(neuralRanker.hybridEmbedding(f), s.weight, nowSec)
        }
        ctx.negativeSamples.take(16).forEach { s ->
            val f = FeatureHasher.extract(s.title, s.tags, s.tname, s.creatorId, s.isVertical, s.durationSec, graph::idf)
            oodGate.observeNegative(neuralRanker.hybridEmbedding(f), explicitDislike = true, s.weight, nowSec)
        }
        return ppr
    }

    private suspend fun buildWaveSources(ctx: DiscoveryContext, strategy: PreferenceStrategy, ppr: PprResult, waveIdx: Int): List<RecallSourceSpec> {
        val suggestLoader = fetchSuggestTerms
        val suggestTerms = if (suggestLoader != null && waveIdx % 2 == 0) {
            val anchor = (strategy.customKeywords + ppr.tagScores.entries.sortedByDescending { it.value }.map { it.key } + strategy.conceptKeywords)
                .firstOrNull { it.length >= 2 }
            if (anchor != null) runCatching { withTimeoutOrNull(900L) { suggestLoader.invoke(anchor) } }.getOrNull().orEmpty().take(4) else emptyList()
        } else emptyList()

        val plan = graph.planExpansion(ppr, strategy, ctx.recentSearchQueries, suggestTerms, synchronized(lock) { queryPulls.toMap() }, maxQueries = 8, maxTags = 6)

        // Resolve up to 2 unknown tagIds per wave for fast WBI-free tag/top & tag/detail diffusion
        val resolvedTagTargets = ArrayList<TagDiffusionTarget>(plan.tagTargets.size)
        val cachedTagIds = metadataStore?.lookupTagIds(plan.tagTargets.map { it.tag }).orEmpty()
        var resolvedBudget = 2
        val newTagInfos = mutableListOf<Pair<VideoTag, Long>>()
        val tagResolver = resolveTagInfo
        for (t in plan.tagTargets) {
            val knownId = t.tagId.takeIf { it > 0L } ?: cachedTagIds[t.tag] ?: graph.tagIdOf(t.tag)
            if (knownId > 0L) {
                resolvedTagTargets += t.copy(tagId = knownId)
            } else if (resolvedBudget > 0 && tagResolver != null) {
                resolvedBudget--
                val info = runCatching { withTimeoutOrNull(900L) { tagResolver.invoke(t.tag) } }.getOrNull()
                if (info != null && info.first.id > 0L) {
                    newTagInfos += info
                    resolvedTagTargets += t.copy(tagId = info.first.id)
                }
            }
        }
        if (newTagInfos.isNotEmpty()) runCatching { metadataStore?.saveTagIds(newTagInfos, nowSeconds()) }

        val sources = ArrayList<RecallSourceSpec>(10)
        // 1. Multi-hop related seeds (diverse main seeds)
        fetchRelated?.let { loader ->
            val mainSeeds = ctx.relatedSeedBvids
            if (mainSeeds.isNotEmpty()) {
                val off = (waveIdx * 2) % mainSeeds.size
                (mainSeeds.drop(off) + mainSeeds.take(off)).take(2).forEach { bvid ->
                    sources += RecallSourceSpec("rel_$bvid", RecallChannel.RELATED_MAIN) { _, _ -> loader(bvid) }
                }
            }
            // 2. Rotating multi-source vertical seed pool (watched vertical + 2-hop discovered vertical across distinct creators)
            val vertPool = buildList {
                val seenC = HashSet<Long>(); val seenB = HashSet<String>()
                fun addSeed(bvid: String, cid: Long) { if (bvid.isNotBlank() && seenB.add(bvid) && (cid <= 0L || seenC.add(cid))) add(bvid) }
                ctx.verticalSeedBvids.forEach { addSeed(it.first, it.second) }
                synchronized(lock) { discoveredVerticalSeeds.toList() }.forEach { addSeed(it.first, it.second) }
            }
            if (vertPool.isNotEmpty()) {
                val off = (waveIdx * 2) % vertPool.size
                (vertPool.drop(off) + vertPool.take(off)).take(2).forEach { bvid ->
                    sources += RecallSourceSpec("vrel_$bvid", RecallChannel.RELATED_VERTICAL) { _, _ -> loader(bvid) }
                }
            }
        }

        // 3. Tag Diffusion (WBI-free, 50/call with real vertical dimensions!)
        if (resolvedTagTargets.isNotEmpty()) {
            val topTarget = resolvedTagTargets[waveIdx % resolvedTagTargets.size]
            fetchTagTop?.let { loader ->
                sources += RecallSourceSpec("ttop_${topTarget.tagId}", RecallChannel.TAG_TOP) { p, _ -> loader(topTarget.tagId, topTarget.tag, p, 50) }
            }
            val latestTarget = resolvedTagTargets[(waveIdx + 1) % resolvedTagTargets.size]
            fetchTagLatest?.let { loader ->
                sources += RecallSourceSpec("tnew_${latestTarget.tagId}", RecallChannel.TAG_LATEST) { p, _ -> loader(latestTarget.tagId, latestTarget.tag, p, 30) }
            }
        }

        // 4. Fast Wide Search (42/call, 3-tier dynamic queries; neutral cold-start only if completely blank user)
        val queries = plan.queries.ifEmpty {
            if (!strategy.hasExplicitPreference && ctx.positiveVideos.isEmpty()) {
                NEUTRAL_COLD_QUERIES.mapIndexed { idx, q -> PlannedQuery(q, QueryTier.EXPLORATION_NOVELTY, q, 1f - idx * 0.05f) }
            } else emptyList()
        }
        queries.sortedByDescending { q ->
            val ch = when (q.tier) { QueryTier.PRECISION_PAIR -> RecallChannel.SEARCH_EXPLOIT; QueryTier.PREFERENCE_GUIDED -> RecallChannel.SEARCH_PREF; QueryTier.EXPLORATION_NOVELTY -> RecallChannel.SEARCH_EXPLORE }
            q.priority + bandit.sampleChannelScore(ch) * 0.45f
        }.take(4).forEach { q ->
            val ch = when (q.tier) { QueryTier.PRECISION_PAIR -> RecallChannel.SEARCH_EXPLOIT; QueryTier.PREFERENCE_GUIDED -> RecallChannel.SEARCH_PREF; QueryTier.EXPLORATION_NOVELTY -> RecallChannel.SEARCH_EXPLORE }
            val rs = if (q.tier == QueryTier.EXPLORATION_NOVELTY) RecallSource.DYNAMIC_SEARCH else RecallSource.TAG_SEARCH
            sources += RecallSourceSpec("srch_${q.query.lowercase().hashCode()}", ch, q.query) { p, o -> searchSem.withPermit { fetchSearch(q.query, o, p, rs, 42) } }
        }

        // 5. Light followed/favorite creator supplement
        fetchCreator?.let { loader ->
            val creators = ctx.favoriteCreatorMids.ifEmpty { ctx.followedMids.take(6) }.toList()
            if (creators.isNotEmpty() && waveIdx % 2 == 0) {
                val mid = creators[(waveIdx / 2) % creators.size]
                sources += RecallSourceSpec("up_$mid", RecallChannel.CREATOR) { p, _ -> loader(mid, p, 16) }
            }
        }

        // Preserve guaranteed diffusion channels (related, vertical-related, tag diffusion) while bandit-ordering search slots
        val guaranteed = sources.filter { it.channel == RecallChannel.RELATED_MAIN || it.channel == RecallChannel.RELATED_VERTICAL || it.channel == RecallChannel.TAG_TOP || it.channel == RecallChannel.TAG_LATEST }
        val flexible = sources.filter { it !in guaranteed }.sortedByDescending { bandit.sampleChannelScore(it.channel) }
        return (guaranteed + flexible).take(WAVE_SIZE.coerceAtLeast(guaranteed.size + 2))
    }

    private suspend fun executeWave(sources: List<RecallSourceSpec>, waveIdx: Int): Pair<List<Pair<RecallSourceSpec, RecommendationCandidate>>, Set<String>> {
        if (sources.isEmpty()) return emptyList<Pair<RecallSourceSpec, RecommendationCandidate>>() to emptySet()
        val start = nowMillis(); val ch = Channel<Pair<String, List<Pair<RecallSourceSpec, RecommendationCandidate>>>>(sources.size)
        val out = ArrayList<Pair<RecallSourceSpec, RecommendationCandidate>>(sources.size * 30)
        val doneIds = HashSet<String>(sources.size)
        val minReady = (sources.size / 2).coerceIn(1, 4)

        val plans = synchronized(lock) {
            sources.filter { (sourceCursors[it.id]?.skipUntil ?: 0) <= waveIdx }.map { src ->
                if (src.queryKey.isNotBlank()) queryPulls[src.queryKey.lowercase()] = (queryPulls[src.queryKey.lowercase()] ?: 0) + 1
                val cur = sourceCursors[src.id] ?: Cursor()
                Triple(src, cur.page.coerceIn(1, 5), ORDER_CYCLE[cur.orderIdx % ORDER_CYCLE.size])
            }
        }
        if (plans.isEmpty()) return emptyList<Pair<RecallSourceSpec, RecommendationCandidate>>() to emptySet()

        coroutineScope {
            val jobs = plans.map { (src, page, order) ->
                launch(Dispatchers.IO) {
                    val items = fetchSem.withPermit {
                        withTimeoutOrNull(sourceTimeoutMs) {
                            try { src.fetch(page, order).map { src to it } }
                            catch (c: CancellationException) { throw c } catch (_: Exception) { emptyList() }
                        } ?: emptyList()
                    }
                    ch.trySend(src.id to items)
                }
            }
            try {
                var done = 0; var graceUntil = Long.MAX_VALUE
                while (done < plans.size) {
                    val elapsed = nowMillis() - start
                    if (done >= minReady && out.size >= 56 && graceUntil == Long.MAX_VALUE) graceUntil = minOf(elapsed + 150L, softDeadlineMs)
                    if (elapsed >= graceUntil || (out.isNotEmpty() && elapsed >= hardWaveDeadlineMs)) break
                    val deadline = when { graceUntil != Long.MAX_VALUE -> graceUntil; out.isNotEmpty() -> hardWaveDeadlineMs; else -> sourceTimeoutMs + 400L }
                    val pair = withTimeoutOrNull((deadline - elapsed).coerceAtLeast(1L)) { ch.receive() } ?: break
                    doneIds += pair.first; out.addAll(pair.second); done++
                }
            } finally { jobs.forEach { it.cancel() }; ch.close() }
        }
        return out to doneIds
    }

    private suspend fun ingestWave(
        sources: List<RecallSourceSpec>,
        raws: List<Pair<RecallSourceSpec, RecommendationCandidate>>,
        completedIds: Set<String>,
        waveIdx: Int,
        nowSec: Long,
        persistentSeen: Map<String, Long>,
        disliked: Set<String>,
        blocked: Set<Long>,
        drops: MutableMap<DiscoverDropReason, Int>,
    ) {
        val rawBy = HashMap<String, Int>(); val unseenBy = HashMap<String, Int>()
        val byBvid = LinkedHashMap<String, Pair<RecallSourceSpec, RecommendationCandidate>>(raws.size)
        val hitMask = HashMap<String, Int>(raws.size)
        for ((src, c) in raws) {
            rawBy[src.id] = (rawBy[src.id] ?: 0) + 1
            if (c.bvid.isBlank()) { drops[DiscoverDropReason.DUPLICATE] = (drops[DiscoverDropReason.DUPLICATE] ?: 0) + 1; continue }
            val familyBit = when (src.channel) {
                RecallChannel.SEARCH_EXPLOIT, RecallChannel.SEARCH_PREF, RecallChannel.SEARCH_EXPLORE -> 1 shl 0
                RecallChannel.TAG_TOP, RecallChannel.TAG_LATEST -> 1 shl 1
                RecallChannel.RELATED_MAIN, RecallChannel.RELATED_VERTICAL -> 1 shl 2
                RecallChannel.CREATOR -> 1 shl 3
            }
            hitMask[c.bvid] = (hitMask[c.bvid] ?: 0) or familyBit
            val prev = byBvid[c.bvid]
            if (prev == null || (c.resolvedTagNames.size > prev.second.resolvedTagNames.size) || (c.resolvedIsVertical && !prev.second.resolvedIsVertical)) {
                val mergedTags = ((prev?.second?.resolvedTagNames.orEmpty()) + c.resolvedTagNames).distinctBy { it.lowercase() }
                byBvid[c.bvid] = src to c.copy(tags = mergedTags, isVertical = c.resolvedIsVertical || (prev?.second?.resolvedIsVertical == true))
            }
        }
        val accepted = ArrayList<Prepared>(byBvid.size)
        for ((src, c) in byBvid.values) {
            if (c.bvid in disliked) { drops[DiscoverDropReason.DISLIKED] = (drops[DiscoverDropReason.DISLIKED] ?: 0) + 1; continue }
            if (c.creatorId > 0L && c.creatorId in blocked) { drops[DiscoverDropReason.BLOCKED_CREATOR] = (drops[DiscoverDropReason.BLOCKED_CREATOR] ?: 0) + 1; continue }
            val v = DiscoverQualityFilter.evaluate(c, nowSec)
            if (v.dropped) { drops[v.reason ?: DiscoverDropReason.LOW_EFFORT] = (drops[v.reason ?: DiscoverDropReason.LOW_EFFORT] ?: 0) + 1; continue }
            graph.observeVideo(c)
            val primaryTag = c.resolvedTagNames.maxByOrNull { graph.idf(it) } ?: c.tname
            accepted += Prepared(c, src.channel, FeatureHasher.normalizeTag(primaryTag), v.craftDelta, DiscoverDeduplicator.signature(c.title, c.creatorId), hitMask[c.bvid] ?: 1)
            if (c.bvid !in persistentSeen) unseenBy[src.id] = (unseenBy[src.id] ?: 0) + 1
        }
        synchronized(lock) {
            for (src in sources) {
                if (src.id !in completedIds) continue
                val f = rawBy[src.id] ?: 0; val yield = if (f > 0) (unseenBy[src.id] ?: 0).toFloat() / f else 0f
                val cur = sourceCursors[src.id] ?: Cursor()
                val streak = if (yield < 0.15f) cur.lowYield + 1 else 0
                sourceCursors[src.id] = if (streak >= 2 || cur.page >= 5) {
                    val no = cur.orderIdx + 1
                    if (no >= ORDER_CYCLE.size) Cursor(skipUntil = waveIdx + 4) else Cursor(orderIdx = no, page = 1)
                } else cur.copy(page = cur.page + 1, lowYield = streak)
            }
            for (p in accepted) {
                val cur = candidatePool[p.candidate.bvid]
                candidatePool[p.candidate.bvid] = if (cur == null) p else p.copy(hitMask = p.hitMask or cur.hitMask)
                itemChannels[p.candidate.bvid] = p.channel
                // Feed high-quality diverse vertical discoveries back into rotating 2-hop vertical seed pool
                if (p.candidate.resolvedIsVertical && p.candidate.stat.view >= 2_000L && discoveredVerticalSeeds.none { it.first == p.candidate.bvid }) {
                    discoveredVerticalSeeds.addLast(p.candidate.bvid to p.candidate.creatorId)
                    while (discoveredVerticalSeeds.size > 24) discoveredVerticalSeeds.removeFirst()
                }
            }
            while (candidatePool.size > MAX_POOL) candidatePool.remove(candidatePool.keys.firstOrNull() ?: break)
        }
        if (accepted.isNotEmpty()) runCatching { metadataStore?.recordCandidates(accepted.map { it.candidate }, nowSec) }
    }

    private suspend fun applyOnlineUpdate(bvid: String, creatorId: Long, title: String, tags: List<String>, tname: String, isVertical: Boolean, durSec: Long, reward: Float, explicitDislike: Boolean, weight: Float) = withContext(Dispatchers.Default) {
        val now = nowSeconds()
        val feat = FeatureHasher.extract(title, tags, tname, creatorId, isVertical, durSec, graph::idf)
        val hybrid = neuralRanker.hybridEmbedding(feat)
        val skippedAbove = if (reward >= 0.6f) {
            synchronized(lock) {
                val idx = displayedPool.indexOfFirst { it.candidate.bvid == bvid }
                if (idx > 0) displayedPool.subList(maxOf(0, idx - 3), idx).map {
                    FeatureHasher.extract(it.candidate, graph::idf) to FloatArray(LocalNeuralRanker.DENSE_DIM)
                } else emptyList()
            }
        } else emptyList()
        neuralRanker.observeInteraction(feat, FloatArray(LocalNeuralRanker.DENSE_DIM), reward, weight, skippedAbove)
        if (reward >= 0.6f) oodGate.observePositive(hybrid, weight, now)
        else if (reward <= 0.3f) oodGate.observeNegative(hybrid, explicitDislike, weight, now)
        synchronized(lock) { itemChannels[bvid] }?.let { bandit.observeChannel(it, reward, weight) }
        bandit.observeFormat(isVertical, reward, weight)
        val shouldSave = synchronized(lock) {
            updatesSinceSave++
            if (modelFile != null && updatesSinceSave >= 4) { updatesSinceSave = 0; true } else false
        }
        if (shouldSave) {
            val file = modelFile
            if (file != null) withContext(Dispatchers.IO) { modelIoMutex.withLock { runCatching { neuralRanker.saveTo(file) } } }
        }
    }

    private suspend fun ensureModelLoaded() {
        if (modelLoaded) return
        val file = modelFile
        if (file == null) { modelLoaded = true; return }
        withContext(Dispatchers.IO) {
            modelIoMutex.withLock {
                if (!modelLoaded) {
                    runCatching { neuralRanker.loadFrom(file) }
                    modelLoaded = true
                }
            }
        }
    }

    private fun launchPrefetch(block: suspend () -> Unit) = synchronized(lock) {
        if (prefetchJob?.isActive != true) prefetchJob = prefetchScope.launch { runCatching { block() } }
    }

    private fun evictFromPools(match: (RecommendationCandidate) -> Boolean) = synchronized(lock) {
        displayedPool.removeAll { match(it.candidate) }
        webDisplayed.removeAll { match(it.candidate) }
        candidatePool.entries.removeIf { match(it.value.candidate) }
    }

    private fun computeQuality(c: RecommendationCandidate, strategy: PreferenceStrategy, nowSec: Long, craftDelta: Float): Float {
        val stat = c.stat; val view = stat.view.coerceAtLeast(0L).toFloat()
        val isShort = (c.resolvedIsVertical && c.durationSeconds in 1L..150L) || c.durationSeconds in 1L..90L
        val hasLike = c.hasLikeStat || stat.like > 0L; val hasSave = c.hasSaveStat || stat.favorite > 0L || stat.coin > 0L
        val saveRate = if (view > 0f && hasSave) ((stat.coin * 1.4f + stat.favorite) / (view + 400f) * if (isShort) 22f else 16f).coerceIn(0f, 1f) else 0.45f
        val dmRate = if (view > 0f && stat.danmaku > 0L) (stat.danmaku / (view + 300f) * 80f).coerceIn(0f, 1f) else 0.38f
        val likeRate = when {
            view > 0f && hasLike -> (stat.like / (view + 500f) * if (isShort) 10f else 12f).coerceIn(0f, 1f)
            hasSave -> (0.55f * saveRate + 0.30f * dmRate + 0.15f).coerceIn(0f, 1f)
            else -> 0.48f
        }
        val engage = if (isShort) 0.50f * likeRate + 0.32f * saveRate + 0.18f * dmRate else 0.42f * saveRate + 0.35f * likeRate + 0.23f * dmRate
        val days = if (c.publishedAtEpochSeconds > 0L) (nowSec - c.publishedAtEpochSeconds).coerceAtLeast(0L) / 86_400f else strategy.freshnessHalfLifeDays
        val fresh = PresetStrategies.freshness(days, strategy.freshnessHalfLifeDays)
        val dur = PresetStrategies.durationFit(c.durationSeconds, strategy.preferredDurationRangeSec)
        val logView = tanh(ln(view + 1f) / 14f).coerceIn(0f, 1f)
        val hollowPen = if ((hasLike || hasSave) && logView > 0.65f && engage < 0.20f) (logView - 0.65f) * (0.20f - engage) * 120f else 0f
        return (engage * 52f + dur * 18f + fresh * 18f + (0.5f + craftDelta) * 12f - hollowPen).coerceIn(0f, 100f)
    }

    private fun buildDense(
        c: RecommendationCandidate, quality: Float, strategy: PreferenceStrategy, nowSec: Long,
        pprV: Float, pprT: Float, pprU: Float, multiHit: Int, posSim: Float, negSim: Float, conceptCos: Float, creatorAff: Float,
    ): FloatArray {
        val days = if (c.publishedAtEpochSeconds > 0L) (nowSec - c.publishedAtEpochSeconds).coerceAtLeast(0L) / 86_400f else strategy.freshnessHalfLifeDays
        return floatArrayOf(
            quality / 100f,
            PresetStrategies.freshness(days, strategy.freshnessHalfLifeDays),
            PresetStrategies.durationFit(c.durationSeconds, strategy.preferredDurationRangeSec),
            tanh(ln(c.stat.view.coerceAtLeast(0L) + 1f) / 14f),
            if (c.resolvedIsVertical) 1f else 0f,
            if (c.isOfficialAccount) 1f else 0f,
            if (c.isFollowed) 1f else 0f,
            (pprV * 12f + pprT * 6f + pprU * 4f).coerceIn(0f, 2f),
            ((multiHit - 1).coerceIn(0, 4) / 3f),
            posSim,
            negSim,
            maxOf(conceptCos, creatorAff),
        )
    }

    private data class WebCursor(val idx: Int, val idx1h: Int, val row: Int, val uniq: String, val showlist: List<String>)
    private data class PoolSnap(val pool: List<Prepared>, val shownAt: Map<String, Long>, val sigs: List<DiscoverDeduplicator.TitleSignature>, val excl: Set<String>, val tail: List<DiscoverFeedItem>)
    internal data class BehaviorSample(val bvid: String, val creatorId: Long, val title: String, val tags: List<String>, val tname: String, val isVertical: Boolean, val durationSec: Long, val weight: Float)

    internal data class DiscoveryContext(
        val config: UserPreferenceConfig = UserPreferenceConfig(),
        val followedMids: Set<Long> = emptySet(),
        val favoriteCreatorMids: Set<Long> = emptySet(),
        val creatorAffinities: Map<Long, Float> = emptyMap(),
        val recentHistoryBvids: Set<String> = emptySet(),
        val recentSearchQueries: List<String> = emptyList(),
        val relatedSeedBvids: List<String> = emptyList(),
        val verticalSeedBvids: List<Pair<String, Long>> = emptyList(),
        val positiveVideos: Map<String, Float> = emptyMap(),
        val positiveSamples: List<BehaviorSample> = emptyList(),
        val negativeSamples: List<BehaviorSample> = emptyList(),
        val observedMeta: List<CachedVideoMetadata> = emptyList(),
    ) {
        fun creatorAffinity(mid: Long): Float {
            if (mid <= 0L) return 0f
            val e = creatorAffinities[mid] ?: 0f
            val b = when { mid in favoriteCreatorMids -> 0.8f; mid in followedMids -> 0.5f; else -> 0f }
            return (if (e < 0f) e else maxOf(b, e)).coerceIn(-1f, 1f)
        }
    }

    internal companion object {
        const val CACHE_TTL_SEC = 15L * 60L
        const val SEEN_WINDOW_SEC = DEFAULT_SEEN_TTL_SECONDS
        private const val HISTORY_WINDOW_MS = 14L * 24L * 60L * 60L * 1000L
        private const val MAX_DISPLAYED = 240
        private const val MAX_POOL = 520
        private const val WAVE_SIZE = 8
        private val ORDER_CYCLE = arrayOf("totalrank", "stow", "pubdate", "click", "dm")
        private val NEUTRAL_COLD_QUERIES = listOf("科普 纪录", "科技 评测", "动画 短片", "音乐 现场", "单机 游戏", "生活 美食")

        private fun randomUniqId(): String = (10_000_000_000L + Random.nextLong(89_999_999_999L)).toString()

        suspend fun loadUserContext(
            library: LibraryStore, following: FollowingRepository, authors: AuthorRepository, prefs: PreferenceProfileStore,
            seenStore: DiscoverSeenTracker, creatorGroups: CreatorGroupStore?, watchTelemetryDao: WatchTelemetryDao?,
            metadataStore: VideoMetadataTracker?, nowSec: Long,
        ): DiscoveryContext {
            val config = prefs.config.first(); val history = library.history.first(); val favs = library.favorites.first(); val liked = library.likedVideos.first()
            val searches = runCatching { library.searchHistory.first() }.getOrDefault(emptyList())
            val groups = runCatching { creatorGroups?.groups?.first().orEmpty() }.getOrDefault(emptyList())
            val telemetry = runCatching { watchTelemetryDao?.recent(80).orEmpty() }.getOrDefault(emptyList())
            val feedback = runCatching { seenStore.localFeedbackProfile() }.getOrDefault(LocalFeedbackProfile())
            val tByBvid = telemetry.associateBy { it.bvid }

            val allBvids = (history.take(60).map { it.bvid } + liked.take(60).map { it.bvid } + favs.take(80).map { it.bvid } + feedback.likedSeeds.map { it.first } + feedback.dislikedBvids.take(20)).distinct()
            val metaByBvid = runCatching { metadataStore?.getByBvids(allBvids).orEmpty() }.getOrDefault(emptyMap())
            val recentMeta = runCatching { metadataStore?.recent(200).orEmpty() }.getOrDefault(emptyList())
            val recentVertMeta = runCatching { metadataStore?.recentVertical(24).orEmpty() }.getOrDefault(emptyList())

            val followed = HashSet<Long>().apply {
                following.state.value.followedCreators.forEach { if (it.mid > 0L) add(it.mid) }
                following.state.value.videos.forEach { if (it.creatorId > 0L) add(it.creatorId) }
                authors.followStates.value.forEach { (mid, ok) -> if (ok && mid > 0L) add(mid) }
                groups.forEach { g -> g.memberMids.forEach { if (it > 0L) add(it) } }
                addAll(config.favoriteCreatorMids)
            }
            val creatorRaw = HashMap<Long, Float>(); val posVideos = HashMap<String, Float>()
            val posSamples = mutableListOf<BehaviorSample>(); val negSamples = mutableListOf<BehaviorSample>()
            val nowMs = nowSec * 1000L
            fun decay(ts: Long) = if (ts <= 0L) 0.65f else exp(-((nowMs - ts).coerceAtLeast(0L) / 86_400_000f) / 21f).coerceIn(0.25f, 1f)
            fun addBehavior(bvid: String, cid: Long, title: String, durText: String, w: Float) {
                if (cid > 0L) creatorRaw[cid] = (creatorRaw[cid] ?: 0f) + w
                val meta = metaByBvid[bvid]
                val sec = meta?.durationSec?.takeIf { it > 0L } ?: parseDurationSeconds(durText)
                val sample = BehaviorSample(bvid, cid, title, meta?.tags.orEmpty(), meta?.tname.orEmpty(), meta?.isVertical == true, sec, w)
                if (w > 0f && bvid !in feedback.dislikedBvids) {
                    posVideos[bvid] = (posVideos[bvid] ?: 0f) + w
                    posSamples += sample
                } else if (w < 0f) negSamples += sample.copy(weight = -w)
            }
            history.take(60).forEach { v -> addBehavior(v.bvid, v.creatorId, v.title, v.durationText, decay(v.viewedAtEpochMillis) * watchWeight(tByBvid[v.bvid])) }
            liked.take(60).forEach { v -> addBehavior(v.bvid, v.creatorId, v.title, v.durationText, 2.0f * decay(v.viewedAtEpochMillis)) }
            favs.take(80).forEach { v -> addBehavior(v.bvid, v.creatorId, v.title, v.durationText, 3.0f * decay(v.viewedAtEpochMillis)) }
            groups.forEach { g -> g.memberMids.forEach { if (it > 0L) creatorRaw[it] = (creatorRaw[it] ?: 0f) + 2.0f } }
            feedback.likedCreatorWeights.forEach { (mid, w) -> creatorRaw[mid] = (creatorRaw[mid] ?: 0f) + w * 1.8f }
            feedback.dislikedCreatorWeights.forEach { (mid, w) -> creatorRaw[mid] = (creatorRaw[mid] ?: 0f) - w * 3.0f }
            feedback.dislikedBvids.take(20).forEach { id ->
                metaByBvid[id]?.let { m -> negSamples += BehaviorSample(id, m.creatorId, m.title, m.tags, m.tname, m.isVertical, m.durationSec, 2.0f) }
            }

            val recent = history.asSequence().filter { it.viewedAtEpochMillis <= 0L || nowMs - it.viewedAtEpochMillis <= HISTORY_WINDOW_MS }.take(200).map { it.bvid }.toSet() +
                favs.asSequence().take(80).map { it.bvid } + liked.asSequence().take(80).map { it.bvid }

            val relatedSeeds = buildList {
                val seen = HashSet<String>()
                fun offer(id: String) { if (id.isNotBlank() && id !in feedback.dislikedBvids && seen.add(id)) add(id) }
                feedback.likedSeeds.take(4).forEach { offer(it.first) }
                favs.take(6).forEach { offer(it.bvid) }
                liked.take(6).forEach { offer(it.bvid) }
                telemetry.filter { it.completed || (it.durationMs > 0L && it.maxPositionMs >= it.durationMs * 0.65) }.take(6).forEach { offer(it.bvid) }
                history.take(4).forEach { offer(it.bvid) }
            }.take(12)

            // Multi-source vertical seeds (distinct creators, from real metadata dimensions!)
            val verticalSeeds = buildList {
                val seenC = HashSet<Long>(); val seenB = HashSet<String>()
                fun offer(bvid: String, cid: Long) { if (bvid.isNotBlank() && bvid !in feedback.dislikedBvids && seenB.add(bvid) && (cid <= 0L || seenC.add(cid))) add(bvid to cid) }
                (favs + liked + history).forEach { v -> if (metaByBvid[v.bvid]?.isVertical == true) offer(v.bvid, v.creatorId) }
                recentVertMeta.forEach { m -> offer(m.bvid, m.creatorId) }
            }.take(12)

            val validSearches = searches.map { it.trim() }.filter { it.length >= 2 && !it.startsWith("BV1", true) && !it.startsWith("http", true) }.distinct().take(6)

            return DiscoveryContext(
                config = config, followedMids = followed, favoriteCreatorMids = config.favoriteCreatorMids.toSet(),
                creatorAffinities = creatorRaw.mapValues { (_, w) -> tanh(w / 4.5f).coerceIn(-1f, 1f) },
                recentHistoryBvids = recent, recentSearchQueries = validSearches, relatedSeedBvids = relatedSeeds,
                verticalSeedBvids = verticalSeeds, positiveVideos = posVideos,
                positiveSamples = posSamples.sortedByDescending { it.weight }, negativeSamples = negSamples,
                observedMeta = (recentMeta + metaByBvid.values).distinctBy { it.bvid },
            )
        }

        private fun watchWeight(t: WatchTelemetryEntity?): Float {
            if (t == null) return 1f; if (t.completed) return 1.65f; if (t.durationMs <= 0L) return 1f
            val r = (t.maxPositionMs.toFloat() / t.durationMs).coerceIn(0f, 1f)
            return when { r >= 0.70f -> 1.50f; r >= 0.35f -> 1.15f; t.maxPositionMs < 8_000L && r < 0.20f -> -0.50f; else -> 0.85f }
        }
    }
}
