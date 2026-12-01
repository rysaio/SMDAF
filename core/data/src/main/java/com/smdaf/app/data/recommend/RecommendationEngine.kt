package com.smdaf.app.data.recommend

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
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * 本地可解释高质量视频推荐引擎：
 * 1. 从历史/收藏/点赞/关注/种子视频构建端侧用户兴趣画像；
 * 2. 排除低质短视频、切片与低互动标题党，同时对官方账号 PV 放宽合理门槛；
 * 3. 按主题规则（如「崩铁」）定向提升喜好主播与官方账号比例权重，并跨视频抑制重复曝光。
 */
object RecommendationEngine {
    private val LOW_QUALITY_CLIP_REGEX = Regex(
        "切片|直播回放|录屏|搬运|一口气看完|\\d+分钟看完|秒懂|合集搬运|精剪|高能剪辑|营销号",
        RegexOption.IGNORE_CASE,
    )

    private val GENERIC_TAGS = setOf(
        "生活", "日常", "搞笑", "娱乐", "视频", "单机游戏", "手机游戏", "网络游戏",
        "哔哩哔哩", "vlog", "打卡", "记录", "游戏", "电子竞技", "分享", "日常vlog",
    )

    private val OFFICIAL_NAME_MARKERS = listOf(
        "官方", "官号", "工作室", "发行", "miHoYo", "米哈游",
    )

    fun extractDistinctiveTags(
        tags: List<String>,
        creatorName: String = "",
        limit: Int = 2,
    ): List<String> {
        val cleanCreator = creatorName.trim().lowercase()
        return tags
            .map { it.trim() }
            .filter { tag ->
                tag.length >= 2 &&
                    tag.lowercase() !in GENERIC_TAGS &&
                    (cleanCreator.isBlank() || tag.lowercase() != cleanCreator)
            }
            .distinctBy { it.lowercase() }
            .take(limit)
    }

    fun detectMatchedTopics(
        title: String,
        tags: List<String> = emptyList(),
        tname: String = "",
        rules: List<TopicBoostRule>,
    ): List<TopicBoostRule> {
        val haystack = buildString {
            append(title)
            append(' ')
            append(tname)
            append(' ')
            append(tags.joinToString(" "))
        }.lowercase()
        return rules.filter { rule ->
            rule.enabled && rule.keywords.any { kw ->
                kw.isNotBlank() && haystack.contains(kw.trim().lowercase())
            }
        }
    }

