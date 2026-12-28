package com.smdaf.app.domain

import kotlinx.serialization.Serializable

/** 视频核心互动统计。 */
@Serializable
data class VideoStat(
    val view: Long = 0L,
    val like: Long = 0L,
    val coin: Long = 0L,
    val favorite: Long = 0L,
    val danmaku: Long = 0L,
)

/** 候选视频召回渠道。 */
enum class RecallSource {
    RELATED,
    TAG_SEARCH,
    PREFERRED_CREATOR,
    OFFICIAL_TOPIC,
    WEB_FEED,
    APP_FEED,
    STORY_FEED,
    POPULAR,
    RANKING,
    DYNAMIC_SEARCH,
    CREATOR_SPACE,
}

/** 推荐槽位分桶。 */
enum class RecommendationBucket {
    OFFICIAL,
    PREFERRED_CREATOR,
    DISCOVERY,
}

/** 推荐过滤原因统计。 */
enum class RecommendationDropReason {
    DUPLICATE_SEED,
    SHORT_DURATION,
    CLIP_OR_LOW_QUALITY,
    CLICKBAIT_LOW_ENGAGEMENT,
}

/** 推荐引擎候选视频。 */
data class RecommendationCandidate(
    val bvid: String,
    val aid: Long = 0L,
    val title: String,
    val creatorName: String,
    val creatorId: Long,
    val creatorAvatar: String = "",
    val creatorOfficialTitle: String = "",
    val isOfficialAccount: Boolean = false,
    val coverUrl: String = "",
    val durationSeconds: Long = 0L,
    val durationText: String = "",
    val publishedAtEpochSeconds: Long = 0L,
    val tname: String = "",
    val stat: VideoStat = VideoStat(),
    val tags: List<String> = emptyList(),
    val recallSource: RecallSource = RecallSource.RELATED,
    val width: Int = 0,
    val height: Int = 0,
    val isVertical: Boolean = false,
    val copyright: Int = 0,
    val rcmdReason: String = "",
    val isFollowed: Boolean = false,
    val hasLikeStat: Boolean = false,
    val hasSaveStat: Boolean = false,
) {
    val resolvedIsVertical: Boolean
        get() = isVertical || (width > 0 && height > 0 && height > width)
}

/** 主题加权规则（例如针对「崩坏：星穹铁道」定向提升喜好主播与官方账号比例）。 */
@Serializable
data class TopicBoostRule(
    val id: String,
    val name: String,
    val keywords: List<String>,
    val officialKeywords: List<String>,
    val preferredCreatorRatio: Float = 0.40f,
    val officialRatio: Float = 0.25f,
    val enabled: Boolean = true,
) {
    companion object {
        val DEFAULT_RULES: List<TopicBoostRule> = listOf(
            TopicBoostRule(
                id = "star_rail",
                name = "崩坏：星穹铁道",
                keywords = listOf(
                    "崩坏：星穹铁道",
                    "星穹铁道",
                    "崩铁",
                    "星铁",
                    "Honkai: Star Rail",
                    "HSR",
                ),
                officialKeywords = listOf(
                    "崩坏星穹铁道",
                    "米哈游",
                    "miHoYo",
                    "帕姆",
                ),
                preferredCreatorRatio = 0.40f,
                officialRatio = 0.25f,
                enabled = true,
            ),
        )
    }
}

/** 用户可调的推荐偏好与测试种子配置。 */
@Serializable
data class UserPreferenceConfig(
    val filterShortsAndClips: Boolean = true,
    val minDurationSeconds: Int = 120,
    val preferredCreatorRatio: Float = 0.35f,
    val officialAccountRatio: Float = 0.20f,
    val seedBvids: List<String> = emptyList(),
    val favoriteCreatorMids: List<Long> = emptyList(),
    val favoriteCreatorNames: Map<Long, String> = emptyMap(),
    val topicRules: List<TopicBoostRule> = TopicBoostRule.DEFAULT_RULES,
)

/** 从历史/收藏/点赞/关注/种子视频抽取出的端侧兴趣画像。 */
data class UserInterestProfile(
    val creatorAffinities: Map<Long, Float> = emptyMap(),
    val tagWeights: Map<String, Float> = emptyMap(),
    val zoneWeights: Map<String, Float> = emptyMap(),
    val followedMids: Set<Long> = emptySet(),
    val favoriteMids: Set<Long> = emptySet(),
    val activeTopics: List<TopicBoostRule> = emptyList(),
    val seedSummaries: List<PlaylistItem> = emptyList(),
)

/** 带可解释分值与徽标的推荐结果项。 */
data class RecommendedVideo(
    val candidate: RecommendationCandidate,
    val totalScore: Float,
    val qualityScore: Float,
    val affinityScore: Float,
    val badges: List<String>,
    val bucket: RecommendationBucket,
)

/** 单次推荐结果批次及过滤诊断。 */
data class RecommendationBatch(
    val seedBvid: String,
    val items: List<RecommendedVideo>,
    val filteredOutCount: Int = 0,
    val dropCounts: Map<RecommendationDropReason, Int> = emptyMap(),
    val matchedTopics: List<String> = emptyList(),
    val profileTags: List<String> = emptyList(),
)
