package com.smdaf.app.feature.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafFrostedTopBar
import com.smdaf.app.ui.designsystem.SmdafMotion
import com.smdaf.app.ui.designsystem.SmdafPullToRefreshBox
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun FollowingScreen(
    viewModel: HomeViewModel,
    contentPadding: PaddingValues,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
    onLogin: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onSettings: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val latestState by rememberUpdatedState(state)
    var lastTriggeredSectionCount by remember(state.lastRefreshedEpochMillis) { mutableIntStateOf(-1) }
    val tokens = LocalSmdafDesignTokens.current
    val density = LocalDensity.current
    val containerWidthPx = LocalWindowInfo.current.containerSize.width
    val screenWidth = with(density) { containerWidthPx.toDp() }
    val horizontalInsets = tokens.spacing.pageHorizontal * 2 + tokens.spacing.cardInnerHorizontal * 2
    val heroCoverWidth = (screenWidth - horizontalInsets).coerceAtLeast(180.dp)
    val heroCoverHeight = heroCoverWidth * 9f / 16f

    BackHandler(enabled = state.expandedSectionKey != null) {
        viewModel.collapseAuthor()
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collect(viewModel::setListScrolling)
    }

    LaunchedEffect(listState, state.loggedIn, state.lastRefreshedEpochMillis) {
        if (!state.loggedIn) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val total = info.totalItemsCount
            val current = latestState
            val count = current.authorSections.size
            val shouldTrigger = current.loggedIn &&
                current.followingHasMore &&
                !current.loadingMoreFollowing &&
                !current.refreshing &&
                total > 0 &&
                lastVisible >= total - 6 &&
                count != lastTriggeredSectionCount
            if (shouldTrigger) count else -1
        }
            .distinctUntilChanged()
            .filter { it >= 0 }
            .collect { count ->
                lastTriggeredSectionCount = count
                viewModel.loadMoreFollowing()
            }
    }

    SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = state.expandedSectionKey,
            contentKey = { it ?: "__wallet_stack__" },
            transitionSpec = {
                if (targetState != null) {
                    val enter = fadeIn(tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing))
                    val exit = fadeOut(tween(SmdafMotion.StandardFadeOutMillis, easing = FastOutSlowInEasing)) +
                        scaleOut(
                            targetScale = 0.975f,
                            animationSpec = tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing),
                        )
                    enter.togetherWith(exit).apply {
                        targetContentZIndex = 2f
                    }
                } else {
                    val enter = fadeIn(tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing)) +
                        scaleIn(
                            initialScale = 0.975f,
                            animationSpec = tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing),
                        )
                    val exit = fadeOut(tween(SmdafMotion.StandardFadeOutMillis, easing = FastOutSlowInEasing))
                    enter.togetherWith(exit).apply {
                        targetContentZIndex = 0f
                    }
                }
            },
            label = "following-author-expand",
        ) { expandedKey ->
            if (expandedKey == null) {
                val stackHazeState = rememberHazeState()
                val statusBarTop = WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
                    .asPaddingValues()
                    .calculateTopPadding()
                val bottomSafeInset = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
                    .asPaddingValues()
                    .calculateBottomPadding()
                var topBarHeightPx by remember { mutableIntStateOf(0) }
                val topBarHeightDp = if (topBarHeightPx > 0) {
                    with(density) { topBarHeightPx.toDp() }
                } else {
                    statusBarTop + 48.dp
                }
                val headerFrostedFractionTarget by remember {
                    derivedStateOf {
                        if (listState.firstVisibleItemIndex > 0) 1f
                        else (listState.firstVisibleItemScrollOffset / 36f).coerceIn(0f, 1f)
                    }
                }
                val headerFrostedFraction by animateFloatAsState(
                    targetValue = headerFrostedFractionTarget,
                    animationSpec = tween(durationMillis = SmdafMotion.QuickFadeMillis),
                    label = "following-header-frosted",
                )

                Box(modifier = Modifier.fillMaxSize()) {
                    SmdafPullToRefreshBox(
                        isRefreshing = state.refreshing && state.authorSections.isNotEmpty(),
                        onRefresh = {
                            lastTriggeredSectionCount = -1
                            viewModel.refresh()
                        },
                        hazeState = stackHazeState,
                        topIndicatorPadding = topBarHeightDp,
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                    ) {
                        WalletAuthorFeedList(
                            state = state,
                            listState = listState,
                            topPadding = topBarHeightDp + 8.dp,
                            bottomPadding = contentPadding.calculateBottomPadding() + bottomSafeInset + 20.dp,
                            horizontalPadding = tokens.spacing.pageHorizontal,
                            onLogin = onLogin,
                            onRefresh = {
                                lastTriggeredSectionCount = -1
                                viewModel.refresh()
                            },
                            onLoadMoreFollowing = viewModel::loadMoreFollowing,
                            modifier = Modifier
                                .fillMaxSize()
                                .hazeSource(state = stackHazeState),
                            walletCard = { section, cardKey, hasPreviousCard, hasNextCard ->
                                FollowingAuthorWalletCard(
                                    sharedTransitionScope = this@SharedTransitionLayout,
                                    animatedVisibilityScope = this@AnimatedContent,
                                    section = section,
                                    listState = listState,
                                    itemKey = cardKey,
                                    heroCoverWidth = heroCoverWidth,
                                    heroCoverHeight = heroCoverHeight,
                                    hasPreviousCard = hasPreviousCard,
                                    hasNextCard = hasNextCard,
                                    isListScrolling = { listState.isScrollInProgress },
                                    onExpandAuthor = { viewModel.expandAuthor(section.sectionKey) },
                                    onOpenVideo = onOpenVideo,
                                    onEnsurePreview = { viewModel.ensureAuthorPreview(section.mid) },
                                )
                            },
                        )
                    }

                    SmdafFrostedTopBar(
                        hazeState = stackHazeState,
                        frostedFraction = headerFrostedFraction,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .onSizeChanged { topBarHeightPx = it.height },
                    ) {
                        FollowingHeader()
                    }
                }
            } else {
                val expandedSection = state.authorSections.firstOrNull { it.sectionKey == expandedKey }
                if (expandedSection == null) {
                    LaunchedEffect(expandedKey) {
                        viewModel.collapseAuthor()
                    }
                } else {
                    ExpandedAuthorSheet(
                        sharedTransitionScope = this@SharedTransitionLayout,
                        animatedVisibilityScope = this@AnimatedContent,
                        section = expandedSection,
                        heroCoverWidth = heroCoverWidth,
                        heroCoverHeight = heroCoverHeight,
                        onCollapse = viewModel::collapseAuthor,
                        onOpenVideo = onOpenVideo,
                        onOpenAuthor = {
                            if (expandedSection.mid > 0L) {
                                onOpenAuthor(
                                    expandedSection.mid,
                                    expandedSection.creatorName,
                                    expandedSection.creatorAvatar,
                                )
                            }
                        },
                        onLoadMore = { viewModel.loadMoreAuthorVideos(expandedSection.mid) },
                    )
                }
            }
        }
    }
}

