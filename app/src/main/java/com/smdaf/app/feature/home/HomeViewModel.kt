package com.smdaf.app.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.di.AppContainer
import com.smdaf.app.domain.SubscriptionVideo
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
    private val container: AppContainer,
) : ViewModel() {
    private val mutableState = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            container.following.state.collect { feed ->
                mutableState.update {
                    it.copy(
                        videos = feed.videos,
                        refreshing = feed.loading,
                        lastRefreshedEpochMillis = feed.lastRefreshedEpochMillis,
                        error = feed.error ?: it.error.takeUnless { current ->
                            current?.contains("关注更新") == true
                        },
                    )
                }
            }
        }
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            mutableState.update {
                it.copy(checkingAccount = it.videos.isEmpty(), error = null)
            }
            val nav = runCatching { container.bilibiliApi.nav() }
                .getOrElse { error ->
                    mutableState.update {
                        it.copy(
                            checkingAccount = false,
                            error = error.message ?: "无法检查登录状态",
                        )
                    }
                    return@launch
                }
            mutableState.update {
                it.copy(
                    checkingAccount = false,
                    loggedIn = nav.isLogin,
                    accountName = nav.uname,
                )
            }
            if (nav.isLogin) {
                container.following.refresh()
            } else {
                container.following.clear()
            }
        }
    }

    fun onLoginCompleted() {
        refresh()
    }

    fun logout() {
        container.clearBilibiliSession()
        mutableState.value = HomeUiState(checkingAccount = false)
    }
}

