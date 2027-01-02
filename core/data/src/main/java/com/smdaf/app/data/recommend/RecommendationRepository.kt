package com.smdaf.app.data.recommend

import com.smdaf.app.data.author.AuthorRepository
import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.data.bilibili.TtlLruCache
import com.smdaf.app.data.bilibili.parseDurationSeconds
import com.smdaf.app.data.feed.FollowingRepository
import com.smdaf.app.data.library.LibraryStore
import com.smdaf.app.data.local.WatchTelemetryDao
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationBatch
import com.smdaf.app.domain.RecommendationBucket
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.RecommendationDropReason
import com.smdaf.app.domain.RecommendedVideo
import com.smdaf.app.domain.TopicBoostRule
import com.smdaf.app.domain.UserInterestProfile
import com.smdaf.app.domain.UserPreferenceConfig
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.domain.VideoStat
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ln
import kotlin.math.roundToInt

/** 画像推送测试完整输出（包含种子详情、用户画像及排序结果）。 */
data class ProfileTestResult(
    val seedDetails: List<VideoDetail>,
    val profile: UserInterestProfile,
    val batch: RecommendationBatch,
)

/** 视频详情页与画像测试排序器（零硬编码游戏/厂牌词表，复用端侧特征哈希与神经打分）。 */
object RecommendationEngine {
    private val CLIP_REGEX = Regex("切片|直播回放|录屏|搬运|一口气看完|\\d+分钟看完|营销号", RegexOption.IGNORE_CASE)

    fun extractDistinctiveTags(
        tags: List<String>,
        creatorName: String = "",
        limit: Int = 2,
        idfLookup: ((String) -> Float)? = null,
    ): List<String> {
        val cleanCreator = FeatureHasher.normalizeTag(creatorName)
        return tags.mapNotNull { raw ->
            val clean = raw.trim().trim('#', '＃').trim()
            val norm = FeatureHasher.normalizeTag(clean)
            if (norm.length >= 2 && norm != cleanCreator) clean to norm else null
        }
            .distinctBy { it.second }
            .sortedByDescending { (_, norm) -> idfLookup?.invoke(norm) ?: norm.length.toFloat() }
            .map { it.first }
            .take(limit)
    }

    fun detectMatchedTopics(title: String, tags: List<String> = emptyList(), tname: String = "", rules: List<TopicBoostRule>): List<TopicBoostRule> {
        if (rules.isEmpty()) return emptyList()
        val hay = "$title $tname ${tags.joinToString(" ")}".lowercase()
        return rules.filter { r -> r.enabled && r.keywords.any { it.isNotBlank() && hay.contains(it.trim().lowercase()) } }
    }

    fun isOfficialCandidate(c: RecommendationCandidate, activeTopics: List<TopicBoostRule>): Boolean {
        if (c.isOfficialAccount) return true
        val ot = c.creatorOfficialTitle
        if (ot.contains("官方") || ot.contains("机构") || ot.contains("企业")) return true
        val nameLow = c.creatorName.lowercase()
        if (nameLow.contains("官方") || nameLow.contains("官号") || nameLow.contains("工作室")) return true
        return activeTopics.any { t -> t.officialKeywords.any { it.isNotBlank() && nameLow.contains(it.trim().lowercase()) } }
    }

