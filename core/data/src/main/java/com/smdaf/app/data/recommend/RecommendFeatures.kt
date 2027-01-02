package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverPreferencePreset
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.UserPreferenceConfig
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/** 用户可选偏好策略（无硬编码 UP 名，全不选时退回纯行为中性先验）。 */
data class PreferenceStrategy(
    val conceptKeywords: List<String>,
    val customKeywords: List<String>,
    val excludedKeywords: List<String>,
    val preferredDurationRangeSec: LongRange,
    val freshnessHalfLifeDays: Float,
    val verticalRatioBounds: ClosedFloatingPointRange<Float>,
    val officialPrior: Float,
) {
    val allPositiveConcepts: List<String> = (customKeywords + conceptKeywords).distinctBy { it.lowercase() }
    val hasExplicitPreference: Boolean get() = allPositiveConcepts.isNotEmpty()
}

private data class PresetSpec(
    val keywords: List<String>,
    val durationSec: LongRange,
    val halfLifeDays: Float,
    val verticalBounds: ClosedFloatingPointRange<Float>,
    val officialPrior: Float,
)

object PresetStrategies {
    private val SPECS = mapOf(
        DiscoverPreferencePreset.ACG_GAME to PresetSpec(
            listOf("二游", "二次元手游", "同人动画", "手书", "MMD", "实机演示", "角色演示", "OST", "混剪", "剧情", "二创", "PV"),
            60L..420L, 21f, 0.15f..0.42f, 0.12f,
        ),
        DiscoverPreferencePreset.ANIME to PresetSpec(
            listOf("动画", "番剧", "MAD", "AMV", "手书", "同人动画", "动画短片", "作画", "混剪", "新番"),
            60L..480L, 35f, 0.12f..0.38f, 0.08f,
        ),
        DiscoverPreferencePreset.GAME to PresetSpec(
            listOf("单机游戏", "实机演示", "游戏杂谈", "高光集锦", "速通", "无伤", "攻略", "独立游戏", "游戏评测"),
            120L..900L, 18f, 0.08f..0.28f, 0.10f,
        ),
        DiscoverPreferencePreset.MUSIC to PresetSpec(
            listOf("音乐", "翻唱", "演奏", "原创音乐", "钢琴", "交响乐", "吉他", "音乐现场", "OST", "MV"),
            60L..360L, 90f, 0.14f..0.42f, 0.04f,
        ),
        DiscoverPreferencePreset.TECH to PresetSpec(
            listOf("科技", "数码评测", "硬件", "开源", "编程", "人工智能", "极客", "装机", "芯片", "软件工具"),
            180L..1200L, 14f, 0.04f..0.18f, 0.08f,
        ),
        DiscoverPreferencePreset.KNOWLEDGE to PresetSpec(
            listOf("科普", "历史", "纪录片", "人文", "科学", "财经", "哲学", "冷知识", "深度解析", "地理"),
            240L..1800L, 120f, 0.02f..0.15f, 0.02f,
        ),
        DiscoverPreferencePreset.FILM to PresetSpec(
            listOf("影视", "电影解说", "影评", "混剪", "镜头语言", "纪录片", "剧集解析", "摄影", "微电影"),
            180L..1200L, 75f, 0.04f..0.22f, 0.04f,
        ),
        DiscoverPreferencePreset.LIFE to PresetSpec(
            listOf("生活", "Vlog", "美食制作", "旅行", "手作", "萌宠", "运动健身", "家居", "探店", "户外"),
            60L..600L, 28f, 0.18f..0.48f, 0.0f,
        ),
    )

    fun resolve(config: UserPreferenceConfig): PreferenceStrategy {
        val excluded = clean(config.excludedKeywords)
        val exLow = excluded.map { it.lowercase() }
        val custom = clean(config.customKeywords + config.topicRules.filter { it.enabled }.flatMap { it.keywords })
            .filterNot { kw -> exLow.any { kw.lowercase().contains(it) } }
        val active = config.selectedPresets.mapNotNull(DiscoverPreferencePreset::fromId).distinct().mapNotNull(SPECS::get)
        if (active.isEmpty()) {
            return PreferenceStrategy(emptyList(), custom, excluded, 60L..900L, 30f, 0.08f..0.35f, 0.04f)
        }
        val concepts = active.flatMap { it.keywords }.distinctBy { it.lowercase() }
            .filterNot { kw -> exLow.any { kw.lowercase().contains(it) } }
        return PreferenceStrategy(
            conceptKeywords = concepts,
            customKeywords = custom,
            excludedKeywords = excluded,
            preferredDurationRangeSec = active.minOf { it.durationSec.first }..active.maxOf { it.durationSec.last },
            freshnessHalfLifeDays = active.map { it.halfLifeDays }.average().toFloat(),
            verticalRatioBounds = active.map { it.verticalBounds.start }.average().toFloat()..active.map { it.verticalBounds.endInclusive }.average().toFloat(),
            officialPrior = active.map { it.officialPrior }.average().toFloat(),
        )
    }

