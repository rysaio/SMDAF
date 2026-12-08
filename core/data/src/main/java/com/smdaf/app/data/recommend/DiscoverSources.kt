package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverSourceKind
import com.smdaf.app.domain.DiscoverSourceKind.CLIP
import com.smdaf.app.domain.DiscoverSourceKind.FAN_ANIMATION
import com.smdaf.app.domain.DiscoverSourceKind.MMD
import com.smdaf.app.domain.DiscoverSourceKind.MUSIC
import com.smdaf.app.domain.DiscoverSourceKind.OFFICIAL
import com.smdaf.app.domain.DiscoverSourceKind.SHOWCASE
import com.smdaf.app.domain.DiscoverTopic
import com.smdaf.app.domain.DiscoverTopic.ENDFIELD
import com.smdaf.app.domain.DiscoverTopic.GENSHIN
import com.smdaf.app.domain.DiscoverTopic.NTE
import com.smdaf.app.domain.DiscoverTopic.STAR_RAIL
import com.smdaf.app.domain.DiscoverTopic.WUTHERING_WAVES
import com.smdaf.app.domain.DiscoverTopic.ZZZ
import kotlin.math.ln
import kotlin.math.sqrt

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

internal data class DiscoverFetchSpec(
    val source: DiscoverSource,
    val page: Int,
    val order: String,
)

/** 发现页应用内置推送召回源与 UCB1 多臂老虎机波次调度器。 */
internal object DiscoverSources {
    private fun off(id: String, t: DiscoverTopic, mid: Long) = DiscoverSource(id, t, OFFICIAL, 1.15f, officialMid = mid, pageSize = 12)
    private fun src(id: String, t: DiscoverTopic, k: DiscoverSourceKind, w: Float, q: String, o: String) =
        DiscoverSource(id, t, k, w, query = q, preferredOrder = o)

    val all: List<DiscoverSource> = listOf(
        off("official_genshin", GENSHIN, 401742377L),
        off("official_star_rail", STAR_RAIL, 1340190821L),
        off("official_zzz", ZZZ, 1636034895L),
        off("official_wuthering", WUTHERING_WAVES, 1955897084L),
        off("official_nte", NTE, 3546636978489848L),
        off("official_endfield", ENDFIELD, 1265652806L),
        src("star_rail_fan_animation", STAR_RAIL, FAN_ANIMATION, 1.10f, "崩铁 同人动画", "stow"),
        src("star_rail_handbook", STAR_RAIL, FAN_ANIMATION, 1.10f, "星穹铁道 手书", "stow"),
        src("star_rail_music", STAR_RAIL, MUSIC, 1.10f, "星穹铁道 EP 音乐", "stow"),
        src("star_rail_mmd", STAR_RAIL, MMD, 1.05f, "崩铁 MMD", "stow"),
        src("star_rail_cinematic", STAR_RAIL, CLIP, 1.05f, "星穹铁道 剧情 混剪 AMV", "totalrank"),
        src("star_rail_showcase", STAR_RAIL, SHOWCASE, 1.08f, "星穹铁道 角色演出 短片", "totalrank"),
        src("genshin_fan_animation", GENSHIN, FAN_ANIMATION, 1.10f, "原神 同人动画", "stow"),
        src("genshin_handbook", GENSHIN, FAN_ANIMATION, 1.10f, "原神 手书", "stow"),
        src("genshin_music", GENSHIN, MUSIC, 1.10f, "原神 交响 演奏 音乐", "stow"),
        src("genshin_mmd", GENSHIN, MMD, 1.05f, "原神 MMD", "stow"),
        src("genshin_cinematic", GENSHIN, CLIP, 1.05f, "原神 剧情 混剪 AMV", "totalrank"),
        src("genshin_showcase", GENSHIN, SHOWCASE, 1.08f, "原神 尘歌壶 风景 延时", "stow"),
        src("zzz_fan_animation", ZZZ, FAN_ANIMATION, 1.10f, "绝区零 同人动画", "stow"),
        src("zzz_handbook", ZZZ, FAN_ANIMATION, 1.10f, "绝区零 手书", "stow"),
        src("zzz_music", ZZZ, MUSIC, 1.10f, "绝区零 EP MV 音乐", "stow"),
        src("zzz_mmd", ZZZ, MMD, 1.05f, "绝区零 MMD", "stow"),
        src("zzz_cinematic", ZZZ, CLIP, 1.05f, "绝区零 混剪 AMV", "totalrank"),
        src("zzz_showcase", ZZZ, SHOWCASE, 1.08f, "绝区零 无伤 动作 实机 演出", "stow"),
        src("wuthering_fan_animation", WUTHERING_WAVES, FAN_ANIMATION, 1.10f, "鸣潮 同人动画", "stow"),
        src("wuthering_handbook", WUTHERING_WAVES, FAN_ANIMATION, 1.10f, "鸣潮 手书", "stow"),
        src("wuthering_music", WUTHERING_WAVES, MUSIC, 1.10f, "鸣潮 EP MV 音乐", "stow"),
        src("wuthering_mmd", WUTHERING_WAVES, MMD, 1.05f, "鸣潮 MMD", "stow"),
        src("wuthering_cinematic", WUTHERING_WAVES, CLIP, 1.05f, "鸣潮 剧情 混剪 AMV", "totalrank"),
        src("wuthering_showcase", WUTHERING_WAVES, SHOWCASE, 1.08f, "鸣潮 无伤 战斗 动作美学 实机", "stow"),
        src("nte_fan_animation", NTE, FAN_ANIMATION, 1.10f, "异环 动画 二创", "totalrank"),
        src("nte_handbook", NTE, FAN_ANIMATION, 1.10f, "异环 手书 同人", "totalrank"),
        src("nte_music", NTE, MUSIC, 1.10f, "异环 MV 音乐 OST", "stow"),
        src("nte_mmd", NTE, MMD, 1.05f, "异环 MMD 3D", "totalrank"),
        src("nte_cinematic", NTE, CLIP, 1.05f, "异环 混剪 剪辑", "totalrank"),
        src("nte_showcase", NTE, SHOWCASE, 1.08f, "异环 实机 演示 都市", "stow"),
        src("endfield_fan_animation", ENDFIELD, FAN_ANIMATION, 1.10f, "终末地 同人动画 手书", "stow"),
        src("endfield_music", ENDFIELD, MUSIC, 1.10f, "明日方舟终末地 音乐 OST MV", "stow"),
        src("endfield_mmd", ENDFIELD, MMD, 1.05f, "终末地 MMD 3D", "totalrank"),
        src("endfield_cinematic", ENDFIELD, CLIP, 1.05f, "终末地 混剪 AMV 剪辑", "totalrank"),
        src("endfield_showcase", ENDFIELD, SHOWCASE, 1.08f, "终末地 实机 演示 场景", "stow"),
        src("endfield_factory_showcase", ENDFIELD, SHOWCASE, 1.08f, "终末地 基建 工业 美学 演示", "totalrank"),
    )

