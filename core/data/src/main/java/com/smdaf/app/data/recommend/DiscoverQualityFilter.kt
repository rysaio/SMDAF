package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverDropReason
import com.smdaf.app.domain.DiscoverSourceKind
import com.smdaf.app.domain.DiscoverTopic
import com.smdaf.app.domain.RecommendationCandidate
import kotlin.math.exp

internal data class DiscoverVerdict(
    val dropped: Boolean,
    val reason: DiscoverDropReason? = null,
    val titleRisk: Float = 0f,
    val craftScore: Float = 0.5f,
    val qualityPenalty: Float = 0f,
)

/**
 * 单遍 Aho-Corasick 自动机（扁平 LongArray 边表 + Dictionary Suffix Link）：
 * 一次 O(L) 线性扫描同步完成过滤、主题匹配与双头标题打分，零正则回溯、零中间 String 分配。
 */
internal object DiscoverQualityFilter {
    private const val BIT_SPAM = 1 shl 0
    private const val BIT_ATTACK = 1 shl 1
    private const val BIT_CLICKBAIT = 1 shl 2
    private const val BIT_NON_CONTENT = 1 shl 3
    private const val BIT_CONTENT = 1 shl 4
    private const val BIT_WORD_BOUNDARY = 1 shl 5
    private const val TOPIC_SHIFT = 6
    private const val CORE_SHIFT = 12
    private const val RISK_BIAS = -2.45f
    private const val CRAFT_BIAS = -0.75f

    private class Automaton {
        private val kids = ArrayList<HashMap<Char, Int>>().apply { add(HashMap()) }
        private val heads = ArrayList<Int>().apply { add(-1) }
        private val fList = ArrayList<Int>()
        private val rList = ArrayList<Float>()
        private val cList = ArrayList<Float>()
        private val lList = ArrayList<Int>()
        private val nList = ArrayList<Int>()

        lateinit var fail: IntArray
        lateinit var dictLink: IntArray
        lateinit var edgeKeys: LongArray
        lateinit var edgeVals: IntArray
        var edgeMask: Int = 0
        lateinit var outHead: IntArray
        lateinit var outFlags: IntArray
        lateinit var outRisk: FloatArray
        lateinit var outCraft: FloatArray
        lateinit var outLen: IntArray
        lateinit var outNext: IntArray

        fun add(pattern: String, flags: Int = 0, risk: Float = 0f, craft: Float = 0f) {
            if (pattern.isEmpty()) return
            var s = 0
            for (i in pattern.indices) {
                val c = foldChar(pattern[i])
                s = kids[s].getOrPut(c) { kids.add(HashMap()); heads.add(-1); kids.lastIndex }
            }
            val id = fList.size
            fList.add(flags); rList.add(risk); cList.add(craft); lList.add(pattern.length); nList.add(heads[s])
            heads[s] = id
        }

        fun build() {
            val n = kids.size
            fail = IntArray(n)
            dictLink = IntArray(n)
            var edges = 0
            for (i in 0 until n) edges += kids[i].size
            var cap = 16
            while (cap < edges * 3) cap = cap shl 1
            edgeKeys = LongArray(cap); edgeVals = IntArray(cap); edgeMask = cap - 1
            for (s in 0 until n) {
                for ((c, nxt) in kids[s]) {
                    val key = (s.toLong() shl 16) or c.code.toLong()
                    var slot = mix(key) and edgeMask
                    while (edgeKeys[slot] != 0L) slot = (slot + 1) and edgeMask
                    edgeKeys[slot] = key; edgeVals[slot] = nxt
                }
            }
            val q = IntArray(n); var h = 0; var t = 0
            for ((_, nxt) in kids[0]) q[t++] = nxt
            while (h < t) {
                val u = q[h++]
                for ((c, v) in kids[u]) {
                    var f = fail[u]
                    while (f != 0 && goto(f, c) < 0) f = fail[f]
                    val gf = goto(f, c)
                    val fv = if (gf >= 0) gf else 0
                    fail[v] = fv
                    dictLink[v] = if (heads[fv] != -1) fv else dictLink[fv]
                    q[t++] = v
                }
            }
            outHead = heads.toIntArray(); outFlags = fList.toIntArray(); outRisk = rList.toFloatArray()
            outCraft = cList.toFloatArray(); outLen = lList.toIntArray(); outNext = nList.toIntArray()
            kids.clear()
        }