    fun durationFit(durationSec: Long, preferred: LongRange): Float {
        if (durationSec <= 0L) return 0.55f
        if (durationSec in preferred) return 1f
        val edge = if (durationSec < preferred.first) preferred.first else preferred.last
        return exp(-0.55f * abs(ln(durationSec.toFloat()) - ln(edge.coerceAtLeast(1L).toFloat()))).coerceIn(0.15f, 1f)
    }

    fun freshness(ageDays: Float, halfLifeDays: Float): Float =
        exp(-0.6931472f * ageDays.coerceAtLeast(0f) / halfLifeDays.coerceAtLeast(1f)).coerceIn(0f, 1f)

    private fun clean(raw: List<String>): List<String> =
        raw.map(FeatureHasher::normalizeTag).filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
}

/** 稀疏符号双哈希特征集（无静态词典，零 OOV）。 */
data class HashedFeatures(
    val linIdx: IntArray,
    val linSign: FloatArray,
    val linW: FloatArray,
    val embIdx: IntArray,
    val embSign: FloatArray,
    val embW: FloatArray,
    val durationBucket: Int,
    val isVertical: Boolean,
    val topicalEmbCount: Int = embIdx.size,
)

/**
 * 确定性 MurmurHash3 + 符号双哈希特征编码器：
 * 统一编码标签（带动态 IDF）、UP 主、分区、D2Q 时长桶、CJK 连续 2-gram 与 ASCII 3-4 字子词。
 */
object FeatureHasher {
    const val LINEAR_BUCKETS = 8_192
    const val EMB_BUCKETS = 2_048
    const val EMB_DIM = 16
    const val SEMANTIC_DIM = 128
    const val DURATION_BUCKETS = 5
    private const val LIN_MASK = LINEAR_BUCKETS - 1
    private const val EMB_MASK = EMB_BUCKETS - 1
    private const val INV_SQRT_2 = 0.70710677f

    fun normalizeTag(raw: String): String {
        val trimmed = raw.trim().trim('#', '＃').trim()
        if (trimmed.isEmpty()) return ""
        return buildString(trimmed.length) {
            var space = false
            for (ch in trimmed) {
                if (ch.isWhitespace()) {
                    if (!space) { append(' '); space = true }
                } else {
                    append(if (ch in 'A'..'Z') (ch.code + 32).toChar() else ch)
                    space = false
                }
            }
        }
    }

    fun durationBucket(sec: Long): Int = when {
        sec <= 0L -> 2
        sec < 30L -> 0
        sec < 90L -> 1
        sec < 300L -> 2
        sec < 900L -> 3
        else -> 4
    }

    fun murmur3(text: CharSequence, seed: Int = 0): Int {
        var h = seed
        var i = 0
        val len = text.length
        while (i + 1 < len) {
            var k = (text[i].code and 0xFFFF) or ((text[i + 1].code and 0xFFFF) shl 16)
            k *= -862048943; k = k.rotateLeft(15); k *= 461845907
            h = (h xor k).rotateLeft(13) * 5 - 430675100
            i += 2
        }
        if (i < len) {
            var k = text[i].code and 0xFFFF
            k *= -862048943; k = k.rotateLeft(15); k *= 461845907
            h = h xor k
        }
        h = h xor (len shl 1)
        h = (h xor (h ushr 16)) * -2048144789
        h = (h xor (h ushr 13)) * -1028477387
        return h xor (h ushr 16)
    }

    fun extract(c: RecommendationCandidate, idf: (String) -> Float = { 1f }): HashedFeatures =
        extract(c.title, c.resolvedTagNames, c.tname, c.creatorId, c.resolvedIsVertical, c.durationSeconds, idf)

    fun extract(
        title: String,
        tags: List<String> = emptyList(),
        tname: String = "",
        creatorId: Long = 0L,
        isVertical: Boolean = false,
        durationSeconds: Long = 0L,
        idf: (String) -> Float = { 1f },
    ): HashedFeatures {
        val bucket = durationBucket(durationSeconds)
        val keys = ArrayList<String>(48)
        val weights = ArrayList<Float>(48)
        fun add(key: String, w: Float) {
            if (keys.size < 96 && w > 0.02f) { keys += key; weights += w }
        }
        if (creatorId > 0L) add("up:$creatorId", 1.35f)
        normalizeTag(tname).takeIf { it.isNotEmpty() }?.let { add("tn:$it", 0.9f) }
        val seenTags = HashSet<String>(tags.size)
        for (raw in tags) {
            val t = normalizeTag(raw)
            if (t.isNotEmpty() && seenTags.add(t)) {
                val w = (0.75f + 0.55f * idf(t).coerceIn(0.1f, 4f)).coerceAtMost(2.5f)
                add("tag:$t", w)
                addTextGrams(t, 0.55f * (w / 1.5f), ::add)
            }
        }
        addTextGrams(normalizeTag(title), 0.75f, ::add)
        val topicalKeyCount = keys.size
        add("fmt:${if (isVertical) 'v' else 'h'}_$bucket", 0.7f)
        return buildHashed(keys, weights, bucket, isVertical, topicalKeyCount * 2)
    }