    fun buildUserProfile(
        history: List<LibraryVideo>,
        favorites: List<LibraryVideo>,
        likedVideos: List<LibraryVideo>,
        followedMids: Set<Long>,
        seedDetails: List<VideoDetail>,
        seedTags: Map<String, List<String>>,
        config: UserPreferenceConfig,
    ): UserInterestProfile {
        val creators = linkedMapOf<Long, Float>()
        val tagW = linkedMapOf<String, Float>()
        val zoneW = linkedMapOf<String, Float>()
        fun addC(mid: Long, d: Float) { if (mid > 0L) creators[mid] = (creators[mid] ?: 0f) + d }
        history.take(40).forEachIndexed { idx, v -> addC(v.creatorId, (1f - idx * 0.015f).coerceAtLeast(0.35f)) }
        likedVideos.take(40).forEach { addC(it.creatorId, 2.2f) }
        favorites.take(50).forEach { addC(it.creatorId, 3.0f) }
        followedMids.forEach { addC(it, 1.5f) }
        config.favoriteCreatorMids.forEach { addC(it, 5.0f) }

        val summaries = seedDetails.map { d ->
            addC(d.creatorId, 4.0f)
            if (d.tname.isNotBlank()) zoneW[d.tname] = (zoneW[d.tname] ?: 0f) + 3.0f
            (d.tagNames + seedTags[d.bvid].orEmpty()).map(FeatureHasher::normalizeTag).filter { it.length >= 2 }.distinct().forEach {
                tagW[it] = (tagW[it] ?: 0f) + 3.0f
            }
            PlaylistItem(d.bvid, d.title, d.creatorName, d.creatorId, d.coverUrl, "", d.publishedAtEpochSeconds)
        }
        val text = buildString {
            seedDetails.forEach { append(it.title).append(' ').append(it.tname).append(' ') }
            seedTags.values.flatten().forEach { append(it).append(' ') }
            (favorites.take(15) + likedVideos.take(15) + history.take(15)).forEach { append(it.title).append(' ') }
        }
        return UserInterestProfile(creators, tagW, zoneW, followedMids, config.favoriteCreatorMids.toSet(), detectMatchedTopics(text, rules = config.topicRules), summaries)
    }

