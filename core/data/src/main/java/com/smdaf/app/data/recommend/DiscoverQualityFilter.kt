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
 * 单遍 Aho-Corasick 净化与主题识别器（64-bit Long 主题位掩码，不耦合横竖屏）：
 * 拦截攻击/贬低/引战/黑产/外挂/标题党/高播低赞空心视频；放行 7s+ 优质短视频与极简标题。
 */
internal object DiscoverQualityFilter {
    private const val BIT_SPAM = 1 shl 0
    private const val BIT_ATTACK = 1 shl 1
    private const val BIT_CLICKBAIT = 1 shl 2
    private const val BIT_LOW_EFFORT = 1 shl 3
    private const val BIT_CRAFT = 1 shl 4
    private const val BIT_MC_CHEAT = 1 shl 5
    private const val BIT_WORD_BOUNDARY = 1 shl 6
    private const val RISK_BIAS = -2.35f
    private val SPECIFIC_COUNT = DiscoverTopic.entries.count { it.isSpecific }

    private class Automaton {
        private val kids = ArrayList<HashMap<Char, Int>>().apply { add(HashMap()) }
        private val heads = ArrayList<Int>().apply { add(-1) }
        private val fList = ArrayList<Int>(); private val tMask = ArrayList<Long>(); private val cMask = ArrayList<Long>()
        private val rList = ArrayList<Float>(); private val cList = ArrayList<Float>(); private val lList = ArrayList<Int>(); private val nList = ArrayList<Int>()
        lateinit var fail: IntArray; lateinit var dictLink: IntArray
        lateinit var edgeKeys: LongArray; lateinit var edgeVals: IntArray; var edgeMask: Int = 0
        lateinit var outHead: IntArray; lateinit var outFlags: IntArray; lateinit var outTopicMask: LongArray; lateinit var outCoreMask: LongArray
        lateinit var outRisk: FloatArray; lateinit var outCraft: FloatArray; lateinit var outLen: IntArray; lateinit var outNext: IntArray

        fun add(p: String, flags: Int = 0, tm: Long = 0L, cm: Long = 0L, risk: Float = 0f, craft: Float = 0f) {
            if (p.isEmpty()) return
            var s = 0
            for (i in p.indices) s = kids[s].getOrPut(foldChar(p[i])) { kids.add(HashMap()); heads.add(-1); kids.lastIndex }
            val id = fList.size
            fList.add(flags); tMask.add(tm); cMask.add(cm); rList.add(risk); cList.add(craft); lList.add(p.length); nList.add(heads[s])
            heads[s] = id
        }

        fun build() {
            val n = kids.size; fail = IntArray(n); dictLink = IntArray(n)
            var edges = 0; for (i in 0 until n) edges += kids[i].size
            var cap = 16; while (cap < edges * 3) cap = cap shl 1
            edgeKeys = LongArray(cap); edgeVals = IntArray(cap); edgeMask = cap - 1
            for (s in 0 until n) for ((c, nxt) in kids[s]) {
                val key = (s.toLong() shl 16) or c.code.toLong()
                var slot = mix(key) and edgeMask
                while (edgeKeys[slot] != 0L) slot = (slot + 1) and edgeMask
                edgeKeys[slot] = key; edgeVals[slot] = nxt
            }
            val q = IntArray(n); var h = 0; var t = 0
            for ((_, nxt) in kids[0]) q[t++] = nxt
            while (h < t) {
                val u = q[h++]
                for ((c, v) in kids[u]) {
                    var f = fail[u]; while (f != 0 && goto(f, c) < 0) f = fail[f]
                    val fv = goto(f, c).coerceAtLeast(0)
                    fail[v] = fv; dictLink[v] = if (heads[fv] != -1) fv else dictLink[fv]; q[t++] = v
                }
            }
            outHead = heads.toIntArray(); outFlags = fList.toIntArray(); outTopicMask = tMask.toLongArray(); outCoreMask = cMask.toLongArray()
            outRisk = rList.toFloatArray(); outCraft = cList.toFloatArray(); outLen = lList.toIntArray(); outNext = nList.toIntArray()
            kids.clear()
        }

