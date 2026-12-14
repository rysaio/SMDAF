package com.smdaf.app.feature.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.FEED_CARD_SPACING
import com.smdaf.app.ui.components.FEED_COVERS_AHEAD
import com.smdaf.app.ui.components.PrefetchFeedCovers
import com.smdaf.app.ui.components.rememberFollowingFling
import com.smdaf.app.ui.components.FeedChromeState
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.components.YouTubeVideoCard
import com.smdaf.app.ui.components.YouTubeVideoCardSkeleton
import com.smdaf.app.ui.components.youTubeVideoCardContainerColor
import com.smdaf.app.ui.components.rememberFeedChromeNestedScroll
import com.smdaf.app.ui.components.rememberFeedListState
import com.smdaf.app.ui.components.shouldCollapseTopBar
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.FollowingFeedHazeKey
import com.smdaf.app.ui.designsystem.LocalFeedHazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

internal const val UNSELECTED_AUTHOR_ALPHA = 0.95f
internal const val FOLLOWING_LOAD_MORE_REMAINING_THRESHOLD = 12
internal const val FOLLOWING_LOAD_MORE_MIN_VISIBLE_INDEX = 29

/**
 * 判定点击顶部头像切换关注页标签时的水平轻滑方向：
 * - 目标在右侧返回 `+1`（新列表自右向左轻滑入场）；
 * - 目标在左侧返回 `-1`（新列表自左向右轻滑入场）；
 * - 同位或越界返回 `0`（仅快速淡入淡出）。
 */
internal fun resolveFeedTabSlideDirection(fromIndex: Int, toIndex: Int): Int = when {
    fromIndex < 0 || toIndex < 0 || fromIndex == toIndex -> 0
    toIndex > fromIndex -> 1
    else -> -1
}

private data class FollowingTabTarget(
    val sectionKey: String,
    val index: Int,
)

@Composable
fun FollowingScreen(
    viewModel: HomeViewModel,
    contentPadding: PaddingValues,
    chromeState: FeedChromeState? = null,
    topChromeHeight: Dp = 0.dp,
    isActive: Boolean = true,
    horizontalPagerEnabled: Boolean = false,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
    onLogin: () -> Unit,
    onOpenAllSubscriptions: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    FollowingScreenContent(
        state = state,
        contentPadding = contentPadding,
        chromeState = chromeState,
        topChromeHeight = topChromeHeight,
        isActive = isActive,
        horizontalPagerEnabled = horizontalPagerEnabled,
        onRefresh = { viewModel.refresh(forceRefresh = true) },
        onRefreshAuthor = viewModel::refreshAuthor,
        onRefreshCurrentSection = viewModel::refreshCurrentSection,
        onSelectAuthor = viewModel::selectAuthor,
        onLoadMoreFollowing = viewModel::loadMoreFollowing,
        onLoadMoreDynamicFeed = viewModel::loadMoreDynamicFeed,
        onLoadMoreAuthorVideos = viewModel::loadMoreAuthorVideos,
        onOpenVideo = onOpenVideo,
        onOpenAuthor = onOpenAuthor,
        onOpenAllSubscriptions = onOpenAllSubscriptions,
        onLogin = onLogin,
    )
}

@Composable
fun AllSubscriptionsEntry(
    viewModel: HomeViewModel,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var groupSheetVisible by remember { mutableStateOf(false) }
    var editingGroupId by remember { mutableStateOf<Long?>(null) }

    AllSubscriptionsPanel(
        creators = state.allKnownCreators,
        groups = state.creatorGroups,
        unfollowedMids = state.unfollowedCreatorMids,
        followBusyMids = state.followBusyMids,
        followActionError = state.followActionError,
        followingHasMore = state.followingHasMore,
        loadingMoreFollowing = state.loadingMoreFollowing,
        bottomPadding = contentPadding.calculateBottomPadding(),
        onDismiss = onBack,
        onOpenAuthor = onOpenAuthor,
        onToggleFollow = viewModel::toggleCreatorFollow,
        onClearFollowError = viewModel::clearFollowActionError,
        onOpenGroupManager = { targetGroupId ->
            editingGroupId = targetGroupId
            groupSheetVisible = true
        },
        onCreateGroup = { name -> viewModel.createCreatorGroup(name) },
        onToggleGroupMember = viewModel::toggleCreatorGroupMember,
        onLoadMoreFollowing = viewModel::loadMoreFollowing,
    )

    if (groupSheetVisible) {
        CreatorGroupSheet(
            groups = state.creatorGroups,
            creators = state.allKnownCreators,
            followingHasMore = state.followingHasMore,
            loadingMoreFollowing = state.loadingMoreFollowing,
            initialEditingGroupId = editingGroupId,
            onCreateGroup = { name -> viewModel.createCreatorGroup(name) },
            onRenameGroup = viewModel::renameCreatorGroup,
            onDeleteGroup = viewModel::deleteCreatorGroup,
            onToggleMember = viewModel::toggleCreatorGroupMember,
            onLoadMoreFollowing = viewModel::loadMoreFollowing,
            onDismiss = {
                groupSheetVisible = false
                editingGroupId = null
            },
        )
    }
}

