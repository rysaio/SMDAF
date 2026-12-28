package com.smdaf.app.domain

/** 发现页推送主题（可扩展，不再硬编码 6 游戏位宽限制）。 */
enum class DiscoverTopic {
    GENSHIN,
    STAR_RAIL,
    ZZZ,
    WUTHERING_WAVES,
    NTE,
    ENDFIELD,
    SILVER_PALACE,
    ARKNIGHTS,
    ANANTA,
    VERTICAL_FAN,
    AI_SHORTS,
    MC_SHORTS,
    MC_PVP,
    GENERAL;

    val isSpecific: Boolean get() = this != GENERAL
}

/** 发现页召回内容形态，仅用于本地混合与排序，不向界面展示。 */
enum class DiscoverSourceKind {
    OFFICIAL,
    FAN_ANIMATION,
    MMD,
    MUSIC,
    CLIP,
    SHOWCASE,
    VERTICAL_SHORT,
    AI_FILM,
    MC_CRAFT,
    MC_PVP,
    RELATED_GRAPH,
    BILIBILI_WEB,
    BILIBILI_APP,
    BILIBILI_STORY,
    POPULAR_CHART,
    DYNAMIC_INTEREST,
}

/** 视频时长与画面形态分桶（用于公平评估优质短视频与竖屏二创）。 */
enum class DiscoverFormatBucket {
    VERTICAL_SHORT,
    HORIZ_SHORT,
    STANDARD,
    LONG,
}

/** 发现页单条推送。 */
data class DiscoverFeedItem(
    val candidate: RecommendationCandidate,
    val topic: DiscoverTopic = DiscoverTopic.GENERAL,
    val sourceKind: DiscoverSourceKind = DiscoverSourceKind.BILIBILI_APP,
    val score: Float = 0f,
    val qualityScore: Float = 0f,
)

/** 发现页过滤原因，只用于本地诊断与测试。 */
enum class DiscoverDropReason {
    SHORT,
    OFF_TOPIC,
    CONTENT_MISMATCH,
    SPAM,
    ATTACK,
    CLICKBAIT,
    MC_CHEAT,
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
