package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverDropReason
import com.smdaf.app.domain.DiscoverSourceKind
import com.smdaf.app.domain.DiscoverTopic
import com.smdaf.app.domain.RecommendationCandidate

/** 单条候选的过滤结论。 */
internal data class DiscoverVerdict(
    val dropped: Boolean,
    val reason: DiscoverDropReason? = null,
    val titleRisk: Float = 0f,
    val craftScore: Float = 0.5f,
    val qualityPenalty: Float = 0f,
)

/**
 * 发现页本地质量闸门。
 *
 * 先按主题与时长限定内容池，再移除营销引流、辱骂引战、反串、攻略杂谈和典型标题党；
 * 双头标题模型（风险分 + 精良度）与硬规则协同，避免误伤正常高质二创与实机美学标题。
 */
internal object DiscoverQualityFilter {
    private val spamPattern = Regex(
        listOf(
            "私信", "加群", "加微", "微信", "qq群", "扣扣群", "代肝", "代练", "代打",
            "初始号", "自抽号", "卖号", "成品号", "收号", "出号", "账号交易", "找回包赔",
            "破解", "私服", "外挂", "辅助脚本", "脚本自动", "修改器", "无限资源", "内购版",
            "代充", "折扣充值", "低价充值", "免费领", "兑换码", "抽奖", "白嫖", "引流",
            "互关", "互赞", "扣1", "网盘", "资源下载", "本子", "涩图", "福利图", "图包",
            "兼职", "日入", "搬砖", "刷单", "内部号", "首充号", "初始号批发", "一键三连",
            "点个关注", "求点赞", "求投币", "关注转发", "评论区参与", "私信我", "联系客服",
        ).joinToString("|"),
        RegexOption.IGNORE_CASE,
    )

    private val attackPattern = Regex(
        listOf(
            "傻逼", "煞笔", "沙比", "脑残", "弱智", "去死", "死全家", "狗叫", "狗东西",
            "米孝子", "孝子", "米黑", "原批", "崩批", "绝批", "潮批", "粥批", "小丑", "贵物",
            "开盒", "人肉", "网暴", "挂人", "引战", "对线", "对骂", "骂战", "破防",
            "差不多得了", "别急", "急了", "垃圾游戏", "就这", "凉了", "翻车", "塌房",
            "抄袭狗", "恶心", "滚出", "抵制", "脑瘫", "畜生", "杂种", "贱",
            "lsp", "赢麻", "典中典", "急了急了",
        ).joinToString("|") { if (it.length <= 2 && it.all { ch -> ch in 'a'..'z' }) "\\b$it\\b" else it },
        RegexOption.IGNORE_CASE,
    )

    private val clickbaitPattern = Regex(
        listOf(
            "震惊", "竟然", "万万没想到", "99%的人", "99%玩家", "全网首发", "全网最",
            "删前速看", "速看", "紧急", "揭秘", "内幕", "真相", "官方不敢", "不敢发",
            "偷偷", "爆料", "实锤", "反转", "炸了", "封神", "天花板", "史上最",
            "第一名竟然", "唯一", "必看", "看完这个", "看完直接", "看哭", "哭了",
            "笑死", "破防了", "家人们", "兄弟们", "谁懂", "注意看", "这个男人",
            "这个女人", "小姐姐", "老婆", "老公", "擦边", "福利", "绅士", "懂的都懂",
            "深夜", "速进", "慎入", "删前", "真假自辨",
            "别再信", "千万别", "谁抽谁后悔", "版本答案", "直接封神", "燃到爆炸",
        ).joinToString("|"),
        RegexOption.IGNORE_CASE,
    )

    private val contentMarkerPattern = Regex(
        "动画|手书|角色演示|实机演示|实机|角色曲|主题曲|印象曲|音乐|短片|剪辑|混剪|演奏|翻唱|" +
            "舞台|模型|二创|同人|钢琴|小提琴|古筝|吉他|二胡|交响|管弦|演唱会|音乐会|" +
            "无伤|动作美学|工业美学|建筑美学|基建|尘歌壶|风景|延时|巡礼|漫游|演出|" +
            "微电影|新春会|生日会|群像|三渲二|渲染|手绘|定格",
    )
    private val englishContentMarkerPattern = Regex(
        "\\b(mmd|pv|ep|mv|ost|bgm|amv|mad|ue5|blender|c4d|cg)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val nonContentPattern = Regex(
        "锐评|吐槽|解析|考据|杂谈|攻略|教学|实况|直播|整活|反应|切片|搬运|录播|合集|" +
            "节奏榜|强度榜|配队|抽取建议|抽卡建议|测评|横评|盘点",
    )