@Composable
internal fun FollowingScreenContent(
    state: HomeUiState,
    contentPadding: PaddingValues,
    chromeState: FeedChromeState? = null,
    topChromeHeight: Dp = 0.dp,
    isActive: Boolean = true,
    horizontalPagerEnabled: Boolean = false,
    onRefresh: () -> Unit,
    onRefreshAuthor: (Long) -> Unit = { _ -> onRefresh() },
    onRefreshCurrentSection: () -> Unit = onRefresh,
    onSelectAuthor: (String) -> Unit,
    onLoadMoreFollowing: () -> Unit,
    onLoadMoreDynamicFeed: () -> Unit,
    onLoadMoreAuthorVideos: (Long) -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onOpenAllSubscriptions: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenGroupManager: (Long?) -> Unit = {},
    onLogin: () -> Unit,
) {
    val authorRowState = rememberLazyListState()
    val latestState by rememberUpdatedState(state)
    val latestOnLoadMoreAuthorVideos by rememberUpdatedState(onLoadMoreAuthorVideos)
    var lastTriggeredAuthorCount by rememberSaveable(state.lastRefreshedEpochMillis) { mutableIntStateOf(-1) }

    val selectedAuthorIndex = remember(state.authorSections, state.selectedAuthorKey) {
        if (state.authorSections.isEmpty()) {
            -1
        } else {
            state.authorSections.indexOfFirst { it.sectionKey == state.selectedAuthorKey }
                .takeIf { it >= 0 } ?: 0
        }
    }
    val activeAuthor = state.authorSections.getOrNull(selectedAuthorIndex)

    LaunchedEffect(activeAuthor?.sectionKey) {
        val targetAuthor = activeAuthor ?: return@LaunchedEffect
        if (targetAuthor.kind == FollowingTabKind.AUTHOR &&
            targetAuthor.mid > 0L &&
            targetAuthor.videos.isEmpty() &&
            targetAuthor.hasMore &&
            !targetAuthor.loadingMore &&
            targetAuthor.nextPage == 1 &&
            targetAuthor.error == null
        ) {
            latestOnLoadMoreAuthorVideos(targetAuthor.mid)
        }
    }

    LaunchedEffect(authorRowState, state.loggedIn, state.lastRefreshedEpochMillis) {
        if (!state.loggedIn) return@LaunchedEffect
        snapshotFlow {
            val info = authorRowState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val total = info.totalItemsCount
            val current = latestState
            val count = current.authorSections.size
            val nearStripEnd = total > 0 && lastVisible >= total - 4
            val shouldTrigger = current.loggedIn &&
                current.followingHasMore &&
                !current.loadingMoreFollowing &&
                !current.refreshing &&
                nearStripEnd &&
                count != lastTriggeredAuthorCount
            if (shouldTrigger) count else -1
        }
            .distinctUntilChanged()
            .filter { it >= 0 }
            .collect { count ->
                lastTriggeredAuthorCount = count
                onLoadMoreFollowing()
            }
    }

    HomeFeedContent(
        state = state,
        activeAuthorIndex = selectedAuthorIndex,
        activeAuthor = activeAuthor,
        authorRowState = authorRowState,
        contentPadding = contentPadding,
        chromeState = chromeState,
        topChromeHeight = topChromeHeight,
        isActive = isActive,
        horizontalPagerEnabled = horizontalPagerEnabled,
        onRefresh = {
            lastTriggeredAuthorCount = -1
            onRefresh()
        },
        onRefreshAuthor = onRefreshAuthor,
        onRefreshCurrentSection = onRefreshCurrentSection,
        onSelectAuthor = onSelectAuthor,
        onLoadMoreDynamicFeed = onLoadMoreDynamicFeed,
        onLoadMoreAuthorVideos = onLoadMoreAuthorVideos,
        onOpenVideo = onOpenVideo,
        onOpenAuthor = onOpenAuthor,
        onOpenAllSubscriptions = onOpenAllSubscriptions,
        onLogin = onLogin,
    )
}

