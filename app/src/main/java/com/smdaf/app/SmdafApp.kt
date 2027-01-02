package com.smdaf.app

import android.content.res.Configuration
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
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
import com.smdaf.app.data.bilibili.BilibiliAppAuthPollResult
import com.smdaf.app.di.AppContainer
import com.smdaf.app.di.NavigationViewModel
import com.smdaf.app.di.PageViewModels
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.UpdateChannel
import com.smdaf.app.feature.author.AuthorEntry
import com.smdaf.app.feature.home.AllSubscriptionsEntry
import com.smdaf.app.feature.home.HomeViewModel
import com.smdaf.app.feature.library.DownloadsEntry
import com.smdaf.app.feature.library.FavoriteFolderEntry
import com.smdaf.app.feature.library.LibraryEntry
import com.smdaf.app.feature.library.LibraryViewModel
import com.smdaf.app.feature.login.AppAuthChallenge
import com.smdaf.app.feature.login.AppAuthPollStatus
import com.smdaf.app.feature.login.LoginEntry
import com.smdaf.app.feature.search.DiscoverViewModel
import com.smdaf.app.feature.search.RecommendLabEntry
import com.smdaf.app.feature.search.SearchEntry
import com.smdaf.app.feature.search.SearchResultsEntry
import com.smdaf.app.ui.HomeRootScreen
import com.smdaf.app.feature.settings.SettingsEntry
import com.smdaf.app.feature.settings.SettingsViewModel
import com.smdaf.app.feature.video.PlaybackQueueSheet
import com.smdaf.app.feature.video.PlaybackQueueSidebar
import com.smdaf.app.feature.video.VideoEntry
import com.smdaf.app.feature.video.VideoExit
import com.smdaf.app.feature.video.player.ui.FloatingMiniPlayerOverlay
import com.smdaf.app.feature.video.player.ui.FullscreenPlayerSession
import com.smdaf.app.feature.video.player.ui.LocalPlayerSurfaceStage
import com.smdaf.app.feature.video.player.ui.LocalShowVideoFps
import com.smdaf.app.feature.video.player.ui.PlayerFullscreenHost
import com.smdaf.app.feature.video.player.ui.PlayerFullscreenMode
import com.smdaf.app.feature.video.player.ui.PlayerSettingsCallbacks
import com.smdaf.app.feature.video.player.ui.PlayerSurfaceStageState
import com.smdaf.app.feature.video.player.ui.SharedPlayerSurfaceHost
import com.smdaf.app.feature.video.player.ui.rememberPlayerFullscreenController
import com.smdaf.app.feature.video.popWithVideoFrame
import com.smdaf.app.feature.video.shouldDismissMiniPlayerOnVideoOpen
import com.smdaf.app.feature.video.shouldKeepMiniPlayerOnExit
import com.smdaf.app.feature.video.shouldReplaceVideoRouteOnQueueTransition
import com.smdaf.app.navigation.AppNavigator
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.navigation.SettingsCategory
import com.smdaf.app.navigation.VideoTransitionSeed
import com.smdaf.app.navigation.isSettings
import com.smdaf.app.navigation.tab
import com.smdaf.app.ui.components.FeedChromeState
import com.smdaf.app.ui.components.LocalEnqueuePlayNext
import com.smdaf.app.ui.components.LocalLibraryStore
import com.smdaf.app.ui.components.LocalPrepareVideoTransition
import com.smdaf.app.ui.components.LocalPrepareVideoTransitionSeed
import com.smdaf.app.ui.components.LocalRemoteFavoriteHost
import com.smdaf.app.ui.components.LocalSmdafSheetHost
import com.smdaf.app.ui.components.RemoteFavoriteHost
import com.smdaf.app.ui.components.ROOT_BOTTOM_BAR_HEIGHT
import com.smdaf.app.ui.components.RootTabsBar
import com.smdaf.app.ui.components.SmdafNavHost
import com.smdaf.app.ui.components.SmdafSheetHost
import com.smdaf.app.ui.components.SmdafSheetHostState
import com.smdaf.app.ui.designsystem.LocalFeedHazeState
import com.smdaf.app.ui.theme.LibraryBackgroundDark
import com.smdaf.app.ui.theme.LibraryBackgroundLight
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