        fun goto(state: Int, ch: Char): Int {
            val key = (state.toLong() shl 16) or ch.code.toLong()
            var slot = mix(key) and edgeMask
            while (true) {
                val k = edgeKeys[slot]; if (k == key) return edgeVals[slot]; if (k == 0L) return -1
                slot = (slot + 1) and edgeMask
            }
        }
        private fun mix(k: Long): Int = ((k xor (k ushr 16)).toInt()) * 0x9E3779B9.toInt()
    }

    internal data class ScanResult(
        val flags: Int, val titleTopicMask: Long, val tagTopicMask: Long, val titleCoreMask: Long,
        val tagCoreMask: Long, val topicHits: IntArray, val risk: Float, val craft: Float,
    )

    private val ac: Automaton = Automaton().apply {
        fun wb(w: String) = if (w.length <= 3 && w.all { it in 'a'..'z' }) BIT_WORD_BOUNDARY else 0
        fun addSet(csv: String, flags: Int) = csv.split('|').forEach { add(it, flags or wb(it)) }

        addSet("私信|加群|加微|微信|qq群|扣扣群|代肝|代练|代打|初始号|自抽号|卖号|成品号|收号|出号|账号交易|找回包赔|破解|私服|外挂|辅助脚本|脚本自动|修改器|无限资源|内购版|代充|折扣充值|低价充值|免费领|兑换码|抽奖|白嫖|引流|互关|必回|互赞|互粉|扣1|夸克网盘|网盘自取|资源下载|无水印加群|兼职|日入|搬砖|刷单|内部号|首充号|一键三连|点个关注|求点赞|求投币|关注转发|评论区参与|联系客服|剪映模板|一键同款|营销号", BIT_SPAM)
        addSet("傻逼|煞笔|沙比|脑残|弱智|脑瘫|智障|蠢货|废物|去死|死全家|死妈|司马|孤儿|nmsl|cnm|畜生|杂种|贱货|贱人|狗叫|狗东西|滚出|滚粗|滚蛋|给爷爬|疯狗|神经病|丢人现眼|贻笑大方|自取其辱|不知廉耻|厚颜无耻|没脑子|低能|米孝子|孝子|米黑|米卫兵|原批|崩批|绝批|潮批|粥批|库孝子|库黑|鹰角孝子|小丑|贵物|电子宠物|结晶粉|孝死了|赢麻|典中典|典孝急|别急|急了|破防|差不多得了|就这|也就这|一坨|拉完了|拉胯|烂完了|烂透了|稀烂|垃圾游戏|狗都不玩|早该凉了|活该凉|翻车|塌房|暴雷|抄袭狗|缝合怪|换皮垃圾|割韭菜|圈钱垃圾|诈骗游戏|配吗|也配|算什么东西|什么档次|笑掉大牙|丑死了|丑爆了|难看死了|辣眼睛|毁原作|毁角色|侮辱智商|侮辱玩家|喂屎|吃屎|端屎|开盒|人肉|盒武器|网暴|挂人|挂壁|挂狗|引战|对线|对骂|骂战|撕逼|互撕|踩一捧一|拉踩|带节奏|造谣|黑公关|滚出b站|封杀|抵制|恶心死了", BIT_ATTACK)
        addSet("水影|liquidbounce|开纪|纪狗|卖挂|买挂|作弊端|科技端|破解端|内部端|杀戮光环|killaura|自瞄|锁头|连点器|鼠标宏|过反作弊|绕过反作弊|vape|doomsday|炸服|崩服|花雨庭神仙|熊孩子炸服", BIT_MC_CHEAT)
        addSet("震惊|万万没想到|99%的人|99%玩家|全网首发|全网最|删前速看|速看|官方不敢|不敢发|偷偷改|爆料实锤|注意看|这个男人|这个女人|小帅|小美|谁抽谁后悔|千万别|千万不要在我的世界|凌晨3点|凌晨三点|假科普|惊天秘密|官方删除|别再信|真假自辨", BIT_CLICKBAIT)
        addSet("录播|直播回放|切片|搬运|水视频|一口气看完|节奏榜|强度榜|流水|抽卡实况|ai全民制作人", BIT_LOW_EFFORT)
        addSet("动画|手书|角色演示|实机演示|实机|角色曲|主题曲|印象曲|音乐|短片|剪辑|混剪|演奏|翻唱|舞台|二创|同人|钢琴|小提琴|古筝|吉他|二胡|交响|管弦|演唱会|音乐会|无伤|动作美学|工业美学|建筑美学|基建|尘歌壶|风景|延时|巡礼|漫游|演出|微电影|新春会|生日会|群像|三渲二|渲染|手绘|定格|竖屏|转场|卡点|踩点|运镜|一镜到底|小剧场|动态壁纸|ai动画|ai微电影|ai短片|物理模拟|光影|蒙太奇|集锦|高光|mmd|pv|ep|mv|ost|bgm|amv|mad|ue5|blender|c4d|cg|live2d|montage|pvp|mlg", BIT_CRAFT)

        fun addTopic(t: DiscoverTopic, core: String, extra: String) {
            val bit = 1L shl t.ordinal
            core.split('|').filter { it.isNotEmpty() }.forEach { add(it, wb(it), tm = bit, cm = bit) }
            extra.split('|').filter { it.isNotEmpty() }.forEach { add(it, wb(it), tm = bit) }
        }
        addTopic(DiscoverTopic.GENSHIN, "原神|提瓦特|genshin|挪德卡莱", "芙宁娜|雷电将军|纳西妲|胡桃|钟离|枫丹|纳塔|璃月|蒙德|稻妻|须弥|至冬|尘歌壶|派蒙|玛薇卡|阿蕾奇诺|那维莱特|丝柯克|哥伦比娅|空月之歌|霜月之子|执灯人|菈乌玛|菲林斯|奈芙尔|杜林|法尔伽|艾莉丝|桑多涅")
        addTopic(DiscoverTopic.STAR_RAIL, "崩铁|星穹铁道|崩坏星穹铁道|星铁|star rail|翁法罗斯|二相乐园", "开拓者|匹诺康尼|流萤|花火|黄泉|知更鸟|砂金|三月七|丹恒|黑天鹅|遐蝶|白厄|昔涟|飞霄|星期日|大黑塔|卡芙卡|银狼|阮梅|hsr|黄金裔|奥赫玛|阿格莱雅|缇宝|万敌|那刻夏|风堇|赛飞儿|刻律德菈|海瑟音|爻光")
        addTopic(DiscoverTopic.ZZZ, "绝区零|新艾利都|zenless|zzz|卫非地", "绳匠|艾莲|安比|简·|邦布|六分街|星见雅|朱鸢|青衣|凯撒|柏妮思|耀嘉音|伊芙琳|薇薇安|仪玄|澄辉坪|云岿山|妄想天使|橘福福|浮波柚叶|席德|奥菲丝|卢西娅|叶瞬光|千夏")
        addTopic(DiscoverTopic.WUTHERING_WAVES, "鸣潮|黎那汐塔|拉海洛|wuwa|wuthering", "漂泊者|今汐|长离|吟霖|忌炎|守岸人|珂莱塔|椿|菲比|布兰特|赞妮|卡提希娅|坎特蕾拉|弗洛洛|瑝珑|七丘|拉古那|罗伊冰原|星炬学院|洛可可|夏空|露帕|奥古斯塔|尤诺|千咲|仇远|嘉贝莉娜|琳奈|莫宁|爱弥斯")
        addTopic(DiscoverTopic.NTE, "异环|海特洛|海特洛市|neverness|nte", "鉴定师|曳尔沐|薄荷|娜娜莉|法帝娅|早雾|安魂曲|伊波恩|异象猎人|异象管理局|浔|翳|柯林斯")
        addTopic(DiscoverTopic.ENDFIELD, "终末地|明日方舟终末地|明日方舟：终末地|endfield|塔卫二", "佩丽卡|陈千语|伊冯|帝江号|终末地工业|协议回收部门|四号谷地|黎风|余烬|莱万汀|管理员|洁尔佩塔|武陵|武陵城|源石工业")
        addTopic(DiscoverTopic.SILVER_PALACE, "白银之城|silver palace|白银城|希尔瓦尼亚|silvernia|液态白银", "雾宁|海基|阿芙琳|阿尔戈斯|尔戈|厄什栗|灰姑娘|红蔷薇|库拉蒂|雷可司|摩戈|馨西亚二世|汀思黎|格林|梭闪|夜莺酒吧|乌鸦的利爪|女仆协会|液态银马|动机卡")
        addTopic(DiscoverTopic.ARKNIGHTS, "明日方舟|arknights|罗德岛|塞壬唱片", "阿米娅|凯尔希|银灰|能天使|德克萨斯|拉普兰德|维什戴尔|逻各斯|黍|令|整合运动|音律联觉|泰拉")
        addTopic(DiscoverTopic.ANANTA, "无限大|ananta|代号无限大|新启市", "塔菲|里奇|梅卡妮卡|混沌对策局")
        addTopic(DiscoverTopic.VERTICAL_FAN, "竖屏二创|竖屏mmd|竖屏手书|竖屏动画|竖屏混剪|9:16", "竖屏|动态壁纸|手机壁纸|丝滑转场|卡点|小剧场")
        addTopic(DiscoverTopic.AI_SHORTS, "ai小水怪|在这个小镇|在这个小镇上|在这个世界|在这个世界里|扎啤小镇|ai动画短片|ai微电影|ai短片|ai怪谈", "规则怪谈|中式志怪|ai科幻|ai剧场|墨墨小镇|万妖城怪谈|墨滴计划|可灵|即梦|seedance")
        addTopic(DiscoverTopic.MC_SHORTS, "我的世界|minecraft|mc动画|mc建筑|mc短片|mc红石|mc模组", "建筑延时|光影|光追|物理模拟|流体模拟|命令方块|机械动力|落地水|mlg|速通|mine-imator|axiom")
        addTopic(DiscoverTopic.MC_PVP, "mc pvp|mcpvp|我的世界pvp|起床战争|bedwars|空岛战争|skywars|水晶pvp|cpvp|hypixel", "蒙太奇|montage|材质包|连击|combo|重锤|mace|斧盾|决斗")

        fun addW(spec: String, isRisk: Boolean) = spec.split('|').forEach { e ->
            val i = e.indexOf(':'); val w = e.substring(i + 1).toFloat()
            add(e.substring(0, i), risk = if (isRisk) w else 0f, craft = if (isRisk) 0f else w)
        }
        addW("私信:2.2|加群:2.4|加微:2.5|代肝:2.4|代练:2.4|初始号:2.6|自抽号:2.6|内部号:2.6|首充号:2.5|代充:2.5|外挂:2.6|私服:2.5|破解:2.3|修改器:2.4|互关:2.1|必回:1.8|白嫖:1.6|免费领:1.9|一键三连:1.2|求点赞:1.4|震惊:2.1|万万没想到:2.0|删前速看:2.5|速看:1.7|全网首发:1.9|注意看:1.8|这个男人:1.8|这个女人:1.8|小帅:1.6|小美:1.6|塌房:2.3|翻车:2.0|破防:1.9|别急:1.8|急了:1.9|赢麻:2.1|就这:1.7|一坨:1.9|拉完了:1.9|烂完了:2.1|狗都不玩:2.4|对线:2.2|引战:2.3|挂人:2.3|拉踩:2.1|踩一捧一:2.1|节奏榜:1.4|流水:1.3|锐评:1.3|切片:1.1|录播:1.2|搬运:1.1|水视频:1.9|一口气看完:1.5|ai全民制作人:0.9|同人动画:-1.1|手书:-0.95|角色演示:-1.2|动画短片:-1.2|实机演示:-1.1|交响:-1.1|音乐会:-1.1|主题曲:-0.95|原创动画:-1.15|微电影:-1.05|新春会:-1.0|演奏:-0.85|无伤:-0.75|mmd:-0.45|amv:-0.75|ost:-0.85|pv:-0.75|ep:-0.8", true)
        addW("同人动画:1.25|原创动画:1.35|动画短片:1.25|手书:1.1|微电影:1.2|定格动画:1.25|逐帧:1.15|手绘:1.0|交响:1.25|管弦:1.15|音乐会:1.2|原创曲:1.15|印象曲:1.1|角色曲:1.1|主题曲:1.05|角色演示:1.15|实机演示:1.15|新春会:1.2|生日会:1.15|ue5:1.1|blender:1.1|c4d:0.95|live2d:0.9|一镜到底:1.1|电影感:1.0|动作美学:1.1|工业美学:1.05|建筑美学:1.05|尘歌壶:0.95|风景:0.8|延时:0.95|钢琴:0.9|小提琴:0.9|古筝:0.9|吉他:0.8|演奏:0.9|翻唱:0.75|合奏:1.0|混剪:0.8|群像:0.9|踩点:0.75|卡点:0.75|丝滑转场:0.95|转场:0.7|运镜:0.85|小剧场:0.8|无伤:0.95|实机:0.8|巡礼:0.85|三渲二:1.0|4k:0.55|60帧:0.45|amv:0.9|mad:0.9|ost:0.85|ep:0.8|mv:0.75|pv:0.75|mmd:0.65|同人:0.55|二创:0.65|原创:0.8|自制:0.65|ai动画短片:1.05|ai微电影:1.1|ai短片:0.8|ai小水怪:1.0|在这个小镇:0.85|在这个世界:0.75|规则怪谈:0.7|志怪:0.8|mc动画:1.1|建筑延时:1.05|光影:0.75|物理模拟:1.0|落地水:0.8|蒙太奇:0.9|montage:0.9|集锦:0.65|高光:0.65|录屏:-0.95|切片:-0.95|搬运:-0.85|水视频:-1.35|随便剪:-1.0|一口气:-0.75|录播:-1.1|ai全民制作人:-0.45", false)
        build()
    }