        fun goto(state: Int, ch: Char): Int {
            val key = (state.toLong() shl 16) or ch.code.toLong()
            var slot = mix(key) and edgeMask
            while (true) {
                val k = edgeKeys[slot]
                if (k == key) return edgeVals[slot]
                if (k == 0L) return -1
                slot = (slot + 1) and edgeMask
            }
        }

        private fun mix(k: Long): Int = ((k xor (k ushr 16)).toInt()) * 0x9E3779B9.toInt()
    }

    internal data class ScanResult(
        val flags: Int,
        val titleTopicMask: Int,
        val tagTopicMask: Int,
        val titleCoreMask: Int,
        val tagCoreMask: Int,
        val topicHits: IntArray,
        val risk: Float,
        val craft: Float,
    )

    private val ac: Automaton = Automaton().apply {
        fun addSet(csv: String, flags: Int) = csv.split('|').forEach { w ->
            val wb = if (w.length <= 3 && w.all { it in 'a'..'z' }) BIT_WORD_BOUNDARY else 0
            add(w, flags or wb)
        }
        addSet("私信|加群|加微|微信|qq群|扣扣群|代肝|代练|代打|初始号|自抽号|卖号|成品号|收号|出号|账号交易|找回包赔|破解|私服|外挂|辅助脚本|脚本自动|修改器|无限资源|内购版|代充|折扣充值|低价充值|免费领|兑换码|抽奖|白嫖|引流|互关|互赞|扣1|网盘|资源下载|本子|涩图|福利图|图包|兼职|日入|搬砖|刷单|内部号|首充号|一键三连|点个关注|求点赞|求投币|关注转发|评论区参与|联系客服", BIT_SPAM)
        addSet("傻逼|煞笔|沙比|脑残|弱智|去死|死全家|狗叫|狗东西|米孝子|孝子|米黑|原批|崩批|绝批|潮批|粥批|小丑|贵物|开盒|人肉|网暴|挂人|引战|对线|对骂|骂战|破防|差不多得了|别急|急了|垃圾游戏|就这|凉了|翻车|塌房|抄袭狗|恶心|滚出|抵制|脑瘫|畜生|杂种|贱|lsp|赢麻|典中典", BIT_ATTACK)
        addSet("震惊|竟然|万万没想到|99%的人|99%玩家|全网首发|全网最|删前速看|速看|紧急|揭秘|内幕|真相|官方不敢|不敢发|偷偷|爆料|实锤|反转|炸了|封神|天花板|史上最|第一名竟然|唯一|必看|看完这个|看完直接|看哭|哭了|笑死|家人们|兄弟们|谁懂|注意看|这个男人|这个女人|小姐姐|老婆|老公|擦边|福利|绅士|懂的都懂|深夜|速进|慎入|删前|真假自辨|别再信|千万别|谁抽谁后悔|版本答案|直接封神|燃到爆炸", BIT_CLICKBAIT)
        addSet("锐评|吐槽|解析|考据|杂谈|攻略|教学|实况|直播|整活|反应|切片|搬运|录播|合集|节奏榜|强度榜|配队|抽取建议|抽卡建议|测评|横评|盘点", BIT_NON_CONTENT)
        addSet("动画|手书|角色演示|实机演示|实机|角色曲|主题曲|印象曲|音乐|短片|剪辑|混剪|演奏|翻唱|舞台|模型|二创|同人|钢琴|小提琴|古筝|吉他|二胡|交响|管弦|演唱会|音乐会|无伤|动作美学|工业美学|建筑美学|基建|尘歌壶|风景|延时|巡礼|漫游|演出|微电影|新春会|生日会|群像|三渲二|渲染|手绘|定格", BIT_CONTENT)
        "mmd|pv|ep|mv|ost|bgm|amv|mad|ue5|blender|c4d|cg".split('|').forEach { add(it, BIT_CONTENT or BIT_WORD_BOUNDARY) }

        fun addTopic(t: DiscoverTopic, core: String, extra: String) {
            val tBit = 1 shl (TOPIC_SHIFT + t.ordinal)
            val cBit = 1 shl (CORE_SHIFT + t.ordinal)
            core.split('|').forEach { add(it, tBit or cBit) }
            extra.split('|').forEach { add(it, tBit) }
        }
        addTopic(DiscoverTopic.GENSHIN, "原神|提瓦特|genshin", "芙宁娜|雷电将军|纳西妲|胡桃|钟离|枫丹|纳塔|璃月|蒙德|稻妻|须弥|至冬|尘歌壶|派蒙|玛薇卡|阿蕾奇诺|那维莱特|丝柯克|哥伦比娅")
        addTopic(DiscoverTopic.STAR_RAIL, "崩铁|星穹铁道|崩坏星穹铁道|星铁|star rail", "开拓者|匹诺康尼|翁法罗斯|流萤|花火|黄泉|知更鸟|砂金|三月七|丹恒|黑天鹅|遐蝶|白厄|昔涟|飞霄|星期日|大黑塔|卡芙卡|银狼|阮梅|hsr")
        addTopic(DiscoverTopic.ZZZ, "绝区零|新艾利都|zenless|zzz", "绳匠|艾莲|安比|简·|邦布|六分街|星见雅|朱鸢|青衣|凯撒|柏妮思|耀嘉音|伊芙琳|薇薇安|仪玄")
        addTopic(DiscoverTopic.WUTHERING_WAVES, "鸣潮|黎那汐塔|wuwa|wuthering", "漂泊者|今汐|长离|吟霖|忌炎|守岸人|珂莱塔|椿|菲比|布兰特|赞妮|卡提希娅|坎特蕾拉|弗洛洛|瑝珑")
        addTopic(DiscoverTopic.NTE, "异环|海特洛|neverness|nte", "鉴定师|曳尔沐|薄荷|娜娜莉|法帝娅|早雾|安魂曲")
        addTopic(DiscoverTopic.ENDFIELD, "终末地|明日方舟终末地|明日方舟：终末地|endfield|塔卫二", "佩丽卡|陈千语|伊冯|帝江号|终末地工业|协议回收部门|四号谷地|黎风|余烬|莱万汀")

        fun addWeighted(spec: String, isRisk: Boolean) = spec.split('|').forEach { entry ->
            val sep = entry.indexOf(':')
            val w = entry.substring(sep + 1).toFloat()
            add(entry.substring(0, sep), risk = if (isRisk) w else 0f, craft = if (isRisk) 0f else w)
        }
        addWeighted("私信:2.2|加群:2.4|加微:2.5|代肝:2.4|代练:2.4|初始号:2.6|自抽号:2.6|内部号:2.6|首充号:2.5|代充:2.5|外挂:2.6|私服:2.5|破解:2.3|修改器:2.4|脚本:1.85|网盘:1.75|福利图:2.4|图包:2.3|白嫖:1.65|免费领:1.95|一键三连:1.35|求点赞:1.5|求投币:1.5|互关:1.9|震惊:2.1|竟然:1.45|万万没想到:2.0|删前速看:2.5|速看:1.85|全网首发:1.95|全网最:1.7|爆料:1.75|内幕:1.85|实锤:1.9|反转:1.45|塌房:2.3|翻车:1.95|破防:1.85|别急:1.7|急了:1.85|赢麻:2.1|凉了:1.9|就这:1.65|对线:2.1|引战:2.3|避雷:1.6|挂人:2.2|抄袭:1.75|节奏:1.35|家人们:1.6|谁懂:1.45|注意看:1.75|这个男人:1.8|这个女人:1.8|看哭:1.4|笑死:1.25|封神:1.2|天花板:1.15|史上最:1.55|必看:1.45|千万别:1.65|谁抽谁后悔:2.2|版本答案:1.65|擦边:2.3|绅士:1.8|懂的都懂:2.0|深夜:1.35|慎入:1.7|99%:1.85|十连:1.15|出金:1.1|抽卡:1.1|强度:1.05|流水:1.45|节奏榜:1.55|锐评:1.85|吐槽:1.55|杂谈:1.35|切片:1.75|录播:1.8|搬运:1.55|水视频:2.1|一口气看完:1.75|同人动画:-1.15|手书:-0.95|角色演示:-1.25|动画短片:-1.2|实机演示:-1.1|交响:-1.1|音乐会:-1.1|主题曲:-0.95|角色曲:-0.95|印象曲:-0.95|原创动画:-1.15|微电影:-1.05|新春会:-1.0|生日会:-0.95|演奏:-0.85|钢琴:-0.8|小提琴:-0.8|古筝:-0.8|无伤:-0.75|尘歌壶:-0.8|mmd:-0.45|amv:-0.75|mad:-0.75|ost:-0.85|pv:-0.75|ep:-0.8|mv:-0.65", true)
        addWeighted("同人动画:1.35|原创动画:1.45|动画短片:1.35|手书:1.15|微电影:1.25|定格动画:1.35|逐帧:1.2|手绘:1.1|交响:1.35|管弦:1.25|音乐会:1.3|原创曲:1.25|印象曲:1.15|角色曲:1.15|主题曲:1.1|角色演示:1.2|实机演示:1.2|概念pv:1.15|新春会:1.25|生日会:1.2|拜年纪:1.25|ue5:1.2|blender:1.15|c4d:1.0|一镜到底:1.15|电影感:1.05|动作美学:1.15|工业美学:1.1|建筑美学:1.1|尘歌壶:1.0|风景:0.85|延时:1.0|钢琴:0.95|小提琴:0.95|古筝:0.95|吉他:0.85|二胡:0.9|演奏:0.95|翻唱:0.8|合奏:1.05|弦乐:1.0|混剪:0.85|群像:0.95|踩点:0.75|无伤:1.0|合轴:0.8|演出:0.8|实机:0.85|巡礼:0.9|漫游:0.85|渲染:0.8|三渲二:1.05|4k:0.65|60帧:0.55|60fps:0.55|hdr:0.55|杜比:0.55|amv:0.95|mad:0.95|ost:0.9|ep:0.85|mv:0.8|pv:0.8|mmd:0.6|同人:0.55|二创:0.65|原创:0.85|自制:0.7|配音:0.6|剧情:0.45|录屏:-1.1|切片:-1.2|搬运:-1.0|水视频:-1.4|随便剪:-1.1|一口气:-0.85|合集:-0.65", false)
        build()
    }