@Composable
private fun WalletAuthorFeedList(
    state: HomeUiState,
    listState: LazyListState,
    topPadding: Dp,
    bottomPadding: Dp,
    horizontalPadding: Dp,
    onLogin: () -> Unit,
    onRefresh: () -> Unit,
    onLoadMoreFollowing: () -> Unit,
    modifier: Modifier = Modifier,
    walletCard: @Composable (FollowingAuthorSection, String, Boolean, Boolean) -> Unit,
) {
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(
            start = horizontalPadding,
            end = horizontalPadding,
            top = topPadding,
            bottom = bottomPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(0.dp),
        flingBehavior = ScrollableDefaults.flingBehavior(),
    ) {
        if (state.error != null) {
            item(key = "following-error", contentType = "error") {
                MessagePanel(
                    title = "暂时没有同步成功",
                    detail = state.error,
                    actionLabel = "重试",
                    onAction = onRefresh,
                )
                Spacer(Modifier.height(12.dp))
            }
        }

        when {
            state.checkingAccount -> item(key = "following-checking", contentType = "loading") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 44.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
            !state.loggedIn -> item(key = "following-login-prompt", contentType = "empty") {
                EmptyCanvas(
                    title = "登录后查看关注更新",
                    actionLabel = "登录 B 站",
                    onAction = onLogin,
                )
            }
            state.authorSections.isEmpty() && state.refreshing -> item(key = "following-initial-loading", contentType = "loading") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 44.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
            state.authorSections.isEmpty() -> item(key = "following-empty", contentType = "empty") {
                EmptyCanvas(title = "暂无关注更新")
            }
            else -> {
                itemsIndexed(
                    items = state.authorSections,
                    key = { _, section -> "author-card-${section.sectionKey}" },
                    contentType = { _, _ -> "author-card" },
                ) { authorIndex, section ->
                    val cardKey = "author-card-${section.sectionKey}"
                    val hasPreviousCard = authorIndex > 0
                    val hasNextCard = authorIndex < state.authorSections.lastIndex
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zIndex((authorIndex + 1).toFloat())
                            .walletCardOverlap(overlapDp = WALLET_CARD_OVERLAP, enabled = hasNextCard)
                            .walletBookmarkMotion(listState = listState, itemKey = cardKey),
                    ) {
                        walletCard(section, cardKey, hasPreviousCard, hasNextCard)
                    }
                }

                if (state.followingHasMore) {
                    item(key = "following-load-more", contentType = "load-more") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                                .height(52.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (state.loadingMoreFollowing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                TextButton(onClick = onLoadMoreFollowing) {
                                    Text(
                                        text = "加载更多关注作者",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FollowingHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "关注更新",
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
    }
}
