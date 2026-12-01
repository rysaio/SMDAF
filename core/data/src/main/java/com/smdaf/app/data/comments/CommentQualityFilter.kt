package com.smdaf.app.data.comments

import com.smdaf.app.domain.CommentFilterResult
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.DroppedComment
import com.smdaf.app.domain.FilterReason
import kotlin.math.ln

class CommentQualityFilter {
    fun filter(comments: List<DiscussionComment>): CommentFilterResult {
        val kept = mutableListOf<DiscussionComment>()
        val dropped = mutableListOf<DroppedComment>()
        val seen = mutableSetOf<String>()

        comments.forEach { comment ->
            val reason = rejectionReason(comment, seen)
            if (reason == null) {
                kept += comment
                seen += duplicateKey(comment.text)
            } else {
                dropped += DroppedComment(comment.id, reason)
            }
        }

        return CommentFilterResult(
            kept = kept
                .sortedByDescending(::informationScore)
                .distinctBy { duplicateKey(it.text) },
            dropped = dropped,
        )
    }

    fun selectForSummary(
        comments: List<DiscussionComment>,
        limit: Int = 60,
    ): List<DiscussionComment> =
        filter(comments).kept.take(limit.coerceIn(1, 80))

    fun informationScore(comment: DiscussionComment): Double {
        val text = comment.text.trim()
        val characterCount = text.codePointCount(0, text.length)
        val lengthSignal = characterCount.coerceAtMost(240) / 24.0
        val concreteSignal = when {
            text.any(Char::isDigit) -> 4.0
            CODE_HINT.containsMatchIn(text) -> 3.0
            text.contains('?') || text.contains('？') -> 2.0
            DETAIL_HINT.containsMatchIn(text) -> 2.0
            else -> 0.0
        }
        val agreementSignal = ln(comment.likeCount.coerceAtLeast(0) + 1.0)
        return lengthSignal + concreteSignal + agreementSignal
    }

    private fun rejectionReason(
        comment: DiscussionComment,
        seen: Set<String>,
    ): FilterReason? {
        val text = comment.text
            .replace(ZERO_WIDTH, "")
            .replace(EMOJI_CODE, "")
            .trim()
        if (text.isBlank()) return FilterReason.EMPTY

        if (REPEATED_RUN.containsMatchIn(text) || REPEATED_PUNCTUATION.containsMatchIn(text)) {
            return FilterReason.REPETITION
        }
        val normalized = duplicateKey(text)
        if (normalized.isEmpty() || normalized.length < 3) {
            return FilterReason.LOW_INFORMATION
        }
        if (LOW_INFORMATION.matches(text)) {
            return FilterReason.LOW_INFORMATION
        }
        if (PROMOTION.containsMatchIn(text) || URL.matches(text) && PROMOTION_CONTEXT.containsMatchIn(text)) {
            return FilterReason.PROMOTION
        }
        if (HOSTILE.containsMatchIn(text)) {
            return FilterReason.HOSTILE
        }
        if (normalized in seen) {
            return FilterReason.DUPLICATE
        }
        return null
    }

    private fun duplicateKey(text: String): String =
        text
            .lowercase()
            .replace(EMOJI_CODE, "")
            .replace(NON_MEANINGFUL, "")
            .take(96)

    companion object {
        private val ZERO_WIDTH = Regex("[\\u200B-\\u200D\\uFEFF]")
        private val EMOJI_CODE = Regex("\\[[^\\]\\s]{1,12}]")
        private val NON_MEANINGFUL = Regex("[\\p{P}\\p{S}\\s]")
        private val REPEATED_RUN = Regex("(.)\\1{7,}")
        private val REPEATED_PUNCTUATION = Regex("[!?！？。，,]{6,}")
        private val URL = Regex("https?://|www\\.", RegexOption.IGNORE_CASE)
        private val CODE_HINT = Regex(
            "```|`[^`]+`|error|exception|报错|日志|版本|参数|配置|安装|download|github",
            RegexOption.IGNORE_CASE,
        )
        private val DETAIL_HINT = Regex(
            "因为|原因|步骤|结果|测试|实测|区别|对比|注意|坑|版本|时间点|章节|链接|文档|例子|经验",
        )
        private val LOW_INFORMATION = Regex(
            "^(666+|6+66+|哈+|呵+|笑死|笑死我了|支持|打卡|前排|沙发|路过|来了|看看|收藏了|" +
                "已阅|好耶|牛|牛逼|太棒了|太好了|谢谢分享|感谢分享|说得对|确实|同意|不明觉厉|" +
                "第一次|签到|火钳刘明)[！!。.~～\\s]*$",
            RegexOption.IGNORE_CASE,
        )
        private val PROMOTION = Regex(
            "(加|进|扫).{0,4}(群|微信|vx|v信)|微信.{0,8}[a-z0-9_-]{5,}|" +
                "(代购|代练|返利|刷单|兼职日结|优惠券|领券|低价充值|私信我|主页有|pian子|引流|" +
                "点击.{0,6}(链接|购买)|扫码.{0,4}(领|买|加))",
            RegexOption.IGNORE_CASE,
        )
        private val PROMOTION_CONTEXT = Regex(
            "优惠|领取|购买|代购|返利|私信|加群|扫码|推广|课程报名",
        )
        private val HOSTILE = Regex(
            "(傻逼|傻b|煞笔|脑残|智障|弱智|去死|狗东西|畜生|废物东西|恶心玩意|" +
                "nmsl|cnm|你妈死了|全家死|滚你妈)",
            RegexOption.IGNORE_CASE,
        )
    }
}

