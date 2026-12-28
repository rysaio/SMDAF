package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverSourceKind
import com.smdaf.app.domain.DiscoverSourceKind.*
import com.smdaf.app.domain.DiscoverTopic
import com.smdaf.app.domain.DiscoverTopic.*
import kotlin.math.ln
import kotlin.math.sqrt

internal enum class DiscoverChannel { WEB_RECOMMEND, RELATED_GRAPH, CREATOR_SPACE, TOPIC_SEARCH, STORY_VERTICAL, POPULAR_CHARTS }

internal data class DiscoverSource(
    val id: String,
    val topic: DiscoverTopic,
    val kind: DiscoverSourceKind,
    val channel: DiscoverChannel,
    val weight: Float,
    val query: String = "",
    val officialMid: Long = 0L,
    val pageSize: Int = 24,
    val preferredOrder: String = "stow",
    val durationBucket: Int = 0,
    val chartRid: Int = -1,
    val seedBvid: String = "",
    val seedAid: Long = 0L,
)

internal data class DiscoverFetchSpec(val source: DiscoverSource, val page: Int, val order: String)

internal data class SourceCursorState(
    val orderIdx: Int = 0,
    val page: Int = 1,
    val lowYieldStreak: Int = 0,
    val cooldownUntilSec: Long = 0L,
)

/** 可扩展多路召回源注册表与限频波次调度器（含 9 二游、竖屏二创、AI短片、精选MC/PvP 与多通道限流保护）。 */
internal object DiscoverSources {
    private fun off(id: String, t: DiscoverTopic, mid: Long) = DiscoverSource(id, t, OFFICIAL, DiscoverChannel.CREATOR_SPACE, 1.12f, officialMid = mid, pageSize = 16)
    private fun src(id: String, t: DiscoverTopic, k: DiscoverSourceKind, w: Float, q: String, o: String = "stow", dur: Int = 0) =
        DiscoverSource(id, t, k, DiscoverChannel.TOPIC_SEARCH, w, query = q, preferredOrder = o, durationBucket = dur)
    private fun chart(id: String, rid: Int, w: Float = 0.98f) = DiscoverSource(id, GENERAL, POPULAR_CHART, DiscoverChannel.POPULAR_CHARTS, w, chartRid = rid)

    val webRecommendSource = DiscoverSource("channel_web_recommend", GENERAL, BILIBILI_WEB, DiscoverChannel.WEB_RECOMMEND, 1.10f, pageSize = 24)
    val popularCharts = listOf(chart("chart_popular", 0), chart("chart_weekly", -2, 1.04f), chart("chart_rank_game", 4, 1.00f), chart("chart_rank_anim", 1, 1.00f), chart("chart_rank_music", 3, 0.94f))

