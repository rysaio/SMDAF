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
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.smdaf.app.di.AppContainer
import com.smdaf.app.di.NavigationViewModel
import com.smdaf.app.di.PageViewModels
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.feature.author.AuthorEntry
import com.smdaf.app.feature.home.AllSubscriptionsEntry
import com.smdaf.app.feature.home.HomeEntry
import com.smdaf.app.feature.home.HomeViewModel
import com.smdaf.app.feature.library.LibraryEntry
import com.smdaf.app.feature.library.LibraryViewModel
import com.smdaf.app.feature.login.LoginEntry
import com.smdaf.app.feature.search.RecommendLabEntry
import com.smdaf.app.feature.search.SearchEntry
import com.smdaf.app.feature.search.SearchResultsEntry
import com.smdaf.app.feature.settings.SettingsEntry
import com.smdaf.app.feature.settings.SettingsViewModel
import com.smdaf.app.feature.video.VideoEntry
import com.smdaf.app.feature.video.VideoExit
import com.smdaf.app.feature.video.player.FloatingMiniPlayerOverlay
import com.smdaf.app.feature.video.popWithVideoFrame
import com.smdaf.app.feature.video.shouldKeepMiniPlayerOnExit
import com.smdaf.app.navigation.AppNavigator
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
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

@Composable
fun SmdafApp(container: AppContainer) {
    val pages = remember(container) { PageViewModels(container) }
    val rootOwner = checkNotNull(LocalViewModelStoreOwner.current)
    val navigation: NavigationViewModel = viewModel(
        factory = viewModelFactory { initializer { NavigationViewModel(createSavedStateHandle(), container) } },
    )
    val navigator = navigation.navigator
    val routes by navigator.routes.collectAsStateWithLifecycle()
    val current = routes.last()
    val latestCurrent by rememberUpdatedState(current)
    val homeViewModel: HomeViewModel = viewModel { pages.home() }
    val settingsViewModel: SettingsViewModel = viewModel { pages.settings() }
    val settingsState by settingsViewModel.state.collectAsStateWithLifecycle()
    val pinnedMiniBvid by container.activePlayback.pinnedMiniBvid.collectAsStateWithLifecycle()

    // 托管于 SmdafNavHost 之上，避免路由切换时重建 HazeState 或重置上下栏折叠态
    val rootHazeState = rememberHazeState()
    val feedChromeState = remember { FeedChromeState() }
    val sheetHostState = remember { SmdafSheetHostState() }
    var hadBackgrounded by remember { mutableStateOf(false) }
    var previousRoute by remember { mutableStateOf(current) }

    LaunchedEffect(settingsState.settings.backgroundPlayback) {
        container.activePlayback.setBackgroundPlayback(settingsState.settings.backgroundPlayback)
    }
    LaunchedEffect(settingsState.settings.playerVolume) {
        container.activePlayback.setPlayerVolume(settingsState.settings.playerVolume)
    }
    LaunchedEffect(settingsState.settings.volumeEqualizerEnabled) {
        container.activePlayback.setVolumeEqualizerEnabled(settingsState.settings.volumeEqualizerEnabled)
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

    LaunchedEffect(current, settingsState.settings.miniPlayerOnExit, pinnedMiniBvid) {
        if (previousRoute.tab == null && current.tab != null) {
            feedChromeState.revealBottomBarFromReturn()
        }
        previousRoute = current
        if (current == AppRoute.Settings) settingsViewModel.refreshAccount()
        val playback = container.activePlayback
        if (current is AppRoute.Video) {
            if (pinnedMiniBvid == current.bvid) {
                playback.unpinMiniPlayer()
            }
        } else {
            val activeBvid = playback.snapshot.value.bvid
            val keepMini = shouldKeepMiniPlayerOnExit(
                settingsState.settings.miniPlayerOnExit,
                playback.canShowMini(activeBvid),
            )
            when {
                current == AppRoute.Login || current == AppRoute.Settings -> playback.pauseForCover()
                keepMini -> {
                    if (pinnedMiniBvid == null && activeBvid.isNotBlank()) {
                        playback.pinMiniPlayer(activeBvid)
                    }
                }
                routes.any { it is AppRoute.Video } -> playback.pauseForCover()
                else -> playback.stopAndClear()
            }
            if (routes.none { it is AppRoute.Video } && playback.pinnedMiniBvid.value == null && current.tab != null) {
                container.playbackQueue.clearSessionTrail()
            }
        }
    }

    var videoExit by remember { mutableStateOf<VideoExit<ImageBitmap>?>(null) }
    val goBack: () -> Unit = {
        videoExit = popWithVideoFrame(
            navigator = navigator,
            miniEnabled = settingsState.settings.miniPlayerOnExit,
            canShowMini = container.activePlayback::canShowMini,
            pinnedMiniBvid = container.activePlayback.pinnedMiniBvid.value,
            onPinMini = { bvid -> container.activePlayback.pinMiniPlayer(bvid) },
            freezeAndStop = container.activePlayback::freezeAndStop,
        )
    }

    val openVideoTracked: (String, String) -> Unit = { bvid, coverUrl ->
        val prevRoute = navigator.current as? AppRoute.Video
        val hasUnderlyingVideoOrMini = routes.any { it is AppRoute.Video } ||
            container.activePlayback.pinnedMiniBvid.value != null
        navigator.openVideo(bvid, coverUrl)
        val opened = navigator.current as? AppRoute.Video
        if (opened != null && opened.bvid == bvid) {
            container.playbackQueue.recordVideoOpen(
                item = PlaylistItem(
                    bvid = opened.bvid,
                    title = opened.transitionSeed.title,
                    creatorName = opened.transitionSeed.creatorName,
                    creatorId = opened.transitionSeed.creatorId,
                    coverUrl = opened.initialCoverUrl,
                    publishedAtEpochSeconds = opened.transitionSeed.publishedAtEpochSeconds,
                ),
                fromVideo = prevRoute != null,
                preserveSessionTrail = hasUnderlyingVideoOrMini,
            )
        }
    }

    val openPlaylistWithAutoPlay: (PlaybackPlaylist, Int, Boolean) -> Unit = { playlist, startIndex, autoPlay ->
        val picked = container.playbackQueue.startPlaylist(playlist, startIndex = startIndex)
        if (picked != null) {
            if (navigator.current is AppRoute.Video) {
                navigator.replaceTopVideo(
                    bvid = picked.bvid,
                    coverUrl = picked.coverUrl,
                    autoPlay = autoPlay,
                    transitionSeed = VideoTransitionSeed(
                        title = picked.title,
                        creatorName = picked.creatorName,
                        creatorId = picked.creatorId,
                        publishedAtEpochSeconds = picked.publishedAtEpochSeconds,
                        skipExpandAnimation = true,
                    ),
                )
            } else {
                navigator.openVideo(picked.bvid, picked.coverUrl, autoPlay = autoPlay)
            }
        }
    }
    val openPlaylist: (PlaybackPlaylist, Int) -> Unit = { playlist, startIndex ->
        openPlaylistWithAutoPlay(playlist, startIndex, settingsState.settings.autoPlayOnOpen)
    }

    val hasActivePinnedMini = pinnedMiniBvid != null &&
        container.activePlayback.canShowMini(pinnedMiniBvid!!)
    val showFloatingMiniPlayer = settingsState.settings.miniPlayerOnExit &&
        current != AppRoute.Login &&
        current != AppRoute.Settings &&
        (current !is AppRoute.Video || (hasActivePinnedMini && current.bvid != pinnedMiniBvid))

    val exiting = videoExit?.takeIf { it.parents == routes }
    val displayStack = videoExit?.displayStack(routes) ?: routes
    val dockingVisit = exiting?.takeIf {
        it.target.toMiniPlayer && container.activePlayback.canShowMini(it.route.bvid)
    }?.route?.visit
    val surfaceOwner = when {
        dockingVisit != null && showFloatingMiniPlayer -> dockingVisit
        showFloatingMiniPlayer -> null
        current is AppRoute.Video -> current.visit
        else -> (routes.lastOrNull { it is AppRoute.Video } as? AppRoute.Video)?.visit
    }

    CompositionLocalProvider(
        LocalPrepareVideoTransition provides navigator::prepareVideoTransition,
        LocalPrepareVideoTransitionSeed provides navigator::prepareVideoTransition,
        LocalLibraryStore provides container.library,
        LocalFeedHazeState provides rootHazeState,
        LocalSmdafSheetHost provides sheetHostState,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            SmdafNavHost(
                backStack = displayStack,
                active = current,
                entryKey = ::routeAnimationKey,
                onPop = goBack,
                bottomBar = {
                    RootTabsBar(current, routes.last { it.tab != null }, feedChromeState, navigator)
                },
                modifier = Modifier.fillMaxSize(),
            ) { route ->
                when (route) {
                    is AppRoute.Video -> {
                        DisposableEffect(route.visit) {
                            onDispose { if (videoExit?.route == route) videoExit = null }
                        }
                        val closing = exiting?.takeIf { it.route == route }
                        val blockedByMini = hasActivePinnedMini && pinnedMiniBvid != route.bvid
                        val openAutoPlay = remember(route, blockedByMini) {
                            if (blockedByMini) false else (route.autoPlay ?: settingsState.settings.autoPlayOnOpen)
                        }
                        VideoEntry(
                            viewModel = viewModel { pages.video(route.bvid) },
                            playbackRuntime = container.playbackRuntime,
                            activePlayback = container.activePlayback,
                            blockedAuthorMid = route.blockedAuthorMid,
                            initialCoverUrl = route.initialCoverUrl,
                            autoPlay = openAutoPlay,
                            ownsDisplay = route.visit == surfaceOwner,
                            blockedByMiniPlayer = blockedByMini,
                            onRequestManualTakeover = {
                                container.activePlayback.dismissMiniPlayer()
                            },
                            exitFrame = closing?.frame,
                            closeTarget = closing?.target,
                            onFolded = { if (videoExit?.route == route) videoExit = null },
                            sharedTransitionKey = route.effectiveCoverTransitionKey,
                            coverPlaceholderKey = route.effectiveCoverPlaceholderKey,
                            transitionSeed = route.transitionSeed,
                            onBack = { if (navigator.current == route) goBack() },
                            onOpenAuthor = { mid, name, avatar ->
                                navigator.openAuthor(mid, name, avatar)
                            },
                            onOpenSettings = { navigator.push(AppRoute.Settings) },
                            onLogin = navigator::openLogin,
                            onOpenVideo = openVideoTracked,
                            onSwitchVideo = { bvid, coverUrl, autoPlay ->
                                navigator.replaceTopVideo(bvid, coverUrl, autoPlay = autoPlay)
                            },
                            onOpenPlaylist = openPlaylistWithAutoPlay,
                        )
                    }
                    is AppRoute.Author -> AuthorEntry(
                        viewModel = viewModel { pages.author(route) },
                        onBack = { navigator.back() },
                        onOpenVideo = openVideoTracked,
                        onOpenPlaylist = openPlaylist,
                        onLogin = navigator::openLogin,
                    )
                    AppRoute.RecommendLab -> RecommendLabEntry(
                        viewModel = viewModel { pages.recommendLab() },
                        onBack = { navigator.back() },
                        onOpenVideo = openVideoTracked,
                        onOpenPlaylist = openPlaylist,
                    )
                    AppRoute.Login -> {
                        val libraryViewModel: LibraryViewModel = viewModel(viewModelStoreOwner = rootOwner) {
                            pages.library(createSavedStateHandle())
                        }
                        LoginEntry(
                            onClose = { navigator.back() },
                            onLoggedIn = {
                                container.finishLogin()
                                homeViewModel.onLoginCompleted()
                                libraryViewModel.refreshAccount()
                                navigator.back()
                            },
                        )
                    }
                    AppRoute.Settings -> SettingsEntry(
                        viewModel = settingsViewModel,
                        onBack = {
                            if (!navigator.back()) {
                                navigator.selectRoot(AppRoute.Following)
                            }
                        },
                        onLogin = navigator::openLogin,
                    )
                    is AppRoute.SearchResults -> SearchResultsEntry(
                        viewModel = viewModel { pages.search(createSavedStateHandle()) },
                        query = route.query,
                        onBack = { navigator.back() },
                        onUpdateQueryRoute = navigator::openSearchResults,
                        onOpenVideo = openVideoTracked,
                        onOpenAuthor = { mid, name, avatar ->
                            navigator.openAuthor(mid, name, avatar)
                        },
                    )
                    AppRoute.Following, AppRoute.AllSubscriptions, AppRoute.Search,
                    AppRoute.Library, is AppRoute.LibraryPage -> RootContent(
                        selected = route,
                        hazeState = rootHazeState,
                        chromeState = feedChromeState,
                        navigator = navigator,
                        pages = pages,
                        rootOwner = rootOwner,
                        homeViewModel = homeViewModel,
                        settingsViewModel = settingsViewModel,
                        onOpenVideo = openVideoTracked,
                    )
                }
            }

            FloatingMiniPlayerOverlay(
                activePlayback = container.activePlayback,
                visible = showFloatingMiniPlayer && dockingVisit == null,
                bottomBarVisible = current.tab != null && feedChromeState.bottomBarVisible,
                onExpand = { snap, rect ->
                    container.activePlayback.unpinMiniPlayer()
                    navigator.prepareVideoTransition(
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
                    navigator.openVideo(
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
    navigator: AppNavigator,
    pages: PageViewModels,
    rootOwner: ViewModelStoreOwner,
    homeViewModel: HomeViewModel,
    settingsViewModel: SettingsViewModel,
    onOpenVideo: (String, String) -> Unit,
) {
    val openSettings = {
        settingsViewModel.refreshAccount()
        navigator.push(AppRoute.Settings)
    }
    val navBottomInset = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
        .asPaddingValues()
        .calculateBottomPadding()
    val rootContentPadding = PaddingValues(bottom = ROOT_BOTTOM_BAR_HEIGHT + navBottomInset)
    val rootSource = if (selected == AppRoute.Following) Modifier else Modifier.hazeSource(hazeState)
    Box(Modifier.fillMaxSize().then(rootSource)) {
        when (selected) {
            AppRoute.Following -> Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                HomeEntry(
                    viewModel = homeViewModel,
                    contentPadding = rootContentPadding,
                    chromeState = chromeState,
                    onOpenVideo = onOpenVideo,
                    onOpenAuthor = { mid, name, avatar ->
                        navigator.openAuthor(mid, name, avatar)
                    },
                    onLogin = navigator::openLogin,
                    onOpenAllSubscriptions = { navigator.push(AppRoute.AllSubscriptions) },
                )
            }
            AppRoute.AllSubscriptions -> AllSubscriptionsEntry(
                viewModel = homeViewModel,
                contentPadding = rootContentPadding,
                onBack = { navigator.back() },
                onOpenAuthor = { mid, name, avatar -> navigator.openAuthor(mid, name, avatar) },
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
                    onBack = { navigator.back() },
                    viewModel = viewModel { pages.search(createSavedStateHandle()) },
                    contentPadding = rootContentPadding,
                    onOpenSearchResults = navigator::openSearchResults,
                    onOpenRecommendLab = navigator::openRecommendLab,
                    onOpenVideo = onOpenVideo,
                    onOpenAuthor = { mid, name, avatar ->
                        navigator.openAuthor(mid, name, avatar)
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
                    viewModel = viewModel(viewModelStoreOwner = rootOwner) {
                        pages.library(createSavedStateHandle())
                    },
                    page = (selected as? AppRoute.LibraryPage)?.page,
                    onOpenPage = { navigator.push(AppRoute.LibraryPage(it)) },
                    onBack = { navigator.back() },
                    contentPadding = rootContentPadding,
                    onOpenVideo = onOpenVideo,
                    onOpenAuthor = navigator::openAuthor,
                    onLogin = navigator::openLogin,
                    onSettings = openSettings,
                )
            }
        }
    }
}
