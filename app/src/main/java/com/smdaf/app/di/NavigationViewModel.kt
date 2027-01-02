package com.smdaf.app.di

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.feature.video.shouldReplaceVideoRouteOnQueueTransition
import com.smdaf.app.navigation.AppNavigator
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.navigation.VideoTransitionSeed
import kotlinx.coroutines.launch

internal class NavigationViewModel(
    savedState: SavedStateHandle,
    private val container: AppContainer,
) : ViewModel() {
    val navigator = AppNavigator(savedState.get<Bundle>("navigation")?.getString("routes"))

    init {
        savedState.setSavedStateProvider("navigation") {
            Bundle().apply { putString("routes", navigator.saveStack()) }
        }
        viewModelScope.launch {
            navigator.routes.collect(container::updatePlaybackRoutes)
        }
        viewModelScope.launch {
            container.playbackAdvances.collect { advance ->
                val currentVideo = navigator.current as? AppRoute.Video ?: return@collect
                val currentKey = currentVideo.downloadKey?.takeIf { it.isNotBlank() } ?: currentVideo.bvid
                if (advance.expectedCurrentBvid != null &&
                    currentKey != advance.expectedCurrentBvid &&
                    currentVideo.bvid != advance.expectedCurrentBvid
                ) {
                    return@collect
                }
                if (!shouldReplaceVideoRouteOnQueueTransition(
                        currentRoute = currentVideo,
                        pinnedMiniBvid = container.activePlayback.pinnedMiniBvid.value,
                        nextBvid = advance.item.bvid,
                        nextDownloadKey = advance.item.downloadKey,
                    )
                ) {
                    return@collect
                }
                // 快速连点系统下一集时丢弃已被更晚切集覆盖的过时路由事件，避免切入中间集误清播放器
                val activeKey = container.activePlayback.snapshot.value.activeMediaKey
                if (advance.expectedCurrentBvid == null && activeKey.isNotBlank() && activeKey != advance.item.itemKey) {
                    return@collect
                }
                navigator.replaceTopVideo(
                    bvid = advance.item.bvid,
                    coverUrl = advance.item.coverUrl,
                    autoPlay = advance.autoPlay,
                    transitionSeed = VideoTransitionSeed(
                        title = advance.item.title,
                        creatorName = advance.item.creatorName,
                        creatorId = advance.item.creatorId,
                        publishedAtEpochSeconds = advance.item.publishedAtEpochSeconds,
                        skipExpandAnimation = true,
                    ),
                    downloadKey = advance.item.downloadKey,
                )
            }
        }
    }

    override fun onCleared() {
        container.playbackRoute = null
    }
}
