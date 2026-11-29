package com.smdaf.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.di.AppContainer
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.feature.author.AuthorEntry
import com.smdaf.app.feature.home.AllSubscriptionsEntry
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
import com.smdaf.app.feature.video.VideoExit
import com.smdaf.app.feature.video.player.FloatingMiniPlayerOverlay
import com.smdaf.app.feature.video.popWithVideoFrame
import com.smdaf.app.feature.video.shouldKeepMiniPlayerOnExit
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.navigation.VideoTransitionSeed
import com.smdaf.app.navigation.tab
import com.smdaf.app.ui.components.FeedChromeState
import com.smdaf.app.ui.components.LocalLibraryStore
import com.smdaf.app.ui.components.LocalPrepareVideoTransition
import com.smdaf.app.ui.components.LocalPrepareVideoTransitionSeed
import com.smdaf.app.ui.components.LocalSmdafSheetHost
import com.smdaf.app.ui.components.ROOT_BOTTOM_BAR_HEIGHT
import com.smdaf.app.ui.components.RootTabsBar
import com.smdaf.app.ui.components.SmdafNavHost
import com.smdaf.app.ui.components.SmdafSheetHost
import com.smdaf.app.ui.components.SmdafSheetHostState
import com.smdaf.app.ui.designsystem.LocalFeedHazeState
import com.smdaf.app.ui.designsystem.LocalTopBarHazeState
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

