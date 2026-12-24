package com.smdaf.app.data.comments

import com.smdaf.app.data.ai.AiCommentSummarizer
import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.domain.CommentFilterResult
import com.smdaf.app.domain.CommentPage
import com.smdaf.app.domain.CommentSortMode
import com.smdaf.app.domain.CommentSubRepliesPage
import com.smdaf.app.domain.CommentSummary
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.VideoDetail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class DiscussionService(
    private val api: BilibiliApi,
    private val filter: CommentQualityFilter,
    private val summarizer: AiCommentSummarizer,
) {
    suspend fun loadFiltered(detail: VideoDetail, pages: Int = 1): CommentFilterResult = withContext(Dispatchers.IO) {
        val comments = buildList {
            repeat(pages.coerceIn(1, 3)) { addAll(api.comments(detail.aid, page = it + 1, pageSize = 20)) }
        }
        filter.filter(comments)
    }

    suspend fun loadCommentsPage(
        detail: VideoDetail,
        sortMode: CommentSortMode = CommentSortMode.HOT,
        nextOffset: String = "",
        page: Int = 1,
        pageSize: Int = 20,
    ): CommentPage = withContext(Dispatchers.IO) {
        val raw = api.commentsPage(detail.aid, detail.bvid, sortMode, nextOffset, page, pageSize)
        val filtered = filter.filter(raw.comments, sortMode)
        raw.copy(comments = filtered.kept, rawCount = raw.comments.size, filteredOutCount = filtered.dropped.size)
    }

    suspend fun loadSubRepliesPage(detail: VideoDetail, rootRpid: Long, page: Int = 1, pageSize: Int = 20): CommentSubRepliesPage =
        api.subRepliesPage(detail.aid, rootRpid, detail.bvid, page, pageSize)

    suspend fun likeComment(detail: VideoDetail, rpid: Long, like: Boolean) =
        api.likeComment(detail.aid, rpid, like, detail.bvid)

    suspend fun hateComment(detail: VideoDetail, rpid: Long, hate: Boolean) =
        api.hateComment(detail.aid, rpid, hate, detail.bvid)

    suspend fun postComment(detail: VideoDetail, message: String, rootRpid: Long = 0L, parentRpid: Long = 0L): DiscussionComment? =
        api.postComment(detail.aid, message, rootRpid, parentRpid, detail.bvid)

    suspend fun summarize(detail: VideoDetail, pages: Int = 2, focus: String = ""): CommentSummary = withContext(Dispatchers.IO) {
        summarizer.summarize(detail.title, filter.selectForSummary(loadFiltered(detail, pages).kept), focus)
    }
}

