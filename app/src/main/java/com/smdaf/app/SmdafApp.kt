package com.smdaf.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.di.AppContainer
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.feature.author.AuthorEntry
import com.smdaf.app.feature.home.HomeEntry
import com.smdaf.app.feature.home.HomeViewModel
import com.smdaf.app.feature.home.rememberHomeViewModel
import com.smdaf.app.feature.library.LibraryEntry
import com.smdaf.app.feature.library.LibraryViewModel
import com.smdaf.app.feature.library.rememberLibraryViewModel
import com.smdaf.app.feature.login.LoginEntry
import com.smdaf.app.feature.search.RecommendLabEntry
import com.smdaf.app.feature.search.SearchEntry
import com.smdaf.app.feature.search.SearchResultsEntry
import com.smdaf.app.feature.search.SearchViewModel
import com.smdaf.app.feature.search.rememberRecommendLabViewModel
import com.smdaf.app.feature.search.rememberSearchViewModel
import com.smdaf.app.feature.settings.SettingsEntry
import com.smdaf.app.feature.settings.SettingsViewModel
import com.smdaf.app.feature.settings.rememberSettingsViewModel
import com.smdaf.app.feature.video.VideoEntry
import com.smdaf.app.feature.video.player.FloatingMiniPlayerOverlay
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.navigation.VideoTransitionSeed
import com.smdaf.app.ui.components.FeedChromeState
import com.smdaf.app.ui.components.LocalIsTopRoute
import com.smdaf.app.ui.components.LocalLibraryStore
import com.smdaf.app.ui.components.LocalPrepareVideoTransition
import com.smdaf.app.ui.components.LocalPrepareVideoTransitionSeed
import com.smdaf.app.ui.components.ROOT_BOTTOM_BAR_HEIGHT
import com.smdaf.app.ui.components.RootBottomBar
import com.smdaf.app.ui.components.SmdafNavHost
import com.smdaf.app.ui.designsystem.LocalFeedHazeState
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.LocalTopBarHazeState
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

private val ROOT_TABS: List<AppRoute> = listOf(
    AppRoute.Following,
    AppRoute.Search,
    AppRoute.Library,
)