    private val topicKeywords: Map<DiscoverTopic, List<String>> = mapOf(
        DiscoverTopic.GENSHIN to listOf(
            "原神", "提瓦特", "芙宁娜", "雷电将军", "纳西妲", "胡桃", "钟离", "枫丹",
            "纳塔", "璃月", "蒙德", "稻妻", "须弥", "至冬", "尘歌壶", "派蒙",
            "玛薇卡", "阿蕾奇诺", "那维莱特", "丝柯克", "哥伦比娅", "genshin",
        ),
        DiscoverTopic.STAR_RAIL to listOf(
            "崩铁", "星穹铁道", "崩坏星穹铁道", "星铁", "开拓者", "匹诺康尼", "翁法罗斯",
            "流萤", "花火", "黄泉", "知更鸟", "砂金", "三月七", "丹恒", "黑天鹅",
            "遐蝶", "白厄", "昔涟", "飞霄", "星期日", "大黑塔", "卡芙卡", "银狼",
            "阮梅", "star rail", "hsr",
        ),
        DiscoverTopic.ZZZ to listOf(
            "绝区零", "绳匠", "新艾利都", "艾莲", "安比", "简·", "邦布", "六分街",
            "星见雅", "朱鸢", "青衣", "凯撒", "柏妮思", "耀嘉音", "伊芙琳", "薇薇安",
            "仪玄", "zenless", "zzz",
        ),
        DiscoverTopic.WUTHERING_WAVES to listOf(
            "鸣潮", "漂泊者", "今汐", "长离", "吟霖", "忌炎", "守岸人", "珂莱塔",
            "椿", "菲比", "布兰特", "赞妮", "卡提希娅", "坎特蕾拉", "弗洛洛",
            "黎那汐塔", "瑝珑", "wuwa", "wuthering",
        ),
        DiscoverTopic.NTE to listOf(
            "异环", "鉴定师", "曳尔沐", "海特洛", "海特洛市", "薄荷", "娜娜莉",
            "法帝娅", "早雾", "安魂曲", "neverness", "nte",
        ),
        DiscoverTopic.ENDFIELD to listOf(
            "终末地", "明日方舟终末地", "明日方舟：终末地", "endfield", "塔卫二",
            "佩丽卡", "陈千语", "伊冯", "帝江号", "终末地工业", "协议回收部门",
            "四号谷地", "黎风", "余烬", "莱万汀",
        ),
    )

    private val coreTopicKeywords: Map<DiscoverTopic, List<String>> = mapOf(
        DiscoverTopic.GENSHIN to listOf("原神", "提瓦特", "genshin"),
        DiscoverTopic.STAR_RAIL to listOf("崩铁", "星穹铁道", "崩坏星穹铁道", "星铁", "star rail"),
        DiscoverTopic.ZZZ to listOf("绝区零", "新艾利都", "zenless", "zzz"),
        DiscoverTopic.WUTHERING_WAVES to listOf("鸣潮", "黎那汐塔", "wuwa", "wuthering"),
        DiscoverTopic.NTE to listOf("异环", "海特洛", "neverness", "nte"),
        DiscoverTopic.ENDFIELD to listOf("终末地", "明日方舟终末地", "明日方舟：终末地", "endfield", "塔卫二"),
    )

    fun matchesTopic(candidate: RecommendationCandidate, topic: DiscoverTopic): Boolean {
        val haystack = buildString {
            append(candidate.title)
            append(' ')
            append(candidate.tags.joinToString(" "))
        }
        return topicKeywords.getValue(topic).any { haystack.contains(it, ignoreCase = true) }
    }

    /** 评估候选与目标游戏主题的相关强度（0..1），供神经网络排序特征使用。 */
    fun topicMatchStrength(candidate: RecommendationCandidate, topic: DiscoverTopic): Float {
        val titleLower = candidate.title.lowercase()
        val tagsLower = candidate.tags.joinToString(" ").lowercase()
        val coreHitTitle = coreTopicKeywords.getValue(topic).any { titleLower.contains(it.lowercase()) }
        val coreHitTag = coreTopicKeywords.getValue(topic).any { tagsLower.contains(it.lowercase()) }
        var totalHits = 0
        for (kw in topicKeywords.getValue(topic)) {
            val lower = kw.lowercase()
            if (titleLower.contains(lower) || tagsLower.contains(lower)) {
                totalHits++
                if (totalHits >= 4) break
            }
        }
        val base = when {
            coreHitTitle -> 0.72f
            coreHitTag -> 0.56f
            totalHits > 0 -> 0.42f
            else -> 0.10f
        }
        return (base + (totalHits - 1).coerceAtLeast(0) * 0.10f).coerceIn(0f, 1f)
    }