    fun isOfficialCandidate(
        candidate: RecommendationCandidate,
        activeTopics: List<TopicBoostRule>,
    ): Boolean {
        if (candidate.isOfficialAccount) return true
        val officialTitle = candidate.creatorOfficialTitle
        if (officialTitle.contains("官方") || officialTitle.contains("机构") || officialTitle.contains("企业")) {
            return true
        }
        val nameLower = candidate.creatorName.lowercase()
        if (OFFICIAL_NAME_MARKERS.any { nameLower.contains(it.lowercase()) }) {
            return true
        }
        return activeTopics.any { topic ->
            topic.officialKeywords.any { kw ->
                kw.isNotBlank() && nameLower.contains(kw.trim().lowercase())
            }
        }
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
        val creatorAffinities = linkedMapOf<Long, Float>()
        val tagWeights = linkedMapOf<String, Float>()
        val zoneWeights = linkedMapOf<String, Float>()

        fun addCreator(mid: Long, delta: Float) {
            if (mid > 0L) creatorAffinities[mid] = (creatorAffinities[mid] ?: 0f) + delta
        }

        history.take(40).forEachIndexed { idx, video ->
            val recency = (1f - idx * 0.015f).coerceAtLeast(0.35f)
            addCreator(video.creatorId, 1.0f * recency)
        }
        likedVideos.take(40).forEach { video -> addCreator(video.creatorId, 2.2f) }
        favorites.take(50).forEach { video -> addCreator(video.creatorId, 3.0f) }
        followedMids.forEach { mid -> addCreator(mid, 1.5f) }
        config.favoriteCreatorMids.forEach { mid -> addCreator(mid, 5.0f) }

        val seedSummaries = seedDetails.map { detail ->
            addCreator(detail.creatorId, 4.0f)
            if (detail.tname.isNotBlank()) {
                zoneWeights[detail.tname] = (zoneWeights[detail.tname] ?: 0f) + 3.0f
            }
            seedTags[detail.bvid].orEmpty().forEach { tag ->
                val clean = tag.trim()
                if (clean.isNotBlank() && clean.lowercase() !in GENERIC_TAGS) {
                    tagWeights[clean] = (tagWeights[clean] ?: 0f) + 3.5f
                }
            }
            PlaylistItem(
                bvid = detail.bvid,
                title = detail.title,
                creatorName = detail.creatorName,
                creatorId = detail.creatorId,
                coverUrl = detail.coverUrl,
                durationText = "",
                publishedAtEpochSeconds = detail.publishedAtEpochSeconds,
            )
        }

        val topicCandidates = buildString {
            seedDetails.forEach { append(it.title).append(' ').append(it.tname).append(' ') }
            seedTags.values.flatten().forEach { append(it).append(' ') }
            favorites.take(15).forEach { append(it.title).append(' ') }
            likedVideos.take(15).forEach { append(it.title).append(' ') }
            history.take(15).forEach { append(it.title).append(' ') }
        }
        val activeTopics = detectMatchedTopics(
            title = topicCandidates,
            rules = config.topicRules,
        )

        return UserInterestProfile(
            creatorAffinities = creatorAffinities,
            tagWeights = tagWeights,
            zoneWeights = zoneWeights,
            followedMids = followedMids,
            favoriteMids = config.favoriteCreatorMids.toSet(),
            activeTopics = activeTopics,
            seedSummaries = seedSummaries,
        )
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
        limit: Int = 8,
    ): RecommendationBatch {
        val dropCounts = linkedMapOf<RecommendationDropReason, Int>()
        fun recordDrop(reason: RecommendationDropReason) {
            dropCounts[reason] = (dropCounts[reason] ?: 0) + 1
        }

        val matchedTopics = (
            detectMatchedTopics(seedTitle, seedTags, "", config.topicRules) + profile.activeTopics
            ).distinctBy { it.id }

        val deduplicated = mergeCandidates(candidates)
        val normalizedSeedTags = extractDistinctiveTags(seedTags, limit = 6).map { it.lowercase() }.toSet()
        val scored = mutableListOf<RecommendedVideo>()

        for (candidate in deduplicated) {
            if (candidate.bvid.isBlank() || candidate.bvid == seedBvid) {
                recordDrop(RecommendationDropReason.DUPLICATE_SEED)
                continue
            }

            val isOfficial = isOfficialCandidate(candidate, matchedTopics)
            if (config.filterShortsAndClips) {
                val minDur = when {
                    isOfficial -> 30L
                    seedDurationSeconds in 1L..89L -> 45L
                    else -> config.minDurationSeconds.toLong()
                }
                if (candidate.durationSeconds in 1L until minDur) {
                    recordDrop(RecommendationDropReason.SHORT_DURATION)
                    continue
                }
                if (!isOfficial && LOW_QUALITY_CLIP_REGEX.containsMatchIn(candidate.title)) {
                    recordDrop(RecommendationDropReason.CLIP_OR_LOW_QUALITY)
                    continue
                }
                if (!isOfficial &&
                    candidate.recallSource == RecallSource.RELATED &&
                    candidate.stat.view >= 50_000L
                ) {
                    val view = candidate.stat.view.toFloat()
                    val coinRatio = candidate.stat.coin / view
                    val favRatio = candidate.stat.favorite / view
                    if (coinRatio < 0.0008f && favRatio < 0.0012f) {
                        recordDrop(RecommendationDropReason.CLICKBAIT_LOW_ENGAGEMENT)
                        continue
                    }
                }
            }

            val qualityScore = computeQualityScore(candidate)
            val affinityScore = computeAffinityScore(
                candidate = candidate,
                isOfficial = isOfficial,
                matchedTopics = matchedTopics,
                normalizedSeedTags = normalizedSeedTags,
                profile = profile,
            )
            val repeatPenalty = if (candidate.bvid in recentlyShownBvids) 35f else 0f
            val totalScore = (qualityScore * 0.45f + affinityScore * 0.55f - repeatPenalty).coerceAtLeast(0f)

            val creatorAffinity = profile.creatorAffinities[candidate.creatorId] ?: 0f
            val isExplicitFavorite = candidate.creatorId in profile.favoriteMids
            val isPreferredCreator = isExplicitFavorite ||
                creatorAffinity >= 2.2f ||
                candidate.creatorId in profile.followedMids

            val bucket = when {
                isOfficial -> RecommendationBucket.OFFICIAL
                isPreferredCreator -> RecommendationBucket.PREFERRED_CREATOR
                else -> RecommendationBucket.DISCOVERY
            }

            val badges = buildBadges(
                candidate = candidate,
                isOfficial = isOfficial,
                isExplicitFavorite = isExplicitFavorite,
                isPreferredCreator = isPreferredCreator,
                qualityScore = qualityScore,
                matchedTopics = matchedTopics,
            )

            scored += RecommendedVideo(
                candidate = candidate,
                totalScore = totalScore,
                qualityScore = qualityScore,
                affinityScore = affinityScore,
                badges = badges,
                bucket = bucket,
            )
        }

        val sortedAll = scored.sortedByDescending { it.totalScore }
        val selected = selectWithBucketQuotas(
            candidates = sortedAll,
            matchedTopics = matchedTopics,
            config = config,
            limit = limit,
        )

        val filteredNoise = (dropCounts[RecommendationDropReason.SHORT_DURATION] ?: 0) +
            (dropCounts[RecommendationDropReason.CLIP_OR_LOW_QUALITY] ?: 0) +
            (dropCounts[RecommendationDropReason.CLICKBAIT_LOW_ENGAGEMENT] ?: 0)

        return RecommendationBatch(
            seedBvid = seedBvid,
            items = selected,
            filteredOutCount = filteredNoise,
            dropCounts = dropCounts,
            matchedTopics = matchedTopics.map { it.name },
            profileTags = profile.tagWeights.entries
                .sortedByDescending { it.value }
                .take(5)
                .map { it.key },
        )
    }

