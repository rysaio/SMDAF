package com.smdaf.app.feature.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.designsystem.SmdafFrostedTopBar
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafMotion
import com.smdaf.app.ui.designsystem.SmdafPullToRefreshBox
import com.smdaf.app.ui.designsystem.computeWalletCarouselTransform
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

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
    val pagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { state.authorSections.size },
    )
    val latestState by rememberUpdatedState(state)
    var lastTriggeredSectionCount by remember(state.lastRefreshedEpochMillis) { mutableIntStateOf(-1) }
    val density = LocalDensity.current
    val containerWidthPx = LocalWindowInfo.current.containerSize.width
    val screenWidth = with(density) { containerWidthPx.toDp() }
    val cardWidth = (screenWidth * 0.78f).coerceIn(272.dp, 360.dp)
    val horizontalPeek = ((screenWidth - cardWidth) / 2f).coerceAtLeast(24.dp)
    val heroCoverWidth = (cardWidth - 28.dp).coerceAtLeast(180.dp)
    val heroCoverHeight = heroCoverWidth * 10f / 16f

    BackHandler(enabled = state.expandedSectionKey != null) {
        viewModel.collapseAuthor()
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.isScrollInProgress }
            .distinctUntilChanged()
            .collect(viewModel::setListScrolling)
    }

    // 居中卡片落定后补全多条近期视频列表，相邻卡片按需预热封面
    LaunchedEffect(pagerState, state.loggedIn, state.authorSections.size) {
        if (!state.loggedIn) return@LaunchedEffect
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { settled ->
                delay(150L)
                val sections = latestState.authorSections
                if (sections.isEmpty()) return@collect
                val safeIndex = settled.coerceIn(0, sections.lastIndex)
                val centerSection = sections[safeIndex]
                viewModel.ensureAuthorPreview(
                    mid = centerSection.mid,
                    minVideos = HomeViewModel.CARD_LIST_PREVIEW_COUNT,
                )
                listOf(safeIndex - 1, safeIndex + 1).forEach { neighbor ->
                    sections.getOrNull(neighbor)?.let { item ->
                        if (item.videos.isEmpty() && !item.previewLoaded) {
                            viewModel.ensureAuthorPreview(
                                mid = item.mid,
                                minVideos = HomeViewModel.COLLAPSED_PREVIEW_COUNT,
                            )
                        }
                    }
                }
            }
    }

    // 接近末尾时无感加载更多关注作者
    LaunchedEffect(pagerState, state.loggedIn, state.lastRefreshedEpochMillis) {
        if (!state.loggedIn) return@LaunchedEffect
        snapshotFlow {
            val current = latestState
            val total = current.authorSections.size
            val shouldTrigger = current.loggedIn &&
                current.followingHasMore &&
                !current.loadingMoreFollowing &&
                !current.refreshing &&
                total > 0 &&
                pagerState.currentPage >= total - 5 &&
                total != lastTriggeredSectionCount
            if (shouldTrigger) total else -1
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
            contentKey = { it ?: "__wallet_carousel__" },
            transitionSpec = {
                if (targetState != null) {
                    val enter = fadeIn(tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing))
                    val exit = fadeOut(tween(SmdafMotion.StandardFadeOutMillis, easing = FastOutSlowInEasing)) +
                        scaleOut(
                            targetScale = 0.96f,
                            animationSpec = tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing),
                        )
                    enter.togetherWith(exit).apply {
                        targetContentZIndex = 2f
                    }
                } else {
                    val enter = fadeIn(tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing)) +
                        scaleIn(
                            initialScale = 0.96f,
                            animationSpec = tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing),
                        )
                    val exit = fadeOut(tween(SmdafMotion.StandardFadeOutMillis, easing = FastOutSlowInEasing))
                    enter.togetherWith(exit).apply {
                        targetContentZIndex = 0f
                    }
                }
            },
            label = "following-wallet-expand",
        ) { expandedKey ->
            if (expandedKey == null) {
                WalletCarouselHomeContent(
                    sharedTransitionScope = this@SharedTransitionLayout,
                    animatedVisibilityScope = this@AnimatedContent,
                    state = state,
                    pagerState = pagerState,
                    horizontalPeek = horizontalPeek,
                    heroCoverWidth = heroCoverWidth,
                    heroCoverHeight = heroCoverHeight,
                    bottomBarPadding = contentPadding.calculateBottomPadding(),
                    onRefresh = {
                        lastTriggeredSectionCount = -1
                        viewModel.refresh()
                    },
                    onLogin = onLogin,
                    onExpandAuthor = viewModel::expandAuthor,
                )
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

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun WalletCarouselHomeContent(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    state: HomeUiState,
    pagerState: PagerState,
    horizontalPeek: Dp,
    heroCoverWidth: Dp,
    heroCoverHeight: Dp,
    bottomBarPadding: Dp,
    onRefresh: () -> Unit,
    onLogin: () -> Unit,
    onExpandAuthor: (String) -> Unit,
) {
    val stackHazeState = rememberHazeState()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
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
        statusBarTop + 52.dp
    }

    val activeSection = state.authorSections.getOrNull(
        pagerState.currentPage.coerceIn(0, (state.authorSections.size - 1).coerceAtLeast(0)),
    )
    val activeCoverUrl = activeSection?.videos?.firstOrNull()?.coverUrl.orEmpty()

    Box(modifier = Modifier.fillMaxSize()) {
        // 浅灰 / 深色模糊背景氛围层
        WalletAmbientBackdrop(
            coverUrl = activeCoverUrl,
            modifier = Modifier.fillMaxSize(),
        )

        SmdafPullToRefreshBox(
            isRefreshing = state.refreshing && state.authorSections.isNotEmpty(),
            onRefresh = onRefresh,
            hazeState = stackHazeState,
            topIndicatorPadding = topBarHeightDp,
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(state = stackHazeState),
            ) {
                when {
                    state.checkingAccount || (state.authorSections.isEmpty() && state.refreshing) -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                    !state.loggedIn -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(top = topBarHeightDp + 16.dp, bottom = bottomBarPadding + bottomSafeInset),
                        ) {
                            if (state.error != null) {
                                MessagePanel(
                                    title = "暂时没有同步成功",
                                    detail = state.error,
                                    actionLabel = "重试",
                                    onAction = onRefresh,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                            EmptyCanvas(
                                title = "登录后查看关注更新",
                                actionLabel = "登录 B 站",
                                onAction = onLogin,
                            )
                        }
                    }
                    state.authorSections.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(top = topBarHeightDp + 16.dp, bottom = bottomBarPadding + bottomSafeInset),
                        ) {
                            if (state.error != null) {
                                MessagePanel(
                                    title = "暂时没有同步成功",
                                    detail = state.error,
                                    actionLabel = "重试",
                                    onAction = onRefresh,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                            EmptyCanvas(title = "暂无关注更新")
                        }
                    }
                    else -> {
                        // 允许下拉刷新的同时居中摆放 Apple Wallet 横向卡叠轮播
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(
                                    top = topBarHeightDp + 6.dp,
                                    bottom = bottomBarPadding + bottomSafeInset + 14.dp,
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            if (state.error != null) {
                                MessagePanel(
                                    title = "暂时没有同步成功",
                                    detail = state.error,
                                    actionLabel = "重试",
                                    onAction = onRefresh,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }

                            HorizontalPager(
                                state = pagerState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 14.dp, bottom = 8.dp),
                                contentPadding = PaddingValues(horizontal = horizontalPeek),
                                pageSpacing = (-36).dp,
                                beyondViewportPageCount = 2,
                                flingBehavior = PagerDefaults.flingBehavior(
                                    state = pagerState,
                                    pagerSnapDistance = PagerSnapDistance.atMost(2),
                                    snapAnimationSpec = SmdafMotion.walletSnapSpring(),
                                ),
                            ) { page ->
                                val section = state.authorSections[page]
                                val signedOffset = (page - pagerState.currentPage) -
                                    pagerState.currentPageOffsetFraction
                                val transform = computeWalletCarouselTransform(
                                    signedPageOffset = signedOffset,
                                    densityPx = density.density,
                                )
                                val isCentered = page == pagerState.currentPage &&
                                    kotlin.math.abs(pagerState.currentPageOffsetFraction) < 0.25f

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .zIndex(transform.zIndex)
                                        .graphicsLayer {
                                            scaleX = transform.scale
                                            scaleY = transform.scale
                                            alpha = transform.alpha
                                            translationX = transform.translationX
                                            translationY = transform.translationY
                                            rotationZ = transform.rotationZ
                                            rotationY = transform.rotationY
                                            cameraDistance = 14f * density.density
                                        },
                                ) {
                                    FollowingAuthorWalletCard(
                                        sharedTransitionScope = sharedTransitionScope,
                                        animatedVisibilityScope = animatedVisibilityScope,
                                        section = section,
                                        heroCoverWidth = heroCoverWidth,
                                        heroCoverHeight = heroCoverHeight,
                                        elevation = transform.elevationDp.dp,
                                        innerParallaxX = transform.innerParallaxX,
                                        isCentered = isCentered,
                                        onClick = {
                                            if (page == pagerState.currentPage) {
                                                onExpandAuthor(section.sectionKey)
                                            } else {
                                                scope.launch {
                                                    pagerState.animateScrollToPage(
                                                        page = page,
                                                        animationSpec = SmdafMotion.walletSnapSpring(),
                                                    )
                                                }
                                            }
                                        },
                                    )
                                }
                            }

                            Spacer(Modifier.height(10.dp))

                            WalletPageIndicator(
                                currentIndex = pagerState.currentPage,
                                totalCount = state.authorSections.size,
                                loadingMore = state.loadingMoreFollowing,
                            )
                        }
                    }
                }
            }
        }

        SmdafFrostedTopBar(
            hazeState = stackHazeState,
            frostedFraction = 0.75f,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onSizeChanged { topBarHeightPx = it.height },
        ) {
            FollowingHeader(
                creatorCount = state.authorSections.size,
                refreshing = state.refreshing,
                onRefresh = onRefresh,
            )
        }
    }
}

