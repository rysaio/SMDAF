package com.smdaf.app.domain

/** 发现页通用主题标识（空或 general 表示非特定主题）。 */
const val GENERAL_DISCOVER_TOPIC_ID: String = "general"

/** 发现页内容来源模式：关闭应用内推送时展示 B 站网页端登录推送，开启时启用本地推荐引擎。 */
enum class DiscoverFeedMode {
    BILIBILI_WEB,
    LOCAL_ENGINE,
}

/** 可选的本地推送偏好预设（支持多选，全不选时仅基于本机行为学习）。 */
enum class DiscoverPreferencePreset(val id: String, val label: String) {
    ACG_GAME("acg_game", "二游"),
    ANIME("anime", "动画"),
    GAME("game", "游戏"),
    MUSIC("music", "音乐"),
    TECH("tech", "科技"),
    KNOWLEDGE("knowledge", "知识"),
    FILM("film", "影视"),
    LIFE("life", "生活");

    companion object {
        fun fromId(id: String): DiscoverPreferencePreset? =
            entries.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }
    }
}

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
    OUT_OF_PROFILE,
    EXCLUDED_KEYWORD,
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
    val requiresLogin: Boolean = false,
)