    internal fun scan(title: String, tags: List<String> = emptyList()): ScanResult {
        var titleFlags = 0; var tagFlags = 0
        var riskLogit = RISK_BIAS; var craftLogit = CRAFT_BIAS; var posCraftHits = 0
        val topicHits = IntArray(6)

        fun run(text: String, isTitle: Boolean) {
            var state = 0; var exclam = 0; var exclamAdded = false
            for (i in text.indices) {
                val raw = text[i]
                if (isTitle && !exclamAdded) {
                    if (raw == '!' || raw == '！' || raw == '?' || raw == '？') {
                        if (++exclam >= 2) { riskLogit += 0.85f; exclamAdded = true }
                    } else exclam = 0
                }
                val c = foldChar(raw)
                while (state != 0 && ac.goto(state, c) < 0) state = ac.fail[state]
                val nxt = ac.goto(state, c)
                state = if (nxt >= 0) nxt else 0
                var st = if (ac.outHead[state] != -1) state else ac.dictLink[state]
                while (st != 0) {
                    var out = ac.outHead[st]
                    while (out != -1) {
                        val f = ac.outFlags[out]
                        if ((f and BIT_WORD_BOUNDARY) == 0 || isWordBoundary(text, i - ac.outLen[out] + 1, i + 1)) {
                            if (isTitle) titleFlags = titleFlags or f else tagFlags = tagFlags or f
                            val tb = (f ushr TOPIC_SHIFT) and 0x3F
                            if (tb != 0) for (t in 0 until 6) if ((tb and (1 shl t)) != 0) topicHits[t]++
                            if (isTitle) riskLogit += ac.outRisk[out]
                            val cw = ac.outCraft[out]
                            if (cw > 0f) {
                                craftLogit += cw * when (posCraftHits++) { 0 -> 1.0f; 1 -> 0.78f; 2 -> 0.58f; else -> 0.35f }
                            } else if (cw < 0f) craftLogit += cw
                        }
                        out = ac.outNext[out]
                    }
                    st = ac.dictLink[st]
                }
            }
        }
        if (title.isNotEmpty()) run(title, true)
        for (i in tags.indices) if (tags[i].isNotEmpty()) run(tags[i], false)
        return ScanResult(
            flags = titleFlags or (tagFlags and BIT_CONTENT),
            titleTopicMask = (titleFlags ushr TOPIC_SHIFT) and 0x3F,
            tagTopicMask = (tagFlags ushr TOPIC_SHIFT) and 0x3F,
            titleCoreMask = (titleFlags ushr CORE_SHIFT) and 0x3F,
            tagCoreMask = (tagFlags ushr CORE_SHIFT) and 0x3F,
            topicHits = topicHits,
            risk = if (title.isBlank()) 0.5f else sigmoid(riskLogit),
            craft = sigmoid(craftLogit),
        )
    }