@Composable
private fun HomeFeedContent(
    state: HomeUiState,
    activeAuthorIndex: Int,
    activeAuthor: FollowingAuthorSection?,
    authorRowState: LazyListState,
    contentPadding: PaddingValues,
    chromeState: FeedChromeState?,
    topChromeHeight: Dp,
    isActive: Boolean,
    horizontalPagerEnabled: Boolean,
    onRefresh: () -> Unit,
    onRefreshAuthor: (Long) -> Unit,
    onRefreshCurrentSection: () -> Unit,
    onSelectAuthor: (String) -> Unit,
    onLoadMoreDynamicFeed: () -> Unit,
    onLoadMoreAuthorVideos: (Long) -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onOpenAllSubscriptions: () -> Unit,
    onLogin: () -> Unit,
) {
    val saveableStateHolder = rememberSaveableStateHolder()
    val feedHazeState = LocalFeedHazeState.current ?: rememberHazeState()
    val showAuthorStrip = state.loggedIn && state.authorSections.isNotEmpty()
    val activeAuthorKey = activeAuthor?.sectionKey

    val stripState = chromeState ?: remember { FeedChromeState() }
    var scrollToTopKey by remember { mutableStateOf("") }
    var scrollToTopNonce by rememberSaveable { mutableIntStateOf(0) }
    var lastHandledBottomNonce by remember { mutableIntStateOf(chromeState?.homeReselectNonce ?: 0) }

    val triggerScrollToTopAndRefresh: (FollowingAuthorSection?) -> Unit = { target ->
        if (target != null) {
            scrollToTopKey = target.sectionKey
            scrollToTopNonce += 1
            stripState.updateFollowingStripVisible(true)
            chromeState?.showBottomBar()
            if (target.kind == FollowingTabKind.AUTHOR && target.mid > 0L) {
                onRefreshAuthor(target.mid)
            } else {
                onRefresh()
            }
        } else {
            onRefreshCurrentSection()
        }
    }

    // 底栏首页键重选：仅当前关注页可见时回顶并刷新；发现页激活时由发现页自行处理。
    val currentBottomNonce = chromeState?.homeReselectNonce ?: 0
    LaunchedEffect(currentBottomNonce, isActive) {
        if (currentBottomNonce > lastHandledBottomNonce) {
            lastHandledBottomNonce = currentBottomNonce
            if (isActive) triggerScrollToTopAndRefresh(activeAuthor)
        }
    }

    val statusTopInset = WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
        .asPaddingValues()
        .calculateTopPadding()
    val expandedTopOverlayHeight = statusTopInset + topChromeHeight +
        if (showAuthorStrip) TOP_STRIP_EXPANDED_HEIGHT else 0.dp
    val feedTopPadding = if (showAuthorStrip) expandedTopOverlayHeight + TOP_STRIP_CONTENT_GAP else expandedTopOverlayHeight
    val bottomPadding = contentPadding.calculateBottomPadding() + 18.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // 底层内容区作为顶栏微透模糊采样源，列表滚动时自然穿行于顶栏与底栏背后
        Box(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = feedHazeState, key = FollowingFeedHazeKey)
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        ) {
            when {
                state.checkingAccount || (state.authorSections.isEmpty() && state.refreshing) -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = expandedTopOverlayHeight, bottom = bottomPadding),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.5.dp)
                    }
                }
                !state.loggedIn && state.error == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = statusTopInset + 24.dp, bottom = bottomPadding),
                    ) {
                        EmptyCanvas(
                            title = "登录 B 站",
                            actionLabel = "登录",
                            onAction = onLogin,
                        )
                    }
                }
                state.authorSections.isEmpty() || activeAuthor == null -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = 16.dp,
                                end = 16.dp,
                                top = expandedTopOverlayHeight + 20.dp,
                                bottom = bottomPadding,
                            ),
                    ) {
                        if (state.error != null) {
                            MessagePanel(
                                title = "同步失败",
                                detail = state.error,
                                actionLabel = "重试",
                                onAction = onRefresh,
                            )
                        } else {
                            EmptyCanvas(title = "暂无关注")
                        }
                    }
                }
                else -> {
                    val motion = LocalSmdafDesignTokens.current.motion
                    AnimatedContent(
                        targetState = FollowingTabTarget(
                            sectionKey = activeAuthor.sectionKey,
                            index = activeAuthorIndex,
                        ),
                        contentKey = { it.sectionKey },
                        transitionSpec = {
                            val direction = resolveFeedTabSlideDirection(
                                fromIndex = initialState.index,
                                toIndex = targetState.index,
                            )
                            val enterFade = fadeIn(
                                animationSpec = tween(
                                    durationMillis = motion.quickFadeMillis,
                                    easing = FastOutSlowInEasing,
                                ),
                            )
                            val exitFade = fadeOut(
                                animationSpec = tween(
                                    durationMillis = 120,
                                    easing = FastOutSlowInEasing,
                                ),
                            )
                            val transform = if (direction == 0) {
                                enterFade togetherWith exitFade
                            } else {
                                (slideInHorizontally(
                                    animationSpec = tween(
                                        durationMillis = 190,
                                        easing = FastOutSlowInEasing,
                                    ),
                                ) { width -> direction * (width / 7) } + enterFade) togetherWith
                                    (slideOutHorizontally(
                                        animationSpec = tween(
                                            durationMillis = 150,
                                            easing = FastOutSlowInEasing,
                                        ),
                                    ) { width -> -direction * (width / 7) } + exitFade)
                            }
                            transform using SizeTransform(clip = true)
                        },
                        label = "following-tab-slide",
                        modifier = Modifier.fillMaxSize(),
                    ) { target ->
                        val section = state.authorSections.firstOrNull { it.sectionKey == target.sectionKey }
                            ?: return@AnimatedContent
                        val isTargetActive = target.sectionKey == activeAuthorKey
                        saveableStateHolder.SaveableStateProvider(key = target.sectionKey) {
                            AuthorVideosPage(
                                section = section,
                                isActivePage = isTargetActive,
                                chromeActive = isActive,
                                horizontalPagerEnabled = horizontalPagerEnabled,
                                homeError = state.error,
                                isRefreshing = state.refreshing && state.authorSections.isNotEmpty(),
                                topPadding = feedTopPadding,
                                refreshIndicatorTopPadding = expandedTopOverlayHeight,
                                bottomPadding = bottomPadding,
                                chromeState = stripState,
                                scrollToTopNonce = if (scrollToTopKey == target.sectionKey) scrollToTopNonce else 0,
                                onRefresh = {
                                    if (section.kind == FollowingTabKind.AUTHOR && section.mid > 0L) {
                                        onRefreshAuthor(section.mid)
                                    } else {
                                        onRefresh()
                                    }
                                },
                                onLoadMoreDynamicFeed = onLoadMoreDynamicFeed,
                                onLoadMoreAuthorVideos = onLoadMoreAuthorVideos,
                                onOpenVideo = onOpenVideo,
                                onOpenAuthor = onOpenAuthor,
                                onOpenAllSubscriptions = onOpenAllSubscriptions,
                            )
                        }
                    }
                }
            }
        }

        // 顶部微透模糊头像栏（与底层列表严格互为兄弟节点，支持 Haze 采样）
        if (showAuthorStrip) {
            FollowingTopStrip(
                authors = state.authorSections,
                selectedKey = activeAuthorKey,
                listState = authorRowState,
                loadingMore = state.loadingMoreFollowing,
                visible = stripState.followingStripVisible,
                hazeState = feedHazeState,
                topChromeHeight = topChromeHeight,
                onSelect = { section ->
                    chromeState?.showBottomBar()
                    onSelectAuthor(section.sectionKey)
                },
                onScrollToTop = { section -> triggerScrollToTopAndRefresh(section) },
                onOpenAllSubscriptions = onOpenAllSubscriptions,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topChromeHeight),
            )
        }
    }
}

