package com.smdaf.app.data.recommend

/**
 * 发现页近似标题去重器。
 *
 * 用于拦截搬运/补帧/4K 重压版、官方 PV 二次转发以及不同搜索词召回的近重复标题，
 * 避免信息流出现“换了个括号前缀但本质是同一视频”的重复体验。
 */
internal object DiscoverDeduplicator {
    private val qualityNoisePattern = Regex(
        "(4k|8k|2k|1080p|60fps|120fps|60帧|120帧|hdr|杜比|杜比视界|高码率|无损|纯享版?|完整版?|" +
            "中配|日配|英配|韩配|官方|正片|超清|高清|补帧|重制版?|hd|uhd)",
        RegexOption.IGNORE_CASE,
    )
    private val gamePrefixNoisePattern = Regex(
        "^(原神|崩铁|星穹铁道|崩坏星穹铁道|星铁|绝区零|鸣潮|异环|终末地|明日方舟终末地|明日方舟)",
    )
    private val formatNoisePattern = Regex(
        "(同人动画|手书|mmd|amv|mad|pv|ep|mv|ost|bgm|混剪|剪辑|实机演示|角色演示|实机)",
        RegexOption.IGNORE_CASE,
    )
    private val nonWordPattern = Regex("[^\\p{IsHan}a-z0-9]+")

    data class TitleSignature(
        val canonical: String,
        val bigrams: Set<String>,
        val creatorId: Long,
    )

    fun signature(title: String, creatorId: Long): TitleSignature {
        val canonical = canonicalCore(title)
        return TitleSignature(
            canonical = canonical,
            bigrams = extractBigrams(canonical),
            creatorId = creatorId,
        )
    }

    /** 剥离画质标签、格式词与标点，提取可比对的核心标题语义串。 */
    fun canonicalCore(title: String): String {
        val stripped = title.lowercase()
            .replace(qualityNoisePattern, " ")
            .replace(formatNoisePattern, " ")
            .replace(nonWordPattern, "")
        val withoutLeadingGame = stripped.replace(gamePrefixNoisePattern, "")
        return if (withoutLeadingGame.length >= 4) withoutLeadingGame else stripped
    }

    fun similarity(a: TitleSignature, b: TitleSignature): Float {
        if (a.canonical.isEmpty() || b.canonical.isEmpty()) return 0f
        if (a.canonical == b.canonical) return 1f
        if (a.bigrams.isEmpty() || b.bigrams.isEmpty()) return 0f

        var intersection = 0
        val smaller = if (a.bigrams.size <= b.bigrams.size) a.bigrams else b.bigrams
        val larger = if (a.bigrams.size <= b.bigrams.size) b.bigrams else a.bigrams
        for (gram in smaller) {
            if (gram in larger) intersection++
        }
        if (intersection == 0) return 0f

        val union = a.bigrams.size + b.bigrams.size - intersection
        val jaccard = intersection.toFloat() / union.toFloat()
        // 对包含式转发（例如“角色演示-芙宁娜”与“角色演示-芙宁娜 绝美镜头”）额外计算子串覆盖率
        val minLen = minOf(a.canonical.length, b.canonical.length)
        val containment = if (minLen >= 6) {
            intersection.toFloat() / smaller.size.toFloat()
        } else {
            0f
        }
        return maxOf(jaccard, containment * 0.84f)
    }

    fun isNearDuplicate(
        candidate: TitleSignature,
        existing: TitleSignature,
    ): Boolean {
        if (candidate.canonical.isNotEmpty() && candidate.canonical == existing.canonical) return true
        val sim = similarity(candidate, existing)
        val sameCreator = candidate.creatorId > 0L && candidate.creatorId == existing.creatorId
        return if (sameCreator) sim >= SAME_CREATOR_THRESHOLD else sim >= GLOBAL_THRESHOLD
    }

    private fun extractBigrams(text: String): Set<String> {
        if (text.isEmpty()) return emptySet()
        if (text.length == 1) return setOf(text)
        val out = HashSet<String>(text.length)
        for (i in 0 until text.length - 1) {
            out += text.substring(i, i + 2)
        }
        return out
    }

    private const val GLOBAL_THRESHOLD = 0.66f
    private const val SAME_CREATOR_THRESHOLD = 0.48f
}