    val all: List<DiscoverSource> = listOf(
        off("official_genshin", GENSHIN, 401742377L), off("official_star_rail", STAR_RAIL, 1340190821L), off("official_zzz", ZZZ, 1636034895L),
        off("official_wuthering", WUTHERING_WAVES, 1955897084L), off("official_nte", NTE, 3546636978489848L), off("official_endfield", ENDFIELD, 1265652806L),
        off("official_silver_palace", SILVER_PALACE, 3546879304403742L), off("official_arknights", ARKNIGHTS, 161775300L), off("official_ananta", ANANTA, 3494379073309365L),
        src("wuthering_fan", WUTHERING_WAVES, FAN_ANIMATION, 1.10f, "鸣潮 同人动画 手书"),
        src("wuthering_mmd", WUTHERING_WAVES, MMD, 1.05f, "鸣潮 MMD 二创", dur = 1),
        src("wuthering_music", WUTHERING_WAVES, MUSIC, 1.06f, "鸣潮 EP MV 音乐"),
        src("wuthering_showcase", WUTHERING_WAVES, SHOWCASE, 1.08f, "鸣潮 混剪 无伤 实机", "totalrank", 1),
        src("endfield_fan", ENDFIELD, FAN_ANIMATION, 1.10f, "终末地 同人动画 手书"),
        src("endfield_mmd", ENDFIELD, MMD, 1.05f, "终末地 MMD 二创", "totalrank", 1),
        src("endfield_music", ENDFIELD, MUSIC, 1.06f, "明日方舟终末地 音乐 OST MV"),
        src("endfield_showcase", ENDFIELD, SHOWCASE, 1.08f, "终末地 实机 混剪 演示", "totalrank"),
        src("nte_fan", NTE, FAN_ANIMATION, 1.08f, "异环 二创 动画 手书", "totalrank"),
        src("nte_mmd", NTE, MMD, 1.04f, "异环 MMD 混剪", "totalrank", 1),
        src("nte_showcase", NTE, SHOWCASE, 1.06f, "异环 实机 音乐 都市"),
        src("silver_palace_fan", SILVER_PALACE, FAN_ANIMATION, 1.10f, "白银之城 二创 动画 手书", "totalrank"),
        src("silver_palace_mmd", SILVER_PALACE, MMD, 1.06f, "白银之城 MMD 混剪", "totalrank", 1),
        src("silver_palace_showcase", SILVER_PALACE, SHOWCASE, 1.08f, "白银之城 实机 音乐 演示"),
        src("star_rail_fan", STAR_RAIL, FAN_ANIMATION, 1.08f, "崩铁 同人动画 手书"),
        src("star_rail_mmd", STAR_RAIL, MMD, 1.04f, "崩铁 MMD 二创", dur = 1),
        src("star_rail_music", STAR_RAIL, MUSIC, 1.06f, "星穹铁道 EP 音乐 混剪"),
        src("genshin_fan", GENSHIN, FAN_ANIMATION, 1.08f, "原神 同人动画 手书"),
        src("genshin_mmd", GENSHIN, MMD, 1.04f, "原神 MMD 混剪", dur = 1),
        src("genshin_music", GENSHIN, MUSIC, 1.06f, "原神 交响 音乐 风景"),
        src("zzz_fan", ZZZ, FAN_ANIMATION, 1.08f, "绝区零 同人动画 手书"),
        src("zzz_mmd", ZZZ, MMD, 1.04f, "绝区零 MMD 混剪", dur = 1),
        src("zzz_showcase", ZZZ, SHOWCASE, 1.06f, "绝区零 EP 动作 实机"),
        src("arknights_fan", ARKNIGHTS, FAN_ANIMATION, 1.04f, "明日方舟 同人动画 手书"),
        src("arknights_music", ARKNIGHTS, MUSIC, 1.04f, "明日方舟 音乐 EP 混剪"),
        src("ananta_fan", ANANTA, SHOWCASE, 1.04f, "无限大 二创 实机 混剪", "totalrank"),
        src("vertical_fan_anim", VERTICAL_FAN, VERTICAL_SHORT, 1.06f, "竖屏 二创 动画 手书", dur = 1),
        src("vertical_fan_mmd", VERTICAL_FAN, VERTICAL_SHORT, 1.05f, "竖屏 MMD 混剪 卡点", dur = 1),
        src("ai_xiaoshuiguai", AI_SHORTS, AI_FILM, 1.06f, "AI小水怪", "pubdate", 1),
        src("ai_in_this_town", AI_SHORTS, AI_FILM, 1.05f, "在这个小镇", dur = 1),
        src("ai_creative_short", AI_SHORTS, AI_FILM, 1.02f, "AI动画短片 原创 微电影", dur = 1),
        src("mc_short_anim", MC_SHORTS, MC_CRAFT, 1.02f, "我的世界 动画 短片", dur = 1),
        src("mc_short_creative", MC_SHORTS, MC_CRAFT, 1.00f, "我的世界 创意 建筑 短片", dur = 1),
        src("mc_pvp_highlight", DiscoverTopic.MC_PVP, DiscoverSourceKind.MC_PVP, 1.00f, "我的世界 PVP 集锦", dur = 1),
    )

    private val orderCycle = arrayOf("stow", "totalrank", "pubdate", "dm", "click")
    const val WAVE_SIZE: Int = 8
    const val MAX_SEARCH_PER_WAVE: Int = 3
    const val MAX_SPACE_PER_WAVE: Int = 2
    const val MAX_PAGE_PER_ORDER: Int = 5

