package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverDropReason
import com.smdaf.app.domain.RecommendationCandidate

internal data class DiscoverVerdict(
    val dropped: Boolean,
    val reason: DiscoverDropReason? = null,
    val craftDelta: Float = 0f,
)

/** 通用质量过滤与软分评估器：基于真实 B 站黑产、引战、标题党与低质特征过滤噪声，放行 7s+ 优质短视频、官号与已关注 UP。 */
internal object DiscoverQualityFilter {
    private val SPAM_TERMS = "私信|加群|加微|微信|qq群|扣扣群|代肝|代练|代打|初始号|自抽号|卖号|成品号|收号|出号|账号交易|找回包赔|破解|私服|外挂|辅助脚本|脚本自动|修改器|无限资源|内购版|代充|折扣充值|低价充值|免费领|兑换码|抽奖|白嫖|引流|互关|必回|互赞|互粉|扣1|夸克网盘|网盘自取|资源下载|无水印加群|兼职|日入|搬砖|刷单|内部号|首充号|一键三连|点个关注|求点赞|求投币|关注转发|评论区参与|联系客服|剪映模板|一键同款|营销号|水影|liquidbounce|开纪|纪狗|卖挂|买挂|作弊端|科技端|破解端|内部端|杀戮光环|killaura|自瞄|锁头|连点器|鼠标宏|过反作弊|绕过反作弊|vape|doomsday|炸服|崩服|熊孩子炸服".split('|')
    private val ATTACK_TERMS = "傻逼|煞笔|沙比|脑残|弱智|脑瘫|智障|蠢货|废物|去死|死全家|死妈|司马|孤儿|nmsl|cnm|畜生|杂种|贱货|贱人|狗叫|狗东西|滚出|滚粗|滚蛋|给爷爬|疯狗|神经病|丢人现眼|贻笑大方|自取其辱|不知廉耻|厚颜无耻|没脑子|低能|米孝子|孝子|米黑|米卫兵|原批|崩批|绝批|潮批|粥批|库孝子|库黑|鹰角孝子|小丑|贵物|电子宠物|结晶粉|孝死了|赢麻|典中典|典孝急|别急|急了|破防|差不多得了|就这|也就这|一坨|拉完了|拉胯|烂完了|烂透了|稀烂|垃圾游戏|狗都不玩|早该凉了|活该凉|翻车|塌房|暴雷|抄袭狗|缝合怪|换皮垃圾|割韭菜|圈钱垃圾|诈骗游戏|配吗|也配|算什么东西|什么档次|笑掉大牙|丑死了|丑爆了|难看死了|辣眼睛|毁原作|毁角色|侮辱智商|侮辱玩家|喂屎|吃屎|端屎|开盒|人肉|盒武器|网暴|挂人|挂壁|挂狗|引战|对线|对骂|骂战|撕逼|互撕|踩一捧一|拉踩|带节奏|造谣|黑公关|滚出b站|封杀|抵制|恶心死了".split('|')
    private val CLICKBAIT_TERMS = "震惊|万万没想到|99%的人|99%玩家|全网首发|全网最|删前速看|速看|官方不敢|不敢发|偷偷改|爆料实锤|注意看|这个男人|这个女人|小帅|小美|谁抽谁后悔|千万别|千万不要在我的世界|凌晨3点|凌晨三点|假科普|惊天秘密|官方删除|别再信|真假自辨".split('|')
    private val LOW_EFFORT_TERMS = "录播|直播回放|录屏|切片|搬运|水视频|随便剪|一口气看完|节奏榜|强度榜|流水|抽卡实况|锐评|ai全民制作人".split('|')
    private val CRAFT_TERMS = "同人动画|原创动画|动画短片|手书|微电影|定格动画|逐帧|手绘|交响|管弦|音乐会|演唱会|原创曲|印象曲|角色曲|主题曲|角色演示|实机演示|实机|新春会|生日会|ue5|blender|c4d|live2d|一镜到底|电影感|动作美学|工业美学|建筑美学|建筑延时|延时|风景|巡礼|漫游|钢琴|小提琴|古筝|吉他|二胡|演奏|翻唱|合奏|混剪|群像|踩点|卡点|转场|运镜|小剧场|无伤|三渲二|渲染|物理模拟|光影|蒙太奇|montage|集锦|高光|mmd|amv|mad|ost|bgm|ep|mv|pv|同人|二创|原创|自制|动画|短片|音乐".split('|')
    private val REPEAT_PUNCTUATION = Regex("[!！?？]{2,}")

