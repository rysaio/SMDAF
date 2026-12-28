package com.smdaf.app.domain

/** 发现页通用主题标识（空或 general 表示非特定主题）。 */
const val GENERAL_DISCOVER_TOPIC_ID: String = "general"

/** 用户在本机对单条视频的推荐偏好反馈（仅本机生效，不上报 B 站）。 */
enum class LocalDiscoverFeedback {
    NONE,
    LIKE,
    DISLIKE,
}

/** 发现页单条推送。 */
data class DiscoverFeedItem(
    val candidate: RecommendationCandidate,
    val topicId: String = GENERAL_DISCOVER_TOPIC_ID,
    val score: Float = 0f,
    val qualityScore: Float = 0f,
)

/** 发现页过滤原因，只用于本地诊断与测试。 */
enum class DiscoverDropReason {
    SHORT,
    LOW_EFFORT,
    SPAM,
    ATTACK,
    CLICKBAIT,
    LOW_ENGAGEMENT,
    DUPLICATE,
    SEEN,
    DISLIKED,
    BLOCKED_CREATOR,
}

/** 发现页一轮召回结果。 */
data class DiscoverFeedBatch(
    val items: List<DiscoverFeedItem>,
    val fetchedCount: Int = 0,
    val filteredCount: Int = 0,
    val dropCounts: Map<DiscoverDropReason, Int> = emptyMap(),
    val hasMore: Boolean = true,
)
