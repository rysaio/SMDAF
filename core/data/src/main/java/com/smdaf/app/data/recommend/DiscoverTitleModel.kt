package com.smdaf.app.data.recommend

import kotlin.math.exp

/**
 * 端侧双头标题理解模型：
 * 1. `risk(title)`：评估标题党、引战、引流、低质水内容风险（0..1，越低越干净）；
 * 2. `craftScore(title, tags)`：评估制作精良度与视听美学信号（0..1，越高越精良）。
 *
 * 权重经过正则化约束，避免对「官方」「这」「是」「发」等正常常用词产生过拟合误伤。
 */
internal object DiscoverTitleModel {
    private const val RISK_BIAS: Float = -2.45f
    private const val CRAFT_BIAS: Float = -0.75f

    /** 正权表示风险上升，负权表示高质量创作护城河。 */
    private val RISK_PHRASES: List<Pair<String, Float>> = listOf(
        // 高风险营销/引流/交易信号
        "私信" to 2.20f, "加群" to 2.40f, "加微" to 2.50f, "代肝" to 2.40f, "代练" to 2.40f,
        "初始号" to 2.60f, "自抽号" to 2.60f, "内部号" to 2.60f, "首充号" to 2.50f, "代充" to 2.50f,
        "外挂" to 2.60f, "私服" to 2.50f, "破解" to 2.30f, "修改器" to 2.40f, "脚本" to 1.85f,
        "网盘" to 1.75f, "福利图" to 2.40f, "图包" to 2.30f, "白嫖" to 1.65f, "免费领" to 1.95f,
        "一键三连" to 1.35f, "求点赞" to 1.50f, "求投币" to 1.50f, "互关" to 1.90f,
        // 标题党/情绪煽动/引战信号
        "震惊" to 2.10f, "竟然" to 1.45f, "万万没想到" to 2.00f, "删前速看" to 2.50f, "速看" to 1.85f,
        "全网首发" to 1.95f, "全网最" to 1.70f, "爆料" to 1.75f, "内幕" to 1.85f, "实锤" to 1.90f,
        "反转" to 1.45f, "塌房" to 2.30f, "翻车" to 1.95f, "破防" to 1.85f, "别急" to 1.70f,
        "急了" to 1.85f, "赢麻" to 2.10f, "凉了" to 1.90f, "就这" to 1.65f, "对线" to 2.10f,
        "引战" to 2.30f, "避雷" to 1.60f, "挂人" to 2.20f, "抄袭" to 1.75f, "节奏" to 1.35f,
        "家人们" to 1.60f, "谁懂" to 1.45f, "注意看" to 1.75f, "这个男人" to 1.80f, "这个女人" to 1.80f,
        "看哭" to 1.40f, "笑死" to 1.25f, "封神" to 1.20f, "天花板" to 1.15f, "史上最" to 1.55f,
        "必看" to 1.45f, "千万别" to 1.65f, "谁抽谁后悔" to 2.20f, "版本答案" to 1.65f,
        "擦边" to 2.30f, "绅士" to 1.80f, "懂的都懂" to 2.00f, "深夜" to 1.35f, "慎入" to 1.70f,
        "99%" to 1.85f, "十连" to 1.15f, "出金" to 1.10f, "抽卡" to 1.10f, "强度" to 1.05f,
        "流水" to 1.45f, "节奏榜" to 1.55f, "锐评" to 1.85f, "吐槽" to 1.55f, "杂谈" to 1.35f,
        "切片" to 1.75f, "录播" to 1.80f, "搬运" to 1.55f, "水视频" to 2.10f, "一口气看完" to 1.75f,
        // 正常高质创作信号（降低误伤）
        "同人动画" to -1.15f, "手书" to -0.95f, "角色演示" to -1.25f, "动画短片" to -1.20f,
        "实机演示" to -1.10f, "交响" to -1.10f, "音乐会" to -1.10f, "主题曲" to -0.95f,
        "角色曲" to -0.95f, "印象曲" to -0.95f, "原创动画" to -1.15f, "微电影" to -1.05f,
        "新春会" to -1.00f, "生日会" to -0.95f, "演奏" to -0.85f, "钢琴" to -0.80f,
        "小提琴" to -0.80f, "古筝" to -0.80f, "无伤" to -0.75f, "尘歌壶" to -0.80f,
        "mmd" to -0.45f, "amv" to -0.75f, "mad" to -0.75f, "ost" to -0.85f,
        "pv" to -0.75f, "ep" to -0.80f, "mv" to -0.65f,
    )

