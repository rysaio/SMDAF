package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverSourceKind
import com.smdaf.app.domain.DiscoverTopic
import com.smdaf.app.domain.DiscoverSourceKind.CLIP
import com.smdaf.app.domain.DiscoverSourceKind.FAN_ANIMATION
import com.smdaf.app.domain.DiscoverSourceKind.MMD
import com.smdaf.app.domain.DiscoverSourceKind.MUSIC
import com.smdaf.app.domain.DiscoverSourceKind.SHOWCASE
import com.smdaf.app.domain.DiscoverTopic.ENDFIELD
import com.smdaf.app.domain.DiscoverTopic.GENSHIN
import com.smdaf.app.domain.DiscoverTopic.NTE
import com.smdaf.app.domain.DiscoverTopic.STAR_RAIL
import com.smdaf.app.domain.DiscoverTopic.WUTHERING_WAVES
import com.smdaf.app.domain.DiscoverTopic.ZZZ
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * 发现页限定范围召回源（原神、鸣潮、崩铁、绝区零、异环、终末地）。
 *
 * 不预设各游戏的人工占比，也不读取首页推荐流：
 * 官方号取自空间投稿，二创与美学展示取自站内检索，具体波次由上下文多臂老虎机（UCB）结合用户兴趣与探索动态调度。
 */
internal data class DiscoverSource(
    val id: String,
    val topic: DiscoverTopic,
    val kind: DiscoverSourceKind,
    val weight: Float,
    val query: String = "",
    val officialMid: Long = 0L,
    val pageSize: Int = 20,
    val preferredOrder: String = "stow",
)

/** 单次网络波次中的单个抓取计划。 */
internal data class DiscoverFetchSpec(
    val source: DiscoverSource,
    val page: Int,
    val order: String,
)

internal object DiscoverSources {
    private fun official(id: String, topic: DiscoverTopic, mid: Long) =
        DiscoverSource(id, topic, DiscoverSourceKind.OFFICIAL, 1.15f, officialMid = mid, pageSize = 12)

    private fun search(
        id: String, topic: DiscoverTopic, kind: DiscoverSourceKind, weight: Float, query: String, order: String,
    ) = DiscoverSource(id, topic, kind, weight, query = query, preferredOrder = order)

    val official = listOf(
        official("official_genshin", DiscoverTopic.GENSHIN, 401742377L),
        official("official_star_rail", DiscoverTopic.STAR_RAIL, 1340190821L),
        official("official_zzz", DiscoverTopic.ZZZ, 1636034895L),
        official("official_wuthering", DiscoverTopic.WUTHERING_WAVES, 1955897084L),
        official("official_nte", DiscoverTopic.NTE, 3546636978489848L),
        official("official_endfield", DiscoverTopic.ENDFIELD, 1265652806L),
    )

    val curated = listOf(
        search("star_rail_fan_animation", STAR_RAIL, FAN_ANIMATION, 1.10f, "崩铁 同人动画", "stow"),
        search("star_rail_handbook", STAR_RAIL, FAN_ANIMATION, 1.10f, "星穹铁道 手书", "stow"),
        search("star_rail_music", STAR_RAIL, MUSIC, 1.10f, "星穹铁道 EP 音乐", "stow"),
        search("star_rail_mmd", STAR_RAIL, MMD, 1.05f, "崩铁 MMD", "stow"),
        search("star_rail_cinematic", STAR_RAIL, CLIP, 1.05f, "星穹铁道 剧情 混剪 AMV", "totalrank"),
        search("star_rail_showcase", STAR_RAIL, SHOWCASE, 1.08f, "星穹铁道 角色演出 短片", "totalrank"),
        search("genshin_fan_animation", GENSHIN, FAN_ANIMATION, 1.10f, "原神 同人动画", "stow"),
        search("genshin_handbook", GENSHIN, FAN_ANIMATION, 1.10f, "原神 手书", "stow"),
        search("genshin_music", GENSHIN, MUSIC, 1.10f, "原神 交响 演奏 音乐", "stow"),
        search("genshin_mmd", GENSHIN, MMD, 1.05f, "原神 MMD", "stow"),
        search("genshin_cinematic", GENSHIN, CLIP, 1.05f, "原神 剧情 混剪 AMV", "totalrank"),
        search("genshin_showcase", GENSHIN, SHOWCASE, 1.08f, "原神 尘歌壶 风景 延时", "stow"),
        search("zzz_fan_animation", ZZZ, FAN_ANIMATION, 1.10f, "绝区零 同人动画", "stow"),
        search("zzz_handbook", ZZZ, FAN_ANIMATION, 1.10f, "绝区零 手书", "stow"),
        search("zzz_music", ZZZ, MUSIC, 1.10f, "绝区零 EP MV 音乐", "stow"),
        search("zzz_mmd", ZZZ, MMD, 1.05f, "绝区零 MMD", "stow"),
        search("zzz_cinematic", ZZZ, CLIP, 1.05f, "绝区零 混剪 AMV", "totalrank"),
        search("zzz_showcase", ZZZ, SHOWCASE, 1.08f, "绝区零 无伤 动作 实机 演出", "stow"),
        search("wuthering_fan_animation", WUTHERING_WAVES, FAN_ANIMATION, 1.10f, "鸣潮 同人动画", "stow"),
        search("wuthering_handbook", WUTHERING_WAVES, FAN_ANIMATION, 1.10f, "鸣潮 手书", "stow"),
        search("wuthering_music", WUTHERING_WAVES, MUSIC, 1.10f, "鸣潮 EP MV 音乐", "stow"),
        search("wuthering_mmd", WUTHERING_WAVES, MMD, 1.05f, "鸣潮 MMD", "stow"),
        search("wuthering_cinematic", WUTHERING_WAVES, CLIP, 1.05f, "鸣潮 剧情 混剪 AMV", "totalrank"),
        search("wuthering_showcase", WUTHERING_WAVES, SHOWCASE, 1.08f, "鸣潮 无伤 战斗 动作美学 实机", "stow"),
        search("nte_fan_animation", NTE, FAN_ANIMATION, 1.10f, "异环 动画 二创", "totalrank"),
        search("nte_handbook", NTE, FAN_ANIMATION, 1.10f, "异环 手书 同人", "totalrank"),
        search("nte_music", NTE, MUSIC, 1.10f, "异环 MV 音乐 OST", "stow"),
        search("nte_mmd", NTE, MMD, 1.05f, "异环 MMD 3D", "totalrank"),
        search("nte_cinematic", NTE, CLIP, 1.05f, "异环 混剪 剪辑", "totalrank"),
        search("nte_showcase", NTE, SHOWCASE, 1.08f, "异环 实机 演示 都市", "stow"),
        search("endfield_fan_animation", ENDFIELD, FAN_ANIMATION, 1.10f, "终末地 同人动画 手书", "stow"),
        search("endfield_music", ENDFIELD, MUSIC, 1.10f, "明日方舟终末地 音乐 OST MV", "stow"),
        search("endfield_mmd", ENDFIELD, MMD, 1.05f, "终末地 MMD 3D", "totalrank"),
        search("endfield_cinematic", ENDFIELD, CLIP, 1.05f, "终末地 混剪 AMV 剪辑", "totalrank"),
        search("endfield_showcase", ENDFIELD, SHOWCASE, 1.08f, "终末地 实机 演示 场景", "stow"),
        search("endfield_factory_showcase", ENDFIELD, SHOWCASE, 1.08f, "终末地 基建 工业 美学 演示", "totalrank"),
    )

