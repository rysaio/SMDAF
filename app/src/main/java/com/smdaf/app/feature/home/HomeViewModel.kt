package com.smdaf.app.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.data.feed.FollowingState
import com.smdaf.app.di.AppContainer
import com.smdaf.app.domain.SubscriptionVideo
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val checkingAccount: Boolean = true,
    val loggedIn: Boolean = false,
    val accountName: String = "",
    val videos: List<SubscriptionVideo> = emptyList(),
    val refreshing: Boolean = false,
    val lastRefreshedEpochMillis: Long? = null,
    val error: String? = null,
)

class HomeViewModel(
    private val readAccount: suspend () -> NavData,
    private val followingState: StateFlow<FollowingState>,
    private val refreshFollowing: suspend () -> Unit,
    private val clearFollowing: () -> Unit,
    private val sessionCleared: Flow<Unit>,
) : ViewModel() {
    constructor(container: AppContainer) : this(
        readAccount = container.bilibiliApi::nav,
        followingState = container.following.state,
        refreshFollowing = { container.following.refresh() },
        clearFollowing = container.following::clear,
        sessionCleared = container.sessionCleared,
    )

    private val mutableState = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = mutableState.asStateFlow()
    private var refreshGeneration = 0L
    private var refreshJob: Job? = null

    init {
        viewModelScope.launch {
            followingState.collect { feed ->
                applyFeed(feed)
            }
        }
        viewModelScope.launch {
            sessionCleared.collect {
                refreshGeneration += 1
                refreshJob?.cancel()
                refreshJob = null
                mutableState.value = HomeUiState(checkingAccount = false)
            }
        }
        refresh()
    }

    fun refresh() {
        if (refreshJob?.isActive == true) return
        val generation = ++refreshGeneration
        refreshJob = viewModelScope.launch {
            mutableState.update {
                it.copy(checkingAccount = it.videos.isEmpty(), error = null)
            }
            val nav = runCatching { readAccount() }
                .getOrElse { error ->
                    if (generation != refreshGeneration) return@launch
                    mutableState.update {
                        it.copy(
                            checkingAccount = false,
                            error = error.message ?: "无法检查登录状态",
                        )
                    }
                    return@launch
                }
            if (generation != refreshGeneration) return@launch
            mutableState.update {
                it.copy(
                    checkingAccount = false,
                    loggedIn = nav.isLogin,
                    accountName = nav.uname,
                )
            }
            if (nav.isLogin) {
                applyFeed(followingState.value)
                refreshFollowing()
            } else {
                clearFollowing()
            }
        }
    }

    fun onLoginCompleted() {
        refresh()
    }

    private fun applyFeed(feed: FollowingState) {
        mutableState.update {
            if (it.loggedIn) {
                it.copy(
                    videos = feed.videos,
                    refreshing = feed.loading,
                    lastRefreshedEpochMillis = feed.lastRefreshedEpochMillis,
                    error = feed.error ?: it.error.takeUnless { current ->
                        current?.contains("关注更新") == true
                    },
                )
            } else {
                it.copy(videos = emptyList(), refreshing = false)
            }
        }
    }
}