@Composable
private fun WalletAmbientBackdrop(
    coverUrl: String,
    modifier: Modifier = Modifier,
) {
    val isDark = isSystemInDarkTheme()
    val baseColor = if (isDark) Color(0xFF0E1014) else Color(0xFFECEEF2)
    val radialOverlay = if (isDark) {
        Brush.radialGradient(
            colors = listOf(Color(0xFF1F232C).copy(alpha = 0.72f), baseColor),
        )
    } else {
        Brush.radialGradient(
            colors = listOf(Color(0xFFFFFFFF).copy(alpha = 0.72f), baseColor),
        )
    }

    Box(modifier = modifier.background(baseColor)) {
        Crossfade(
            targetState = coverUrl,
            animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
            label = "wallet-ambient-cover",
        ) { targetCover ->
            if (targetCover.isNotBlank()) {
                SizedAsyncImage(
                    url = targetCover,
                    widthDp = 180.dp,
                    heightDp = 320.dp,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(if (isDark) 0.20f else 0.14f)
                        .blur(48.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(radialOverlay),
        )
    }
}

@Composable
private fun WalletPageIndicator(
    currentIndex: Int,
    totalCount: Int,
    loadingMore: Boolean,
) {
    if (totalCount <= 0) return
    val safeIndex = currentIndex.coerceIn(0, totalCount - 1)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val visibleDots = totalCount.coerceAtMost(7)
        val start = (safeIndex - visibleDots / 2).coerceIn(0, (totalCount - visibleDots).coerceAtLeast(0))
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(visibleDots) { offset ->
                val dotIndex = start + offset
                val active = dotIndex == safeIndex
                Box(
                    modifier = Modifier
                        .height(5.dp)
                        .width(if (active) 16.dp else 5.dp)
                        .clip(CircleShape)
                        .background(
                            if (active) {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.30f)
                            },
                        ),
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "${safeIndex + 1} / $totalCount",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (loadingMore) {
                CircularProgressIndicator(
                    modifier = Modifier.size(11.dp),
                    strokeWidth = 1.5.dp,
                )
            }
        }
    }
}

@Composable
private fun FollowingHeader(
    creatorCount: Int,
    refreshing: Boolean,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "关注",
                fontSize = 21.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (creatorCount > 0) {
                Text(
                    text = "$creatorCount 位关注 UP 主",
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(
            onClick = onRefresh,
            enabled = !refreshing,
            modifier = Modifier.size(38.dp),
        ) {
            Icon(
                imageVector = SmdafIcons.Refresh,
                contentDescription = "刷新关注",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
