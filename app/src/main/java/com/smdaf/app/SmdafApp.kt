package com.smdaf.app

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.navigation3.ui.NavDisplay
import coil.compose.AsyncImage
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
import com.smdaf.app.feature.video.player.ActivePlaybackHost
import com.smdaf.app.feature.video.player.ActivePlaybackSnapshot
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.navigation.VideoTransitionSeed
import com.smdaf.app.ui.components.LocalIsTopRoute
import com.smdaf.app.ui.components.LocalLibraryStore
import com.smdaf.app.ui.components.LocalPrepareVideoTransition
import com.smdaf.app.ui.components.LocalPrepareVideoTransitionSeed
import com.smdaf.app.ui.components.SmdafNavHost
import com.smdaf.app.ui.components.sharedVideoCardBounds
import com.smdaf.app.ui.components.sharedVideoCoverBounds
import com.smdaf.app.ui.components.videoCardTransitionKey
import com.smdaf.app.ui.components.videoCoverTransitionKey
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private val ROOT_TABS: List<AppRoute> = listOf(
    AppRoute.Following,
    AppRoute.Search,
    AppRoute.Library,
)

@Composable
fun SmdafApp(container: AppContainer) {
    val routes by container.navigator.routes.collectAsStateWithLifecycle()
    val current = routes.last()
    val activePlaybackSnapshot by container.activePlayback.snapshot.collectAsStateWithLifecycle()
    val homeViewModel = rememberHomeViewModel(container)
    val searchViewModel = rememberSearchViewModel(container)
    val recommendLabViewModel = rememberRecommendLabViewModel(container)
    val libraryViewModel = rememberLibraryViewModel(container)
    val settingsViewModel = rememberSettingsViewModel(container)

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

    // 当从视频页推入其他非根页面（如作者页、设置、登录）时暂停，回到根页则保持播放交由 MiniPlayerBar 承接
    LaunchedEffect(current) {
        if (current == AppRoute.Settings) settingsViewModel.refreshAccount()
        if (current !is AppRoute.Video && current !in ROOT_TABS) {
            container.activePlayback.pauseForCover()
        }
    }

    // MiniPlayer 播放期间周期刷新底部细进度条
    LaunchedEffect(activePlaybackSnapshot.active, activePlaybackSnapshot.isPlaying, current) {
        if (activePlaybackSnapshot.active && activePlaybackSnapshot.isPlaying && current !is AppRoute.Video) {
            while (isActive) {
                container.activePlayback.syncProgressFromPlayer()
                delay(500)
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

    val motion = LocalSmdafDesignTokens.current.motion
    val sharedVideoMetadata = remember(motion) {
        NavDisplay.transitionSpec {
            fadeIn(tween(motion.quickFadeMillis, easing = FastOutSlowInEasing)) togetherWith
                fadeOut(
                    animationSpec = tween(motion.standardFadeOutMillis, easing = FastOutSlowInEasing),
                    targetAlpha = 0.88f,
                )
        } + NavDisplay.popTransitionSpec {
            fadeIn(
                animationSpec = tween(motion.standardFadeInMillis, easing = FastOutSlowInEasing),
                initialAlpha = 0.88f,
            ) togetherWith
                fadeOut(tween(motion.quickFadeMillis, easing = FastOutSlowInEasing))
        } + NavDisplay.predictivePopTransitionSpec { _ ->
            fadeIn(
                animationSpec = tween(motion.standardFadeInMillis, easing = FastOutSlowInEasing),
                initialAlpha = 0.88f,
            ) togetherWith
                fadeOut(tween(motion.quickFadeMillis, easing = FastOutSlowInEasing))
        }
    }

    CompositionLocalProvider(
        LocalPrepareVideoTransition provides container.navigator::prepareVideoTransition,
        LocalPrepareVideoTransitionSeed provides container.navigator::prepareVideoTransition,
        LocalLibraryStore provides container.library,
    ) {
        SmdafNavHost(
            backStack = routes,
            entryKey = ::routeAnimationKey,
            onPop = { container.navigator.back() },
            entryMetadata = { route ->
                if (route is AppRoute.Video && route.hasSharedBoundsTransition) {
                    sharedVideoMetadata
                } else {
                    emptyMap()
                }
            },
            transparentContainer = { route ->
                route is AppRoute.Video && route.hasSharedBoundsTransition
            },
            modifier = Modifier.fillMaxSize(),
        ) { route ->
            when (route) {
                is AppRoute.Video -> VideoEntry(
                    container = container,
                    bvid = route.bvid,
                    blockedAuthorMid = route.blockedAuthorMid,
                    initialCoverUrl = route.initialCoverUrl,
                    autoPlay = route.autoPlay,
                    sharedTransitionKey = route.effectiveCoverTransitionKey,
                    coverPlaceholderKey = route.effectiveCoverPlaceholderKey,
                    transitionSeed = route.transitionSeed,
                    onBack = { container.navigator.back() },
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
                    isVideoTop = current is AppRoute.Video,
                    container = container,
                    homeViewModel = homeViewModel,
                    searchViewModel = searchViewModel,
                    libraryViewModel = libraryViewModel,
                    settingsViewModel = settingsViewModel,
                    miniPlayback = activePlaybackSnapshot,
                    onExpandMiniPlayer = { snap ->
                        container.navigator.prepareVideoTransition(
                            bvid = snap.bvid,
                            seed = VideoTransitionSeed(
                                title = snap.title,
                                creatorName = snap.creatorName,
                                creatorId = snap.creatorId,
                                creatorAvatar = snap.creatorAvatar,
                                publishedAtEpochSeconds = snap.publishedAtEpochSeconds,
                                viewCount = snap.viewCount,
                                cardTransitionKey = videoCardTransitionKey(MINI_PLAYER_SCENE, snap.bvid),
                                coverTransitionKey = videoCoverTransitionKey(MINI_PLAYER_SCENE, snap.bvid),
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
}

private const val MINI_PLAYER_SCENE = "miniplayer"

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
    isVideoTop: Boolean,
    container: AppContainer,
    homeViewModel: HomeViewModel,
    searchViewModel: SearchViewModel,
    libraryViewModel: LibraryViewModel,
    settingsViewModel: SettingsViewModel,
    miniPlayback: ActivePlaybackSnapshot,
    onExpandMiniPlayer: (ActivePlaybackSnapshot) -> Unit,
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
    }

    val selectRootTab: (AppRoute) -> Unit = { target ->
        container.navigator.selectRoot(target)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .consumeWindowInsets(
                    WindowInsets.navigationBars.only(WindowInsetsSides.Bottom),
                ),
        ) {
            val isRootTop = LocalIsTopRoute.current
            Crossfade(
                targetState = selected,
                animationSpec = tween(durationMillis = motion.quickFadeMillis),
                label = "root-tab-crossfade",
                modifier = Modifier.fillMaxSize(),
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
                                    contentPadding = PaddingValues(0.dp),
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
                                    contentPadding = PaddingValues(0.dp),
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
                                    contentPadding = PaddingValues(0.dp),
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
        }

        AnimatedVisibility(
            visible = miniPlayback.active,
        ) {
            MiniPlayerBar(
                snapshot = miniPlayback,
                activePlayback = container.activePlayback,
                canRenderLiveSurface = !isVideoTop,
                onExpand = { onExpandMiniPlayer(miniPlayback) },
                onTogglePlayPause = container.activePlayback::togglePlayPause,
                onClose = container.activePlayback::stopAndClear,
            )
        }

        RootBottomBar(
            selected = selected,
            onSelectFollowing = { selectRootTab(AppRoute.Following) },
            onSelectSearch = { selectRootTab(AppRoute.Search) },
            onSelectLibrary = { selectRootTab(AppRoute.Library) },
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun MiniPlayerBar(
    snapshot: ActivePlaybackSnapshot,
    activePlayback: ActivePlaybackHost,
    canRenderLiveSurface: Boolean,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onClose: () -> Unit,
) {
    val cardKey = videoCardTransitionKey(MINI_PLAYER_SCENE, snapshot.bvid)
    val coverKey = videoCoverTransitionKey(MINI_PLAYER_SCENE, snapshot.bvid)

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .sharedVideoCardBounds(transitionKey = cardKey, clipShape = RectangleShape)
            .clickable(onClick = onExpand),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .aspectRatio(16f / 9f)
                        .sharedVideoCoverBounds(transitionKey = coverKey, clipShape = RectangleShape)
                        .background(Color.Black),
                ) {
                    if (snapshot.coverUrl.isNotBlank()) {
                        AsyncImage(
                            model = snapshot.coverUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    if (canRenderLiveSurface && snapshot.isActivelyShowingVideo) {
                        activePlayback.movablePlayerSurface(
                            Modifier.fillMaxSize(),
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = snapshot.title.ifBlank { snapshot.bvid },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (snapshot.creatorName.isNotBlank()) {
                        Text(
                            text = snapshot.creatorName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                IconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = if (snapshot.playWhenReady) SmdafIcons.Pause else SmdafIcons.Play,
                        contentDescription = if (snapshot.playWhenReady) "暂停" else "播放",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = SmdafIcons.Close,
                        contentDescription = "关闭播放器",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            LinearProgressIndicator(
                progress = { snapshot.progressFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
                drawStopIndicator = {},
                gapSize = 0.dp,
            )
        }
    }
}

@Composable
private fun RootBottomBar(
    selected: AppRoute,
    onSelectFollowing: () -> Unit,
    onSelectSearch: () -> Unit,
    onSelectLibrary: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                ),
        ) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.30f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactBottomNavItem(
                    selected = selected == AppRoute.Following,
                    icon = SmdafIcons.Home,
                    label = "关注",
                    onClick = onSelectFollowing,
                )
                CompactBottomNavItem(
                    selected = selected == AppRoute.Search,
                    icon = SmdafIcons.Discover,
                    label = "发现",
                    onClick = onSelectSearch,
                )
                CompactBottomNavItem(
                    selected = selected == AppRoute.Library,
                    icon = SmdafIcons.Profile,
                    label = "我的",
                    onClick = onSelectLibrary,
                )
            }
        }
    }
}

@Composable
private fun RowScope.CompactBottomNavItem(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val tint = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(
        modifier = Modifier
            .weight(1f)
            .height(54.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    else Color.Transparent,
                )
                .padding(horizontal = 14.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = label,
            fontSize = 10.5.sp,
            lineHeight = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = tint,
            maxLines = 1,
        )
    }
}
