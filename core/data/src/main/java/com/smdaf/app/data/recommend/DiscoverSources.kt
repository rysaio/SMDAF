package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverSourceKind
import com.smdaf.app.domain.DiscoverTopic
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
    /** 6 款目标游戏官方号，权重完全平等，不人工偏向任何单款游戏。 */
    val official: List<DiscoverSource> = listOf(
        DiscoverSource(
            id = "official_genshin",
            topic = DiscoverTopic.GENSHIN,
            kind = DiscoverSourceKind.OFFICIAL,
            weight = 1.15f,
            officialMid = 401742377L,
            pageSize = 12,
        ),
        DiscoverSource(
            id = "official_star_rail",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.OFFICIAL,
            weight = 1.15f,
            officialMid = 1340190821L,
            pageSize = 12,
        ),
        DiscoverSource(
            id = "official_zzz",
            topic = DiscoverTopic.ZZZ,
            kind = DiscoverSourceKind.OFFICIAL,
            weight = 1.15f,
            officialMid = 1636034895L,
            pageSize = 12,
        ),
        DiscoverSource(
            id = "official_wuthering",
            topic = DiscoverTopic.WUTHERING_WAVES,
            kind = DiscoverSourceKind.OFFICIAL,
            weight = 1.15f,
            officialMid = 1955897084L,
            pageSize = 12,
        ),
        DiscoverSource(
            id = "official_nte",
            topic = DiscoverTopic.NTE,
            kind = DiscoverSourceKind.OFFICIAL,
            weight = 1.15f,
            officialMid = 3546636978489848L,
            pageSize = 12,
        ),
        DiscoverSource(
            id = "official_endfield",
            topic = DiscoverTopic.ENDFIELD,
            kind = DiscoverSourceKind.OFFICIAL,
            weight = 1.15f,
            officialMid = 1265652806L,
            pageSize = 12,
        ),
    )

    /**
     * 6 款游戏范围内的优质内容召回词池：
     * 各游戏与各内容形态使用平等基础先验，由端侧神经网络质量分与用户兴趣画像决定自然浮现的内容组合。
     */
    val curated: List<DiscoverSource> = listOf(
        // ==================== 崩坏：星穹铁道 ====================
        DiscoverSource(
            id = "star_rail_fan_animation",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.10f,
            query = "崩铁 同人动画",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "star_rail_handbook",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.10f,
            query = "星穹铁道 手书",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "star_rail_music",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.MUSIC,
            weight = 1.10f,
            query = "星穹铁道 EP 音乐",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "star_rail_mmd",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.MMD,
            weight = 1.05f,
            query = "崩铁 MMD",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "star_rail_cinematic",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.CLIP,
            weight = 1.05f,
            query = "星穹铁道 剧情 混剪 AMV",
            preferredOrder = "totalrank",
        ),
        DiscoverSource(
            id = "star_rail_showcase",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.SHOWCASE,
            weight = 1.08f,
            query = "星穹铁道 角色演出 短片",
            preferredOrder = "totalrank",
        ),

        // ==================== 原神 ====================
        DiscoverSource(
            id = "genshin_fan_animation",
            topic = DiscoverTopic.GENSHIN,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.10f,
            query = "原神 同人动画",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "genshin_handbook",
            topic = DiscoverTopic.GENSHIN,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.10f,
            query = "原神 手书",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "genshin_music",
            topic = DiscoverTopic.GENSHIN,
            kind = DiscoverSourceKind.MUSIC,
            weight = 1.10f,
            query = "原神 交响 演奏 音乐",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "genshin_mmd",
            topic = DiscoverTopic.GENSHIN,
            kind = DiscoverSourceKind.MMD,
            weight = 1.05f,
            query = "原神 MMD",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "genshin_cinematic",
            topic = DiscoverTopic.GENSHIN,
            kind = DiscoverSourceKind.CLIP,
            weight = 1.05f,
            query = "原神 剧情 混剪 AMV",
            preferredOrder = "totalrank",
        ),
        DiscoverSource(
            id = "genshin_showcase",
            topic = DiscoverTopic.GENSHIN,
            kind = DiscoverSourceKind.SHOWCASE,
            weight = 1.08f,
            query = "原神 尘歌壶 风景 延时",
            preferredOrder = "stow",
        ),

        // ==================== 绝区零 ====================
        DiscoverSource(
            id = "zzz_fan_animation",
            topic = DiscoverTopic.ZZZ,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.10f,
            query = "绝区零 同人动画",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "zzz_handbook",
            topic = DiscoverTopic.ZZZ,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.10f,
            query = "绝区零 手书",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "zzz_music",
            topic = DiscoverTopic.ZZZ,
            kind = DiscoverSourceKind.MUSIC,
            weight = 1.10f,
            query = "绝区零 EP MV 音乐",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "zzz_mmd",
            topic = DiscoverTopic.ZZZ,
            kind = DiscoverSourceKind.MMD,
            weight = 1.05f,
            query = "绝区零 MMD",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "zzz_cinematic",
            topic = DiscoverTopic.ZZZ,
            kind = DiscoverSourceKind.CLIP,
            weight = 1.05f,
            query = "绝区零 混剪 AMV",
            preferredOrder = "totalrank",
        ),
        DiscoverSource(
            id = "zzz_showcase",
            topic = DiscoverTopic.ZZZ,
            kind = DiscoverSourceKind.SHOWCASE,
            weight = 1.08f,
            query = "绝区零 无伤 动作 实机 演出",
            preferredOrder = "stow",
        ),

        // ==================== 鸣潮 ====================
        DiscoverSource(
            id = "wuthering_fan_animation",
            topic = DiscoverTopic.WUTHERING_WAVES,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.10f,
            query = "鸣潮 同人动画",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "wuthering_handbook",
            topic = DiscoverTopic.WUTHERING_WAVES,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.10f,
            query = "鸣潮 手书",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "wuthering_music",
            topic = DiscoverTopic.WUTHERING_WAVES,
            kind = DiscoverSourceKind.MUSIC,
            weight = 1.10f,
            query = "鸣潮 EP MV 音乐",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "wuthering_mmd",
            topic = DiscoverTopic.WUTHERING_WAVES,
            kind = DiscoverSourceKind.MMD,
            weight = 1.05f,
            query = "鸣潮 MMD",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "wuthering_cinematic",
            topic = DiscoverTopic.WUTHERING_WAVES,
            kind = DiscoverSourceKind.CLIP,
            weight = 1.05f,
            query = "鸣潮 剧情 混剪 AMV",
            preferredOrder = "totalrank",
        ),
        DiscoverSource(
            id = "wuthering_showcase",
            topic = DiscoverTopic.WUTHERING_WAVES,
            kind = DiscoverSourceKind.SHOWCASE,
            weight = 1.08f,
            query = "鸣潮 无伤 战斗 动作美学 实机",
            preferredOrder = "stow",
        ),

        // ==================== 异环 ====================
        DiscoverSource(
            id = "nte_fan_animation",
            topic = DiscoverTopic.NTE,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.10f,
            query = "异环 动画 二创",
            preferredOrder = "totalrank",
        ),
        DiscoverSource(
            id = "nte_handbook",
            topic = DiscoverTopic.NTE,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.10f,
            query = "异环 手书 同人",
            preferredOrder = "totalrank",
        ),
        DiscoverSource(
            id = "nte_music",
            topic = DiscoverTopic.NTE,
            kind = DiscoverSourceKind.MUSIC,
            weight = 1.10f,
            query = "异环 MV 音乐 OST",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "nte_mmd",
            topic = DiscoverTopic.NTE,
            kind = DiscoverSourceKind.MMD,
            weight = 1.05f,
            query = "异环 MMD 3D",
            preferredOrder = "totalrank",
        ),
        DiscoverSource(
            id = "nte_cinematic",
            topic = DiscoverTopic.NTE,
            kind = DiscoverSourceKind.CLIP,
            weight = 1.05f,
            query = "异环 混剪 剪辑",
            preferredOrder = "totalrank",
        ),
        DiscoverSource(
            id = "nte_showcase",
            topic = DiscoverTopic.NTE,
            kind = DiscoverSourceKind.SHOWCASE,
            weight = 1.08f,
            query = "异环 实机 演示 都市",
            preferredOrder = "stow",
        ),

        // ==================== 明日方舟：终末地 ====================
        DiscoverSource(
            id = "endfield_fan_animation",
            topic = DiscoverTopic.ENDFIELD,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.10f,
            query = "终末地 同人动画 手书",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "endfield_music",
            topic = DiscoverTopic.ENDFIELD,
            kind = DiscoverSourceKind.MUSIC,
            weight = 1.10f,
            query = "明日方舟终末地 音乐 OST MV",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "endfield_mmd",
            topic = DiscoverTopic.ENDFIELD,
            kind = DiscoverSourceKind.MMD,
            weight = 1.05f,
            query = "终末地 MMD 3D",
            preferredOrder = "totalrank",
        ),
        DiscoverSource(
            id = "endfield_cinematic",
            topic = DiscoverTopic.ENDFIELD,
            kind = DiscoverSourceKind.CLIP,
            weight = 1.05f,
            query = "终末地 混剪 AMV 剪辑",
            preferredOrder = "totalrank",
        ),
        DiscoverSource(
            id = "endfield_showcase",
            topic = DiscoverTopic.ENDFIELD,
            kind = DiscoverSourceKind.SHOWCASE,
            weight = 1.08f,
            query = "终末地 实机 演示 场景",
            preferredOrder = "stow",
        ),
        DiscoverSource(
            id = "endfield_factory_showcase",
            topic = DiscoverTopic.ENDFIELD,
            kind = DiscoverSourceKind.SHOWCASE,
            weight = 1.08f,
            query = "终末地 基建 工业 美学 演示",
            preferredOrder = "totalrank",
        ),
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