    fun evaluate(candidate: RecommendationCandidate, nowSec: Long): DiscoverVerdict {
        val title = candidate.title.trim()
        if (title.isBlank() || candidate.bvid.isBlank()) return DiscoverVerdict(true, DiscoverDropReason.LOW_EFFORT)
        val official = candidate.isOfficialAccount
        if (candidate.durationSeconds in 1L..6L) return DiscoverVerdict(true, DiscoverDropReason.SHORT)

        val lowerTitle = title.lowercase()
        val lowerTags = candidate.tags.map { it.lowercase() }
        fun hit(terms: List<String>, withTags: Boolean) =
            terms.any { containsTerm(lowerTitle, it) } || (withTags && lowerTags.any { tag -> terms.any { containsTerm(tag, it) } })

        val lowEffortHits = countMatches(lowerTitle, lowerTags, LOW_EFFORT_TERMS)
        if (!official && candidate.durationSeconds > 2_700L && lowEffortHits > 0) {
            return DiscoverVerdict(true, DiscoverDropReason.LOW_EFFORT, -0.8f)
        }
        val drop = when {
            hit(ATTACK_TERMS, true) -> DiscoverDropReason.ATTACK
            hit(SPAM_TERMS, true) -> DiscoverDropReason.SPAM
            !official && !candidate.isFollowed && hit(CLICKBAIT_TERMS, false) -> DiscoverDropReason.CLICKBAIT
            else -> null
        }
        if (drop != null) return DiscoverVerdict(true, drop, -1f)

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
            if (hollow) return DiscoverVerdict(true, DiscoverDropReason.LOW_ENGAGEMENT, -0.6f)
        }

        val craftBoost = when (countMatches(lowerTitle, lowerTags, CRAFT_TERMS)) { 0 -> 0f; 1 -> 0.48f; 2 -> 0.72f; else -> 0.88f }
        var delta = craftBoost - (lowEffortHits * 0.45f).coerceAtMost(0.9f)
        if (!official && candidate.copyright == 2) delta -= 0.25f
        if (REPEAT_PUNCTUATION.containsMatchIn(title)) delta -= 0.20f
        return DiscoverVerdict(false, craftDelta = delta.coerceIn(-1f, 1f))
    }

    internal fun containsTerm(haystackLower: String, termLower: String): Boolean {
        if (haystackLower.isEmpty() || termLower.isEmpty()) return false
        val needBoundary = termLower.length <= 4 && termLower.all { it in 'a'..'z' || it in '0'..'9' }
        var from = 0
        while (true) {
            val idx = haystackLower.indexOf(termLower, from)
            if (idx < 0) return false
            if (!needBoundary) return true
            val end = idx + termLower.length
            val beforeOk = idx == 0 || !isAsciiAlnum(haystackLower[idx - 1])
            val afterOk = end >= haystackLower.length || !isAsciiAlnum(haystackLower[end])
            if (beforeOk && afterOk) return true
            from = idx + 1
        }
    }

    private fun countMatches(titleLower: String, tagsLower: List<String>, terms: List<String>): Int {
        var hits = 0
        for (term in terms) if (containsTerm(titleLower, term) || tagsLower.any { containsTerm(it, term) }) if (++hits >= 3) break
        return hits
    }

    private fun isAsciiAlnum(c: Char): Boolean = c in 'a'..'z' || c in '0'..'9'
}

/** 规范标题与 2-gram 集合相似度去重器（支持 Room 跨会话还原）。 */
internal object DiscoverDeduplicator {
    private val NOISE_REGEX = Regex("(4k|8k|2k|1080p|60fps|120fps|60帧|120帧|hdr|杜比视界|杜比|高码率|无损|纯享版?|完整版?|中配|日配|英配|韩配|官方|正片|超清|高清|补帧|重制版?|hd|uhd|同人动画|手书|mmd|amv|mad|pv|ep|mv|ost|bgm|混剪|剪辑|实机演示|角色演示|实机|竖屏)", RegexOption.IGNORE_CASE)
    private val NON_WORD_REGEX = Regex("[^\\p{IsHan}a-z0-9]+")

    data class TitleSignature(val canonical: String, val bigrams: Set<Int>, val creatorId: Long)

    fun signature(title: String, creatorId: Long): TitleSignature =
        fromCanonical(title.lowercase().replace(NOISE_REGEX, " ").replace(NON_WORD_REGEX, ""), creatorId)

    fun fromCanonical(canonical: String, creatorId: Long): TitleSignature = when {
        canonical.isEmpty() -> TitleSignature("", emptySet(), creatorId)
        canonical.length == 1 -> TitleSignature(canonical, setOf(canonical[0].code), creatorId)
        else -> TitleSignature(canonical, HashSet<Int>(canonical.length).apply {
            for (i in 0 until canonical.length - 1) add((canonical[i].code shl 16) or canonical[i + 1].code)
        }, creatorId)
    }

    fun similarity(a: TitleSignature, b: TitleSignature): Float {
        if (a.canonical.isEmpty() || b.canonical.isEmpty()) return 0f
        if (a.canonical == b.canonical) return 1f
        val (small, large) = if (a.bigrams.size <= b.bigrams.size) a.bigrams to b.bigrams else b.bigrams to a.bigrams
        val inter = small.count { it in large }
        if (inter == 0) return 0f
        val jaccard = inter.toFloat() / (a.bigrams.size + b.bigrams.size - inter).toFloat()
        val containment = if (minOf(a.canonical.length, b.canonical.length) >= 6) inter.toFloat() / small.size.toFloat() else 0f
        return maxOf(jaccard, containment * 0.84f)
    }

    fun isNearDuplicate(a: TitleSignature, b: TitleSignature): Boolean =
        (a.canonical.isNotEmpty() && a.canonical == b.canonical) ||
            similarity(a, b) >= if (a.creatorId > 0L && a.creatorId == b.creatorId) 0.48f else 0.66f
}