@Composable
fun SmdafApp(container: AppContainer) {
    val routes by container.navigator.routes.collectAsStateWithLifecycle()
    val current = routes.last()
    val homeViewModel = rememberHomeViewModel(container)
    val searchViewModel = rememberSearchViewModel(container)
    val recommendLabViewModel = rememberRecommendLabViewModel(container)
    val libraryViewModel = rememberLibraryViewModel(container)
    val settingsViewModel = rememberSettingsViewModel(container)
    val settingsState by settingsViewModel.state.collectAsStateWithLifecycle()
    // 托管于 SmdafNavHost 之上，避免路由切换时重建 HazeState 或重置上下栏折叠态
    val rootHazeState = rememberHazeState()
    val topBarHazeState = rememberHazeState()
    val feedChromeState = remember { FeedChromeState() }
    var videoClosing by remember { mutableStateOf(false) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(container.activePlayback, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> container.activePlayback.background()
                Lifecycle.Event.ON_START -> container.activePlayback.foreground()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    // 离开视频页时：未开启 MiniPlayer 直接停止清理；已开启 MiniPlayer 仅在登录/设置页暂停，其余页由悬浮小窗无缝承接
    LaunchedEffect(current, settingsState.settings.miniPlayerOnExit) {
        videoClosing = false
        if (current == AppRoute.Settings) settingsViewModel.refreshAccount()
        if (current !is AppRoute.Video) {
            if (!settingsState.settings.miniPlayerOnExit) {
                container.activePlayback.stopAndClear()
            } else if (current == AppRoute.Login || current == AppRoute.Settings) {
                container.activePlayback.pauseForCover()
            }
        }
    }

    val openPlaylistWithAutoPlay: (PlaybackPlaylist, Int, Boolean) -> Unit = { playlist, startIndex, autoPlay ->
        val picked = container.playbackQueue.startPlaylist(playlist, startIndex = startIndex)
        if (picked != null) {
            if (container.navigator.current is AppRoute.Video) {
                container.navigator.replaceTopVideo(picked.bvid, picked.coverUrl, autoPlay = autoPlay)
            } else {
                container.navigator.openVideo(picked.bvid, picked.coverUrl, autoPlay = autoPlay)
            }
        }
    }
    val openPlaylist: (PlaybackPlaylist, Int) -> Unit = { playlist, startIndex ->
        openPlaylistWithAutoPlay(playlist, startIndex, false)
    }

    val isVideoCoveringRoot = current is AppRoute.Video && !videoClosing
    val showFloatingMiniPlayer = settingsState.settings.miniPlayerOnExit &&
        current !is AppRoute.Video &&
        current != AppRoute.Login &&
        current != AppRoute.Settings

    CompositionLocalProvider(
        LocalPrepareVideoTransition provides container.navigator::prepareVideoTransition,
        LocalPrepareVideoTransitionSeed provides container.navigator::prepareVideoTransition,
        LocalLibraryStore provides container.library,
        LocalFeedHazeState provides rootHazeState,
        LocalTopBarHazeState provides topBarHazeState,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            SmdafNavHost(
                backStack = routes,
                entryKey = ::routeAnimationKey,
                onPop = { container.navigator.back() },
                transparentContainer = { route -> route is AppRoute.Video },
                isOverlayRoute = { route -> route is AppRoute.Video },
                modifier = Modifier.fillMaxSize(),
            ) { route ->
                when (route) {
                    is AppRoute.Video -> {
                        val openAutoPlay = remember(route.bvid) {
                            route.autoPlay || settingsState.settings.autoPlayOnOpen
                        }
                        val underlyingRoute = routes.dropLast(1).lastOrNull()
                        val bottomBarRestoredVisible = underlyingRoute in ROOT_TABS && feedChromeState.bottomBarVisible
                        VideoEntry(
                            container = container,
                            bvid = route.bvid,
                            blockedAuthorMid = route.blockedAuthorMid,
                            initialCoverUrl = route.initialCoverUrl,
                            autoPlay = openAutoPlay,
                            sharedTransitionKey = route.effectiveCoverTransitionKey,
                            coverPlaceholderKey = route.effectiveCoverPlaceholderKey,
                            transitionSeed = route.transitionSeed,
                            bottomBarRestoredVisible = bottomBarRestoredVisible,
                            onClosingStart = {
                                videoClosing = true
                                container.navigator.markTopVideoClosing(route.bvid)
                            },
                            onBack = {
                                container.navigator.finishTopVideoClosing(route.bvid)
                            },
                            onOpenAuthor = { mid, name, avatar ->
                                container.navigator.openAuthor(mid, name, avatar)
                            },
                            onOpenSettings = { container.navigator.push(AppRoute.Settings) },
                            onLogin = container.navigator::openLogin,
                            onOpenVideo = container.navigator::openVideo,
                            onSwitchVideo = { bvid, coverUrl, autoPlay ->
                                container.navigator.replaceTopVideo(bvid, coverUrl, autoPlay = autoPlay)
                            },
                            onOpenPlaylist = openPlaylistWithAutoPlay,
                        )
                    }
                    is AppRoute.Author -> AuthorEntry(
                        container = container,
                        mid = route.mid,
                        initialName = route.initialName,
                        initialAvatar = route.initialAvatar,
                        isSelf = route.isSelf,
                        onBack = { container.navigator.back() },
                        onOpenVideo = container.navigator::openVideo,
                        onOpenPlaylist = openPlaylist,
                        onLogin = container.navigator::openLogin,
                    )
                    AppRoute.RecommendLab -> RecommendLabEntry(
                        viewModel = recommendLabViewModel,
                        onBack = { container.navigator.back() },
                        onOpenVideo = container.navigator::openVideo,
                        onOpenPlaylist = openPlaylist,
                    )
                    AppRoute.Login -> LoginEntry(
                        onClose = { container.navigator.back() },
                        onLoggedIn = {
                            container.finishLogin()
                            homeViewModel.onLoginCompleted()
                            libraryViewModel.refreshAccount()
                            container.navigator.back()
                        },
                    )
                    AppRoute.Settings -> SettingsEntry(
                        viewModel = settingsViewModel,
                        onBack = {
                            if (!container.navigator.back()) {
                                container.navigator.selectRoot(AppRoute.Following)
                            }
                        },
                        onLogin = container.navigator::openLogin,
                    )
                    is AppRoute.SearchResults -> SearchResultsEntry(
                        viewModel = searchViewModel,
                        query = route.query,
                        onBack = { container.navigator.back() },
                        onUpdateQueryRoute = container.navigator::openSearchResults,
                        onOpenVideo = container.navigator::openVideo,
                        onOpenAuthor = { mid, name, avatar ->
                            container.navigator.openAuthor(mid, name, avatar)
                        },
                    )
                    AppRoute.Following, AppRoute.Search, AppRoute.Library -> RootContent(
                        selected = current.takeIf { it in ROOT_TABS } ?: route,
                        isVideoCovering = isVideoCoveringRoot,
                        hazeState = rootHazeState,
                        chromeState = feedChromeState,
                        container = container,
                        homeViewModel = homeViewModel,
                        searchViewModel = searchViewModel,
                        libraryViewModel = libraryViewModel,
                        settingsViewModel = settingsViewModel,
                    )
                }
            }

            FloatingMiniPlayerOverlay(
                activePlayback = container.activePlayback,
                visible = showFloatingMiniPlayer,
                bottomBarVisible = current in ROOT_TABS && feedChromeState.bottomBarVisible,
                onExpand = { snap, rect ->
                    container.navigator.prepareVideoTransition(
                        bvid = snap.bvid,
                        seed = VideoTransitionSeed(
                            title = snap.title,
                            creatorName = snap.creatorName,
                            creatorId = snap.creatorId,
                            creatorAvatar = snap.creatorAvatar,
                            publishedAtEpochSeconds = snap.publishedAtEpochSeconds,
                            viewCount = snap.viewCount,
                            launchRect = rect,
                            isFromMiniPlayer = true,
                        ),
                    )
                    container.navigator.openVideo(
                        bvid = snap.bvid,
                        coverUrl = snap.coverUrl,
                        autoPlay = snap.playWhenReady,
                    )
                },
            )
        }
    }
}

private fun routeAnimationKey(route: AppRoute): String = when (route) {
    AppRoute.Following, AppRoute.Search, AppRoute.Library -> "root"
    is AppRoute.SearchResults -> "search-results"
    AppRoute.RecommendLab -> "recommend-lab"
    AppRoute.Settings -> "settings"
    AppRoute.Login -> "login"
    is AppRoute.Video -> "video-${route.bvid}"
    is AppRoute.Author -> "author-${route.mid}-${route.isSelf}"
}

@Composable
private fun RootContent(
    selected: AppRoute,
    isVideoCovering: Boolean,
    hazeState: HazeState,
    chromeState: FeedChromeState,
    container: AppContainer,
    homeViewModel: HomeViewModel,
    searchViewModel: SearchViewModel,
    libraryViewModel: LibraryViewModel,
    settingsViewModel: SettingsViewModel,
) {
    val openSettings = {
        settingsViewModel.refreshAccount()
        container.navigator.push(AppRoute.Settings)
    }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val saveableStateHolder = rememberSaveableStateHolder()
    val motion = LocalSmdafDesignTokens.current.motion

    LaunchedEffect(selected) {
        if (selected != AppRoute.Search) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
        if (selected != AppRoute.Following) {
            chromeState.showBottomBar()
        }
    }

    val selectRootTab: (AppRoute) -> Unit = { target ->
        chromeState.showBottomBar()
        container.navigator.selectRoot(target)
    }

    val navBottomInset = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
        .asPaddingValues()
        .calculateBottomPadding()
    val rootContentPadding = PaddingValues(bottom = ROOT_BOTTOM_BAR_HEIGHT + navBottomInset)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
            val isRootTop = LocalIsTopRoute.current
            Crossfade(
                targetState = selected,
                animationSpec = tween(durationMillis = motion.quickFadeMillis),
                label = "root-tab-crossfade",
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(state = hazeState),
            ) { tab ->
                saveableStateHolder.SaveableStateProvider(key = tab::class.simpleName ?: tab.toString()) {
                    CompositionLocalProvider(LocalIsTopRoute provides (isRootTop && selected == tab)) {
                        when (tab) {
                            AppRoute.Following -> Surface(
                                modifier = Modifier.fillMaxSize(),
                                color = MaterialTheme.colorScheme.background,
                            ) {
                                HomeEntry(
                                    viewModel = homeViewModel,
                                    contentPadding = rootContentPadding,
                                    chromeState = chromeState,
                                    onOpenVideo = container.navigator::openVideo,
                                    onOpenAuthor = { mid, name, avatar ->
                                        container.navigator.openAuthor(mid, name, avatar)
                                    },
                                    onLogin = container.navigator::openLogin,
                                    onSettings = openSettings,
                                )
                            }
                            AppRoute.Search -> Surface(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .windowInsetsPadding(
                                        WindowInsets.statusBars.union(WindowInsets.displayCutout).only(
                                            WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                                        ),
                                    ),
                                color = MaterialTheme.colorScheme.background,
                            ) {
                                SearchEntry(
                                    viewModel = searchViewModel,
                                    contentPadding = rootContentPadding,
                                    onOpenSearchResults = container.navigator::openSearchResults,
                                    onOpenRecommendLab = container.navigator::openRecommendLab,
                                    onOpenVideo = container.navigator::openVideo,
                                    onOpenAuthor = { mid, name, avatar ->
                                        container.navigator.openAuthor(mid, name, avatar)
                                    },
                                )
                            }
                            else -> Surface(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .windowInsetsPadding(
                                        WindowInsets.statusBars.union(WindowInsets.displayCutout).only(
                                            WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                                        ),
                                    ),
                                color = MaterialTheme.colorScheme.background,
                            ) {
                                LibraryEntry(
                                    viewModel = libraryViewModel,
                                    contentPadding = rootContentPadding,
                                    onOpenVideo = container.navigator::openVideo,
                                    onOpenAuthor = container.navigator::openAuthor,
                                    onLogin = container.navigator::openLogin,
                                    onSettings = openSettings,
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = chromeState.bottomBarVisible && !isVideoCovering,
                enter = slideInVertically(
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                ) { it },
                exit = slideOutVertically(
                    animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing),
                ) { it },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            ) {
                RootBottomBar(
                    selected = selected,
                    onSelectFollowing = { selectRootTab(AppRoute.Following) },
                    onSelectSearch = { selectRootTab(AppRoute.Search) },
                    onSelectLibrary = { selectRootTab(AppRoute.Library) },
                    onDoubleTapFollowing = chromeState::requestCurrentTabRefresh,
                )
            }
        }
    }