@Composable
fun SmdafApp(
    container: AppContainer,
    homeTopBarActions: (@Composable () -> Unit)? = null,
    isCheckingUpdate: Boolean = false,
    onCheckForUpdate: (UpdateChannel, (String) -> Unit) -> Unit = { _, _ -> },
    openRifeTasksNonce: Int = 0,
) {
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
    val discoverViewModel: DiscoverViewModel = viewModel { pages.discover() }
    val settingsViewModel: SettingsViewModel = viewModel { pages.settings() }
    val settingsState by settingsViewModel.state.collectAsStateWithLifecycle()
    val pinnedMiniBvid by container.activePlayback.pinnedMiniBvid.collectAsStateWithLifecycle()

    // 托管于 SmdafNavHost 之上，避免路由切换时重建 HazeState 或重置上下栏折叠态
    val rootHazeState = rememberHazeState()
    val feedChromeState = remember { FeedChromeState() }
    val sheetHostState = remember { SmdafSheetHostState() }
    val playerStage = remember { PlayerSurfaceStageState() }
    val fullscreenController = rememberPlayerFullscreenController()
    val configuration = LocalConfiguration.current
    val sessionTracker = remember { AppSessionTracker(current) }

    LaunchedEffect(settingsState.settings.autoCollapseBars) {
        feedChromeState.updateAutoCollapseBars(settingsState.settings.autoCollapseBars)
    }
    LaunchedEffect(openRifeTasksNonce) {
        if (openRifeTasksNonce > 0) {
            val target = AppRoute.SettingsPage(SettingsCategory.STORAGE)
            if (latestCurrent != target) {
                navigator.push(target)
            }
        }
    }

    fun syncPendingVideoRoute(): Boolean {
        val activeSnap = container.activePlayback.snapshot.value
        if (shouldReplaceVideoRouteOnQueueTransition(
                currentRoute = latestCurrent,
                pinnedMiniBvid = container.activePlayback.pinnedMiniBvid.value,
                nextBvid = activeSnap.bvid,
                inFullscreen = fullscreenController.fullscreenMode == PlayerFullscreenMode.LANDSCAPE,
                nextDownloadKey = activeSnap.downloadKey,
            ) && container.activePlayback.hasPendingRouteSyncFor(activeSnap.bvid, activeSnap.downloadKey) &&
            container.activePlayback.canShowMini(activeSnap.activeMediaKey)
        ) {
            navigator.replaceTopVideo(
                bvid = activeSnap.bvid,
                coverUrl = activeSnap.coverUrl,
                autoPlay = activeSnap.playWhenReady,
                transitionSeed = VideoTransitionSeed(
                    title = activeSnap.title,
                    creatorName = activeSnap.creatorName,
                    creatorId = activeSnap.creatorId,
                    creatorAvatar = activeSnap.creatorAvatar,
                    publishedAtEpochSeconds = activeSnap.publishedAtEpochSeconds,
                    viewCount = activeSnap.viewCount,
                    skipExpandAnimation = true,
                ),
                downloadKey = activeSnap.downloadKey,
            )
            return true
        }
        return false
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(container.activePlayback, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    sessionTracker.hadBackgrounded = true
                    container.activePlayback.background()
                }
                Lifecycle.Event.ON_START -> {
                    container.activePlayback.foreground()
                    syncPendingVideoRoute()
                    if (sessionTracker.hadBackgrounded) {
                        sessionTracker.hadBackgrounded = false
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

    LaunchedEffect(
        routes,
        current,
        settingsState.settings.miniPlayerOnExit,
        settingsState.settings.keepMiniPlayerOnNewVideo,
        pinnedMiniBvid,
    ) {
        if (sessionTracker.previousRoute.tab == null && current.tab != null) {
            feedChromeState.revealBottomBarFromReturn()
        }
        val returningFromSettings = sessionTracker.previousRoute.isSettings && !current.isSettings
        sessionTracker.previousRoute = current
        if (current.isSettings) settingsViewModel.refreshAccount()
        val playback = container.activePlayback
        if (current is AppRoute.Video) {
            if (returningFromSettings && syncPendingVideoRoute()) return@LaunchedEffect
            if (pinnedMiniBvid == current.mediaKey) {
                playback.unpinMiniPlayer()
            } else if (!settingsState.settings.keepMiniPlayerOnNewVideo && pinnedMiniBvid != null) {
                playback.dismissMiniPlayer()
            }
        } else {
            val activeKey = playback.snapshot.value.activeMediaKey
            val keepMini = shouldKeepMiniPlayerOnExit(
                settingsState.settings.miniPlayerOnExit,
                playback.canShowMini(activeKey),
            )
            when {
                current == AppRoute.Login -> playback.pauseForCover()
                current.isSettings -> {
                    if (!settingsState.settings.miniPlayerOnExit) playback.unpinMiniPlayer()
                }
                keepMini -> {
                    if (pinnedMiniBvid == null && activeKey.isNotBlank()) {
                        playback.pinMiniPlayer(activeKey)
                    }
                }
                routes.any { it is AppRoute.Video } -> playback.pauseForCover()
                else -> playback.stopAndClear()
            }
        }
        val activePinnedMini = playback.pinnedMiniBvid.value
        val hasVideoOrMini = routes.any { it is AppRoute.Video } || activePinnedMini != null
        if (hasVideoOrMini) {
            sessionTracker.hadActiveVideoSession = true
        } else if (sessionTracker.hadActiveVideoSession && current != AppRoute.Login && !current.isSettings) {
            sessionTracker.hadActiveVideoSession = false
            container.playbackQueue.endPlayback()
        }
    }

    var videoExit by remember { mutableStateOf<VideoExit<ImageBitmap>?>(null) }
    var transitionHandoff by remember { mutableStateOf<VideoTransitionHandoff?>(null) }
    var coveredVideoFreeze by remember { mutableStateOf<CoveredVideoFreeze?>(null) }
    val activeHandoff = transitionHandoff?.takeIf { handoff ->
        current is AppRoute.Video && current.visit == handoff.toVisit &&
            routes.any { it is AppRoute.Video && it.visit == handoff.fromVisit }
    }
    val activeCoveredFreeze = coveredVideoFreeze?.takeIf { freeze ->
        !current.isSettings && !(current is AppRoute.Video && current.visit == freeze.visit) &&
            routes.any { it is AppRoute.Video && it.visit == freeze.visit }
    }
    LaunchedEffect(activeCoveredFreeze) {
        if (activeCoveredFreeze == null && coveredVideoFreeze != null) {
            coveredVideoFreeze = null
        }
    }
    LaunchedEffect(activeHandoff, current) {
        val stale = transitionHandoff
        if (activeHandoff == null && stale != null) {
            transitionHandoff = null
            val returnedToSource = current is AppRoute.Video && current.visit == stale.fromVisit
            if (returnedToSource) {
                container.activePlayback.restoreTransitionMute()
            } else {
                container.activePlayback.finishTransitionHandoff((current as? AppRoute.Video)?.mediaKey.orEmpty())
            }
        }
    }

    val captureCoverFreeze: (AppRoute.Video) -> Unit = { videoRoute ->
        val frame = container.activePlayback.captureCurrentFrame(videoRoute.mediaKey)
        if (frame != null) {
            coveredVideoFreeze = CoveredVideoFreeze(visit = videoRoute.visit, frame = frame)
        }
    }

    val goBack: () -> Unit = {
        videoExit = popWithVideoFrame(
            navigator = navigator,
            miniEnabled = settingsState.settings.miniPlayerOnExit,
            canShowMini = container.activePlayback::canShowMini,
            pinnedMiniBvid = container.activePlayback.pinnedMiniBvid.value,
            keepMiniOnVideoParent = settingsState.settings.keepMiniPlayerOnNewVideo,
            onPinMini = { bvid -> container.activePlayback.pinMiniPlayer(bvid) },
            freezeAndStop = container.activePlayback::freezeAndStop,
        )
    }

    fun openVideo(bvid: String, coverUrl: String, downloadKey: String? = null) {
        container.activePlayback.clearPendingRouteSync()
        val prevRoute = navigator.current as? AppRoute.Video
        val targetKey = downloadKey?.takeIf { it.isNotBlank() } ?: bvid
        val activeMini = container.activePlayback.pinnedMiniBvid.value
        val dismissMini = shouldDismissMiniPlayerOnVideoOpen(
            fromVideo = prevRoute != null,
            activeMiniBvid = activeMini,
            targetBvid = targetKey,
            keepMiniPlayerOnNewVideo = settingsState.settings.keepMiniPlayerOnNewVideo,
            autoPlayOnOpen = settingsState.settings.autoPlayOnOpen,
            absoluteKeepMiniPlayer = settingsState.settings.absoluteKeepMiniPlayer,
        )
        if (dismissMini) {
            container.activePlayback.dismissMiniPlayer()
        }
        val canHandoffVisual = prevRoute != null &&
            prevRoute.mediaKey != targetKey &&
            container.activePlayback.pinnedMiniBvid.value == null &&
            container.activePlayback.hasStartedVideo(prevRoute.mediaKey)
        val handoffFrame = if (canHandoffVisual) {
            container.activePlayback.captureCurrentFrame(prevRoute.mediaKey)
        } else {
            null
        }
        if (canHandoffVisual) {
            container.activePlayback.muteForTransition()
        }
        navigator.openVideo(bvid, coverUrl, autoPlay = null, downloadKey = downloadKey)
        val opened = navigator.current as? AppRoute.Video
        if (opened != null && opened.mediaKey == targetKey) {
            if (canHandoffVisual && !fullscreenController.isFullscreen && !opened.transitionSeed.skipExpandAnimation && !opened.transitionSeed.isFromMiniPlayer) {
                transitionHandoff = VideoTransitionHandoff(
                    fromVisit = prevRoute.visit,
                    toVisit = opened.visit,
                    fromFrame = handoffFrame,
                )
            } else if (canHandoffVisual) {
                container.activePlayback.finishTransitionHandoff(opened.mediaKey)
            }
        } else if (canHandoffVisual) {
            container.activePlayback.restoreTransitionMute()
        }
    }

    val openVideoTracked: (String, String) -> Unit = { bvid, coverUrl -> openVideo(bvid, coverUrl) }
    val selectQueueItem: (PlaylistItem, Boolean) -> Unit = { item, autoPlay ->
        container.activePlayback.clearPendingRouteSync()
        val picked = container.playbackQueue.jumpTo(item.itemKey) ?: item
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
            downloadKey = picked.downloadKey,
        )
    }

    val openPlaylistWithAutoPlay: (PlaybackPlaylist, Int, Boolean) -> Unit = { playlist, startIndex, autoPlay ->
        container.activePlayback.clearPendingRouteSync()
        val fromVideo = navigator.current is AppRoute.Video
        val ordered = playlist.orderedItems()
        val candidate = ordered.getOrNull(startIndex.coerceIn(0, (ordered.size - 1).coerceAtLeast(0)))
        val activeMini = container.activePlayback.pinnedMiniBvid.value
        val dismissOuterMini = !fromVideo &&
            candidate != null &&
            shouldDismissMiniPlayerOnVideoOpen(
                fromVideo = false,
                activeMiniBvid = activeMini,
                targetBvid = candidate.itemKey,
                keepMiniPlayerOnNewVideo = settingsState.settings.keepMiniPlayerOnNewVideo,
                autoPlayOnOpen = autoPlay,
                absoluteKeepMiniPlayer = settingsState.settings.absoluteKeepMiniPlayer,
            )
        val blockedByMini = settingsState.settings.keepMiniPlayerOnNewVideo &&
            activeMini != null &&
            candidate != null &&
            activeMini != candidate.itemKey &&
            !dismissOuterMini
        val picked = if (blockedByMini) candidate else container.playbackQueue.startPlaylist(playlist, startIndex)
        if (picked != null) {
            if (fromVideo) {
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
                    downloadKey = picked.downloadKey,
                )
            } else {
                if (dismissOuterMini) {
                    container.activePlayback.dismissMiniPlayer()
                }
                navigator.openVideo(
                    bvid = picked.bvid,
                    coverUrl = picked.coverUrl,
                    autoPlay = autoPlay,
                    downloadKey = picked.downloadKey,
                )
            }
            if (blockedByMini) {
                val visit = navigator.current as? AppRoute.Video
                if (visit?.bvid == picked.bvid && visit.downloadKey == picked.downloadKey) {
                    container.rememberPlaylist(visit, playlist)
                }
            }
        }
    }
    val openPlaylist: (PlaybackPlaylist, Int) -> Unit = { playlist, startIndex ->
        openPlaylistWithAutoPlay(playlist, startIndex, settingsState.settings.autoPlayOnOpen)
    }

    val hasActivePinnedMini = pinnedMiniBvid != null &&
        container.activePlayback.canShowMini(pinnedMiniBvid!!)
    val exiting = videoExit?.takeIf { it.parents == routes }
    val isVideoRoute = current is AppRoute.Video
    val currentBlockedByMini = current is AppRoute.Video &&
        settingsState.settings.keepMiniPlayerOnNewVideo &&
        hasActivePinnedMini &&
        pinnedMiniBvid != current.mediaKey

    var fullscreenExitToken by remember { mutableIntStateOf(0) }
    var fullscreenExitTargetKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(isVideoRoute) {
        if (!isVideoRoute) {
            fullscreenExitTargetKey = null
        }
    }

    val syncDetailRouteOnFullscreenExit: () -> Unit = {
        val currentVideo = navigator.current as? AppRoute.Video
        val activeSnap = container.activePlayback.snapshot.value
        val targetKey = if (currentVideo != null &&
            activeSnap.active &&
            (activeSnap.bvid != currentVideo.bvid || activeSnap.downloadKey != currentVideo.downloadKey)
        ) {
            navigator.replaceTopVideo(
                bvid = activeSnap.bvid,
                coverUrl = activeSnap.coverUrl,
                autoPlay = activeSnap.playWhenReady,
                transitionSeed = VideoTransitionSeed(
                    title = activeSnap.title,
                    creatorName = activeSnap.creatorName,
                    creatorId = activeSnap.creatorId,
                    creatorAvatar = activeSnap.creatorAvatar,
                    publishedAtEpochSeconds = activeSnap.publishedAtEpochSeconds,
                    viewCount = activeSnap.viewCount,
                    skipExpandAnimation = true,
                ),
                downloadKey = activeSnap.downloadKey,
            )
            activeSnap.activeMediaKey
        } else {
            currentVideo?.mediaKey
        }
        fullscreenExitTargetKey = targetKey
        fullscreenExitToken += 1
    }
    val exitFullscreenAndSync: () -> Unit = {
        syncDetailRouteOnFullscreenExit()
        fullscreenController.exitFullscreen(
            currentConfigLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
        )
    }

    PlayerFullscreenHost(
        controller = fullscreenController,
        isVideoRoute = isVideoRoute,
        holdVideoOrientation = isVideoRoute || exiting != null,
        allowAutoFullscreen = !currentBlockedByMini,
        onWillExitFullscreen = syncDetailRouteOnFullscreenExit,
    )

    val isVideoFullscreen = isVideoRoute && fullscreenController.isFullscreen
    val isLandscapeFullscreen = isVideoRoute &&
        fullscreenController.fullscreenMode == PlayerFullscreenMode.LANDSCAPE
    SideEffect { container.isFullscreenPlayback = isLandscapeFullscreen }
    DisposableEffect(container) {
        onDispose { container.isFullscreenPlayback = false }
    }
    val showFloatingMiniPlayer = settingsState.settings.miniPlayerOnExit &&
        !isVideoFullscreen &&
        current != AppRoute.Login &&
        !current.isSettings &&
        (current !is AppRoute.Video || (settingsState.settings.keepMiniPlayerOnNewVideo && hasActivePinnedMini && current.mediaKey != pinnedMiniBvid))

    val displayStack = videoExit?.displayStack(routes) ?: routes
    val dockingVisit = exiting?.takeIf {
        it.target.toMiniPlayer && container.activePlayback.canShowMini(it.route.mediaKey)
    }?.route?.visit
    val closingOverlayVisit = exiting?.takeIf { !showFloatingMiniPlayer }?.route?.visit
    val surfaceOwner = when {
        dockingVisit != null && showFloatingMiniPlayer -> dockingVisit
        closingOverlayVisit != null -> closingOverlayVisit
        showFloatingMiniPlayer -> null
        activeHandoff != null -> activeHandoff.fromVisit
        current is AppRoute.Video -> current.visit
        else -> (routes.lastOrNull { it is AppRoute.Video } as? AppRoute.Video)?.visit
    }
    val stageVisible = current != AppRoute.Login && !current.isSettings
    val detailStageVisible = stageVisible &&
        activeHandoff == null &&
        (dockingVisit != null || closingOverlayVisit != null || (current is AppRoute.Video && !showFloatingMiniPlayer))
    val miniStageVisible = stageVisible && showFloatingMiniPlayer && dockingVisit == null

    val prepareVideoTransition = remember(navigator) {
        { bvid: String, key: String, placeholderCacheKey: String ->
            navigator.prepareVideoTransition(bvid, key, placeholderCacheKey)
        }
    }
    val prepareVideoTransitionSeed = remember(navigator) {
        { bvid: String, seed: VideoTransitionSeed ->
            navigator.prepareVideoTransition(bvid, seed)
        }
    }
    val enqueuePlayNext = remember(container) {
        { item: PlaylistItem -> container.playbackQueue.enqueueNext(item) }
    }
    val remoteFavoriteHost = remember(container, navigator) {
        object : RemoteFavoriteHost {
            override suspend fun loadFolders(bvid: String) =
                container.favoriteFolders.loadVideoFolders(bvid)

            override suspend fun toggleFolder(
                video: com.smdaf.app.domain.LibraryVideo,
                folder: com.smdaf.app.domain.BilibiliFavoriteFolder,
                add: Boolean,
            ) {
                container.favoriteFolders.dealFavoriteForVideo(
                    aid = 0L,
                    bvid = video.bvid,
                    addFolderIds = if (add) listOf(folder.id) else emptyList(),
                    delFolderIds = if (!add) listOf(folder.id) else emptyList(),
                )
                runCatching {
                    val refreshed = container.favoriteFolders.loadVideoFolders(video.bvid)
                    val stillFav = refreshed.any { it.isFavorited }
                    val category = refreshed.firstOrNull { it.isFavorited }?.title.orEmpty()
                    container.library.setFavorite(video, enabled = stillFav, category = category)
                }
            }

            override suspend fun createFolderAndAdd(
                video: com.smdaf.app.domain.LibraryVideo,
                title: String,
            ): com.smdaf.app.domain.BilibiliFavoriteFolder {
                val created = container.favoriteFolders.createFavoriteFolder(title)
                container.favoriteFolders.dealFavoriteForVideo(
                    aid = 0L,
                    bvid = video.bvid,
                    addFolderIds = listOf(created.id),
                )
                runCatching { container.library.setFavorite(video, enabled = true, category = created.title) }
                return created.copy(isFavorited = true, mediaCount = 1)
            }

            override suspend fun removeAll(bvid: String) {
                container.favoriteFolders.unfavAllForVideo(aid = 0L, bvid = bvid)
                runCatching { container.library.removeFavorite(bvid) }
            }

            override fun openLogin() {
                navigator.openLogin()
            }
        }
    }

    CompositionLocalProvider(
        LocalPrepareVideoTransition provides prepareVideoTransition,
        LocalPrepareVideoTransitionSeed provides prepareVideoTransitionSeed,
        LocalLibraryStore provides container.library,
        LocalRemoteFavoriteHost provides remoteFavoriteHost,
        LocalEnqueuePlayNext provides enqueuePlayNext,
        LocalFeedHazeState provides rootHazeState,
        LocalSmdafSheetHost provides sheetHostState,
        LocalPlayerSurfaceStage provides playerStage,
        LocalShowVideoFps provides settingsState.settings.showVideoFps,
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
                            onDispose { if (videoExit?.route?.visit == route.visit) videoExit = null }
                        }
                        val closing = exiting?.takeIf { it.route.visit == route.visit }
                        val blockedByMini = settingsState.settings.keepMiniPlayerOnNewVideo &&
                            hasActivePinnedMini && pinnedMiniBvid != route.mediaKey
                        val routeIndex = displayStack.indexOf(route)
                        val hasParentVideo = routeIndex > 0 && displayStack[routeIndex - 1] is AppRoute.Video
                        val deferTakeover = activeHandoff?.toVisit == route.visit
                        val openAutoPlay = remember(route.visit, route.bvid, blockedByMini) {
                            if (blockedByMini) false else (route.autoPlay ?: settingsState.settings.autoPlayOnOpen)
                        }
                        val effectiveExitFrame = closing?.frame
                            ?: activeHandoff?.takeIf { it.fromVisit == route.visit }?.fromFrame
                            ?: activeCoveredFreeze?.takeIf { it.visit == route.visit }?.frame
                        VideoEntry(
                            viewModel = viewModel { pages.video(route.bvid, route.visit, route.downloadKey) },
                            playbackRuntime = container.playbackRuntime,
                            activePlayback = container.activePlayback,
                            blockedAuthorMid = route.blockedAuthorMid,
                            initialCoverUrl = route.initialCoverUrl,
                            autoPlay = openAutoPlay,
                            ownsDisplay = !isLandscapeFullscreen && route.visit == surfaceOwner,
                            blockedByMiniPlayer = blockedByMini,
                            deferPlaybackTakeover = deferTakeover,
                            allowMinimizeOnBack = settingsState.settings.keepMiniPlayerOnNewVideo || !hasParentVideo,
                            fullscreenMode = if ((current as? AppRoute.Video)?.visit == route.visit) fullscreenController.fullscreenMode else null,
                            fullscreenExitNonce = if (fullscreenExitTargetKey == route.mediaKey) fullscreenExitToken else 0,
                            onEnterFullscreen = { portrait -> fullscreenController.enterFullscreen(portrait) },
                            onExitFullscreen = exitFullscreenAndSync,
                            onExpandSettled = {
                                if (transitionHandoff?.toVisit == route.visit) {
                                    transitionHandoff = null
                                    container.activePlayback.finishTransitionHandoff(route.mediaKey)
                                }
                            },
                            onRequestManualTakeover = {
                                container.activePlayback.dismissMiniPlayer()
                            },
                            exitFrame = effectiveExitFrame,
                            closeTarget = closing?.target,
                            onFolded = { if (videoExit?.route?.visit == route.visit) videoExit = null },
                            sharedTransitionKey = route.effectiveCoverTransitionKey,
                            coverPlaceholderKey = route.effectiveCoverPlaceholderKey,
                            transitionSeed = route.transitionSeed,
                            videoTransitionStyle = settingsState.settings.videoTransitionStyle,
                            onBack = { if ((navigator.current as? AppRoute.Video)?.visit == route.visit) goBack() },
                            onOpenAuthor = { mid, name, avatar ->
                                if (!settingsState.settings.miniPlayerOnExit) {
                                    captureCoverFreeze(route)
                                }
                                navigator.openAuthor(mid, name, avatar)
                            },
                            onOpenSearch = { tagQuery ->
                                if (!settingsState.settings.miniPlayerOnExit) {
                                    captureCoverFreeze(route)
                                }
                                navigator.openSearchResults(tagQuery)
                            },
                            onOpenSettings = {
                                navigator.push(AppRoute.SettingsPage(SettingsCategory.PLAYBACK))
                            },
                            onLogin = {
                                captureCoverFreeze(route)
                                navigator.openLogin()
                            },
                            onOpenVideo = openVideoTracked,
                            onSwitchVideo = { bvid, coverUrl, autoPlay ->
                                navigator.replaceTopVideo(bvid, coverUrl, autoPlay = autoPlay)
                            },
                            onOpenPlaylist = openPlaylistWithAutoPlay,
                            onSelectQueueItem = selectQueueItem,
                            onDownloadKeyChanged = { downloadKey ->
                                navigator.updateVideoDownloadKey(route.visit, downloadKey)
                            },
                        )
                    }
                    is AppRoute.Author -> AuthorEntry(
                        viewModel = viewModel { pages.author(route) },
                        onBack = { navigator.back() },
                        onOpenVideo = openVideoTracked,
                        onOpenPlaylist = openPlaylist,
                        onLogin = navigator::openLogin,
                    )
                    AppRoute.Downloads -> {
                        val downloads by pages.downloads.collectAsStateWithLifecycle(emptyList())
                        val active by container.activePlayback.snapshot.collectAsStateWithLifecycle()
                        DownloadsEntry(
                            downloads = downloads,
                            onBack = { navigator.back() },
                            onOpenPlaylist = { list, index -> openPlaylistWithAutoPlay(list, index, true) },
                            currentDownloadKey = active.downloadKey,
                        )
                    }
                    is AppRoute.FavoriteFolder -> FavoriteFolderEntry(
                        viewModel = viewModel { pages.favoriteFolder(route) },
                        onBack = { navigator.back() },
                        onOpenVideo = openVideoTracked,
                        onOpenAuthor = { mid, name, avatar ->
                            navigator.openAuthor(mid, name, avatar)
                        },
                        onOpenPlaylist = openPlaylist,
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
                                discoverViewModel.onSessionChanged()
                                libraryViewModel.refreshAccount()
                                settingsViewModel.refreshAccount()
                                navigator.back()
                            },
                            requestAppAuth = if (ENABLE_APP_OAUTH_LOGIN) {
                                {
                                    val qr = container.bilibiliAppAuth.requestQrAuth()
                                    AppAuthChallenge(authCode = qr.authCode, confirmUrl = qr.confirmUrl)
                                }
                            } else {
                                null
                            },
                            pollAppAuth = if (ENABLE_APP_OAUTH_LOGIN) {
                                { authCode ->
                                    when (container.bilibiliAppAuth.pollQrAuth(authCode)) {
                                        BilibiliAppAuthPollResult.Pending -> AppAuthPollStatus.PENDING
                                        BilibiliAppAuthPollResult.Expired -> AppAuthPollStatus.EXPIRED
                                        is BilibiliAppAuthPollResult.Success -> AppAuthPollStatus.SUCCESS
                                        is BilibiliAppAuthPollResult.Failed -> AppAuthPollStatus.FAILED
                                    }
                                }
                            } else {
                                null
                            },
                        )
                    }
                    AppRoute.Settings, is AppRoute.SettingsPage -> SettingsEntry(
                        viewModel = settingsViewModel,
                        category = (route as? AppRoute.SettingsPage)?.category,
                        onOpenCategory = { navigator.push(AppRoute.SettingsPage(it)) },
                        onBack = {
                            if (!navigator.back()) {
                                navigator.selectRoot(AppRoute.Following)
                            }
                        },
                        onLogin = navigator::openLogin,
                        isCheckingUpdate = isCheckingUpdate,
                        onCheckForUpdate = {
                            settingsViewModel.clearMessage()
                            onCheckForUpdate(settingsState.settings.updateChannel) { notice ->
                                settingsViewModel.showMessage(notice)
                            }
                        },
                    )
                    is AppRoute.SearchResults -> SearchResultsEntry(
                        viewModel = viewModel { pages.searchResults(createSavedStateHandle()) },
                        query = route.query,
                        onBack = { navigator.back() },
                        onUpdateQueryRoute = navigator::openSearchResults,
                        onOpenVideo = openVideoTracked,
                        onLogin = navigator::openLogin,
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
                        discoverViewModel = discoverViewModel,
                        discoverDualColumn = settingsState.settings.discoverDualColumn,
                        settingsViewModel = settingsViewModel,
                        onOpenVideo = openVideoTracked,
                        homeTopBarActions = homeTopBarActions,
                    )
                }
            }

            if (isLandscapeFullscreen) {
                val fallbackItem = remember(current) {
                    PlaylistItem(
                        bvid = current.bvid,
                        title = current.transitionSeed.title,
                        creatorName = current.transitionSeed.creatorName,
                        creatorId = current.transitionSeed.creatorId,
                        coverUrl = current.initialCoverUrl,
                        publishedAtEpochSeconds = current.transitionSeed.publishedAtEpochSeconds,
                        downloadKey = current.downloadKey,
                    )
                }
                val latestExitFullscreenAndSync by rememberUpdatedState(exitFullscreenAndSync)
                val fullscreenSettingsCallbacks = remember(settingsViewModel, navigator) {
                    PlayerSettingsCallbacks(
                        onSingleLoopChange = settingsViewModel::setPlayerSingleLoop,
                        onListLoopChange = settingsViewModel::setPlayerListLoop,
                        onBackgroundPlaybackChange = settingsViewModel::setBackgroundPlayback,
                        onOpenMorePlaybackSettings = {
                            latestExitFullscreenAndSync()
                            navigator.push(AppRoute.SettingsPage(SettingsCategory.PLAYBACK))
                        },
                    )
                }
                val removeFullscreenQueueItem = remember(container) {
                    { index: Int ->
                        val result = container.playbackQueue.removeItemAt(index)
                        val replacement = result?.replacementCurrent
                        if (result != null && result.removedCurrent && replacement != null) {
                            val wasPlaying = container.activePlayback.snapshot.value.playWhenReady
                            container.activePlayback.switchToQueueItem(replacement, autoPlay = wasPlaying)
                        }
                    }
                }
                FullscreenPlayerSession(
                    activePlayback = container.activePlayback,
                    fullscreenPortrait = fullscreenController.isPortraitFullscreen,
                    singleLoop = settingsState.settings.playerSingleLoop,
                    listLoop = settingsState.settings.playerListLoop,
                    backgroundPlayback = settingsState.settings.backgroundPlayback,
                    fallbackItem = fallbackItem,
                    onExitFullscreen = exitFullscreenAndSync,
                    playerSettingsCallbacks = fullscreenSettingsCallbacks,
                    queueSidebarOverlay = { visible, onDismiss ->
                        val activePlaylist by container.playbackQueue.activePlaylist.collectAsStateWithLifecycle()
                        val activeSnap by container.activePlayback.snapshot.collectAsStateWithLifecycle()
                        PlaybackQueueSidebar(
                            visible = visible,
                            playlist = activePlaylist,
                            currentItemKey = activeSnap.activeMediaKey,
                            onSelectItem = { item ->
                                val picked = container.playbackQueue.jumpTo(item.itemKey) ?: item
                                container.activePlayback.switchToQueueItem(picked, autoPlay = true)
                            },
                            onMoveItem = container.playbackQueue::moveItem,
                            onRemoveItem = removeFullscreenQueueItem,
                            onDismiss = onDismiss,
                        )
                    },
                    queueSheetOverlay = { visible, onDismiss ->
                        if (visible) {
                            val activePlaylist by container.playbackQueue.activePlaylist.collectAsStateWithLifecycle()
                            val activeSnap by container.activePlayback.snapshot.collectAsStateWithLifecycle()
                            PlaybackQueueSheet(
                                playlist = activePlaylist,
                                currentItemKey = activeSnap.activeMediaKey,
                                darkSurface = true,
                                anchorTopPx = null,
                                heightFraction = 0.5f,
                                onSelectItem = { item ->
                                    val picked = container.playbackQueue.jumpTo(item.itemKey) ?: item
                                    container.activePlayback.switchToQueueItem(picked, autoPlay = true)
                                },
                                onMoveItem = container.playbackQueue::moveItem,
                                onRemoveItem = removeFullscreenQueueItem,
                                onDismiss = onDismiss,
                            )
                        }
                    },
                )
            }

            SharedPlayerSurfaceHost(
                activePlayback = container.activePlayback,
                stage = playerStage,
                stageVisible = stageVisible,
                detailStageVisible = detailStageVisible,
                miniStageVisible = miniStageVisible,
            )

            FloatingMiniPlayerOverlay(
                activePlayback = container.activePlayback,
                visible = showFloatingMiniPlayer && dockingVisit == null,
                bottomBarVisible = current.tab != null && feedChromeState.bottomBarVisible,
                onExpand = { snap, rect ->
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
                        downloadKey = snap.downloadKey,
                    )
                    container.activePlayback.unpinMiniPlayer()
                },
            )

            BackHandler(enabled = exiting != null && routes.size > 1, onBack = goBack)
            SmdafSheetHost(state = sheetHostState)
        }
    }
}