    fun matchesTopic(candidate: RecommendationCandidate, topic: DiscoverTopic): Boolean =
        topic.ordinal >= 6 || ((scan(candidate.title, candidate.tags).let { it.titleTopicMask or it.tagTopicMask }) and (1 shl topic.ordinal)) != 0

    internal fun topicMatchStrength(res: ScanResult, topic: DiscoverTopic): Float {
        if (topic.ordinal >= 6) return 0.5f
        val bit = 1 shl topic.ordinal
        val hits = res.topicHits[topic.ordinal].coerceAtMost(4)
        val base = when {
            (res.titleCoreMask and bit) != 0 -> 0.72f
            (res.tagCoreMask and bit) != 0 -> 0.56f
            hits > 0 -> 0.42f
            else -> 0.10f
        }
        return (base + (hits - 1).coerceAtLeast(0) * 0.10f).coerceIn(0f, 1f)
    }

    fun inferTopic(text: String): DiscoverTopic? {
        if (text.isBlank()) return null
        val res = scan(text)
        if (res.titleCoreMask != 0) for (t in 0 until 6) if ((res.titleCoreMask and (1 shl t)) != 0) return DiscoverTopic.entries[t]
        var best = -1; var bestCount = 0
        for (t in 0 until 6) if (res.topicHits[t] > bestCount) { bestCount = res.topicHits[t]; best = t }
        return if (best >= 0) DiscoverTopic.entries[best] else null
    }