    internal fun scan(title: String, tags: List<String> = emptyList()): ScanResult {
        var tf = 0; var gf = 0; var ttm = 0L; var gtm = 0L; var tcm = 0L; var gcm = 0L
        var risk = RISK_BIAS; var craft = 0f; var posHits = 0
        val hits = IntArray(SPECIFIC_COUNT)

        fun run(text: String, isTitle: Boolean) {
            var st = 0; var ex = 0; var exDone = false
            for (i in text.indices) {
                val raw = text[i]
                if (isTitle && !exDone) {
                    if (raw == '!' || raw == '！' || raw == '?' || raw == '？') { if (++ex >= 2) { risk += 0.75f; exDone = true } } else ex = 0
                }
                val c = foldChar(raw)
                while (st != 0 && ac.goto(st, c) < 0) st = ac.fail[st]
                st = ac.goto(st, c).coerceAtLeast(0)
                var cur = if (ac.outHead[st] != -1) st else ac.dictLink[st]
                while (cur != 0) {
                    var o = ac.outHead[cur]
                    while (o != -1) {
                        val f = ac.outFlags[o]
                        if ((f and BIT_WORD_BOUNDARY) == 0 || isWordBoundary(text, i - ac.outLen[o] + 1, i + 1)) {
                            val tm = ac.outTopicMask[o]; val cm = ac.outCoreMask[o]
                            if (isTitle) { tf = tf or f; ttm = ttm or tm; tcm = tcm or cm; risk += ac.outRisk[o] }
                            else { gf = gf or f; gtm = gtm or tm; gcm = gcm or cm; if ((f and (BIT_ATTACK or BIT_SPAM or BIT_MC_CHEAT)) != 0) risk += ac.outRisk[o] * 0.6f }
                            if (tm != 0L) for (t in 0 until SPECIFIC_COUNT) if ((tm and (1L shl t)) != 0L) hits[t]++
                            val cw = ac.outCraft[o]
                            if (cw > 0f) craft += cw * when (posHits++) { 0 -> 1.0f; 1 -> 0.72f; 2 -> 0.50f; else -> 0.30f } else if (cw < 0f) craft += cw
                        }
                        o = ac.outNext[o]
                    }
                    cur = ac.dictLink[cur]
                }
            }
        }
        if (title.isNotEmpty()) run(title, true)
        for (i in tags.indices) if (tags[i].isNotEmpty()) run(tags[i], false)
        return ScanResult(tf or (gf and (BIT_CRAFT or BIT_ATTACK or BIT_SPAM or BIT_MC_CHEAT)), ttm, gtm, tcm, gcm, hits, if (title.isBlank()) 0.5f else sigmoid(risk), sigmoid(craft))
    }

