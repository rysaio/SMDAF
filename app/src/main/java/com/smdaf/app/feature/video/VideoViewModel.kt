package com.smdaf.app.feature.video

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.di.AppContainer
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.domain.CommentFilterResult
import com.smdaf.app.domain.CommentSummary
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.VideoDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class VideoUiState(
    val loading: Boolean = true,
    val detail: VideoDetail? = null,
    val playback: PlaybackSource? = null,
    val playbackError: String? = null,
    val error: String? = null,
    val commentsVisible: Boolean = false,
    val commentsLoading: Boolean = false,
    val commentsLoaded: Boolean = false,
    val comments: List<DiscussionComment> = emptyList(),
    val rawCommentCount: Int = 0,
    val filteredCommentCount: Int = 0,
    val commentsError: String? = null,
    val summaryLoading: Boolean = false,
    val summary: CommentSummary? = null,
    val summaryError: String? = null,
)

class VideoViewModel(
    private val bvid: String,
    private val loadVideoDetail: suspend (String) -> VideoDetail,
    private val loadPlayback: suspend (VideoDetail) -> PlaybackSource,
    private val loadFilteredComments: suspend (VideoDetail) -> CommentFilterResult,
    private val summarizeDiscussion: suspend (VideoDetail) -> CommentSummary,
) : ViewModel() {
    constructor(container: AppContainer, bvid: String) : this(
        bvid = bvid,
        loadVideoDetail = container.bilibiliApi::videoDetail,
        loadPlayback = { detail ->
            container.playbackResolver.resolve(detail.bvid, detail.cid)
        },
        loadFilteredComments = { detail -> container.discussions.loadFiltered(detail) },
        summarizeDiscussion = { detail -> container.discussions.summarize(detail) },
    )

    private val mutableState = MutableStateFlow(VideoUiState())
    val state: StateFlow<VideoUiState> = mutableState.asStateFlow()
    private var loadJob: Job? = null

    init {
        load()
    }

    fun load() {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            mutableState.value = VideoUiState(loading = true)
            val detail = runCatching { loadVideoDetail(bvid) }
                .getOrElse { error ->
                    mutableState.update {
                        it.copy(loading = false, error = error.message ?: "视频加载失败")
                    }
                    return@launch
                }
            mutableState.update { it.copy(detail = detail) }
            runCatching { loadPlayback(detail) }
                .onSuccess { source ->
                    mutableState.update {
                        it.copy(loading = false, playback = source, playbackError = null)
                    }
                }
                .onFailure { error ->
                    mutableState.update {
                        it.copy(
                            loading = false,
                            playbackError = error.message ?: "当前视频无法播放",
                        )
                    }
                }
        }
    }

    fun toggleComments() {
        if (mutableState.value.commentsLoading) return
        if (mutableState.value.commentsVisible) {
            mutableState.update { it.copy(commentsVisible = false) }
            return
        }
        val detail = mutableState.value.detail ?: return
        if (mutableState.value.commentsLoaded) {
            mutableState.update { it.copy(commentsVisible = true) }
            return
        }
        loadComments(detail)
    }

    fun retryComments() {
        if (mutableState.value.commentsLoading) return
        val detail = mutableState.value.detail ?: return
        loadComments(detail)
    }

    fun summarize() {
        if (mutableState.value.summaryLoading) return
        val detail = mutableState.value.detail ?: return
        mutableState.update {
            it.copy(summaryLoading = true, summaryError = null)
        }
        viewModelScope.launch {
            runCatching { summarizeDiscussion(detail) }
                .onSuccess { summary ->
                    mutableState.update {
                        it.copy(summaryLoading = false, summary = summary, summaryError = null)
                    }
                }
                .onFailure { error ->
                    mutableState.update {
                        it.copy(
                            summaryLoading = false,
                            summaryError = error.message ?: "讨论提炼失败",
                        )
                    }
                }
        }
    }

    private fun loadComments(detail: VideoDetail) {
        mutableState.update {
            it.copy(
                commentsLoading = true,
                commentsVisible = true,
                commentsError = null,
            )
        }
        viewModelScope.launch {
            try {
                val result = loadFilteredComments(detail)
                mutableState.update {
                    it.copy(
                        commentsLoading = false,
                        commentsLoaded = true,
                        comments = result.kept,
                        rawCommentCount = result.rawCount,
                        filteredCommentCount = result.dropped.size,
                        commentsError = null,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        commentsLoading = false,
                        commentsLoaded = false,
                        commentsError = error.message ?: "评论加载失败",
                    )
                }
            }
        }
    }
}

