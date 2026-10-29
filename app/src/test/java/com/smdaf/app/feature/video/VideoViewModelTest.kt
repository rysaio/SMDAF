package com.smdaf.app.feature.video

import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.domain.CommentFilterResult
import com.smdaf.app.domain.CommentSummary
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.testing.MainDispatcherRule
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VideoViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `opening video loads detail and playback without comments`() = runTest {
        var commentCalls = 0
        val viewModel = viewModel(
            loadComments = {
                commentCalls += 1
                emptyComments()
            },
        )

        advanceUntilIdle()

        assertEquals("BV1TEST", viewModel.state.value.detail?.bvid)
        assertEquals("https://video.invalid/stream.m4s", viewModel.state.value.playback?.videoUrl)
        assertFalse(viewModel.state.value.loading)
        assertEquals(0, commentCalls)
    }

    @Test
    fun `comments load once and expose counts`() = runTest {
        var commentCalls = 0
        val kept = listOf(comment(1))
        val viewModel = viewModel(
            loadComments = {
                commentCalls += 1
                CommentFilterResult(
                    kept = kept,
                    dropped = listOf(
                        com.smdaf.app.domain.DroppedComment(2, com.smdaf.app.domain.FilterReason.PROMOTION),
                    ),
                )
            },
        )
        advanceUntilIdle()

        viewModel.toggleComments()
        advanceUntilIdle()

        assertEquals(1, commentCalls)
        assertTrue(viewModel.state.value.commentsVisible)
        assertTrue(viewModel.state.value.commentsLoaded)
        assertEquals(kept, viewModel.state.value.comments)
        assertEquals(2, viewModel.state.value.rawCommentCount)
        assertEquals(1, viewModel.state.value.filteredCommentCount)
    }

    @Test
    fun `empty comments stay loaded after collapse and reopen`() = runTest {
        var commentCalls = 0
        val viewModel = viewModel(
            loadComments = {
                commentCalls += 1
                emptyComments()
            },
        )
        advanceUntilIdle()

        viewModel.toggleComments()
        advanceUntilIdle()
        viewModel.toggleComments()
        viewModel.toggleComments()
        advanceUntilIdle()

        assertEquals(1, commentCalls)
        assertTrue(viewModel.state.value.commentsVisible)
        assertTrue(viewModel.state.value.commentsLoaded)
        assertTrue(viewModel.state.value.comments.isEmpty())
    }

    @Test
    fun `clicking while comments load keeps one request and visible state`() = runTest {
        var commentCalls = 0
        val request = CompletableDeferred<CommentFilterResult>()
        val viewModel = viewModel(
            loadComments = {
                commentCalls += 1
                request.await()
            },
        )
        advanceUntilIdle()

        viewModel.toggleComments()
        viewModel.toggleComments()
        runCurrent()

        assertEquals(1, commentCalls)
        assertTrue(viewModel.state.value.commentsVisible)
        assertTrue(viewModel.state.value.commentsLoading)

        request.complete(emptyComments())
        advanceUntilIdle()
        assertFalse(viewModel.state.value.commentsLoading)
        assertTrue(viewModel.state.value.commentsLoaded)
    }

    @Test
    fun `failed comments remain retryable`() = runTest {
        var commentCalls = 0
        val viewModel = viewModel(
            loadComments = {
                commentCalls += 1
                if (commentCalls == 1) throw IOException("评论服务不可用")
                emptyComments()
            },
        )
        advanceUntilIdle()

        viewModel.toggleComments()
        advanceUntilIdle()

        assertEquals(1, commentCalls)
        assertEquals("评论服务不可用", viewModel.state.value.commentsError)
        assertFalse(viewModel.state.value.commentsLoaded)

        viewModel.retryComments()
        advanceUntilIdle()

        assertEquals(2, commentCalls)
        assertNull(viewModel.state.value.commentsError)
        assertTrue(viewModel.state.value.commentsLoaded)
    }

    @Test
    fun `detail failure stops playback and comments`() = runTest {
        var playbackCalls = 0
        var commentCalls = 0
        val viewModel = viewModel(
            loadDetail = { throw IOException("视频详情不可用") },
            loadPlayback = {
                playbackCalls += 1
                SOURCE
            },
            loadComments = {
                commentCalls += 1
                emptyComments()
            },
        )

        advanceUntilIdle()

        assertEquals("视频详情不可用", viewModel.state.value.error)
        assertFalse(viewModel.state.value.loading)
        assertNull(viewModel.state.value.detail)
        assertEquals(0, playbackCalls)
        assertEquals(0, commentCalls)
    }

    @Test
    fun `playback failure keeps detail and skips comments`() = runTest {
        var commentCalls = 0
        val viewModel = viewModel(
            loadPlayback = { throw IOException("播放源不可用") },
            loadComments = {
                commentCalls += 1
                emptyComments()
            },
        )

        advanceUntilIdle()

        assertEquals(DETAIL, viewModel.state.value.detail)
        assertEquals("播放源不可用", viewModel.state.value.playbackError)
        assertNull(viewModel.state.value.error)
        assertEquals(0, commentCalls)
    }

    @Test
    fun `duplicate summarize keeps one request`() = runTest {
        val request = CompletableDeferred<CommentSummary>()
        var summaryCalls = 0
        val viewModel = viewModel(
            loadComments = { emptyComments() },
            summarize = {
                summaryCalls += 1
                request.await()
            },
        )
        advanceUntilIdle()

        viewModel.summarize()
        viewModel.summarize()
        runCurrent()

        assertEquals(1, summaryCalls)
        assertTrue(viewModel.state.value.summaryLoading)

        request.complete(CommentSummary("摘要", 1, "fake"))
        advanceUntilIdle()

        assertEquals(1, summaryCalls)
        assertFalse(viewModel.state.value.summaryLoading)
        assertNull(viewModel.state.value.summaryError)
    }

    @Test
    fun `retry while video is loading keeps one request`() = runTest {
        val request = CompletableDeferred<VideoDetail>()
        var detailCalls = 0
        val viewModel = viewModel(
            loadDetail = {
                detailCalls += 1
                request.await()
            },
            loadComments = { emptyComments() },
        )
        runCurrent()

        viewModel.load()
        runCurrent()

        assertEquals(1, detailCalls)

        request.complete(DETAIL)
        advanceUntilIdle()

        assertEquals(DETAIL, viewModel.state.value.detail)
        assertFalse(viewModel.state.value.loading)
    }

    private fun viewModel(
        loadDetail: suspend (String) -> VideoDetail = { DETAIL },
        loadPlayback: suspend (VideoDetail) -> PlaybackSource = { SOURCE },
        loadComments: suspend (VideoDetail) -> CommentFilterResult,
        summarize: suspend (VideoDetail) -> CommentSummary = {
            CommentSummary("摘要", 1, "fake")
        },
    ) = VideoViewModel(
        bvid = DETAIL.bvid,
        loadVideoDetail = loadDetail,
        loadPlayback = loadPlayback,
        loadFilteredComments = loadComments,
        summarizeDiscussion = summarize,
    )

    private fun emptyComments() = CommentFilterResult(emptyList(), emptyList())

    private fun comment(id: Long) = DiscussionComment(
        id = id,
        author = "用户",
        text = "包含具体问题的评论",
        likeCount = 1,
        createdAtEpochSeconds = 0,
    )

    private companion object {
        val DETAIL = VideoDetail(
            bvid = "BV1TEST",
            aid = 1,
            cid = 2,
            title = "测试视频",
            description = "",
            creatorName = "作者",
            creatorId = 3,
            creatorAvatar = "",
            publishedAtEpochSeconds = 0,
            durationSeconds = 60,
            coverUrl = "",
        )

        val SOURCE = PlaybackSource(
            videoUrl = "https://video.invalid/stream.m4s",
            audioUrl = null,
            fallbackVideoUrls = emptyList(),
            qualityLabel = "720p",
            headers = emptyMap(),
        )
    }
}