    fun matchesTopic(candidate: RecommendationCandidate, topic: DiscoverTopic): Boolean =
        !topic.isSpecific || (topic == DiscoverTopic.VERTICAL_FAN && candidate.resolvedIsVertical) ||
            ((scan(candidate.title, candidate.tags).let { it.titleTopicMask or it.tagTopicMask }) and (1L shl topic.ordinal)) != 0L

    internal fun topicMatchStrength(res: ScanResult, topic: DiscoverTopic): Float {
        if (!topic.isSpecific) return 0.55f
        val bit = 1L shl topic.ordinal; val hits = res.topicHits[topic.ordinal].coerceAtMost(4)
        val base = when { (res.titleCoreMask and bit) != 0L -> 0.76f; (res.tagCoreMask and bit) != 0L -> 0.60f; hits > 0 -> 0.45f; else -> 0.15f }
        return (base + (hits - 1).coerceAtLeast(0) * 0.08f).coerceIn(0f, 1f)
    }

    fun inferTopic(text: String, tags: List<String> = emptyList(), isVertical: Boolean = false): DiscoverTopic? {
        if (text.isBlank() && tags.isEmpty()) return if (isVertical) DiscoverTopic.VERTICAL_FAN else null
        val res = scan(text, tags); val core = res.titleCoreMask or res.tagCoreMask
        val vOrd = DiscoverTopic.VERTICAL_FAN.ordinal
        for (t in 0 until SPECIFIC_COUNT) if (t != vOrd && (core and (1L shl t)) != 0L) return DiscoverTopic.entries[t]
        var best = -1; var bestCnt = 0
        for (t in 0 until SPECIFIC_COUNT) if (t != vOrd && res.topicHits[t] > bestCnt) { bestCnt = res.topicHits[t]; best = t }
        return when {
            best >= 0 -> DiscoverTopic.entries[best]
            isVertical || ((res.titleTopicMask or res.tagTopicMask) and (1L shl vOrd)) != 0L -> DiscoverTopic.VERTICAL_FAN
            else -> null
        }
    }