    private val orderCycle = arrayOf("stow", "totalrank", "pubdate", "dm", "click")
    const val WAVE_SIZE: Int = 12

    fun planBanditWave(
        waveIndex: Int,
        pullCounts: Map<String, Int> = emptyMap(),
        sourceRewards: Map<String, Float> = emptyMap(),
        topicAffinity: Map<DiscoverTopic, Float> = emptyMap(),
        kindAffinity: Map<DiscoverSourceKind, Float> = emptyMap(),
        waveSize: Int = WAVE_SIZE,
    ): List<DiscoverFetchSpec> {
        val logTotal = ln((pullCounts.values.sum().coerceAtLeast(1) + 2).toDouble()).toFloat()
        val ranked = all.sortedByDescending { s ->
            val pulls = pullCounts[s.id] ?: 0
            val exploit = 0.48f * (sourceRewards[s.id] ?: 0.55f) +
                0.34f * (topicAffinity[s.topic] ?: 0.50f) +
                0.18f * (kindAffinity[s.kind] ?: 0.50f)
            val explore = 0.62f * sqrt(logTotal / (pulls + 1f))
            exploit + explore + deterministicUnit(s.id, waveIndex) * 0.14f
        }
        val chosen = ArrayList<DiscoverSource>(waveSize)
        var offCount = 0
        for (s in ranked) {
            if (chosen.size >= waveSize) break
            if (s.kind == OFFICIAL && ++offCount > 3) continue
            chosen += s
        }
        return chosen.map { s ->
            val pulls = pullCounts[s.id] ?: 0
            if (s.officialMid > 0L) {
                DiscoverFetchSpec(s, page = (pulls % 4) + 1, order = "pubdate")
            } else {
                val order = if (pulls == 0) s.preferredOrder else orderCycle[(pulls + waveIndex) % orderCycle.size]
                DiscoverFetchSpec(s, page = ((pulls / orderCycle.size) % 6) + 1, order = order)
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
