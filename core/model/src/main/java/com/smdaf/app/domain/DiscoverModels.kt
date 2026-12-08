package com.smdaf.app.domain

/** 发现页推送主题。 */
enum class DiscoverTopic {
    GENSHIN,
    STAR_RAIL,
    ZZZ,
    WUTHERING_WAVES,
    NTE,
    ENDFIELD,
    GENERAL,
}

/** 发现页召回内容形态，仅用于本地混合与排序，不向界面展示。 */
enum class DiscoverSourceKind {
    OFFICIAL,
    FAN_ANIMATION,
    MMD,
    MUSIC,
    CLIP,
    SHOWCASE,
    BILIBILI_APP,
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
    LOW_ENGAGEMENT,
    DUPLICATE,
    SEEN,
}

/** 发现页一轮召回结果。 */
data class DiscoverFeedBatch(
    val items: List<DiscoverFeedItem>,
    val fetchedCount: Int = 0,
    val filteredCount: Int = 0,
    val dropCounts: Map<DiscoverDropReason, Int> = emptyMap(),
    val hasMore: Boolean = true,
)
