package com.smdaf.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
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
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.ui.components.LocalIsTopRoute
import com.smdaf.app.ui.components.SlideTabPager
import com.smdaf.app.ui.components.SmdafPushPopHost
import com.smdaf.app.ui.components.switchToPage
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafIcons
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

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

    LaunchedEffect(current) {
        if (current == AppRoute.Settings) settingsViewModel.refreshAccount()
    }

    SmdafPushPopHost(
        backStack = routes,
        entryKey = ::routeAnimationKey,
        onPop = { container.navigator.back() },
        modifier = Modifier.fillMaxSize(),
    ) { route ->
        when (route) {
            is AppRoute.Video -> VideoEntry(
                container = container,
                bvid = route.bvid,
                blockedAuthorMid = route.blockedAuthorMid,
                initialCoverUrl = route.initialCoverUrl,
                autoPlay = route.autoPlay,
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
                container = container,
                homeViewModel = homeViewModel,
                searchViewModel = searchViewModel,
                libraryViewModel = libraryViewModel,
                settingsViewModel = settingsViewModel,
                onOpenPlaylist = openPlaylist,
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

/** 首页关注页自带 UP 主横向翻页，禁用根容器横滑以免左滑误切至发现页。 */
internal fun isRootPagerSwipeEnabled(
    selectedRoute: AppRoute,
    settledPage: Int,
    isHomeExpanded: Boolean,
    isLibrarySubPageOpen: Boolean,
): Boolean {
    if (selectedRoute == AppRoute.Following || settledPage == 0) return false
    if (isHomeExpanded || isLibrarySubPageOpen) return false
    return true
}

@Composable
private fun RootContent(
    selected: AppRoute,
    container: AppContainer,
    homeViewModel: HomeViewModel,
    searchViewModel: SearchViewModel,
    libraryViewModel: LibraryViewModel,
    settingsViewModel: SettingsViewModel,
    onOpenPlaylist: (PlaybackPlaylist, Int) -> Unit,
) {
    val openSettings = {
        settingsViewModel.refreshAccount()
        container.navigator.push(AppRoute.Settings)
    }
    val selectedIndex = ROOT_TABS.indexOf(selected).coerceAtLeast(0)
    val pagerState = rememberPagerState(
        initialPage = selectedIndex,
        pageCount = { ROOT_TABS.size },
    )
    val scope = rememberCoroutineScope()
    val activeRoute = ROOT_TABS.getOrElse(pagerState.targetPage) { selected }
    val hasExpandedCollection by remember(homeViewModel) {
        homeViewModel.state
            .map { it.expandedCollection != null }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val isLibrarySubPageOpen by remember(libraryViewModel) {
        libraryViewModel.state
            .map { it.activeSubPage != null }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val isHomeExpanded = activeRoute == AppRoute.Following && hasExpandedCollection
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(selectedIndex) {
        if (pagerState.targetPage != selectedIndex && !pagerState.isScrollInProgress) {
            pagerState.scrollToPage(selectedIndex)
        }
    }

    LaunchedEffect(pagerState.targetPage) {
        if (pagerState.targetPage != 1) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    val selectRootTab: (AppRoute) -> Unit = { target ->
        val targetIndex = ROOT_TABS.indexOf(target)
        if (targetIndex >= 0) {
            scope.launch { pagerState.switchToPage(targetIndex) }
        }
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
                .then(
                    if (!isHomeExpanded) {
                        Modifier.consumeWindowInsets(
                            WindowInsets.navigationBars.only(WindowInsetsSides.Bottom),
                        )
                    } else {
                        Modifier
                    },
                ),
        ) {
            val isRootTop = LocalIsTopRoute.current
            SlideTabPager(
                pagerState = pagerState,
                onPageSettled = { page ->
                    val target = ROOT_TABS.getOrNull(page) ?: return@SlideTabPager
                    if (container.navigator.current in ROOT_TABS && container.navigator.current != target) {
                        container.navigator.selectRoot(target)
                    }
                },
                userScrollEnabled = isRootPagerSwipeEnabled(
                    selectedRoute = selected,
                    settledPage = pagerState.settledPage,
                    isHomeExpanded = isHomeExpanded,
                    isLibrarySubPageOpen = isLibrarySubPageOpen,
                ),
                beyondViewportPageCount = 1,
                key = { page -> ROOT_TABS[page]::class.simpleName ?: page },
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                CompositionLocalProvider(LocalIsTopRoute provides (isRootTop && pagerState.currentPage == page)) {
                    when (ROOT_TABS[page]) {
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
                                onOpenPlaylist = onOpenPlaylist,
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

        val motion = LocalSmdafDesignTokens.current.motion
        AnimatedVisibility(
            visible = !isHomeExpanded,
            enter = fadeIn(tween(motion.standardFadeInMillis, easing = FastOutSlowInEasing)) +
                expandVertically(
                    expandFrom = Alignment.Top,
                    animationSpec = motion.spatialSpring(IntSize.VisibilityThreshold),
                ),
            exit = fadeOut(tween(motion.quickFadeMillis, easing = FastOutSlowInEasing)) +
                shrinkVertically(
                    shrinkTowards = Alignment.Top,
                    animationSpec = motion.quickSpatialSpring(IntSize.VisibilityThreshold),
                ),
        ) {
            RootBottomBar(
                selected = activeRoute,
                onSelectFollowing = { selectRootTab(AppRoute.Following) },
                onSelectSearch = { selectRootTab(AppRoute.Search) },
                onSelectLibrary = { selectRootTab(AppRoute.Library) },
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
