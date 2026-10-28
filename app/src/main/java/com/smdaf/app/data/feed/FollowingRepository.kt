package com.smdaf.app.data.feed

import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.domain.SubscriptionVideo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant

data class FollowingState(
    val videos: List<SubscriptionVideo> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val hasMore: Boolean = false,
    val nextOffset: String = "",
    val lastRefreshedEpochMillis: Long? = null,
)

class FollowingRepository(private val api: BilibiliApi) {
    private val mutableState = MutableStateFlow(FollowingState())
    val state: StateFlow<FollowingState> = mutableState.asStateFlow()

    suspend fun refresh(page: Int = 1) {
        mutableState.value = mutableState.value.copy(loading = true, error = null)
        runCatching { api.followingFeed(page) }
            .onSuccess { result ->
                mutableState.value = FollowingState(
                    videos = result.videos,
                    loading = false,
                    hasMore = result.hasMore,
                    nextOffset = result.nextOffset,
                    lastRefreshedEpochMillis = Instant.now().toEpochMilli(),
                )
            }
            .onFailure { error ->
                mutableState.value = mutableState.value.copy(
                    loading = false,
                    error = error.message ?: "关注更新加载失败",
                )
            }
    }

    fun clear() {
        mutableState.value = FollowingState()
    }
}