    fun rankAndDiversify(
        seedBvid: String,
        seedTitle: String,
        seedDurationSeconds: Long,
        seedTags: List<String>,
        candidates: List<RecommendationCandidate>,
        profile: UserInterestProfile,
        config: UserPreferenceConfig,
        recentlyShownBvids: Set<String> = emptySet(),
        blockedCreatorIds: Set<Long> = emptySet(),
        dislikedBvids: Set<String> = emptySet(),
        neuralRanker: LocalNeuralRanker? = null,
        limit: Int = 8,
    ): RecommendationBatch {
        val drops = linkedMapOf<RecommendationDropReason, Int>()
        fun drop(r: RecommendationDropReason) { drops[r] = (drops[r] ?: 0) + 1 }
        val strategy = PresetStrategies.resolve(config)
        val matchedTopics = (detectMatchedTopics(seedTitle, seedTags, "", config.topicRules) + profile.activeTopics).distinctBy { it.id }
        val seedTagSet = extractDistinctiveTags(seedTags, limit = 6).toSet()
        val seedVec = FeatureHasher.semanticVector(FeatureHasher.extract(seedTitle, seedTags, durationSeconds = seedDurationSeconds))
        val excluded = strategy.excludedKeywords.map { it.lowercase() }

        val merged = linkedMapOf<String, RecommendationCandidate>()
        for (c in candidates) {
            if (c.bvid.isBlank()) continue
            val prev = merged[c.bvid]
            merged[c.bvid] = if (prev == null) c else {
                val tags = (prev.resolvedTagNames + c.resolvedTagNames).distinctBy { it.lowercase() }
                (if (c.stat.coin > prev.stat.coin || c.isOfficialAccount) c else prev).copy(tags = tags)
            }
        }

        val scored = ArrayList<RecommendedVideo>(merged.size)
        for (c in merged.values) {
            if (c.bvid == seedBvid || c.bvid in dislikedBvids || (c.creatorId > 0L && c.creatorId in blockedCreatorIds)) {
                drop(RecommendationDropReason.DUPLICATE_SEED); continue
            }
            if (excluded.isNotEmpty() && excluded.any { (c.title + " " + c.resolvedTagNames.joinToString(" ")).lowercase().contains(it) }) {
                drop(RecommendationDropReason.CLIP_OR_LOW_QUALITY); continue
            }
            val official = isOfficialCandidate(c, matchedTopics)
            if (config.filterShortsAndClips) {
                val minDur = when { official -> 30L; seedDurationSeconds in 1L..89L -> 45L; else -> config.minDurationSeconds.toLong() }
                if (c.durationSeconds in 1L until minDur) { drop(RecommendationDropReason.SHORT_DURATION); continue }
                if (!official && CLIP_REGEX.containsMatchIn(c.title)) { drop(RecommendationDropReason.CLIP_OR_LOW_QUALITY); continue }
                if (!official && c.recallSource == RecallSource.RELATED && c.stat.view >= 50_000L) {
                    val v = c.stat.view.toFloat()
                    if (c.stat.coin / v < 0.0008f && c.stat.favorite / v < 0.0012f) { drop(RecommendationDropReason.CLICKBAIT_LOW_ENGAGEMENT); continue }
                }
            }
            val quality = computeQuality(c)
            val candFeat = FeatureHasher.extract(c)
            val simSeed = FeatureHasher.cosine(seedVec, FeatureHasher.semanticVector(candFeat)).coerceAtLeast(0f)
            val creatorAff = profile.creatorAffinities[c.creatorId] ?: 0f
            val candTags = c.resolvedTagNames.map(FeatureHasher::normalizeTag).toSet()
            val titleLow = c.title.lowercase()
            val tagScore = seedTagSet.count { it in candTags || titleLow.contains(it) } * 7f +
                profile.tagWeights.entries.sumOf { (t, w) -> if (t in candTags || titleLow.contains(t)) w.toDouble() else 0.0 }.toFloat() * 1.6f
            val topicHit = detectMatchedTopics(c.title, c.resolvedTagNames, c.tname, matchedTopics)
            var affinity = (creatorAff * 6.5f).coerceAtMost(36f) + tagScore.coerceAtMost(24f) + simSeed * 18f +
                ((profile.zoneWeights[c.tname] ?: 0f) * 2.5f).coerceAtMost(10f) +
                (if (topicHit.isNotEmpty()) 20f + if (official) 14f else 0f else if (official) 6f else 0f)
            affinity = affinity.coerceIn(0f, 100f)

            val neuralBoost = neuralRanker?.takeIf { it.observationCount >= 4L }?.let { r ->
                (r.score(candFeat, FloatArray(LocalNeuralRanker.DENSE_DIM) { idx -> if (idx == 0) quality / 100f else if (idx == 9) simSeed else 0f }).score - 50f) * 0.25f
            } ?: 0f
            val repeatPen = if (c.bvid in recentlyShownBvids) 35f else 0f
            val total = (quality * 0.42f + affinity * 0.58f + neuralBoost - repeatPen).coerceAtLeast(0f)

            val isFav = c.creatorId in profile.favoriteMids
            val isPref = isFav || creatorAff >= 2.2f || c.creatorId in profile.followedMids
            val bucket = when { official -> RecommendationBucket.OFFICIAL; isPref -> RecommendationBucket.PREFERRED_CREATOR; else -> RecommendationBucket.DISCOVERY }
            val badges = buildList {
                if (official) add("官方账号")
                if (isFav) add("喜好主播") else if (isPref) add("常看UP")
                topicHit.firstOrNull()?.let { add(it.name) }
                if (size < 3 && quality >= 55f) add("高投币收藏")
            }.take(3)
            scored += RecommendedVideo(c, total, quality, affinity, badges, bucket)
        }

        val sorted = scored.sortedByDescending { it.totalScore }
        val selected = selectQuotas(sorted, matchedTopics, config, limit)
        val noise = (drops[RecommendationDropReason.SHORT_DURATION] ?: 0) + (drops[RecommendationDropReason.CLIP_OR_LOW_QUALITY] ?: 0) + (drops[RecommendationDropReason.CLICKBAIT_LOW_ENGAGEMENT] ?: 0)
        return RecommendationBatch(seedBvid, selected, noise, drops, matchedTopics.map { it.name }, profile.tagWeights.entries.sortedByDescending { it.value }.take(5).map { it.key })
    }

    private fun computeQuality(c: RecommendationCandidate): Float {
        val s = c.stat; val v = s.view.coerceAtLeast(1L).toFloat()
        val eng = if (s.view > 0L) {
            if (s.coin > 0L || c.recallSource == RecallSource.RELATED) {
                ((s.coin / v) / 0.025f).coerceIn(0f, 1f) * 40f + ((s.favorite / v) / 0.04f).coerceIn(0f, 1f) * 35f + ((s.like / v) / 0.08f).coerceIn(0f, 1f) * 15f
            } else {
                ((s.favorite / v) / 0.04f).coerceIn(0f, 1f) * 45f + ((s.like / v) / 0.08f).coerceIn(0f, 1f) * 30f + (ln(v + 1f) / 15f).coerceIn(0f, 1f) * 15f
            }
        } else 35f
        val dur = when (c.durationSeconds) { in 240L..2100L -> 10f; in 120L..239L, in 2101L..3600L -> 7f; else -> 5f }
        return (eng + dur).coerceIn(0f, 100f)
    }

