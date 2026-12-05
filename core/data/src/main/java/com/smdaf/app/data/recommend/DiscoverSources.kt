package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverSourceKind
import com.smdaf.app.domain.DiscoverTopic

/**
 * 发现页人工策展召回源。
 *
 * 不读取首页推荐流：官方号取自空间投稿，二创内容来自限定主题词的站内搜索。
 * 主题词只用于召回与过滤，不在界面展示来源。
 */
internal data class DiscoverSource(
    val id: String,
    val topic: DiscoverTopic,
    val kind: DiscoverSourceKind,
    val weight: Float,
    val query: String = "",
    val officialMid: Long = 0L,
    val pageSize: Int = 20,
)

internal object DiscoverSources {
    val official = listOf(
        DiscoverSource(
            id = "official_genshin",
            topic = DiscoverTopic.GENSHIN,
            kind = DiscoverSourceKind.OFFICIAL,
            weight = 1.35f,
            officialMid = 401742377L,
            pageSize = 8,
        ),
        DiscoverSource(
            id = "official_star_rail",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.OFFICIAL,
            weight = 1.45f,
            officialMid = 1340190821L,
            pageSize = 8,
        ),
        DiscoverSource(
            id = "official_zzz",
            topic = DiscoverTopic.ZZZ,
            kind = DiscoverSourceKind.OFFICIAL,
            weight = 1.30f,
            officialMid = 1636034895L,
            pageSize = 8,
        ),
        DiscoverSource(
            id = "official_wuthering",
            topic = DiscoverTopic.WUTHERING_WAVES,
            kind = DiscoverSourceKind.OFFICIAL,
            weight = 1.20f,
            officialMid = 1955897084L,
            pageSize = 8,
        ),
        DiscoverSource(
            id = "official_nte",
            topic = DiscoverTopic.NTE,
            kind = DiscoverSourceKind.OFFICIAL,
            weight = 1.15f,
            officialMid = 3546636978489848L,
            pageSize = 8,
        ),
    )

    val curated = listOf(
        DiscoverSource(
            id = "star_rail_fan_animation",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.20f,
            query = "崩铁 同人动画",
        ),
        DiscoverSource(
            id = "star_rail_fan_animation_2",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.15f,
            query = "星穹铁道 手书",
        ),
        DiscoverSource(
            id = "star_rail_mmd",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.MMD,
            weight = 1.10f,
            query = "崩铁 MMD",
        ),
        DiscoverSource(
            id = "star_rail_mmd_2",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.MMD,
            weight = 1.05f,
            query = "星穹铁道 MMD",
        ),
        DiscoverSource(
            id = "star_rail_animation",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.05f,
            query = "星穹铁道 动画",
        ),
        DiscoverSource(
            id = "genshin_mmd",
            topic = DiscoverTopic.GENSHIN,
            kind = DiscoverSourceKind.MMD,
            weight = 1.05f,
            query = "原神 MMD",
        ),
        DiscoverSource(
            id = "genshin_handbook",
            topic = DiscoverTopic.GENSHIN,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 0.95f,
            query = "原神 手书",
        ),
        DiscoverSource(
            id = "genshin_fan_animation",
            topic = DiscoverTopic.GENSHIN,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.05f,
            query = "原神 同人动画",
        ),
        DiscoverSource(
            id = "zzz_mmd",
            topic = DiscoverTopic.ZZZ,
            kind = DiscoverSourceKind.MMD,
            weight = 1.10f,
            query = "绝区零 MMD",
        ),
        DiscoverSource(
            id = "zzz_fan_animation",
            topic = DiscoverTopic.ZZZ,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.05f,
            query = "绝区零 同人动画",
        ),
        DiscoverSource(
            id = "zzz_handbook",
            topic = DiscoverTopic.ZZZ,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 0.95f,
            query = "绝区零 手书",
        ),
        DiscoverSource(
            id = "genshin_music",
            topic = DiscoverTopic.GENSHIN,
            kind = DiscoverSourceKind.MUSIC,
            weight = 1.10f,
            query = "原神 EP",
        ),
        DiscoverSource(
            id = "star_rail_music",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.MUSIC,
            weight = 1.15f,
            query = "崩铁 EP",
        ),
        DiscoverSource(
            id = "zzz_music",
            topic = DiscoverTopic.ZZZ,
            kind = DiscoverSourceKind.MUSIC,
            weight = 1.00f,
            query = "绝区零 EP",
        ),
        DiscoverSource(
            id = "zzz_mv",
            topic = DiscoverTopic.ZZZ,
            kind = DiscoverSourceKind.MUSIC,
            weight = 0.95f,
            query = "绝区零 MV",
        ),
        DiscoverSource(
            id = "star_rail_clip",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.CLIP,
            weight = 0.90f,
            query = "崩铁 剪辑",
        ),
        DiscoverSource(
            id = "wuthering_music",
            topic = DiscoverTopic.WUTHERING_WAVES,
            kind = DiscoverSourceKind.MUSIC,
            weight = 1.00f,
            query = "鸣潮 EP",
        ),
        DiscoverSource(
            id = "wuthering_mv",
            topic = DiscoverTopic.WUTHERING_WAVES,
            kind = DiscoverSourceKind.MUSIC,
            weight = 0.95f,
            query = "鸣潮 MV",
        ),
        DiscoverSource(
            id = "wuthering_animation",
            topic = DiscoverTopic.WUTHERING_WAVES,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 1.00f,
            query = "鸣潮 同人动画",
        ),
        DiscoverSource(
            id = "nte_animation",
            topic = DiscoverTopic.NTE,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            weight = 0.95f,
            query = "异环 动画",
        ),
        DiscoverSource(
            id = "nte_mv",
            topic = DiscoverTopic.NTE,
            kind = DiscoverSourceKind.MUSIC,
            weight = 0.90f,
            query = "异环 MV",
        ),
        DiscoverSource(
            id = "mixed_mv",
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.MUSIC,
            weight = 0.95f,
            query = "星穹铁道 MV",
        ),
        DiscoverSource(
            id = "mixed_clip",
            topic = DiscoverTopic.GENSHIN,
            kind = DiscoverSourceKind.CLIP,
            weight = 0.80f,
            query = "原神 剧情 剪辑",
        ),
    )

    val all: List<DiscoverSource> = official + curated
}