    /** 制作精良度与视听美学特征权重。 */
    private val CRAFT_PHRASES: List<Pair<String, Float>> = listOf(
        // Tier S：高投入动画/音乐/实机制作
        "同人动画" to 1.35f, "原创动画" to 1.45f, "动画短片" to 1.35f, "手书" to 1.15f,
        "微电影" to 1.25f, "定格动画" to 1.35f, "逐帧" to 1.20f, "手绘" to 1.10f,
        "交响" to 1.35f, "管弦" to 1.25f, "音乐会" to 1.30f, "原创曲" to 1.25f,
        "印象曲" to 1.15f, "角色曲" to 1.15f, "主题曲" to 1.10f, "角色演示" to 1.20f,
        "实机演示" to 1.20f, "概念pv" to 1.15f, "新春会" to 1.25f, "生日会" to 1.20f,
        "拜年纪" to 1.25f, "ue5" to 1.20f, "blender" to 1.15f, "c4d" to 1.00f,
        "一镜到底" to 1.15f, "电影感" to 1.05f, "动作美学" to 1.15f, "工业美学" to 1.10f,
        "建筑美学" to 1.10f, "尘歌壶" to 1.00f, "风景" to 0.85f, "延时" to 1.00f,
        // Tier A：乐器/混剪/舞台/视听技术指标
        "钢琴" to 0.95f, "小提琴" to 0.95f, "古筝" to 0.95f, "吉他" to 0.85f,
        "二胡" to 0.90f, "演奏" to 0.95f, "翻唱" to 0.80f, "合奏" to 1.05f,
        "弦乐" to 1.00f, "混剪" to 0.85f, "群像" to 0.95f, "踩点" to 0.75f,
        "无伤" to 1.00f, "合轴" to 0.80f, "演出" to 0.80f, "实机" to 0.85f,
        "巡礼" to 0.90f, "漫游" to 0.85f, "渲染" to 0.80f, "三渲二" to 1.05f,
        "4k" to 0.65f, "60帧" to 0.55f, "60fps" to 0.55f, "hdr" to 0.55f,
        "杜比" to 0.55f, "amv" to 0.95f, "mad" to 0.95f, "ost" to 0.90f,
        "ep" to 0.85f, "mv" to 0.80f, "pv" to 0.80f, "mmd" to 0.60f,
        "同人" to 0.55f, "二创" to 0.65f, "原创" to 0.85f, "自制" to 0.70f,
        "配音" to 0.60f, "剧情" to 0.45f,
        // 负向低工艺特征
        "录屏" to -1.10f, "切片" to -1.20f, "搬运" to -1.00f, "水视频" to -1.40f,
        "随便剪" to -1.10f, "一口气" to -0.85f, "合集" to -0.65f,
    )

    private val EXCESSIVE_PUNCTUATION = Regex("[!！?？]{2,}")
    private val LISTBAIT_PATTERN = Regex("(盘点|前\\d+名|top\\s*\\d+|第[一二三四五六七八九十]名)", RegexOption.IGNORE_CASE)

    fun risk(title: String): Float {
        if (title.isBlank()) return 0.5f
        val normalized = title.lowercase()
        var logit = RISK_BIAS
        for ((phrase, weight) in RISK_PHRASES) {
            if (normalized.contains(phrase)) {
                logit += weight
            }
        }
        if (EXCESSIVE_PUNCTUATION.containsMatchIn(title)) {
            logit += 0.85f
        }
        if (LISTBAIT_PATTERN.containsMatchIn(title)) {
            logit += 0.70f
        }
        return sigmoid(logit)
    }

    fun craftScore(title: String, tags: List<String> = emptyList()): Float {
        val haystack = buildString(title.length + tags.size * 8) {
            append(title.lowercase())
            if (tags.isNotEmpty()) {
                append(' ')
                tags.forEach { tag ->
                    append(tag.lowercase())
                    append(' ')
                }
            }
        }
        var logit = CRAFT_BIAS
        var positiveHits = 0
        for ((phrase, weight) in CRAFT_PHRASES) {
            if (haystack.contains(phrase)) {
                if (weight > 0f) {
                    // 递减边际增益，避免堆砌关键词刷分
                    val decay = when (positiveHits) {
                        0 -> 1.0f
                        1 -> 0.78f
                        2 -> 0.58f
                        else -> 0.35f
                    }
                    logit += weight * decay
                    positiveHits++
                } else {
                    logit += weight
                }
            }
        }
        return sigmoid(logit)
    }

    private fun sigmoid(z: Float): Float {
        val clamped = z.coerceIn(-12f, 12f)
        return 1f / (1f + exp(-clamped))
    }
}