    fun evaluate(candidate: RecommendationCandidate, kind: DiscoverSourceKind, nowSec: Long, preScanned: ScanResult? = null): DiscoverVerdict {
        val title = candidate.title.trim()
        if (title.isBlank() || candidate.bvid.isBlank()) return DiscoverVerdict(true, DiscoverDropReason.OFF_TOPIC)
        val official = kind == DiscoverSourceKind.OFFICIAL
        if (candidate.durationSeconds in 1L until (if (official) 25L else 60L)) return DiscoverVerdict(true, DiscoverDropReason.SHORT)
        if (!official && candidate.durationSeconds > 2_700L) return DiscoverVerdict(true, DiscoverDropReason.CONTENT_MISMATCH)
        val res = preScanned ?: scan(title, candidate.tags)
        val f = res.flags
        val reason = when {
            (f and BIT_ATTACK) != 0 -> DiscoverDropReason.ATTACK
            (f and BIT_SPAM) != 0 -> DiscoverDropReason.SPAM
            !official && (f and BIT_CLICKBAIT) != 0 -> DiscoverDropReason.CLICKBAIT
            !official && ((f and BIT_NON_CONTENT) != 0 || (f and BIT_CONTENT) == 0) -> DiscoverDropReason.CONTENT_MISMATCH
            else -> null
        }
        if (reason != null) return DiscoverVerdict(true, reason, res.risk, res.craft)
        val stat = candidate.stat
        if (!official && (nowSec - candidate.publishedAtEpochSeconds) >= 259_200L && stat.view >= 50_000L) {
            val view = stat.view.toFloat()
            val saveRatio = (stat.coin + stat.favorite) / view
            val low = if (stat.like > 0L) stat.like / view < 0.0035f && saveRatio < 0.0015f
            else stat.favorite > 0L && saveRatio < 0.0010f && stat.danmaku / view < 0.0004f
            if (low) return DiscoverVerdict(true, DiscoverDropReason.LOW_ENGAGEMENT, res.risk, res.craft)
        }
        return DiscoverVerdict(false, titleRisk = res.risk, craftScore = res.craft, qualityPenalty = res.risk * 22f)
    }