    private fun mergeCandidates(candidates: List<RecommendationCandidate>): List<RecommendationCandidate> {
        val byBvid = linkedMapOf<String, RecommendationCandidate>()
        for (item in candidates) {
            if (item.bvid.isBlank()) continue
            val existing = byBvid[item.bvid]
            if (existing == null) {
                byBvid[item.bvid] = item
            } else {
                val mergedTags = (existing.tags + item.tags).distinct()
                val preferred = if (item.stat.coin > existing.stat.coin || item.isOfficialAccount) {
                    item.copy(tags = mergedTags)
                } else {
                    existing.copy(tags = mergedTags)
                }
                byBvid[item.bvid] = preferred
            }
        }
        return byBvid.values.toList()
    }

    private fun computeQualityScore(candidate: RecommendationCandidate): Float {
        val stat = candidate.stat
        val view = stat.view.coerceAtLeast(1L).toFloat()
        val hasCoinData = stat.coin > 0L || candidate.recallSource == RecallSource.RELATED
        val engagementScore = if (stat.view > 0L) {
            if (hasCoinData) {
                val coinNorm = ((stat.coin / view) / 0.025f).coerceIn(0f, 1f)
                val favNorm = ((stat.favorite / view) / 0.04f).coerceIn(0f, 1f)
                val likeNorm = ((stat.like / view) / 0.08f).coerceIn(0f, 1f)
                coinNorm * 40f + favNorm * 35f + likeNorm * 15f
            } else {
                val favNorm = ((stat.favorite / view) / 0.04f).coerceIn(0f, 1f)
                val likeNorm = ((stat.like / view) / 0.08f).coerceIn(0f, 1f)
                val popNorm = (ln(view + 1f) / 15f).coerceIn(0f, 1f)
                favNorm * 45f + likeNorm * 30f + popNorm * 15f
            }
        } else {
            35f
        }

        val durationBonus = when (candidate.durationSeconds) {
            in 240L..2100L -> 10f
            in 120L..239L, in 2101L..3600L -> 7f
            in 3601L..5400L -> 5f
            in 5401L..Long.MAX_VALUE -> 3f
            else -> 5f
        }
        return (engagementScore + durationBonus).coerceIn(0f, 100f)
    }

    private fun computeAffinityScore(
        candidate: RecommendationCandidate,
        isOfficial: Boolean,
        matchedTopics: List<TopicBoostRule>,
        normalizedSeedTags: Set<String>,
        profile: UserInterestProfile,
    ): Float {
        var score = 0f
        val creatorAff = profile.creatorAffinities[candidate.creatorId] ?: 0f
        score += (creatorAff * 6.5f).coerceAtMost(38f)

        val candidateTopicMatches = detectMatchedTopics(
            title = candidate.title,
            tags = candidate.tags,
            tname = candidate.tname,
            rules = matchedTopics,
        )
        if (candidateTopicMatches.isNotEmpty()) {
            score += 24f
            if (isOfficial) score += 16f
        } else if (isOfficial) {
            score += 8f
        }

        val candidateTokens = candidate.tags.map { it.lowercase() }.toSet()
        val titleLower = candidate.title.lowercase()
        val seedOverlap = normalizedSeedTags.count { tag ->
            tag in candidateTokens || titleLower.contains(tag)
        }
        val profileTagScore = profile.tagWeights.entries.sumOf { (tag, weight) ->
            val low = tag.lowercase()
            if (low in candidateTokens || titleLower.contains(low)) weight.toDouble() else 0.0
        }.toFloat()
        score += (seedOverlap * 7f + profileTagScore * 1.8f).coerceAtMost(26f)

        val zoneWeight = profile.zoneWeights[candidate.tname] ?: 0f
        score += (zoneWeight * 2.5f).coerceAtMost(10f)

        if (candidate.recallSource == RecallSource.PREFERRED_CREATOR) score += 8f
        if (candidate.recallSource == RecallSource.OFFICIAL_TOPIC) score += 8f

        return score.coerceIn(0f, 100f)
    }

