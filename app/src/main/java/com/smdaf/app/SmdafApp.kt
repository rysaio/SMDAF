package com.smdaf.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.smdaf.app.di.AppContainer
import com.smdaf.app.di.SimpleViewModelFactory
import com.smdaf.app.feature.home.HomeViewModel
import com.smdaf.app.feature.search.SearchViewModel
import com.smdaf.app.feature.settings.SettingsViewModel
import com.smdaf.app.feature.video.VideoViewModel
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.feature.home.FollowingScreen
import com.smdaf.app.feature.login.LoginScreen
import com.smdaf.app.feature.search.SearchScreen
import com.smdaf.app.feature.settings.SettingsScreen
import com.smdaf.app.feature.video.VideoScreen

@Composable
fun SmdafApp(container: AppContainer) {
    val routes by container.navigator.routes.collectAsStateWithLifecycle()
    val current = routes.last()
    val homeViewModel: HomeViewModel = viewModel(
        key = "home",
        factory = remember(container) { SimpleViewModelFactory { HomeViewModel(container) } },
    )
    val searchViewModel: SearchViewModel = viewModel(
        key = "search",
        factory = remember(container) { SimpleViewModelFactory { SearchViewModel(container) } },
    )
    val settingsViewModel: SettingsViewModel = viewModel(
        key = "settings",
        factory = remember(container) { SimpleViewModelFactory { SettingsViewModel(container) } },
    )

    BackHandler(enabled = routes.size > 1) {
        container.navigator.back()
    }

    LaunchedEffect(current) {
        if (current == AppRoute.Settings) settingsViewModel.refreshAccount()
    }

    when (current) {
        is AppRoute.Video -> {
            val videoViewModel: VideoViewModel = viewModel(
                key = "video-${current.bvid}",
                factory = remember(container, current.bvid) {
                    SimpleViewModelFactory { VideoViewModel(container, current.bvid) }
                },
            )
            VideoScreen(
                viewModel = videoViewModel,
                onBack = { container.navigator.back() },
                onOpenSettings = { container.navigator.push(AppRoute.Settings) },
            )
        }
        AppRoute.Login -> LoginScreen(
            onClose = { container.navigator.back() },
            onLoggedIn = {
                container.finishLogin()
                homeViewModel.onLoginCompleted()
                container.navigator.back()
            },
        )
        AppRoute.Settings -> SettingsScreen(
            viewModel = settingsViewModel,
            onBack = {
                if (!container.navigator.back()) {
                    container.navigator.selectRoot(AppRoute.Following)
                }
            },
            onLogin = container.navigator::openLogin,
        )
        AppRoute.Following, AppRoute.Search -> RootContent(
            selected = current,
            container = container,
            homeViewModel = homeViewModel,
            searchViewModel = searchViewModel,
            settingsViewModel = settingsViewModel,
        )
    }
}

@Composable
private fun RootContent(
    selected: AppRoute,
    container: AppContainer,
    homeViewModel: HomeViewModel,
    searchViewModel: SearchViewModel,
    settingsViewModel: SettingsViewModel,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selected == AppRoute.Following,
                    onClick = { container.navigator.selectRoot(AppRoute.Following) },
                    icon = { Icon(Icons.Default.Home, contentDescription = null) },
                    label = { Text("关注") },
                )
                NavigationBarItem(
                    selected = selected == AppRoute.Search,
                    onClick = { container.navigator.selectRoot(AppRoute.Search) },
                    icon = { Icon(Icons.Default.Search, contentDescription = null) },
                    label = { Text("搜索") },
                )
            }
        },
    ) { padding ->
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            color = MaterialTheme.colorScheme.background,
        ) {
            if (selected == AppRoute.Following) {
                FollowingScreen(
                    viewModel = homeViewModel,
                    contentPadding = PaddingValues(0.dp),
                    onOpenVideo = container.navigator::openVideo,
                    onLogin = container.navigator::openLogin,
                    onSettings = {
                        settingsViewModel.refreshAccount()
                        container.navigator.push(AppRoute.Settings)
                    },
                )
            } else {
                SearchScreen(
                    viewModel = searchViewModel,
                    contentPadding = PaddingValues(0.dp),
                    onOpenVideo = container.navigator::openVideo,
                    onSettings = {
                        settingsViewModel.refreshAccount()
                        container.navigator.push(AppRoute.Settings)
                    },
                )
            }
        }
    }
}

