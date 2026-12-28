package com.smdaf.app.data.recommend

import com.smdaf.app.domain.GENERAL_DISCOVER_TOPIC_ID
import com.smdaf.app.domain.RecommendationCandidate

/** 单个可搜索主题查询条目（供默认种子与后续自定义推送搜索共用）。 */
data class TopicSearchQuery(val query: String, val order: String = "stow", val duration: Int = 0)

/** 声明式主题配置：用纯数据取代硬编码枚举与角色词典，便于扩展自定义订阅与推送搜索。 */
data class DiscoverTopicSeed(
    val id: String,
    val keywords: List<String>,
    val officialMid: Long = 0L,
    val queries: List<TopicSearchQuery> = emptyList(),
)

internal enum class DiscoverSourceGroup { RELATED, STORY, CREATOR, SEARCH }

/** 可插拔候选源：发现页各通道与后续搜索订阅源均以同一契约接入管线。 */
internal class DiscoverCandidateSource(
    val id: String,
    val topicId: String,
    val group: DiscoverSourceGroup,
    val weight: Float,
    val preferredOrder: String = "stow",
    val fetch: suspend (page: Int, order: String) -> List<RecommendationCandidate>,
)

internal data class DiscoverFetchPlan(val source: DiscoverCandidateSource, val page: Int, val order: String)
internal data class SourceCursor(val orderIdx: Int = 0, val page: Int = 1, val lowYieldStreak: Int = 0, val skipUntilWave: Int = 0)

/** 默认发现页主题种子与轻量化波次调度器（保留单源翻页与低产跳过）。 */
internal object DiscoverSources {
    const val VERTICAL_TOPIC_ID = "vertical_fan"
    const val WAVE_SIZE = 7
    const val MAX_SEARCH_PER_WAVE = 4
    const val MAX_CREATOR_PER_WAVE = 2
    const val MAX_PER_TOPIC_PER_WAVE = 2
    const val MAX_PAGE_PER_ORDER = 5
    private val ORDER_CYCLE = arrayOf("stow", "totalrank", "pubdate", "dm", "click")

    private fun q(query: String, order: String = "stow", dur: Int = 0) = TopicSearchQuery(query, order, dur)
    private fun seed(id: String, kws: String, mid: Long = 0L, vararg qs: TopicSearchQuery) =
        DiscoverTopicSeed(id, kws.split('|'), mid, qs.toList())

    val defaultTopicSeeds: List<DiscoverTopicSeed> = listOf(
        seed("genshin", "原神|提瓦特|genshin", 401742377L, q("原神 同人动画 手书"), q("原神 MMD 混剪", dur = 1), q("原神 交响 音乐 风景")),
        seed("star_rail", "崩铁|星穹铁道|星铁|star rail", 1340190821L, q("崩铁 同人动画 手书"), q("崩铁 MMD 二创", dur = 1), q("星穹铁道 EP 音乐 混剪")),
        seed("zzz", "绝区零|新艾利都|zenless|zzz", 1636034895L, q("绝区零 同人动画 手书"), q("绝区零 MMD 混剪", dur = 1), q("绝区零 EP 动作 实机")),
        seed("wuthering_waves", "鸣潮|wuwa|wuthering", 1955897084L, q("鸣潮 同人动画 手书"), q("鸣潮 MMD 二创", dur = 1), q("鸣潮 EP MV 音乐"), q("鸣潮 混剪 无伤 实机", "totalrank", 1)),
        seed("nte", "异环|neverness|nte", 3546636978489848L, q("异环 二创 动画 手书", "totalrank"), q("异环 MMD 混剪", "totalrank", 1), q("异环 实机 音乐 都市")),
        seed("endfield", "终末地|endfield", 1265652806L, q("终末地 同人动画 手书"), q("终末地 MMD 二创", "totalrank", 1), q("明日方舟终末地 音乐 OST MV"), q("终末地 实机 混剪 演示", "totalrank")),
        seed("silver_palace", "白银之城|白银城|silver palace", 3546879304403742L, q("白银之城 二创 动画 手书", "totalrank"), q("白银之城 MMD 混剪", "totalrank", 1), q("白银之城 实机 音乐 演示")),
        seed("arknights", "明日方舟|arknights", 161775300L, q("明日方舟 同人动画 手书"), q("明日方舟 音乐 EP 混剪")),
        seed("ananta", "无限大|ananta", 3494379073309365L, q("无限大 二创 实机 混剪", "totalrank")),
        seed(VERTICAL_TOPIC_ID, "竖屏二创|竖屏mmd|竖屏手书|竖屏动画|9:16", 0L, q("竖屏 二创 动画 手书", dur = 1), q("竖屏 MMD 混剪 卡点", dur = 1)),
        seed("ai_shorts", "ai小水怪|在这个小镇|ai动画短片|ai微电影|ai短片", 0L, q("AI小水怪", "pubdate", 1), q("在这个小镇", dur = 1), q("AI动画短片 原创 微电影", dur = 1)),
        seed("mc_shorts", "我的世界|minecraft|mc动画|mc建筑", 0L, q("我的世界 动画 短片", dur = 1), q("我的世界 创意 建筑 短片", dur = 1)),
        seed("mc_pvp", "mcpvp|我的世界pvp|起床战争|bedwars|空岛战争|hypixel", 0L, q("我的世界 PVP 集锦", dur = 1)),
    )