    val all: List<DiscoverSource> = official + curated

    /** 跨波次轮转的站内搜索排序维度（参考 Gorse 多路召回：热门/最新/高收藏/高弹幕/高点击）。 */
    private val orderCycle: List<String> = listOf(
        "stow",
        "totalrank",
        "pubdate",
        "dm",
        "click",
    )

    const val WAVE_SIZE: Int = 12
    const val MAX_WAVES: Int = 36
    private const val MAX_OFFICIAL_PAGE: Int = 4
    private const val MAX_SEARCH_PAGE: Int = 6

    /**
     * 基于上下文多臂老虎机（UCB1）动态调度下一波次抓取计划（每波 12 路请求）：
     * - 不强制要求单波包含全部 6 款游戏，也不预设各游戏的人工占比；
     * - 结合用户兴趣画像（Exploitation）、单源历史收益（Reward）与未探索置信上界（UCB Exploration）自然选源；
     * - 同一召回源每次再次被选中时自动推进排序维度与翻页页码，彻底杜绝连续刷新拉到同一批原始列表。
     */
    fun planBanditWave(
        waveIndex: Int,
        pullCounts: Map<String, Int> = emptyMap(),
        sourceRewards: Map<String, Float> = emptyMap(),
        topicAffinity: Map<DiscoverTopic, Float> = emptyMap(),
        kindAffinity: Map<DiscoverSourceKind, Float> = emptyMap(),
        waveSize: Int = WAVE_SIZE,
    ): List<DiscoverFetchSpec> {
        val totalPulls = pullCounts.values.sum().coerceAtLeast(1)
        val logTotal = ln((totalPulls + 2).toDouble()).toFloat()

        // 计算每条召回源的 UCB 综合调度分
        val rankedSources = all.map { source ->
            val pulls = pullCounts[source.id] ?: 0
            val avgReward = sourceRewards[source.id] ?: 0.55f
            val userTopicSignal = topicAffinity[source.topic] ?: 0.50f
            val userKindSignal = kindAffinity[source.kind] ?: 0.50f
            val exploitation = 0.48f * avgReward + 0.34f * userTopicSignal + 0.18f * userKindSignal
            val exploration = 0.62f * sqrt(logTotal / (pulls + 1f))
            val jitter = deterministicUnit(source.id, waveIndex) * 0.14f
            source to (exploitation + exploration + jitter)
        }.sortedByDescending { it.second }

        // 挑选 Top-K 召回源（温和限制单波官方号最多 3 路，避免官方号把全部搜索配额占满）
        val chosen = mutableListOf<DiscoverSource>()
        var officialPicked = 0
        for ((source, _) in rankedSources) {
            if (chosen.size >= waveSize) break
            if (source.kind == DiscoverSourceKind.OFFICIAL) {
                if (officialPicked >= 3) continue
                officialPicked++
            }
            chosen += source
        }

        return chosen.map { source ->
            val pulls = pullCounts[source.id] ?: 0
            if (source.officialMid > 0L) {
                DiscoverFetchSpec(
                    source = source,
                    page = (pulls % MAX_OFFICIAL_PAGE) + 1,
                    order = "pubdate",
                )
            } else {
                val order = if (pulls == 0) {
                    source.preferredOrder
                } else {
                    orderCycle[(pulls + waveIndex) % orderCycle.size]
                }
                val page = ((pulls / orderCycle.size) % MAX_SEARCH_PAGE) + 1
                DiscoverFetchSpec(
                    source = source,
                    page = page,
                    order = order,
                )
            }
        }
    }

    private fun deterministicUnit(id: String, salt: Int): Float {
        var h = id.hashCode() xor (salt * 0x9E3779B9.toInt())
        h = (h xor (h ushr 16)) * 0x7FEB352D
        h = (h xor (h ushr 15)) * 0x846CA68B.toInt()
        h = h xor (h ushr 16)
        return ((h ushr 1) % 10_000) / 10_000f
    }
}