    /** 从任意视频标题或标签推断其最匹配的发现页游戏主题（用于用户兴趣画像统计）。 */
    fun inferTopic(text: String): DiscoverTopic? {
        if (text.isBlank()) return null
        val lower = text.lowercase()
        // 优先匹配核心游戏名（避免“管理员”等泛词误判）
        for ((topic, cores) in coreTopicKeywords) {
            if (cores.any { lower.contains(it.lowercase()) }) return topic
        }
        var bestTopic: DiscoverTopic? = null
        var bestCount = 0
        for ((topic, kws) in topicKeywords) {
            val hits = kws.count { lower.contains(it.lowercase()) }
            if (hits > bestCount) {
                bestCount = hits
                bestTopic = topic
            }
        }
        return bestTopic
    }

    fun evaluate(
        candidate: RecommendationCandidate,
        kind: DiscoverSourceKind,
        nowEpochSeconds: Long,
    ): DiscoverVerdict {
        val title = candidate.title.trim()
        if (title.isBlank() || candidate.bvid.isBlank()) {
            return DiscoverVerdict(dropped = true, reason = DiscoverDropReason.OFF_TOPIC)
        }
        val official = kind == DiscoverSourceKind.OFFICIAL
        val minDuration = if (official) 25L else 60L
        if (candidate.durationSeconds in 1L until minDuration) {
            return DiscoverVerdict(dropped = true, reason = DiscoverDropReason.SHORT)
        }
        // 非官方超长视频（> 45 分钟）多为未剪辑录播/合集，不适合发现流
        if (!official && candidate.durationSeconds > 2_700L) {
            return DiscoverVerdict(dropped = true, reason = DiscoverDropReason.CONTENT_MISMATCH)
        }

        val titleRisk = DiscoverTitleModel.risk(title)
        val craftScore = DiscoverTitleModel.craftScore(title, candidate.tags)

        if (attackPattern.containsMatchIn(title)) {
            return DiscoverVerdict(
                dropped = true,
                reason = DiscoverDropReason.ATTACK,
                titleRisk = titleRisk,
                craftScore = craftScore,
            )
        }
        if (spamPattern.containsMatchIn(title)) {
            return DiscoverVerdict(
                dropped = true,
                reason = DiscoverDropReason.SPAM,
                titleRisk = titleRisk,
                craftScore = craftScore,
            )
        }
        if (clickbaitPattern.containsMatchIn(title) && !official) {
            return DiscoverVerdict(
                dropped = true,
                reason = DiscoverDropReason.CLICKBAIT,
                titleRisk = titleRisk,
                craftScore = craftScore,
            )
        }
        if (!official) {
            if (nonContentPattern.containsMatchIn(title)) {
                return DiscoverVerdict(
                    dropped = true,
                    reason = DiscoverDropReason.CONTENT_MISMATCH,
                    titleRisk = titleRisk,
                    craftScore = craftScore,
                )
            }
            val haystack = title + " " + candidate.tags.joinToString(" ")
            val hasContentMarker = contentMarkerPattern.containsMatchIn(haystack) ||
                englishContentMarkerPattern.containsMatchIn(haystack)
            if (!hasContentMarker) {
                return DiscoverVerdict(
                    dropped = true,
                    reason = DiscoverDropReason.CONTENT_MISMATCH,
                    titleRisk = titleRisk,
                    craftScore = craftScore,
                )
            }
        }

        val ageSeconds = (nowEpochSeconds - candidate.publishedAtEpochSeconds).coerceAtLeast(0L)
        val young = ageSeconds < 3L * 24L * 3600L
        val stat = candidate.stat
        if (!official && !young && stat.view >= 50_000L) {
            val view = stat.view.toFloat()
            val saveRatio = (stat.coin + stat.favorite) / view
            if (stat.like > 0L) {
                val likeRatio = stat.like / view
                if (likeRatio < 0.0035f && saveRatio < 0.0015f) {
                    return DiscoverVerdict(
                        dropped = true,
                        reason = DiscoverDropReason.LOW_ENGAGEMENT,
                        titleRisk = titleRisk,
                        craftScore = craftScore,
                    )
                }
            } else if (stat.favorite > 0L) {
                val danmakuRatio = stat.danmaku / view
                if (saveRatio < 0.0010f && danmakuRatio < 0.0004f) {
                    return DiscoverVerdict(
                        dropped = true,
                        reason = DiscoverDropReason.LOW_ENGAGEMENT,
                        titleRisk = titleRisk,
                        craftScore = craftScore,
                    )
                }
            }
        }

        val riskPenalty = titleRisk * 22f
        return DiscoverVerdict(
            dropped = false,
            titleRisk = titleRisk,
            craftScore = craftScore,
            qualityPenalty = riskPenalty,
        )
    }
}