@Composable
fun SmdafApp(container: AppContainer) {
    val routes by container.navigator.routes.collectAsStateWithLifecycle()
    val current = routes.last()
    val latestCurrent by rememberUpdatedState(current)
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
    val sheetHostState = remember { SmdafSheetHostState() }
    var hadBackgrounded by remember { mutableStateOf(false) }
    var previousRoute by remember { mutableStateOf(current) }

    LaunchedEffect(settingsState.settings.backgroundPlayback) {
        container.activePlayback.setBackgroundPlayback(settingsState.settings.backgroundPlayback)
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(container.activePlayback, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    hadBackgrounded = true
                    container.activePlayback.background()
                }
                Lifecycle.Event.ON_START -> {
                    container.activePlayback.foreground()
                    if (hadBackgrounded) {
                        hadBackgrounded = false
                        if (latestCurrent.tab != null) {
                            feedChromeState.revealBottomBarFromReturn()
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(current, settingsState.settings.miniPlayerOnExit) {
        if (previousRoute.tab == null && current.tab != null) {
            feedChromeState.revealBottomBarFromReturn()
        }
        previousRoute = current
        if (current == AppRoute.Settings) settingsViewModel.refreshAccount()
        if (current !is AppRoute.Video) {
            val playback = container.activePlayback
            val keepMini = shouldKeepMiniPlayerOnExit(
                settingsState.settings.miniPlayerOnExit,
                playback.canShowMini(playback.snapshot.value.bvid),
            )
            when {
                current == AppRoute.Login || current == AppRoute.Settings -> playback.pauseForCover()
                !keepMini && routes.any { it is AppRoute.Video } -> playback.pauseForCover()
                !keepMini -> playback.stopAndClear()
            }
        }
    }

    var videoExit by remember { mutableStateOf<VideoExit<ImageBitmap>?>(null) }
    val goBack: () -> Unit = {
        videoExit = popWithVideoFrame(
            navigator = container.navigator,
            miniEnabled = settingsState.settings.miniPlayerOnExit,
            canShowMini = container.activePlayback::canShowMini,
            freezeAndStop = container.activePlayback::freezeAndStop,
        )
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
        openPlaylistWithAutoPlay(playlist, startIndex, settingsState.settings.autoPlayOnOpen)
    }

    val showFloatingMiniPlayer = settingsState.settings.miniPlayerOnExit &&
        current !is AppRoute.Video &&
        current != AppRoute.Login &&
        current != AppRoute.Settings

    val exiting = videoExit?.takeIf { it.parents == routes }
    val displayStack = videoExit?.displayStack(routes) ?: routes
    val dockingVisit = exiting?.takeIf { it.target.toMiniPlayer && container.activePlayback.canShowMini(it.route.bvid) }?.route?.visit
    val surfaceOwner = when {
        current is AppRoute.Video -> current.visit
        dockingVisit != null && showFloatingMiniPlayer -> dockingVisit
        showFloatingMiniPlayer -> null
        else -> (routes.lastOrNull { it is AppRoute.Video } as? AppRoute.Video)?.visit
    }

    CompositionLocalProvider(
        LocalPrepareVideoTransition provides container.navigator::prepareVideoTransition,
        LocalPrepareVideoTransitionSeed provides container.navigator::prepareVideoTransition,
        LocalLibraryStore provides container.library,
        LocalFeedHazeState provides rootHazeState,
        LocalTopBarHazeState provides topBarHazeState,
        LocalSmdafSheetHost provides sheetHostState,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            SmdafNavHost(
                backStack = displayStack,
                active = current,
                entryKey = ::routeAnimationKey,
                onPop = goBack,
                bottomBar = {
                    RootTabsBar(current, routes.last { it.tab != null }, feedChromeState, container.navigator)
                },
                modifier = Modifier.fillMaxSize(),
            ) { route ->
                when (route) {
                    is AppRoute.Video -> {
                        DisposableEffect(route.visit) {
                            onDispose { if (videoExit?.route == route) videoExit = null }
                        }
                        val closing = exiting?.takeIf { it.route == route }
                        val openAutoPlay = remember(route) {
                            route.autoPlay ?: settingsState.settings.autoPlayOnOpen
                        }
                        VideoEntry(
                            container = container,
                            bvid = route.bvid,
                            blockedAuthorMid = route.blockedAuthorMid,
                            initialCoverUrl = route.initialCoverUrl,
                            autoPlay = openAutoPlay,
                            ownsDisplay = route.visit == surfaceOwner,
                            exitFrame = closing?.frame,
                            closeTarget = closing?.target,
                            onFolded = { if (videoExit?.route == route) videoExit = null },
                            sharedTransitionKey = route.effectiveCoverTransitionKey,
                            coverPlaceholderKey = route.effectiveCoverPlaceholderKey,
                            transitionSeed = route.transitionSeed,
                            onBack = { if (container.navigator.current == route) goBack() },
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
                    AppRoute.Following, AppRoute.AllSubscriptions, AppRoute.Search,
                    AppRoute.Library, is AppRoute.LibraryPage -> RootContent(
                        selected = route,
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
                visible = showFloatingMiniPlayer && dockingVisit == null,
                bottomBarVisible = current.tab != null && feedChromeState.bottomBarVisible,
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

            BackHandler(enabled = exiting != null && routes.size > 1, onBack = goBack)
            SmdafSheetHost(state = sheetHostState)
        }
    }
}

private fun routeAnimationKey(route: AppRoute): String = when (route) {
    AppRoute.Following -> "following"
    AppRoute.AllSubscriptions -> "subscriptions"
    AppRoute.Search -> "discover"
    AppRoute.Library -> "library"
    is AppRoute.LibraryPage -> "library-${route.page}"
    is AppRoute.SearchResults -> "search-results"
    AppRoute.RecommendLab -> "recommend-lab"
    AppRoute.Settings -> "settings"
    AppRoute.Login -> "login"
    is AppRoute.Video -> "video-${route.bvid}-${route.visit}"
    is AppRoute.Author -> "author-${route.mid}-${route.isSelf}"
}

@Composable
private fun RootContent(
    selected: AppRoute,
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
    val navBottomInset = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
        .asPaddingValues()
        .calculateBottomPadding()
    val rootContentPadding = PaddingValues(bottom = ROOT_BOTTOM_BAR_HEIGHT + navBottomInset)
    Box(Modifier.fillMaxSize().hazeSource(state = hazeState)) {
        when (selected) {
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
                    onOpenAllSubscriptions = { container.navigator.push(AppRoute.AllSubscriptions) },
                )
            }
            AppRoute.AllSubscriptions -> AllSubscriptionsEntry(
                viewModel = homeViewModel,
                contentPadding = rootContentPadding,
                onBack = { container.navigator.back() },
                onOpenAuthor = { mid, name, avatar -> container.navigator.openAuthor(mid, name, avatar) },
            )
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
                    onBack = { container.navigator.back() },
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
                    page = (selected as? AppRoute.LibraryPage)?.page,
                    onOpenPage = { container.navigator.push(AppRoute.LibraryPage(it)) },
                    onBack = { container.navigator.back() },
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