internal class FollowingStripScroll(
    private val pastThreshold: () -> Boolean,
    private val setVisible: (Boolean) -> Unit,
) : NestedScrollConnection {
    private var startedAtTop = false
    private var wasPastThreshold = false
    private var collapsePending = false

    fun startTouch(atTop: Boolean) {
        startedAtTop = atTop
    }

    fun endTouch() {
        startedAtTop = false
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        wasPastThreshold = pastThreshold()
        return Offset.Zero
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (consumed.y < 0f && startedAtTop && source == NestedScrollSource.UserInput && !wasPastThreshold) {
            collapsePending = true
        }
        if (consumed.y < 0f && collapsePending && pastThreshold()) {
            setVisible(false)
            collapsePending = false
            startedAtTop = false
        } else if (consumed.y > 0f && !pastThreshold()) {
            setVisible(true)
        }
        return Offset.Zero
    }
}

private fun Modifier.followingStripScroll(scroll: FollowingStripScroll, isAtTop: () -> Boolean): Modifier =
    nestedScroll(scroll).pointerInput(scroll) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            scroll.startTouch(down.type == PointerType.Touch && isAtTop())
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                } while (event.changes.any { it.pressed })
            } finally {
                scroll.endTouch()
            }
        }
    }

@Composable
private fun AuthorVideosPage(
    section: FollowingAuthorSection,
    isActivePage: Boolean,
    chromeActive: Boolean,
    horizontalPagerEnabled: Boolean,
    homeError: String?,
    isRefreshing: Boolean,
    topPadding: Dp,
    refreshIndicatorTopPadding: Dp,
    bottomPadding: Dp,
    chromeState: FeedChromeState,
    scrollToTopNonce: Int,
    onRefresh: () -> Unit,
    onLoadMoreDynamicFeed: () -> Unit,
    onLoadMoreAuthorVideos: (Long) -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onOpenAllSubscriptions: () -> Unit,
) {
    val videoListState = rememberFeedListState()
    val density = LocalDensity.current
    // 首个视频顶部位于 topPadding 处，滚动量超过 topPadding 即越过屏幕顶部
    val collapseThresholdPx = remember(density, topPadding) { with(density) { topPadding.toPx() } }
    val active = isActivePage && chromeActive

    // 仅跨过首个视频顶部时触发一次布尔翻转，常规滑动期间保持零重组
    val shouldCollapse by remember(videoListState, collapseThresholdPx) {
        derivedStateOf {
            shouldCollapseTopBar(
                firstVisibleItemIndex = videoListState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = videoListState.firstVisibleItemScrollOffset,
                thresholdPx = collapseThresholdPx,
            )
        }
    }
    val isAtTop by remember(videoListState) {
        derivedStateOf {
            videoListState.firstVisibleItemIndex == 0 && videoListState.firstVisibleItemScrollOffset <= 4
        }
    }

    LaunchedEffect(active, chromeState, shouldCollapse) {
        if (active) chromeState.updateTopBarCollapsed(shouldCollapse)
    }

    LaunchedEffect(active, chromeState, isAtTop) {
        if (active && isAtTop) chromeState.showBottomBar()
    }

    var handledScrollRequest by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(isActivePage, scrollToTopNonce) {
        if (isActivePage && scrollToTopNonce > handledScrollRequest) {
            handledScrollRequest = scrollToTopNonce
            if (!isAtTop) videoListState.animateScrollToItem(0)
        }
    }

    val chromeNestedScroll = rememberFeedChromeNestedScroll(
        chromeState = if (active) chromeState else null,
        isAtTopProvider = { isAtTop },
    )
    val stripScroll = remember(videoListState, collapseThresholdPx, chromeState, active) {
        FollowingStripScroll({ shouldCollapse }, chromeState::updateFollowingStripVisible)
    }

    val titleBackground = youTubeVideoCardContainerColor()
    val isSingleAuthor = section.kind == FollowingTabKind.AUTHOR
    val awaitingInitialFetch = isSingleAuthor &&
        section.mid > 0L &&
        section.hasMore &&
        section.nextPage == 1 &&
        section.error == null
    val canLoadMore = when (section.kind) {
        FollowingTabKind.ALL, FollowingTabKind.GROUP ->
            section.hasMore && !section.loadingMore && homeError == null
        FollowingTabKind.AUTHOR ->
            section.mid > 0L && section.hasMore && !section.loadingMore && section.error == null
    }
    val triggerLoadMore: () -> Unit = {
        when (section.kind) {
            FollowingTabKind.ALL, FollowingTabKind.GROUP -> onLoadMoreDynamicFeed()
            FollowingTabKind.AUTHOR -> onLoadMoreAuthorVideos(section.mid)
        }
    }

    if (isActivePage && section.videos.isNotEmpty()) {
        PrefetchFeedCovers(videoListState, section.videos, headerCount = if (homeError == null) 0 else 1)
    }

    SmdafVerticalFeedList(
        state = videoListState,
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(chromeNestedScroll)
            .then(if (active) Modifier.followingStripScroll(stripScroll) { isAtTop } else Modifier),
        contentPadding = PaddingValues(
            top = topPadding,
            bottom = bottomPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(FEED_CARD_SPACING * (4f / 3f)),
        isRefreshing = isRefreshing || section.refreshing,
        onRefresh = onRefresh,
        refreshIndicatorTopPadding = refreshIndicatorTopPadding,
        loadMoreEnabled = canLoadMore,
        loadMoreBuffer = FOLLOWING_LOAD_MORE_REMAINING_THRESHOLD,
        loadMoreMinVisibleIndex = FOLLOWING_LOAD_MORE_MIN_VISIBLE_INDEX,
        onLoadMore = triggerLoadMore,
        blockHorizontalDragClick = !horizontalPagerEnabled,
        flingBehavior = rememberFollowingFling(),
    ) {
        if (homeError != null) {
            item(key = "home-error", contentType = "error") {
                MessagePanel(
                    title = "同步失败",
                    detail = homeError,
                    actionLabel = "重试",
                    onAction = onRefresh,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }

        when {
            section.videos.isEmpty() && (section.initialLoading || section.loadingMore || awaitingInitialFetch) -> {
                items(count = 2, key = { idx -> "video-skeleton-$idx" }) {
                    YouTubeVideoCardSkeleton(containerColor = titleBackground)
                }
            }
            section.videos.isEmpty() && section.error != null -> {
                item(key = "author-error", contentType = "error") {
                    MessagePanel(
                        title = "加载失败",
                        detail = section.error,
                        actionLabel = "重试",
                        onAction = { onLoadMoreAuthorVideos(section.mid) },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
            section.videos.isEmpty() && section.kind == FollowingTabKind.GROUP && section.memberMids.isEmpty() -> {
                item(key = "group-empty-members", contentType = "empty") {
                    EmptyCanvas(
                        title = "分类暂无 UP 主",
                        detail = "前往「全部」管理分类并勾选关注的 UP 主，即可在此聚合查看更新。",
                        actionLabel = "前往全部关注",
                        onAction = onOpenAllSubscriptions,
                    )
                }
            }
            section.videos.isEmpty() -> {
                item(key = "author-empty", contentType = "empty") {
                    EmptyCanvas(
                        title = if (section.kind == FollowingTabKind.GROUP) "近期暂无更新" else "暂无投稿",
                        actionLabel = if (section.kind == FollowingTabKind.GROUP && section.hasMore) "加载更早动态" else null,
                        onAction = if (section.kind == FollowingTabKind.GROUP && section.hasMore) onLoadMoreDynamicFeed else null,
                    )
                }
            }
            else -> {
                items(
                    items = section.videos,
                    key = { video -> "${section.sectionKey}:${video.bvid}" },
                    contentType = { "youtube-video-card" },
                ) { video ->
                    val resolvedCreatorId = video.creatorId.takeIf { it > 0L }
                        ?: if (isSingleAuthor) section.mid else 0L
                    val resolvedAvatar = video.creatorAvatar.ifBlank {
                        if (isSingleAuthor) section.creatorAvatar else ""
                    }
                    YouTubeVideoCard(
                        containerColor = titleBackground,
                        bvid = video.bvid,
                        title = video.title,
                        creatorName = video.creatorName,
                        creatorId = resolvedCreatorId,
                        creatorAvatar = resolvedAvatar,
                        coverUrl = video.coverUrl,
                        durationText = video.durationText,
                        publishedAtEpochSeconds = video.publishedAtEpochSeconds,
                        viewCount = video.viewCount,
                        transitionScene = "home:${section.sectionKey}",
                        onClick = { onOpenVideo(video.bvid, video.coverUrl) },
                        onCreatorClick = if (resolvedCreatorId > 0L) {
                            { onOpenAuthor(resolvedCreatorId, video.creatorName, resolvedAvatar) }
                        } else {
                            null
                        },
                    )
                }

                if (section.loadingMore) {
                    item(key = "section-loading-more", contentType = "loading-more") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                    }
                }
            }
        }
    }
}