    fun evaluate(candidate: RecommendationCandidate, kind: DiscoverSourceKind, nowSec: Long, preScanned: ScanResult? = null): DiscoverVerdict {
        val title = candidate.title.trim()
        if (title.isBlank() || candidate.bvid.isBlank()) return DiscoverVerdict(true, DiscoverDropReason.OFF_TOPIC)
        val official = kind == DiscoverSourceKind.OFFICIAL || candidate.isOfficialAccount
        if (candidate.durationSeconds in 1L..6L) return DiscoverVerdict(true, DiscoverDropReason.SHORT)
        val res = preScanned ?: scan(title, candidate.tags); val f = res.flags
        if (!official && candidate.durationSeconds > 2_700L && (f and BIT_LOW_EFFORT) != 0) return DiscoverVerdict(true, DiscoverDropReason.CONTENT_MISMATCH, res.risk, res.craft)
        val reason = when {
            (f and BIT_ATTACK) != 0 -> DiscoverDropReason.ATTACK
            (f and BIT_MC_CHEAT) != 0 -> DiscoverDropReason.MC_CHEAT
            (f and BIT_SPAM) != 0 -> DiscoverDropReason.SPAM
            !official && !candidate.isFollowed && (f and BIT_CLICKBAIT) != 0 -> DiscoverDropReason.CLICKBAIT
            else -> null
        }
        if (reason != null) return DiscoverVerdict(true, reason, res.risk, res.craft)

        val stat = candidate.stat
        val ageSec = if (candidate.publishedAtEpochSeconds > 0L) nowSec - candidate.publishedAtEpochSeconds else 0L
        if (!official && !candidate.isFollowed && ageSec >= 172_800L && stat.view >= 50_000L) {
            val view = stat.view.toFloat()
            val hasLike = candidate.hasLikeStat || stat.like > 0L
            val hasSave = candidate.hasSaveStat || stat.favorite > 0L || stat.coin > 0L
            val saveRatio = (stat.coin + stat.favorite) / view
            val hollow = when {
                hasLike && stat.view >= 100_000L -> (stat.like / view) < 0.015f && (!hasSave || saveRatio < 0.002f)
                hasLike && hasSave -> (stat.like / view) < 0.008f && saveRatio < 0.0015f
                !hasLike && hasSave -> saveRatio < 0.0012f && (stat.danmaku / view) < 0.0004f
                else -> false
            }
            if (hollow) return DiscoverVerdict(true, DiscoverDropReason.LOW_ENGAGEMENT, res.risk, res.craft)
        }
        val adjRisk = (res.risk + if (!official && candidate.copyright == 2) 0.14f else 0f).coerceIn(0f, 1f)
        return DiscoverVerdict(false, titleRisk = adjRisk, craftScore = res.craft, qualityPenalty = adjRisk * 22f)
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

/** 64-bit 位掩码快拒 + 有序 IntArray 零分配 2-gram 近似标题去重器（支持 Room 跨会话还原）。 */
internal object DiscoverDeduplicator {
    private val noiseRegex = Regex("(4k|8k|2k|1080p|60fps|120fps|60帧|120帧|hdr|杜比视界|杜比|高码率|无损|纯享版?|完整版?|中配|日配|英配|韩配|官方|正片|超清|高清|补帧|重制版?|hd|uhd|同人动画|手书|mmd|amv|mad|pv|ep|mv|ost|bgm|混剪|剪辑|实机演示|角色演示|实机|竖屏)", RegexOption.IGNORE_CASE)
    private val gamePrefixRegex = Regex("^(原神|崩铁|星穹铁道|崩坏星穹铁道|星铁|绝区零|鸣潮|异环|终末地|明日方舟终末地|明日方舟|白银之城|白银城|无限大|我的世界|minecraft|mc)", RegexOption.IGNORE_CASE)
    private val episodeSuffixRegex = Regex("(第[0-9一二三四五六七八九十百]+[期集话回章篇]|ep\\.?\\d+|#\\d+|p\\d+|\\([上中下]\\)|（[上中下]）)$", RegexOption.IGNORE_CASE)
    private val nonWordRegex = Regex("[^\\p{IsHan}a-z0-9]+")

    class TitleSignature(val canonical: String, val bigrams: IntArray, val mask: Long, val creatorId: Long, val seriesKey: String = "")

    fun signature(title: String, creatorId: Long): TitleSignature {
        val stripped = title.lowercase().replace(noiseRegex, " ").replace(nonWordRegex, "")
        val withoutGame = stripped.replace(gamePrefixRegex, "")
        val canonical = if (withoutGame.length >= 4) withoutGame else stripped
        if (canonical.isEmpty()) return TitleSignature("", IntArray(0), 0L, creatorId)
        val (bigrams, mask) = buildBigrams(canonical)
        val stem = canonical.replace(episodeSuffixRegex, "")
        // 仅对明确带期数/分集后缀的系列视频打 seriesKey，避免误伤普通标题
        val seriesKey = if (stem.length >= 4 && stem != canonical) stem else ""
        return TitleSignature(canonical, bigrams, mask, creatorId, seriesKey)
    }

    fun fromCanonical(canonical: String, mask: Long, creatorId: Long): TitleSignature {
        if (canonical.isEmpty()) return TitleSignature("", IntArray(0), 0L, creatorId)
        val (bigrams, computed) = buildBigrams(canonical)
        return TitleSignature(canonical, bigrams, if (mask != 0L) mask else computed, creatorId)
    }

    private fun buildBigrams(canonical: String): Pair<IntArray, Long> {
        val raw = if (canonical.length == 1) intArrayOf(canonical[0].code) else IntArray(canonical.length - 1) { i -> (canonical[i].code shl 16) or canonical[i + 1].code }
        raw.sort()
        var unique = 0; var mask = 0L
        for (i in raw.indices) if (i == 0 || raw[i] != raw[i - 1]) {
            val g = raw[i]; raw[unique++] = g
            mask = mask or (1L shl (((g * 0x9E3779B9.toInt()) ushr 26) and 63))
        }
        return (if (unique == raw.size) raw else raw.copyOf(unique)) to mask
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

    fun isNearDuplicate(a: TitleSignature, b: TitleSignature): Boolean =
        (a.canonical.isNotEmpty() && a.canonical == b.canonical) ||
            ((a.mask and b.mask) != 0L && similarity(a, b) >= if (a.creatorId > 0L && a.creatorId == b.creatorId) 0.48f else 0.66f)
}