    private fun selectQuotas(sorted: List<RecommendedVideo>, topics: List<TopicBoostRule>, config: UserPreferenceConfig, limit: Int): List<RecommendedVideo> {
        if (limit <= 0) return emptyList()
        val prefR = if (topics.isNotEmpty()) maxOf(config.preferredCreatorRatio, topics.maxOf { it.preferredCreatorRatio }) else config.preferredCreatorRatio
        val offR = if (topics.isNotEmpty()) maxOf(config.officialAccountRatio, topics.maxOf { it.officialRatio }) else config.officialAccountRatio
        val offs = sorted.filter { it.bucket == RecommendationBucket.OFFICIAL }
        val prefs = sorted.filter { it.bucket == RecommendationBucket.PREFERRED_CREATOR }
        val picked = mutableListOf<RecommendedVideo>(); val seen = HashSet<String>(); val byUp = HashMap<Long, Int>()
        fun tryAdd(item: RecommendedVideo, relaxed: Boolean = false): Boolean {
            if (picked.size >= limit || item.candidate.bvid in seen) return false
            val mid = item.candidate.creatorId
            val cap = if (item.bucket == RecommendationBucket.DISCOVERY) 1 else 2
            if (!relaxed && mid > 0L && (byUp[mid] ?: 0) >= cap) return false
            picked += item; seen += item.candidate.bvid
            if (mid > 0L) byUp[mid] = (byUp[mid] ?: 0) + 1
            return true
        }
        var cO = 0; val qO = (limit * offR).roundToInt().coerceAtMost(offs.size)
        for (i in offs) if (cO < qO && tryAdd(i)) cO++
        var cP = 0; val qP = (limit * prefR).roundToInt().coerceAtMost(prefs.size)
        for (i in prefs) if (cP < qP && tryAdd(i)) cP++
        for (i in sorted) { if (picked.size >= limit) break; tryAdd(i) }
        if (picked.size < limit) for (i in sorted) { if (picked.size >= limit) break; tryAdd(i, true) }
        return picked
    }
}