    private fun foldChar(c: Char): Char = if (c in 'A'..'Z') (c.code + 32).toChar() else c
    private fun isWordBoundary(text: String, s: Int, e: Int): Boolean {
        fun alnum(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
        return (s <= 0 || !alnum(text[s - 1])) && (e >= text.length || !alnum(text[e]))
    }
    private fun sigmoid(z: Float): Float = 1f / (1f + exp(-z.coerceIn(-12f, 12f)))
}

internal object DiscoverTitleModel {
    fun risk(title: String): Float = DiscoverQualityFilter.scan(title).risk
    fun craftScore(title: String, tags: List<String> = emptyList()): Float = DiscoverQualityFilter.scan(title, tags).craft
}

/** 64-bit 位掩码快拒 + 有序 IntArray 零分配近似标题去重器。 */
internal object DiscoverDeduplicator {
    private val noiseRegex = Regex("(4k|8k|2k|1080p|60fps|120fps|60帧|120帧|hdr|杜比视界|杜比|高码率|无损|纯享版?|完整版?|中配|日配|英配|韩配|官方|正片|超清|高清|补帧|重制版?|hd|uhd|同人动画|手书|mmd|amv|mad|pv|ep|mv|ost|bgm|混剪|剪辑|实机演示|角色演示|实机)", RegexOption.IGNORE_CASE)
    private val gamePrefixRegex = Regex("^(原神|崩铁|星穹铁道|崩坏星穹铁道|星铁|绝区零|鸣潮|异环|终末地|明日方舟终末地|明日方舟)")
    private val nonWordRegex = Regex("[^\\p{IsHan}a-z0-9]+")

    class TitleSignature(val canonical: String, val bigrams: IntArray, val mask: Long, val creatorId: Long)

    fun signature(title: String, creatorId: Long): TitleSignature {
        val stripped = title.lowercase().replace(noiseRegex, " ").replace(nonWordRegex, "")
        val withoutGame = stripped.replace(gamePrefixRegex, "")
        val canonical = if (withoutGame.length >= 4) withoutGame else stripped
        if (canonical.isEmpty()) return TitleSignature("", IntArray(0), 0L, creatorId)
        val raw = if (canonical.length == 1) intArrayOf(canonical[0].code)
        else IntArray(canonical.length - 1) { i -> (canonical[i].code shl 16) or canonical[i + 1].code }
        raw.sort()
        var unique = 0; var mask = 0L
        for (i in raw.indices) if (i == 0 || raw[i] != raw[i - 1]) {
            val g = raw[i]; raw[unique++] = g
            mask = mask or (1L shl (((g * 0x9E3779B9.toInt()) ushr 26) and 63))
        }
        return TitleSignature(canonical, if (unique == raw.size) raw else raw.copyOf(unique), mask, creatorId)
    }

    fun similarity(a: TitleSignature, b: TitleSignature): Float {
        if (a.canonical.isEmpty() || b.canonical.isEmpty()) return 0f
        if (a.canonical == b.canonical) return 1f
        if ((a.mask and b.mask) == 0L) return 0f
        val ba = a.bigrams; val bb = b.bigrams
        var i = 0; var j = 0; var inter = 0
        while (i < ba.size && j < bb.size) {
            val va = ba[i]; val vb = bb[j]
            if (va == vb) { inter++; i++; j++ } else if (va < vb) i++ else j++
        }
        if (inter == 0) return 0f
        val jaccard = inter.toFloat() / (ba.size + bb.size - inter).toFloat()
        val containment = if (minOf(a.canonical.length, b.canonical.length) >= 6) inter.toFloat() / minOf(ba.size, bb.size).toFloat() else 0f
        return maxOf(jaccard, containment * 0.84f)
    }

    fun isNearDuplicate(a: TitleSignature, b: TitleSignature): Boolean {
        if (a.canonical.isNotEmpty() && a.canonical == b.canonical) return true
        if ((a.mask and b.mask) == 0L) return false
        return similarity(a, b) >= if (a.creatorId > 0L && a.creatorId == b.creatorId) 0.48f else 0.66f
    }
}