    fun inferTopicId(
        text: String,
        tags: List<String> = emptyList(),
        isVertical: Boolean = false,
        seeds: List<DiscoverTopicSeed> = defaultTopicSeeds,
    ): String {
        val lowerTitle = text.lowercase()
        val lowerTags = tags.map { it.lowercase() }
        fun matches(seed: DiscoverTopicSeed) = seed.keywords.any { kw ->
            DiscoverQualityFilter.containsTerm(lowerTitle, kw) || lowerTags.any { DiscoverQualityFilter.containsTerm(it, kw) }
        }
        seeds.firstOrNull { it.id != VERTICAL_TOPIC_ID && matches(it) }?.let { return it.id }
        val vertical = isVertical || seeds.firstOrNull { it.id == VERTICAL_TOPIC_ID }?.let(::matches) == true
        return if (vertical) VERTICAL_TOPIC_ID else GENERAL_DISCOVER_TOPIC_ID
    }

    fun planWave(
        waveIndex: Int,
        sources: List<DiscoverCandidateSource>,
        pullCounts: Map<String, Int> = emptyMap(),
        topicScores: Map<String, Float> = emptyMap(),
        cursors: Map<String, SourceCursor> = emptyMap(),
        waveSize: Int = WAVE_SIZE,
    ): List<DiscoverFetchPlan> {
        val chosen = ArrayList<DiscoverFetchPlan>(waveSize)
        val byGroup = sources.groupBy { it.group }
        byGroup[DiscoverSourceGroup.RELATED].orEmpty().take(2).forEach { if (chosen.size < waveSize) chosen += DiscoverFetchPlan(it, 1, "related") }
        if (waveIndex % 3 == 1 && chosen.size < waveSize) {
            byGroup[DiscoverSourceGroup.STORY]?.firstOrNull()?.let { chosen += DiscoverFetchPlan(it, (waveIndex / 3) + 1, "story") }
        }

        val pool = (byGroup[DiscoverSourceGroup.SEARCH].orEmpty() + byGroup[DiscoverSourceGroup.CREATOR].orEmpty())
            .filter { (cursors[it.id]?.skipUntilWave ?: 0) <= waveIndex }
            .sortedWith(
                compareByDescending<DiscoverCandidateSource> { s ->
                    s.weight + (topicScores[s.topicId] ?: 0f) * 0.22f - (pullCounts[s.id] ?: 0) * 0.28f
                }.thenBy { (it.id.hashCode() xor (waveIndex * 31)) and 0x7FFF },
            )

        val searchCap = if (chosen.isNotEmpty()) MAX_SEARCH_PER_WAVE else (waveSize - 2).coerceAtLeast(MAX_SEARCH_PER_WAVE)
        var searchUsed = 0
        var creatorUsed = 0
        val topicUsed = HashMap<String, Int>()
        for (src in pool) {
            if (chosen.size >= waveSize) break
            val isSpecificTopic = src.topicId != GENERAL_DISCOVER_TOPIC_ID
            if (isSpecificTopic && (topicUsed[src.topicId] ?: 0) >= MAX_PER_TOPIC_PER_WAVE) continue
            val cur = cursors[src.id]
            when (src.group) {
                DiscoverSourceGroup.CREATOR -> if (creatorUsed < MAX_CREATOR_PER_WAVE) {
                    creatorUsed++
                    if (isSpecificTopic) topicUsed[src.topicId] = (topicUsed[src.topicId] ?: 0) + 1
                    chosen += DiscoverFetchPlan(src, (cur?.page ?: 1).coerceIn(1, 4), "pubdate")
                }
                DiscoverSourceGroup.SEARCH -> if (searchUsed < searchCap) {
                    searchUsed++
                    if (isSpecificTopic) topicUsed[src.topicId] = (topicUsed[src.topicId] ?: 0) + 1
                    val oIdx = cur?.orderIdx ?: 0
                    val order = if (oIdx == 0 && (pullCounts[src.id] ?: 0) == 0) src.preferredOrder else ORDER_CYCLE[oIdx % ORDER_CYCLE.size]
                    chosen += DiscoverFetchPlan(src, (cur?.page ?: 1).coerceIn(1, MAX_PAGE_PER_ORDER), order)
                }
                else -> Unit
            }
        }
        return chosen
    }

    fun advanceCursor(current: SourceCursor?, unseenYield: Float, currentWave: Int): SourceCursor {
        val cur = current ?: SourceCursor()
        val streak = if (unseenYield < 0.15f) cur.lowYieldStreak + 1 else 0
        if (streak >= 2 || cur.page >= MAX_PAGE_PER_ORDER) {
            val nextOrder = cur.orderIdx + 1
            return if (nextOrder >= ORDER_CYCLE.size) SourceCursor(skipUntilWave = currentWave + 4) else SourceCursor(orderIdx = nextOrder, page = 1)
        }
        return cur.copy(page = cur.page + 1, lowYieldStreak = streak)
    }
}
