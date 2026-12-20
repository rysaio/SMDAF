package com.smdaf.app.data.comments

import com.smdaf.app.domain.CommentFilterResult
import com.smdaf.app.domain.CommentSortMode
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.DroppedComment
import com.smdaf.app.domain.FilterReason
import kotlin.math.ln

class CommentQualityFilter {
    fun filter(comments: List<DiscussionComment>, sortMode: CommentSortMode = CommentSortMode.HOT): CommentFilterResult {
        val kept = mutableListOf<DiscussionComment>()
        val dropped = mutableListOf<DroppedComment>()
        val seen = mutableSetOf<String>()

        comments.forEach { comment ->
            val reason = rejectionReason(comment, seen)
            if (reason == null) {
                kept += comment
                if (comment.pictures.isEmpty()) {
                    duplicateKey(comment.text).takeIf { it.isNotEmpty() }?.let { seen += it }
                }
            } else {
                dropped += DroppedComment(comment.id, reason)
            }
        }

        val ordered = when (sortMode) {
            CommentSortMode.HOT -> kept.sortedWith(compareByDescending<DiscussionComment> { it.isTop }.thenByDescending(::informationScore))
            CommentSortMode.LATEST -> kept.sortedWith(compareByDescending<DiscussionComment> { it.isTop }.thenByDescending { it.createdAtEpochSeconds }.thenByDescending { it.id })
        }

        return CommentFilterResult(
            kept = ordered.distinctBy { c ->
                if (c.pictures.isNotEmpty()) "id:${c.id}" else duplicateKey(c.text).ifEmpty { "id:${c.id}" }
            },
            dropped = dropped,
        )
    }

    fun selectForSummary(comments: List<DiscussionComment>, limit: Int = 60): List<DiscussionComment> =
        filter(comments).kept.take(limit.coerceIn(1, 80))

    fun informationScore(comment: DiscussionComment): Double {
        val text = comment.text.trim()
        val lengthSignal = text.codePointCount(0, text.length).coerceAtMost(240) / 24.0
        val concreteSignal = when {
            text.any(Char::isDigit) -> 4.0
            CODE_HINT.containsMatchIn(text) -> 3.0
            text.contains('?') || text.contains('？') || DETAIL_HINT.containsMatchIn(text) -> 2.0
            comment.pictures.isNotEmpty() -> 1.5
            else -> 0.0
        }
        return lengthSignal + concreteSignal + ln(comment.likeCount.coerceAtLeast(0) + 1.0)
    }

    private fun rejectionReason(comment: DiscussionComment, seen: Set<String>): FilterReason? {
        val stripped = comment.text.replace(ZERO_WIDTH, "").replace(EMOJI_CODE, "").trim()
        if (stripped.isNotBlank()) {
            if (PROMOTION.containsMatchIn(stripped) || (URL.containsMatchIn(stripped) && PROMOTION_CONTEXT.containsMatchIn(stripped))) {
                return FilterReason.PROMOTION
            }
            if (HOSTILE.containsMatchIn(stripped)) return FilterReason.HOSTILE
        }
        if (comment.pictures.isNotEmpty()) return null

        val text = stripped.replace(MENTION_PREFIX, "").trim()
        if (text.isBlank()) return FilterReason.EMPTY
        if (REPEATED_RUN.containsMatchIn(text) || REPEATED_PUNCTUATION.containsMatchIn(text) || REPEATED_PHRASE.containsMatchIn(text) || hasLowDiversity(text)) {
            return FilterReason.REPETITION
        }
        val normalized = duplicateKey(text)
        if (normalized.length < 3 || LOW_INFORMATION.matches(text)) return FilterReason.LOW_INFORMATION
        if (normalized in seen) return FilterReason.DUPLICATE
        return null
    }

    private fun hasLowDiversity(text: String): Boolean {
        val compact = text.replace(NON_MEANINGFUL, "")
        return compact.length >= 6 && (compact.toSet().size <= 1 || (compact.length >= 8 && compact.toSet().size <= 2))
    }

    private fun duplicateKey(text: String): String =
        text.lowercase().replace(EMOJI_CODE, "").replace(NON_MEANINGFUL, "").take(96)

    companion object {
        private val ZERO_WIDTH = Regex("[\\u200B-\\u200D\\uFEFF]")
        private val EMOJI_CODE = Regex("\\[[^\\]]{1,32}]")
        private val MENTION_PREFIX = Regex("^(@[\\p{L}\\p{N}_\\-\\u4E00-\\u9FFF]{1,32}\\s*)+")
        private val NON_MEANINGFUL = Regex("[\\p{P}\\p{S}\\s]")
        private val REPEATED_RUN = Regex("(.)\\1{5,}")
        private val REPEATED_PUNCTUATION = Regex("[!?！？。，,\\.·~～]{5,}")
        private val REPEATED_PHRASE = Regex("(.{2,6})\\1{3,}")
        private val URL = Regex("https?://|www\\.", RegexOption.IGNORE_CASE)
        private val CODE_HINT = Regex("```|`[^`]+`|error|exception|报错|日志|版本|参数|配置|安装|download|github", RegexOption.IGNORE_CASE)
        private val DETAIL_HINT = Regex("因为|原因|步骤|结果|测试|实测|区别|对比|注意|坑|版本|时间点|章节|链接|文档|例子|经验")
        private val LOW_INFORMATION = Regex(
            "^(666+|6+66+|哈+|呵+|笑死|笑死我了|支持|打卡|打卡打卡|前排|沙发|第一|占楼|插眼|留名|" +
                "路过|纯路人|来了|来了来了|来了老弟|看看|收藏了|已三连|三连了|每日一刷|" +
                "已阅|好耶|好家伙|绝了|泪目|绷不住了|牛|牛逼|太棒了|太好了|谢谢分享|感谢分享|" +
                "说得对|确实|同意|不明觉厉|第一次|签到|火钳刘明|蹲|蹲一个|mark|顶一下|水一下|水水)[！!。.~～\\s]*$",
            RegexOption.IGNORE_CASE,
        )
        private val PROMOTION = Regex(
            "(加|进|扫).{0,4}(群|微信|vx|v信|qq|电报|tg)|(?:微信|vx|v信|qq|tg)[：:\\s]?[a-z0-9_-]{5,}|" +
                "(代购|代练|返利|刷单|兼职日结|日入过|副业变现|优惠券|领券|低价充值|私信我|主页有|看我主页|" +
                "点我头像|看我简介|置顶动态|免费领|免费送|资料免费|pian子|引流|互粉|互关|回关|求关注|求三连|" +
                "评论区扣[0-9一二三]|点击.{0,6}(链接|购买)|扫码.{0,4}(领|买|加))",
            RegexOption.IGNORE_CASE,
        )
        private val PROMOTION_CONTEXT = Regex("优惠|领取|购买|代购|返利|私信|加群|扫码|推广|课程报名|免费领|兼职|副业")
        private val HOSTILE = Regex(
            "(傻逼|傻b|煞笔|脑残|智障|弱智|低能|蠢货|去死|狗东西|畜生|废物东西|恶心玩意|垃圾玩意|" +
                "一坨答辩|滚吧|闭嘴吧|神经病|脑子有坑|死全家|全家死|滚你妈|你妈死了|妈的|nmsl|cnm)",
            RegexOption.IGNORE_CASE,
        )
    }
}