/** 视频详情页多路推荐仓库：复用视频原标签、完播遥测、屏蔽/负反馈与端侧神经排序。 */
class RecommendationRepository internal constructor(
    private val api: BilibiliApi,
    private val library: LibraryStore,
    private val following: FollowingRepository,
    private val authors: AuthorRepository,
    private val loadConfig: suspend () -> UserPreferenceConfig,
    private val seenStore: DiscoverSeenTracker? = null,
    private val watchTelemetryDao: WatchTelemetryDao? = null,
    private val metadataStore: VideoMetadataTracker? = null,
    private val neuralRanker: LocalNeuralRanker? = null,
    nowMs: () -> Long = System::currentTimeMillis,
    cacheMaxEntries: Int = 32,
    private val cacheTtlMs: Long = 10L * 60L * 1000L,
) {
    constructor(
        api: BilibiliApi,
        library: LibraryStore,
        following: FollowingRepository,
        authors: AuthorRepository,
        prefs: PreferenceProfileStore,
        seenStore: DiscoverSeenTracker? = null,
        watchTelemetryDao: WatchTelemetryDao? = null,
        metadataStore: VideoMetadataTracker? = null,
        neuralRanker: LocalNeuralRanker? = null,
    ) : this(api, library, following, authors, { prefs.config.first() }, seenStore, watchTelemetryDao, metadataStore, neuralRanker)

    private val cache = TtlLruCache<String, RecommendationBatch>(cacheMaxEntries, nowMs)
    private val sessionShown = ArrayDeque<String>()
    private val lock = Any()

    suspend fun recommendForVideo(
        bvid: String,
        seedDetail: VideoDetail? = null,
        forceRefresh: Boolean = false,
        onPreliminary: ((RecommendationBatch) -> Unit)? = null,
    ): RecommendationBatch {
        val config = loadConfig()
        val cacheKey = "${bvid}_${config.hashCode()}"
        val blocked = runCatching { seenStore?.blockedCreatorIds().orEmpty() }.getOrDefault(emptySet())
        val disliked = runCatching { seenStore?.notInterestedBvids().orEmpty() }.getOrDefault(emptySet())
        if (!forceRefresh) cache.get(cacheKey)?.let { cached ->
            val remaining = cached.items.filterNot { it.candidate.creatorId in blocked || it.candidate.bvid in disliked }
            return cached.copy(items = remaining, filteredOutCount = cached.filteredOutCount + cached.items.size - remaining.size)
        }
        val snap = collectBehavior(config)

        return coroutineScope {
            val detail = seedDetail ?: runCatching { api.videoDetail(bvid) }.getOrNull()
            if (detail != null) runCatching { metadataStore?.recordDetail(detail) }
            val relatedRes = runCatching { api.relatedVideos(bvid) }
            val related = relatedRes.getOrDefault(emptyList())
            val tags = seedDetail?.tagNames ?: detail?.tagNames?.takeIf { it.isNotEmpty() }
                ?: runCatching { api.videoTags(bvid) }.getOrDefault(emptyList())
            val seedTitle = detail?.title.orEmpty()
            val seedDur = detail?.durationSeconds ?: 0L
            val profile = RecommendationEngine.buildUserProfile(
                snap.history, snap.favorites, snap.liked, snap.followed,
                listOfNotNull(detail), if (tags.isNotEmpty()) mapOf(bvid to tags) else emptyMap(), config,
            )
            val recentShown = synchronized(lock) { sessionShown.toSet() }
            val prelim = if (onPreliminary != null && related.isNotEmpty()) {
                rankWithFallback(bvid, seedTitle, seedDur, tags, related, profile, config, recentShown, blocked, disliked)
                    .also { if (it.items.isNotEmpty()) onPreliminary(it) }
            } else null

            val distinctTags = RecommendationEngine.extractDistinctiveTags(tags, detail?.creatorName.orEmpty(), 2)
            val extraJobs = buildList {
                if (distinctTags.isNotEmpty()) {
                    add(async { runCatching { api.searchRecommendationCandidates(distinctTags.joinToString(" "), "stow", recallSource = RecallSource.TAG_SEARCH) }.getOrDefault(emptyList()) })
                }
                (config.favoriteCreatorMids + listOfNotNull(seedDetail?.creatorId?.takeIf { it > 0L })).distinct().take(2).forEach { mid ->
                    add(async { loadCreatorVideos(mid) })
                }
            }
            val extra = if (extraJobs.isEmpty()) emptyList() else withTimeoutOrNull(1_800L) { extraJobs.awaitAll().flatten() } ?: run { extraJobs.forEach { it.cancel() }; emptyList() }
            val all = related + extra
            if (all.isNotEmpty()) runCatching { metadataStore?.recordCandidates(all) }
            if (all.isEmpty() && relatedRes.isFailure) throw relatedRes.exceptionOrNull()!!
            val result = if (extra.isEmpty() && prelim != null) prelim else {
                val ranked = rankWithFallback(bvid, seedTitle, seedDur, tags, all, profile, config, recentShown, blocked, disliked)
                if (prelim != null && prelim.items.isNotEmpty()) mergePreliminaryRecommendationBatch(prelim, ranked, 20) else ranked
            }
            synchronized(lock) { result.items.forEach { if (it.candidate.bvid !in sessionShown) { sessionShown.addLast(it.candidate.bvid); while (sessionShown.size > 48) sessionShown.removeFirst() } } }
            if (result.items.isNotEmpty()) cache.put(cacheKey, result, cacheTtlMs)
            result
        }
    }

    suspend fun runProfileTest(seedBvids: List<String>, configOverride: UserPreferenceConfig? = null): ProfileTestResult = coroutineScope {
        val config = configOverride ?: loadConfig()
        val snap = collectBehavior(config)
        val seeds = seedBvids.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(6)
        val details = seeds.map { b -> async { runCatching { api.videoDetail(b) }.getOrNull() } }.awaitAll().filterNotNull()
        val related = seeds.map { b -> async { runCatching { api.relatedVideos(b) }.getOrDefault(emptyList()) } }.awaitAll().flatten()
        val seedTags = details.associate { it.bvid to it.tagNames }
        val profile = RecommendationEngine.buildUserProfile(snap.history, snap.favorites, snap.liked, snap.followed, details, seedTags, config)
        val topTags = profile.tagWeights.entries.sortedByDescending { it.value }.take(2).map { it.key }
        val extra = if (topTags.isNotEmpty()) runCatching { api.searchRecommendationCandidates(topTags.joinToString(" "), "stow", recallSource = RecallSource.TAG_SEARCH) }.getOrDefault(emptyList()) else emptyList()
        val batch = RecommendationEngine.rankAndDiversify(
            seedBvid = seeds.firstOrNull().orEmpty(), seedTitle = details.joinToString(" ") { it.title },
            seedDurationSeconds = details.firstOrNull()?.durationSeconds ?: 180L, seedTags = seedTags.values.flatten().distinct(),
            candidates = (related + extra).filterNot { it.bvid in seeds }, profile = profile, config = config,
            neuralRanker = neuralRanker, limit = 12,
        )
        ProfileTestResult(details, profile, batch)
    }

    fun clearSession() { cache.clear(); synchronized(lock) { sessionShown.clear() } }

    private fun rankWithFallback(
        bvid: String, title: String, dur: Long, tags: List<String>, candidates: List<RecommendationCandidate>,
        profile: UserInterestProfile, config: UserPreferenceConfig, shown: Set<String>, blocked: Set<Long>, disliked: Set<String>,
    ): RecommendationBatch {
        val ranked = RecommendationEngine.rankAndDiversify(bvid, title, dur, tags, candidates, profile, config, shown, blocked, disliked, neuralRanker, 20)
        if (!config.filterShortsAndClips || ranked.items.size >= 6) return ranked
        val relaxed = RecommendationEngine.rankAndDiversify(bvid, title, dur, tags, candidates, profile, config.copy(filterShortsAndClips = false), shown, blocked, disliked, neuralRanker, 20)
        val ids = ranked.items.mapTo(HashSet()) { it.candidate.bvid }
        return ranked.copy(items = (ranked.items + relaxed.items.filterNot { it.candidate.bvid in ids }).take(20))
    }

    private suspend fun loadCreatorVideos(mid: Long): List<RecommendationCandidate> {
        val page = runCatching { authors.videosPage(mid, 1, 8, AuthorProfile(mid, "", "", "")) }.getOrNull() ?: return emptyList()
        return page.videos.take(5).map { v ->
            RecommendationCandidate(
                bvid = v.bvid, title = v.title, creatorName = v.creatorName, creatorId = v.creatorId.takeIf { it > 0L } ?: mid,
                creatorAvatar = page.profile.avatarUrl, creatorOfficialTitle = page.profile.officialTitle,
                isOfficialAccount = page.profile.officialTitle.contains("官方"), coverUrl = v.coverUrl,
                durationSeconds = parseDurationSeconds(v.durationText), durationText = v.durationText,
                publishedAtEpochSeconds = v.publishedAtEpochSeconds, stat = VideoStat(view = v.viewCount),
                recallSource = RecallSource.PREFERRED_CREATOR,
            )
        }
    }

    private suspend fun collectBehavior(config: UserPreferenceConfig): BehaviorSnap {
        val history = library.history.first(); val favs = library.favorites.first(); val liked = library.likedVideos.first()
        val telemetry = runCatching { watchTelemetryDao?.recent(40).orEmpty() }.getOrDefault(emptyList())
        val completedHistory = telemetry.filter { it.completed }.map { LibraryVideo(it.bvid, it.title, "", it.creatorId, "") }
        val followed = following.state.value.followedCreators.map { it.mid }.toSet() + authors.followStates.value.filterValues { it }.keys + config.favoriteCreatorMids
        return BehaviorSnap((completedHistory + history).distinctBy { it.bvid }, favs, liked, followed)
    }

    private data class BehaviorSnap(val history: List<LibraryVideo>, val favorites: List<LibraryVideo>, val liked: List<LibraryVideo>, val followed: Set<Long>)
}

/** 渐进推荐合并保护：二阶段仅追加不重复新项，避免首屏相关推荐闪现后整体跳变。 */
internal fun mergePreliminaryRecommendationBatch(preliminary: RecommendationBatch, enriched: RecommendationBatch, limit: Int): RecommendationBatch {
    if (preliminary.items.isEmpty()) return enriched
    val seen = preliminary.items.mapTo(HashSet(preliminary.items.size)) { it.candidate.bvid }
    return enriched.copy(items = (preliminary.items + enriched.items.filter { it.candidate.bvid !in seen }).take(limit.coerceAtLeast(preliminary.items.size)))
}