private const val ENABLE_APP_OAUTH_LOGIN = false

private class AppSessionTracker(
    var previousRoute: AppRoute,
    var hadBackgrounded: Boolean = false,
    var hadActiveVideoSession: Boolean = false,
)

private data class VideoTransitionHandoff(
    val fromVisit: Long,
    val toVisit: Long,
    val fromFrame: ImageBitmap? = null,
)

private data class CoveredVideoFreeze(
    val visit: Long,
    val frame: ImageBitmap,
)

private fun routeAnimationKey(route: AppRoute): String = when (route) {
    AppRoute.Following -> "following"
    AppRoute.AllSubscriptions -> "subscriptions"
    AppRoute.Search -> "search"
    AppRoute.Library -> "library"
    AppRoute.Downloads -> "downloads"
    is AppRoute.LibraryPage -> "library-${route.page}"
    is AppRoute.SearchResults -> "search-results"
    AppRoute.RecommendLab -> "recommend-lab"
    AppRoute.Settings -> "settings"
    is AppRoute.SettingsPage -> "settings-${route.category.name}"
    AppRoute.Login -> "login"
    is AppRoute.Video -> "video-${route.bvid}-${route.visit}"
    is AppRoute.Author -> "author-${route.mid}-${route.isSelf}"
    is AppRoute.FavoriteFolder -> "favorite-folder-${route.isSeason}-${route.folderId}"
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
    discoverViewModel: DiscoverViewModel,
    discoverDualColumn: Boolean,
    settingsViewModel: SettingsViewModel,
    onOpenVideo: (String, String) -> Unit,
    homeTopBarActions: (@Composable () -> Unit)?,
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
                HomeRootScreen(
                    homeViewModel = homeViewModel,
                    discoverViewModel = discoverViewModel,
                    discoverDualColumn = discoverDualColumn,
                    contentPadding = rootContentPadding,
                    chromeState = chromeState,
                    onOpenVideo = onOpenVideo,
                    onOpenAuthor = { mid, name, avatar ->
                        navigator.openAuthor(mid, name, avatar)
                    },
                    onLogin = navigator::openLogin,
                    onOpenAllSubscriptions = { navigator.push(AppRoute.AllSubscriptions) },
                    onOpenSearch = {
                        if (navigator.current != AppRoute.Search) navigator.push(AppRoute.Search)
                    },
                    topBarActions = homeTopBarActions,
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
                    viewModel = viewModel { pages.searchInput(createSavedStateHandle()) },
                    contentPadding = PaddingValues(bottom = navBottomInset),
                    onOpenSearchResults = navigator::openSearchResults,
                    onOpenVideo = onOpenVideo,
                    onOpenAuthor = { mid, name, avatar ->
                        navigator.openAuthor(mid, name, avatar)
                    },
                )
            }
            else -> {
                val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
                val libraryBackground = if (isDark) LibraryBackgroundDark else LibraryBackgroundLight
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = libraryBackground,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(
                                WindowInsets.statusBars.union(WindowInsets.displayCutout).only(
                                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                                ),
                            ),
                    ) {
                        LibraryEntry(
                            viewModel = viewModel(viewModelStoreOwner = rootOwner) {
                                pages.library(createSavedStateHandle())
                            },
                            page = (selected as? AppRoute.LibraryPage)?.page,
                            onOpenDownloads = { navigator.push(AppRoute.Downloads) },
                            onOpenPage = { navigator.push(AppRoute.LibraryPage(it)) },
                            onBack = { navigator.back() },
                            contentPadding = rootContentPadding,
                            onOpenVideo = onOpenVideo,
                            onOpenAuthor = navigator::openAuthor,
                            onOpenFavoriteFolder = { folder ->
                                navigator.openFavoriteFolder(
                                    AppRoute.FavoriteFolder(
                                        folderId = folder.id,
                                        title = folder.title,
                                        isCollected = folder.isCollected,
                                        isSeason = folder.isSeason,
                                        creatorName = folder.creatorName,
                                    ),
                                )
                            },
                            onLogin = navigator::openLogin,
                            onSettings = openSettings,
                        )
                    }
                }
            }
        }
    }
}
