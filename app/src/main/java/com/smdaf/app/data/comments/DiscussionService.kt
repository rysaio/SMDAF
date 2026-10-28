package com.smdaf.app.data.comments

import com.smdaf.app.data.ai.AiCommentSummarizer
import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.domain.CommentFilterResult
import com.smdaf.app.domain.CommentSummary
import com.smdaf.app.domain.VideoDetail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class DiscussionService(
    private val api: BilibiliApi,
    private val filter: CommentQualityFilter,
    private val summarizer: AiCommentSummarizer,
) {
    suspend fun loadFiltered(
        detail: VideoDetail,
        pages: Int = 1,
    ): CommentFilterResult = withContext(Dispatchers.IO) {
        val comments = buildList {
            repeat(pages.coerceIn(1, 3)) { index ->
                addAll(api.comments(detail.aid, page = index + 1, pageSize = 20))
            }
        }
        filter.filter(comments)
    }

    suspend fun summarize(
        detail: VideoDetail,
        pages: Int = 2,
        focus: String = "",
    ): CommentSummary = withContext(Dispatchers.IO) {
        val result = loadFiltered(detail, pages)
        summarizer.summarize(
            videoTitle = detail.title,
            comments = filter.selectForSummary(result.kept),
            focus = focus,
        )
    }
}

