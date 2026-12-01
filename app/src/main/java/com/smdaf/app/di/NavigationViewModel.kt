package com.smdaf.app.di

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.navigation.AppNavigator
import com.smdaf.app.navigation.AppRoute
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
            navigator.routes.collect { routes -> container.playbackRoute = routes.last() }
        }
        viewModelScope.launch {
            container.playbackAdvances.collect { advance ->
                if ((navigator.current as? AppRoute.Video)?.bvid == advance.endedBvid) {
                    navigator.replaceTopVideo(advance.item.bvid, advance.item.coverUrl, advance.autoPlay)
                }
            }
        }
    }

    override fun onCleared() {
        container.playbackRoute = null
    }
}