    fun encodeConcept(text: String): HashedFeatures {
        val norm = normalizeTag(text)
        val keys = ArrayList<String>(24)
        val weights = ArrayList<Float>(24)
        fun add(key: String, w: Float) { if (keys.size < 64 && w > 0.02f) { keys += key; weights += w } }
        if (norm.isNotEmpty()) {
            add("tag:$norm", 1.8f)
            addTextGrams(norm, 1.0f, ::add)
        }
        return buildHashed(keys, weights, 2, false)
    }

    fun semanticVector(features: HashedFeatures, dim: Int = SEMANTIC_DIM): FloatArray {
        val vec = FloatArray(dim)
        val mask = dim - 1
        val limit = features.topicalEmbCount.coerceIn(0, features.embIdx.size)
        for (i in 0 until limit) {
            val slot = (features.embIdx[i] xor (features.embIdx[i] ushr 5)) and mask
            vec[slot] += features.embSign[i] * features.embW[i]
        }
        l2Normalize(vec)
        return vec
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        val n = minOf(a.size, b.size)
        var dot = 0f
        for (i in 0 until n) dot += a[i] * b[i]
        return dot.coerceIn(-1f, 1f)
    }

    fun l2Normalize(vec: FloatArray): Float {
        var sum = 0f
        for (v in vec) sum += v * v
        if (sum <= 1e-12f) return 0f
        val inv = 1f / sqrt(sum)
        for (i in vec.indices) vec[i] *= inv
        return sqrt(sum)
    }

    private fun addTextGrams(text: String, baseWeight: Float, emit: (String, Float) -> Unit) {
        if (text.isEmpty()) return
        val cjk = StringBuilder()
        val ascii = StringBuilder()
        fun flushCjk() {
            val n = cjk.length
            if (n == 1) emit("c1:${cjk[0]}", baseWeight * 0.5f)
            for (i in 0 until n - 1) emit("c2:${cjk[i]}${cjk[i + 1]}", baseWeight)
            cjk.setLength(0)
        }
        fun flushAscii() {
            val n = ascii.length
            if (n >= 2) {
                val tok = ascii.toString()
                emit("tk:$tok", baseWeight * 1.1f)
                if (n >= 4) {
                    val lim = minOf(n, 16)
                    for (i in 0..lim - 3) emit("sb:${tok.substring(i, i + 3)}", baseWeight * 0.55f)
                }
            }
            ascii.setLength(0)
        }
        for (ch in text) {
            when {
                ch.code in 0x4E00..0x9FFF || ch.code in 0x3040..0x30FF -> { flushAscii(); cjk.append(ch) }
                ch in 'a'..'z' || ch in '0'..'9' -> { flushCjk(); ascii.append(ch) }
                else -> { flushCjk(); flushAscii() }
            }
        }
        flushCjk(); flushAscii()
    }

    private fun buildHashed(keys: List<String>, weights: List<Float>, bucket: Int, isVertical: Boolean, topicalEmbCount: Int = keys.size * 2): HashedFeatures {
        val m = keys.size * 2
        val li = IntArray(m); val ls = FloatArray(m); val lw = FloatArray(m)
        val ei = IntArray(m); val es = FloatArray(m); val ew = FloatArray(m)
        var p = 0
        for (i in keys.indices) {
            val k = keys[i]; val w = weights[i] * INV_SQRT_2
            val h1 = murmur3(k, -1756908916); val h2 = murmur3(k, 1540483477)
            val e1 = murmur3(k, 1013904242); val e2 = murmur3(k, -1640531527)
            li[p] = h1 and LIN_MASK; ls[p] = if (h1 < 0) -1f else 1f; lw[p] = w
            ei[p] = e1 and EMB_MASK; es[p] = if (e1 < 0) -1f else 1f; ew[p] = w; p++
            li[p] = h2 and LIN_MASK; ls[p] = if (h2 < 0) -1f else 1f; lw[p] = w
            ei[p] = e2 and EMB_MASK; es[p] = if (e2 < 0) -1f else 1f; ew[p] = w; p++
        }
        return HashedFeatures(li, ls, lw, ei, es, ew, bucket, isVertical, topicalEmbCount)
    }
}