    private fun buildBadges(
        candidate: RecommendationCandidate,
        isOfficial: Boolean,
        isExplicitFavorite: Boolean,
        isPreferredCreator: Boolean,
        qualityScore: Float,
        matchedTopics: List<TopicBoostRule>,
    ): List<String> {
        val badges = mutableListOf<String>()
        if (isOfficial) badges += "官方账号"
        if (isExplicitFavorite) {
            badges += "喜好主播"
        } else if (isPreferredCreator) {
            badges += "常看UP"
        }
        val topicHit = detectMatchedTopics(candidate.title, candidate.tags, candidate.tname, matchedTopics)
        if (topicHit.isNotEmpty()) {
            badges += topicHit.first().name
        }
        if (badges.size < 3 && qualityScore >= 55f) {
            badges += "高投币收藏"
        }
        return badges.take(3)
    }

    private fun selectWithBucketQuotas(
        candidates: List<RecommendedVideo>,
        matchedTopics: List<TopicBoostRule>,
        config: UserPreferenceConfig,
        limit: Int,
    ): List<RecommendedVideo> {
        if (candidates.size <= limit && limit <= 0) return emptyList()
        val targetPrefRatio = if (matchedTopics.isNotEmpty()) {
            maxOf(config.preferredCreatorRatio, matchedTopics.maxOf { it.preferredCreatorRatio })
        } else {
            config.preferredCreatorRatio
        }
        val targetOfficialRatio = if (matchedTopics.isNotEmpty()) {
            maxOf(config.officialAccountRatio, matchedTopics.maxOf { it.officialRatio })
        } else {
            config.officialAccountRatio
        }

        val officialCandidates = candidates.filter { it.bucket == RecommendationBucket.OFFICIAL }
        val preferredCandidates = candidates.filter { it.bucket == RecommendationBucket.PREFERRED_CREATOR }

        val officialQuota = (limit * targetOfficialRatio).roundToInt()
            .coerceAtMost(officialCandidates.size)
        val preferredQuota = (limit * targetPrefRatio).roundToInt()
            .coerceAtMost(preferredCandidates.size)

        val picked = mutableListOf<RecommendedVideo>()
        val pickedBvids = HashSet<String>()
        val authorCounts = HashMap<Long, Int>()

        fun tryAdd(item: RecommendedVideo, ignoreAuthorCap: Boolean = false): Boolean {
            if (picked.size >= limit) return false
            if (item.candidate.bvid in pickedBvids) return false
            val mid = item.candidate.creatorId
            val maxPerAuthor = if (item.bucket == RecommendationBucket.DISCOVERY) 1 else 2
            val currentAuthorCount = if (mid > 0L) (authorCounts[mid] ?: 0) else 0
            if (!ignoreAuthorCap && mid > 0L && currentAuthorCount >= maxPerAuthor) return false
            picked += item
            pickedBvids += item.candidate.bvid
            if (mid > 0L) authorCounts[mid] = currentAuthorCount + 1
            return true
        }

        var officialPicked = 0
        for (item in officialCandidates) {
            if (officialPicked >= officialQuota) break
            if (tryAdd(item)) officialPicked += 1
        }

        var preferredPicked = 0
        for (item in preferredCandidates) {
            if (preferredPicked >= preferredQuota) break
            if (tryAdd(item)) preferredPicked += 1
        }

        for (item in candidates) {
            if (picked.size >= limit) break
            tryAdd(item)
        }
        if (picked.size < limit) {
            for (item in candidates) {
                if (picked.size >= limit) break
                tryAdd(item, ignoreAuthorCap = true)
            }
        }
        return picked
    }
}
