package com.smdaf.app.data.recommend

import com.smdaf.app.data.author.AuthorRepository
import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.data.bilibili.TtlLruCache
import com.smdaf.app.data.feed.FollowingRepository
import com.smdaf.app.data.library.LibraryStore
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationBatch
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.UserInterestProfile
import com.smdaf.app.domain.UserPreferenceConfig
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.domain.VideoStat
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** 画像推送测试完整输出（包含解析出的种子详情、用户画像及排序结果）。 */
data class ProfileTestResult(
    val seedDetails: List<VideoDetail>,
    val profile: UserInterestProfile,
    val batch: RecommendationBatch,
)

/**
 * 个性化高质量视频推荐仓库：
 * 负责多路召回（单视频关联、细分长尾 Tag、主题官方号检索、喜好主播投稿）与跨视频差异化去重。
 */
class RecommendationRepository internal constructor(
    private val api: BilibiliApi,
    private val library: LibraryStore,
    private val following: FollowingRepository,
    private val authors: AuthorRepository,
    private val loadConfig: suspend () -> UserPreferenceConfig,
    nowMs: () -> Long = System::currentTimeMillis,
    cacheMaxEntries: Int = DEFAULT_CACHE_MAX_ENTRIES,
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
) {
    constructor(
        api: BilibiliApi,
        library: LibraryStore,
        following: FollowingRepository,
        authors: AuthorRepository,
        prefs: PreferenceProfileStore,
    ) : this(
        api = api,
        library = library,
        following = following,
        authors = authors,
        loadConfig = { prefs.config.first() },
    )

    private val cache = TtlLruCache<String, RecommendationBatch>(
        maxEntries = cacheMaxEntries,
        nowMs = nowMs,
    )
    private val sessionShownBvids = ArrayDeque<String>()
    private val sessionLock = Any()

    suspend fun recommendForVideo(
        bvid: String,
        fallbackTitle: String = "",
        fallbackDurationSeconds: Long = 0L,
        fallbackCreatorMid: Long = 0L,
        forceRefresh: Boolean = false,
        onPreliminary: ((RecommendationBatch) -> Unit)? = null,
    ): RecommendationBatch {
        val config = loadConfig()
        val cacheKey = "${bvid}_${config.hashCode()}"
        if (!forceRefresh) {
            cache.get(cacheKey)?.let { return it }
        }

        val snapshot = collectBehaviorSnapshot(config)
        val batch = coroutineScope {
            val detailDeferred = async { runCatching { api.videoDetail(bvid) }.getOrNull() }
            val relatedDeferred = async { runCatching { api.relatedVideos(bvid) } }
            val tagsDeferred = async { runCatching { api.videoTags(bvid) }.getOrDefault(emptyList()) }

            val detail = detailDeferred.await()
            val relatedResult = relatedDeferred.await()
            val related = relatedResult.getOrDefault(emptyList())
            val tags = tagsDeferred.await()

            val seedTitle = detail?.title ?: fallbackTitle
            val seedDuration = detail?.durationSeconds ?: fallbackDurationSeconds
            val creatorName = detail?.creatorName.orEmpty()
            val seedTagsMap = if (tags.isNotEmpty()) mapOf(bvid to tags) else emptyMap()
            val seedDetailsList = listOfNotNull(detail)

            val profile = RecommendationEngine.buildUserProfile(
                history = snapshot.history,
                favorites = snapshot.favorites,
                likedVideos = snapshot.liked,
                followedMids = snapshot.followedMids,
                seedDetails = seedDetailsList,
                seedTags = seedTagsMap,
                config = config,
            )

            val recentShown = synchronized(sessionLock) { sessionShownBvids.toSet() }
            // 一阶段快速渲染：直接基于 view/detail 已返回的关联视频秒出首屏，避免被二阶段多路 WBI 召回阻塞
            val preliminaryBatch = if (onPreliminary != null && related.isNotEmpty()) {
                rankWithFallback(
                    seedBvid = bvid,
                    seedTitle = seedTitle,
                    seedDurationSeconds = seedDuration,
                    seedTags = tags,
                    candidates = related,
                    profile = profile,
                    config = config,
                    recentlyShownBvids = recentShown,
                ).also { fast ->
                    if (fast.items.isNotEmpty()) {
                        onPreliminary(fast)
                    }
                }
            } else {
                null
            }

            val distinctiveTags = RecommendationEngine.extractDistinctiveTags(
                tags = tags,
                creatorName = creatorName,
                limit = 2,
            )
            val matchedTopics = RecommendationEngine.detectMatchedTopics(
                title = seedTitle,
                tags = tags,
                tname = detail?.tname.orEmpty(),
                rules = config.topicRules,
            )

            val extraCalls = buildList {
                if (distinctiveTags.isNotEmpty()) {
                    add(
                        async {
                            runCatching {
                                api.searchRecommendationCandidates(
                                    query = distinctiveTags.joinToString(" "),
                                    order = "stow",
                                    recallSource = RecallSource.TAG_SEARCH,
                                )
                            }.getOrDefault(emptyList())
                        },
                    )
                }
                matchedTopics.firstOrNull()?.let { topic ->
                    val officialKw = topic.officialKeywords.firstOrNull().orEmpty()
                    val topicKw = topic.keywords.firstOrNull().orEmpty()
                    if (officialKw.isNotBlank() && topicKw.isNotBlank()) {
                        add(
                            async {
                                runCatching {
                                    api.searchRecommendationCandidates(
                                        query = "$officialKw $topicKw",
                                        order = "pubdate",
                                        recallSource = RecallSource.OFFICIAL_TOPIC,
                                    )
                                }.getOrDefault(emptyList())
                            },
                        )
                    }
                }
                val creatorMidsToPull = (config.favoriteCreatorMids + listOfNotNull(fallbackCreatorMid.takeIf { it > 0L }))
                    .distinct()
                    .take(2)
                creatorMidsToPull.forEach { mid ->
                    add(
                        async {
                            loadPreferredCreatorCandidates(mid)
                        },
                    )
                }
            }

            // 限制二阶段长尾召回总耗时，防止慢接口或风控拖死推荐区
            val extraCandidates = if (extraCalls.isEmpty()) {
                emptyList()
            } else {
                val timed = withTimeoutOrNull(EXTRA_RECALL_TIMEOUT_MS) {
                    extraCalls.awaitAll().flatten()
                }
                if (timed == null) {
                    extraCalls.forEach { it.cancel() }
                    emptyList()
                } else {
                    timed
                }
            }
            val allCandidates = related + extraCandidates
            if (allCandidates.isEmpty() && relatedResult.isFailure) {
                throw relatedResult.exceptionOrNull()!!
            }
            val result = if (extraCandidates.isEmpty() && preliminaryBatch != null) {
                preliminaryBatch
            } else {
                val ranked = rankWithFallback(
                    seedBvid = bvid,
                    seedTitle = seedTitle,
                    seedDurationSeconds = seedDuration,
                    seedTags = tags,
                    candidates = allCandidates,
                    profile = profile,
                    config = config,
                    recentlyShownBvids = recentShown,
                )
                if (preliminaryBatch != null && preliminaryBatch.items.isNotEmpty()) {
                    mergePreliminaryRecommendationBatch(
                        preliminary = preliminaryBatch,
                        enriched = ranked,
                        limit = VIDEO_RECOMMEND_LIMIT,
                    )
                } else {
                    ranked
                }
            }
            recordShown(result.items.map { it.candidate.bvid })
            if (result.items.isNotEmpty()) {
                cache.put(cacheKey, result, cacheTtlMs)
            }
            result
        }
        return batch
    }

    private fun rankWithFallback(
        seedBvid: String,
        seedTitle: String,
        seedDurationSeconds: Long,
        seedTags: List<String>,
        candidates: List<RecommendationCandidate>,
        profile: UserInterestProfile,
        config: UserPreferenceConfig,
        recentlyShownBvids: Set<String>,
    ): RecommendationBatch {
        val ranked = RecommendationEngine.rankAndDiversify(
            seedBvid = seedBvid,
            seedTitle = seedTitle,
            seedDurationSeconds = seedDurationSeconds,
            seedTags = seedTags,
            candidates = candidates,
            profile = profile,
            config = config,
            recentlyShownBvids = recentlyShownBvids,
            limit = VIDEO_RECOMMEND_LIMIT,
        )
        return if (config.filterShortsAndClips && ranked.items.size < MIN_RELATED_ITEMS) {
            val relaxed = RecommendationEngine.rankAndDiversify(
                seedBvid = seedBvid,
                seedTitle = seedTitle,
                seedDurationSeconds = seedDurationSeconds,
                seedTags = seedTags,
                candidates = candidates,
                profile = profile,
                config = config.copy(filterShortsAndClips = false),
                recentlyShownBvids = recentlyShownBvids,
                limit = VIDEO_RECOMMEND_LIMIT,
            )
            val existingBvids = ranked.items.mapTo(HashSet()) { it.candidate.bvid }
            val merged = (ranked.items + relaxed.items.filterNot { it.candidate.bvid in existingBvids })
                .take(VIDEO_RECOMMEND_LIMIT)
            ranked.copy(items = merged)
        } else {
            ranked
        }
    }

    suspend fun runProfileTest(
        seedBvids: List<String>,
        configOverride: UserPreferenceConfig? = null,
    ): ProfileTestResult = coroutineScope {
        val config = configOverride ?: loadConfig()
        val snapshot = collectBehaviorSnapshot(config)
        val cleanedSeeds = seedBvids.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(6)

        val detailJobs = cleanedSeeds.map { bvid ->
            async { bvid to runCatching { api.videoDetail(bvid) }.getOrNull() }
        }
        val tagJobs = cleanedSeeds.map { bvid ->
            async { bvid to runCatching { api.videoTags(bvid) }.getOrDefault(emptyList()) }
        }
        val relatedJobs = cleanedSeeds.map { bvid ->
            async { runCatching { api.relatedVideos(bvid) }.getOrDefault(emptyList()) }
        }

        val seedDetails = detailJobs.awaitAll().mapNotNull { it.second }
        val seedTags = tagJobs.awaitAll().toMap()
        val relatedCandidates = relatedJobs.awaitAll().flatten()

        val profile = RecommendationEngine.buildUserProfile(
            history = snapshot.history,
            favorites = snapshot.favorites,
            likedVideos = snapshot.liked,
            followedMids = snapshot.followedMids,
            seedDetails = seedDetails,
            seedTags = seedTags,
            config = config,
        )

        val topProfileTags = profile.tagWeights.entries
            .sortedByDescending { it.value }
            .take(3)
            .map { it.key }
        val extraCalls = buildList {
            if (topProfileTags.isNotEmpty()) {
                add(
                    async {
                        runCatching {
                            api.searchRecommendationCandidates(
                                query = topProfileTags.take(2).joinToString(" "),
                                order = "stow",
                                recallSource = RecallSource.TAG_SEARCH,
                            )
                        }.getOrDefault(emptyList())
                    },
                )
            }
            profile.activeTopics.take(2).forEach { topic ->
                val officialKw = topic.officialKeywords.firstOrNull().orEmpty()
                val topicKw = topic.keywords.firstOrNull().orEmpty()
                if (officialKw.isNotBlank() && topicKw.isNotBlank()) {
                    add(
                        async {
                            runCatching {
                                api.searchRecommendationCandidates(
                                    query = "$officialKw $topicKw",
                                    order = "pubdate",
                                    recallSource = RecallSource.OFFICIAL_TOPIC,
                                )
                            }.getOrDefault(emptyList())
                        },
                    )
                }
            }
            val topCreators = profile.creatorAffinities.entries
                .sortedByDescending { it.value }
                .take(3)
                .map { it.key }
            topCreators.forEach { mid ->
                add(async { loadPreferredCreatorCandidates(mid) })
            }
        }

        val extraCandidates = extraCalls.awaitAll().flatten()
        val combinedTitle = seedDetails.joinToString(" ") { it.title }
        val combinedTags = seedTags.values.flatten().distinct()
        val primarySeed = cleanedSeeds.firstOrNull().orEmpty()
        val filteredPool = (relatedCandidates + extraCandidates)
            .filterNot { it.bvid in cleanedSeeds }

        val batch = RecommendationEngine.rankAndDiversify(
            seedBvid = primarySeed,
            seedTitle = combinedTitle,
            seedDurationSeconds = seedDetails.firstOrNull()?.durationSeconds ?: 180L,
            seedTags = combinedTags,
            candidates = filteredPool,
            profile = profile,
            config = config,
            recentlyShownBvids = emptySet(),
            limit = 12,
        )
        ProfileTestResult(
            seedDetails = seedDetails,
            profile = profile,
            batch = batch,
        )
    }

    fun clearSession() {
        cache.clear()
        synchronized(sessionLock) { sessionShownBvids.clear() }
    }

    private suspend fun loadPreferredCreatorCandidates(mid: Long): List<RecommendationCandidate> {
        val stubProfile = AuthorProfile(mid = mid, name = "", avatarUrl = "", sign = "")
        val page = runCatching {
            authors.videosPage(mid = mid, page = 1, pageSize = 8, fallbackProfile = stubProfile)
        }.getOrNull() ?: return emptyList()
        return page.videos.take(5).map { video ->
            RecommendationCandidate(
                bvid = video.bvid,
                title = video.title,
                creatorName = video.creatorName,
                creatorId = video.creatorId.takeIf { it > 0L } ?: mid,
                creatorAvatar = page.profile.avatarUrl,
                creatorOfficialTitle = page.profile.officialTitle,
                isOfficialAccount = page.profile.officialTitle.contains("官方"),
                coverUrl = video.coverUrl,
                durationSeconds = com.smdaf.app.data.bilibili.parseDurationSeconds(video.durationText),
                durationText = video.durationText,
                publishedAtEpochSeconds = video.publishedAtEpochSeconds,
                stat = VideoStat(view = video.viewCount),
                recallSource = RecallSource.PREFERRED_CREATOR,
            )
        }
    }

    private suspend fun collectBehaviorSnapshot(config: UserPreferenceConfig): BehaviorSnapshot {
        val history = library.history.first()
        val favorites = library.favorites.first()
        val liked = library.likedVideos.first()
        val followedFromFeed = following.state.value.followedCreators.map { it.mid }.toSet()
        val followedFromRepo = authors.followStates.value.filterValues { it }.keys
        return BehaviorSnapshot(
            history = history,
            favorites = favorites,
            liked = liked,
            followedMids = followedFromFeed + followedFromRepo + config.favoriteCreatorMids,
        )
    }

    private fun recordShown(bvids: List<String>) {
        if (bvids.isEmpty()) return
        synchronized(sessionLock) {
            bvids.forEach { bvid ->
                if (bvid !in sessionShownBvids) {
                    sessionShownBvids.addLast(bvid)
                    while (sessionShownBvids.size > MAX_SESSION_SHOWN) {
                        sessionShownBvids.removeFirst()
                    }
                }
            }
        }
    }

    private data class BehaviorSnapshot(
        val history: List<com.smdaf.app.domain.LibraryVideo>,
        val favorites: List<com.smdaf.app.domain.LibraryVideo>,
        val liked: List<com.smdaf.app.domain.LibraryVideo>,
        val followedMids: Set<Long>,
    )

    private companion object {
        const val MAX_SESSION_SHOWN = 48
        const val VIDEO_RECOMMEND_LIMIT = 20
        const val MIN_RELATED_ITEMS = 6
        const val DEFAULT_CACHE_MAX_ENTRIES = 32
        const val DEFAULT_CACHE_TTL_MS = 10L * 60L * 1000L
        const val EXTRA_RECALL_TIMEOUT_MS = 1_800L
    }
}

/**
 * 渐进推荐合并保护：若首阶段已推送初版列表，二阶段仅追加不重复新项而不改写或顶替已展示的前置视频，
 * 从源头避免相关推荐先闪现一批视频再突变为另一批视频。
 */
internal fun mergePreliminaryRecommendationBatch(
    preliminary: RecommendationBatch,
    enriched: RecommendationBatch,
    limit: Int,
): RecommendationBatch {
    if (preliminary.items.isEmpty()) return enriched
    val seen = preliminary.items.mapTo(HashSet(preliminary.items.size)) { it.candidate.bvid }
    val appended = enriched.items.filter { it.candidate.bvid !in seen }
    return enriched.copy(
        items = (preliminary.items + appended).take(limit.coerceAtLeast(preliminary.items.size)),
    )
}