    fun planBanditWave(
        waveIndex: Int,
        pullCounts: Map<String, Int> = emptyMap(),
        sourceRewards: Map<String, Float> = emptyMap(),
        topicAffinity: Map<DiscoverTopic, Float> = emptyMap(),
        kindAffinity: Map<DiscoverSourceKind, Float> = emptyMap(),
        channelScores: Map<DiscoverChannel, Float> = emptyMap(),
        cursors: Map<String, SourceCursorState> = emptyMap(),
        dynamicQueries: List<String> = emptyList(),
        relatedSeeds: List<Pair<String, DiscoverTopic>> = emptyList(),
        storySeedAid: Long = 0L,
        includeWebFeed: Boolean = false,
        includePopular: Boolean = false,
        includeStory: Boolean = false,
        nowSec: Long = 0L,
        waveSize: Int = WAVE_SIZE,
    ): List<DiscoverFetchSpec> {
        val chosen = ArrayList<DiscoverFetchSpec>(waveSize)
        if (includeWebFeed) chosen += DiscoverFetchSpec(webRecommendSource, waveIndex + 1, "web")
        for ((bvid, topic) in relatedSeeds.take(2)) {
            if (chosen.size >= waveSize) break
            chosen += DiscoverFetchSpec(DiscoverSource("related_$bvid", topic, RELATED_GRAPH, DiscoverChannel.RELATED_GRAPH, 1.08f, seedBvid = bvid), 1, "related")
        }
        if (includePopular && chosen.size < waveSize && waveIndex % 2 == 0) {
            chosen += DiscoverFetchSpec(popularCharts[(waveIndex / 2) % popularCharts.size], 1, "chart")
        }
        if (includeStory && storySeedAid > 0L && chosen.size < waveSize && waveIndex % 3 == 1) {
            chosen += DiscoverFetchSpec(DiscoverSource("story_$storySeedAid", VERTICAL_FAN, BILIBILI_STORY, DiscoverChannel.STORY_VERTICAL, 1.02f, seedAid = storySeedAid), (waveIndex / 3) + 1, "story")
        }

        val candidates = ArrayList<DiscoverSource>(all.size + dynamicQueries.size).apply {
            addAll(all)
            dynamicQueries.take(4).forEachIndexed { idx, q ->
                add(DiscoverSource("dyn_${q.hashCode()}_$idx", DiscoverQualityFilter.inferTopic(q) ?: GENERAL, DYNAMIC_INTEREST, DiscoverChannel.TOPIC_SEARCH, 1.08f, query = q, preferredOrder = "totalrank"))
            }
        }
        val logTotal = ln((pullCounts.values.sum().coerceAtLeast(1) + 2).toDouble()).toFloat()
        val ranked = candidates.filter { s -> val cd = cursors[s.id]?.cooldownUntilSec ?: 0L; cd <= 0L || nowSec <= 0L || nowSec >= cd }
            .sortedByDescending { s ->
                val pulls = pullCounts[s.id] ?: 0
                0.40f * (sourceRewards[s.id] ?: 0.55f) + 0.30f * (topicAffinity[s.topic] ?: 0.50f) +
                    0.15f * (kindAffinity[s.kind] ?: 0.50f) + 0.15f * (channelScores[s.channel] ?: 0.55f) +
                    0.60f * sqrt(logTotal / (pulls + 1f)) + deterministicUnit(s.id, waveIndex) * 0.14f
            }

        var searchCount = 0; var spaceCount = 0
        val searchCap = if (includeWebFeed || relatedSeeds.isNotEmpty()) MAX_SEARCH_PER_WAVE else (waveSize - 2).coerceAtLeast(MAX_SEARCH_PER_WAVE)
        for (s in ranked) {
            if (chosen.size >= waveSize) break
            if (s.channel == DiscoverChannel.TOPIC_SEARCH && searchCount >= searchCap) continue
            if (s.channel == DiscoverChannel.CREATOR_SPACE && spaceCount >= MAX_SPACE_PER_WAVE) continue
            val cur = cursors[s.id]; val pulls = pullCounts[s.id] ?: 0
            chosen += if (s.officialMid > 0L) {
                spaceCount++
                DiscoverFetchSpec(s, (cur?.page ?: 1).coerceIn(1, 4), "pubdate")
            } else {
                searchCount++
                val oIdx = cur?.orderIdx ?: 0
                DiscoverFetchSpec(s, (cur?.page ?: 1).coerceIn(1, MAX_PAGE_PER_ORDER), if (oIdx == 0 && pulls == 0) s.preferredOrder else orderCycle[oIdx % orderCycle.size])
            }
        }
        return chosen
    }

    fun advanceCursor(current: SourceCursorState?, unseenYield: Float, nowSec: Long): SourceCursorState {
        val cur = current ?: SourceCursorState()
        val streak = if (unseenYield < 0.15f) cur.lowYieldStreak + 1 else 0
        if (streak >= 2 || cur.page >= MAX_PAGE_PER_ORDER) {
            val nextOrder = cur.orderIdx + 1
            return if (nextOrder >= orderCycle.size) SourceCursorState(cooldownUntilSec = nowSec + 6L * 3600L)
            else SourceCursorState(orderIdx = nextOrder, page = 1)
        }
        return cur.copy(page = cur.page + 1, lowYieldStreak = streak)
    }

    private fun deterministicUnit(id: String, salt: Int): Float {
        var h = id.hashCode() xor (salt * 0x9E3779B9.toInt())
        h = (h xor (h ushr 16)) * 0x7FEB352D; h = (h xor (h ushr 15)) * 0x846CA68B.toInt(); h = h xor (h ushr 16)
        return ((h ushr 1) % 10_000) / 10_000f
    }
}
