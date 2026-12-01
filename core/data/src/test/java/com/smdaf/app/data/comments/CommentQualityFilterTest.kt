package com.smdaf.app.data.comments

import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.FilterReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentQualityFilterTest {
    private val filter = CommentQualityFilter()

    @Test
    fun `keeps concrete criticism and questions`() {
        val result = filter.filter(
            listOf(
                comment(1, "这个版本 36.0 在 Pixel 8 上启动崩溃，回退 35 正常"),
                comment(2, "为什么下载后没有字幕选项？"),
                comment(3, "教程步骤清楚，但第三章的依赖版本已经过期"),
            ),
        )

        assertEquals(3, result.kept.size)
        assertTrue(result.dropped.isEmpty())
    }

    @Test
    fun `drops spam hostility repetition and low information`() {
        val result = filter.filter(
            listOf(
                comment(1, "哈哈哈哈哈哈哈哈"),
                comment(2, "加群领取优惠券，私信我"),
                comment(3, "你就是个傻逼"),
                comment(4, "!!!!!!!!!!!!!!!!"),
                comment(5, "666"),
            ),
        )

        assertTrue(result.kept.isEmpty())
        assertEquals(
            setOf(
                FilterReason.LOW_INFORMATION,
                FilterReason.PROMOTION,
                FilterReason.HOSTILE,
                FilterReason.REPETITION,
            ),
            result.dropped.map { it.reason }.toSet(),
        )
    }

    @Test
    fun `normalizes and removes duplicate text`() {
        val result = filter.filter(
            listOf(
                comment(1, "这个配置在 Android 15 上可用！"),
                comment(2, "这个配置在Android 15上可用"),
                comment(3, "另一个有信息量的评论：第 3 章需要 JDK 21"),
            ),
        )

        assertEquals(2, result.kept.size)
        assertEquals(1, result.dropped.count { it.reason == FilterReason.DUPLICATE })
    }

    @Test
    fun `orders concrete information ahead of empty agreement`() {
        val result = filter.filter(
            listOf(
                comment(1, "确实", likes = 2_000),
                comment(2, "安装后报 Kotlin 版本错误，改为 2.2.21 后恢复", likes = 2),
            ),
        )

        assertEquals("安装后报 Kotlin 版本错误，改为 2.2.21 后恢复", result.kept.first().text)
        assertTrue(result.dropped.any { it.commentId == 1L })
    }

    @Test
    fun `drops empty zero width and emoji only comments`() {
        val result = filter.filter(
            listOf(
                comment(1, ""),
                comment(2, "\u200B\uFEFF"),
                comment(3, "[大笑][笑哭]"),
            ),
        )

        assertTrue(result.kept.isEmpty())
        assertEquals(3, result.dropped.count { it.reason == FilterReason.EMPTY })
    }

    @Test
    fun `keeps legitimate links and concrete experience`() {
        val result = filter.filter(
            listOf(
                comment(1, "我在 Pixel 8 实测 https://example.invalid/docs 可以复现"),
                comment(2, "第 2 章安装命令少了 JDK 21 参数，补上后正常"),
            ),
        )

        assertEquals(2, result.kept.size)
        assertTrue(result.dropped.isEmpty())
    }

    @Test
    fun `summary selection enforces default and hard limits`() {
        val comments = (1L..100L).map { id ->
            comment(id, "第 $id 章按步骤实测，版本不匹配会报错")
        }

        assertEquals(60, filter.selectForSummary(comments).size)
        assertEquals(80, filter.selectForSummary(comments, limit = 100).size)
        assertEquals(1, filter.selectForSummary(comments, limit = 0).size)
    }

    private fun comment(
        id: Long,
        text: String,
        likes: Long = 0,
    ) = DiscussionComment(
        id = id,
        author = "tester",
        text = text,
        likeCount = likes,
        createdAtEpochSeconds = 0,
    )
}

