package com.smdaf.app.feature.video

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.di.AppContainer
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.domain.CommentSummary
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.VideoDetail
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
    val comments: List<DiscussionComment> = emptyList(),
    val rawCommentCount: Int = 0,
    val filteredCommentCount: Int = 0,
    val commentsError: String? = null,
    val summaryLoading: Boolean = false,
    val summary: CommentSummary? = null,
    val summaryError: String? = null,
)

class VideoViewModel(
    private val container: AppContainer,
    private val bvid: String,
) : ViewModel() {
    private val mutableState = MutableStateFlow(VideoUiState())
    val state: StateFlow<VideoUiState> = mutableState.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            mutableState.value = VideoUiState(loading = true)
            val detail = runCatching { container.bilibiliApi.videoDetail(bvid) }
                .getOrElse { error ->
                    mutableState.update {
                        it.copy(loading = false, error = error.message ?: "视频加载失败")
                    }
                    return@launch
                }
            mutableState.update { it.copy(detail = detail) }
            runCatching { container.playbackResolver.resolve(detail.bvid, detail.cid) }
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
        if (mutableState.value.commentsVisible) {
            mutableState.update { it.copy(commentsVisible = false) }
            return
        }
        val detail = mutableState.value.detail ?: return
        if (mutableState.value.comments.isNotEmpty()) {
            mutableState.update { it.copy(commentsVisible = true) }
            return
        }
        loadComments(detail)
    }

    fun summarize() {
        val detail = mutableState.value.detail ?: return
        viewModelScope.launch {
            mutableState.update {
                it.copy(summaryLoading = true, summaryError = null)
            }
            runCatching { container.discussions.summarize(detail) }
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
        viewModelScope.launch {
            mutableState.update {
                it.copy(
                    commentsLoading = true,
                    commentsVisible = true,
                    commentsError = null,
                )
            }
            runCatching { container.discussions.loadFiltered(detail) }
                .onSuccess { result ->
                    mutableState.update {
                        it.copy(
                            commentsLoading = false,
                            comments = result.kept,
                            rawCommentCount = result.rawCount,
                            filteredCommentCount = result.dropped.size,
                            commentsError = null,
                        )
                    }
                }
                .onFailure { error ->
                    mutableState.update {
                        it.copy(
                            commentsLoading = false,
                            commentsError = error.message ?: "评论加载失败",
                        )
                    }
                }
        }
    }
}

