package com.smdaf.app.feature.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.RecommendationBatch
import com.smdaf.app.domain.RecommendedVideo
import com.smdaf.app.domain.SubscriptionVideo
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.components.VideoDurationBadge
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafFlatCard
import com.smdaf.app.ui.designsystem.SmdafGlassStyle
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafMotion
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.designsystem.SmdafSquircleShape
import com.smdaf.app.ui.designsystem.SmdafWalletCardSurface
import com.smdaf.app.ui.designsystem.smdafGlassSurface
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlin.math.abs

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun ExpandedAuthorSheet(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    section: FollowingAuthorSection,
    heroCoverWidth: Dp,
    heroCoverHeight: Dp,
    videoRecommendations: Map<String, VideoRecommendationState> = emptyMap(),
    onCollapse: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onPlayUploads: (String) -> Unit = {},
    onPlayRecommendedMix: (SubscriptionVideo, RecommendationBatch, String) -> Unit = { _, _, _ -> },
    onLoadRecommendations: (SubscriptionVideo) -> Unit = {},
    onRetryRecommendations: (SubscriptionVideo) -> Unit = {},
    onOpenAuthor: () -> Unit,
    onLoadMore: () -> Unit,
) {
    val tokens = LocalSmdafDesignTokens.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val sheetHazeState = rememberHazeState()
    val bodyScrollState = rememberScrollState()
    val latestSection by rememberUpdatedState(section)
    val videoPagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { section.videos.size },
    )

    val contentReveal = remember(section.sectionKey) { Animatable(0f) }
    LaunchedEffect(section.sectionKey) {
        contentReveal.animateTo(1f, SmdafMotion.walletExpandSpring())
    }

    val dismissOffsetY = remember(section.sectionKey) { Animatable(0f) }
    val dismissThresholdPx = with(density) { 115.dp.toPx() }
    val dismissProgress = (dismissOffsetY.value / (dismissThresholdPx * 2.2f)).coerceIn(0f, 1f)

    val settleDismissDrag: (Float) -> Unit = { velocityY ->
        scope.launch {
            if (dismissOffsetY.value >= dismissThresholdPx || velocityY > 950f) {
                onCollapse()
            } else {
                dismissOffsetY.animateTo(0f, SmdafMotion.walletDismissReboundSpring())
            }
        }
    }

    val dismissNestedScroll = remember(section.sectionKey) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && dismissOffsetY.value > 0f && available.y < 0f) {
                    val current = dismissOffsetY.value
                    val next = (current + available.y).coerceAtLeast(0f)
                    val consumedY = next - current
                    scope.launch { dismissOffsetY.snapTo(next) }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source == NestedScrollSource.UserInput &&
                    available.y > 0f &&
                    bodyScrollState.value == 0
                ) {
                    val next = (dismissOffsetY.value + available.y * 0.72f).coerceAtLeast(0f)
                    scope.launch { dismissOffsetY.snapTo(next) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (dismissOffsetY.value > 0f) {
                    if (dismissOffsetY.value >= dismissThresholdPx || available.y > 950f) {
                        onCollapse()
                    } else {
                        dismissOffsetY.animateTo(0f, SmdafMotion.walletDismissReboundSpring())
                    }
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    val containerWidthPx = LocalWindowInfo.current.containerSize.width
    val screenWidth = with(density) { containerWidthPx.toDp() }
    val pagerCardWidth = (screenWidth - 36.dp).coerceAtLeast(heroCoverWidth)
    val pagerCardHeight = pagerCardWidth * 9f / 16f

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
        statusBarTop + 62.dp
    }

    // 接近视频列表末尾时自动拉取更多投稿
    LaunchedEffect(
        videoPagerState,
        section.sectionKey,
        section.videos.size,
        section.hasMore,
        section.loadingMore,
        section.error,
    ) {
        snapshotFlow {
            val current = latestSection
            val total = current.videos.size
            current.mid > 0L &&
                current.hasMore &&
                !current.loadingMore &&
                current.error == null &&
                (total <= 1 || videoPagerState.currentPage >= total - 4)
        }
            .distinctUntilChanged()
            .filter { it }
            .collect { onLoadMore() }
    }

    // 停留在某个视频时按该视频特征加载差异化高质量推荐
    LaunchedEffect(videoPagerState, section.sectionKey, section.videos.size) {
        snapshotFlow {
            val list = latestSection.videos
            if (list.isEmpty()) null
            else list[videoPagerState.settledPage.coerceIn(0, list.lastIndex)]
        }
            .distinctUntilChanged()
            .collect { active ->
                if (active != null) {
                    onLoadRecommendations(active)
                }
            }
    }

    val dynamicCorner = ((dismissProgress * 2.2f).coerceIn(0f, 1f) * tokens.radius.walletCard.value).dp
    val sheetShape = remember(dynamicCorner) { SmdafSquircleShape(dynamicCorner) }

    val sharedContainerModifier = with(sharedTransitionScope) {
        Modifier
            .fillMaxSize()
            .sharedBounds(
                sharedContentState = rememberSharedContentState("author-card-${section.sectionKey}"),
                animatedVisibilityScope = animatedVisibilityScope,
                enter = fadeIn(tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(SmdafMotion.StandardFadeOutMillis, easing = FastOutSlowInEasing)),
                boundsTransform = SmdafMotion.WalletBoundsTransform,
                resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.24f * (1f - dismissProgress))),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            shape = sheetShape,
            modifier = sharedContainerModifier
                .graphicsLayer {
                    val scale = 1f - 0.07f * dismissProgress
                    scaleX = scale
                    scaleY = scale
                    translationY = dismissOffsetY.value
                }
                .clip(sheetShape),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(dismissNestedScroll),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .hazeSource(state = sheetHazeState)
                        .verticalScroll(bodyScrollState)
                        .padding(
                            top = topBarHeightDp + 10.dp,
                            bottom = bottomSafeInset + 28.dp,
                        )
                        .graphicsLayer {
                            alpha = contentReveal.value
                            translationY = (1f - contentReveal.value) * 28.dp.toPx()
                        },
                ) {
                    when {
                        section.videos.isEmpty() && section.loadingMore -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 72.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                        section.videos.isEmpty() && section.error != null -> {
                            MessagePanel(
                                title = "视频加载失败",
                                detail = section.error,
                                actionLabel = "重试",
                                onAction = onLoadMore,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                            )
                        }
                        section.videos.isEmpty() -> {
                            EmptyCanvas(title = "该 UP 主暂无视频投稿")
                        }
                        else -> {
                            HorizontalPager(
                                state = videoPagerState,
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 18.dp),
                                pageSpacing = 12.dp,
                                beyondViewportPageCount = 1,
                                flingBehavior = PagerDefaults.flingBehavior(
                                    state = videoPagerState,
                                    pagerSnapDistance = PagerSnapDistance.atMost(2),
                                    snapAnimationSpec = SmdafMotion.walletSnapSpring(),
                                ),
                            ) { page ->
                                val video = section.videos[page]
                                val pageOffset = abs(
                                    (page - videoPagerState.currentPage) -
                                        videoPagerState.currentPageOffsetFraction,
                                ).coerceIn(0f, 1f)
                                val cardScale = 1f - 0.045f * pageOffset
                                val cardAlpha = 1f - 0.20f * pageOffset

                                ExpandedHorizontalVideoCard(
                                    sharedTransitionScope = sharedTransitionScope,
                                    animatedVisibilityScope = animatedVisibilityScope,
                                    sectionKey = section.sectionKey,
                                    video = video,
                                    isSharedLatest = page == 0,
                                    coverWidth = if (page == 0) heroCoverWidth else pagerCardWidth,
                                    coverHeight = if (page == 0) heroCoverHeight else pagerCardHeight,
                                    onClick = { onOpenVideo(video.bvid, video.coverUrl) },
                                    modifier = Modifier.graphicsLayer {
                                        scaleX = cardScale
                                        scaleY = cardScale
                                        alpha = cardAlpha
                                    },
                                )
                            }

                            Spacer(Modifier.height(10.dp))

                            val activeVideo = section.videos.getOrNull(
                                videoPagerState.currentPage.coerceIn(0, section.videos.lastIndex),
                            )

                            HorizontalVideoStatusBar(
                                currentIndex = videoPagerState.currentPage,
                                totalCount = section.videos.size,
                                loadingMore = section.loadingMore,
                                hasMore = section.hasMore,
                                error = section.error,
                                onLoadMore = onLoadMore,
                                onPlayUploads = {
                                    activeVideo?.let { onPlayUploads(it.bvid) }
                                },
                            )

                            Spacer(Modifier.height(18.dp))

                            if (activeVideo != null) {
                                val recState = videoRecommendations[activeVideo.bvid] ?: VideoRecommendationState()
                                VideoRecommendationSectionSlot(
                                    video = activeVideo,
                                    recState = recState,
                                    onRetry = { onRetryRecommendations(activeVideo) },
                                    onPlayMix = { batch ->
                                        onPlayRecommendedMix(activeVideo, batch, activeVideo.bvid)
                                    },
                                    onOpenRecommendedVideo = { targetBvid ->
                                        val batch = recState.batch
                                        if (batch != null) {
                                            onPlayRecommendedMix(activeVideo, batch, targetBvid)
                                        } else {
                                            onOpenVideo(targetBvid, "")
                                        }
                                    },
                                    modifier = Modifier.padding(horizontal = 18.dp),
                                )
                            }
                        }
                    }
                }

                ExpandedAuthorTopBar(
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = animatedVisibilityScope,
                    hazeState = sheetHazeState,
                    section = section,
                    onCollapse = onCollapse,
                    onOpenAuthor = onOpenAuthor,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = rememberDraggableState { delta ->
                                val next = (dismissOffsetY.value + delta).coerceAtLeast(0f)
                                scope.launch { dismissOffsetY.snapTo(next) }
                            },
                            onDragStopped = { velocity -> settleDismissDrag(velocity) },
                        )
                        .onSizeChanged { topBarHeightPx = it.height },
                )
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun ExpandedAuthorTopBar(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    hazeState: HazeState,
    section: FollowingAuthorSection,
    onCollapse: () -> Unit,
    onOpenAuthor: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .smdafGlassSurface(
                hazeState = hazeState,
                style = SmdafGlassStyle.ProgressiveTop,
            )
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)),
            )
        }

        val headerModifier = with(sharedTransitionScope) {
            Modifier
                .fillMaxWidth()
                .sharedBounds(
                    sharedContentState = rememberSharedContentState("author-header-${section.sectionKey}"),
                    animatedVisibilityScope = animatedVisibilityScope,
                    boundsTransform = SmdafMotion.WalletBoundsTransform,
                    resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
                )
                .padding(start = 4.dp, end = 8.dp, top = 2.dp, bottom = 6.dp)
        }

        Row(
            modifier = headerModifier,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onCollapse) {
                Icon(
                    imageVector = SmdafIcons.Back,
                    contentDescription = "收起卡片",
                )
            }
            AuthorAvatar(avatarUrl = section.creatorAvatar, size = 34.dp)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = section.creatorName,
                    fontSize = 15.5.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = sectionSubtitle(section)
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (section.mid > 0L) {
                TextButton(onClick = onOpenAuthor) {
                    Text(
                        text = "主页",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f),
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun ExpandedHorizontalVideoCard(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    sectionKey: String,
    video: SubscriptionVideo,
    isSharedLatest: Boolean,
    coverWidth: Dp,
    coverHeight: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSmdafDesignTokens.current
    val cardShape = remember(tokens.radius.walletSheetCard) {
        SmdafSquircleShape(tokens.radius.walletSheetCard)
    }
    val mediaShape = remember(tokens.radius.walletMedia) {
        SmdafSquircleShape(tokens.radius.walletMedia)
    }

    SmdafWalletCardSurface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        cornerRadius = tokens.radius.walletSheetCard,
        elevation = 10.dp,
        shape = cardShape,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
        ) {
            val coverBoxModifier = if (isSharedLatest) {
                with(sharedTransitionScope) {
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .sharedElement(
                            sharedContentState = rememberSharedContentState("author-latest-cover-$sectionKey"),
                            animatedVisibilityScope = animatedVisibilityScope,
                            boundsTransform = SmdafMotion.WalletBoundsTransform,
                        )
                        .clip(mediaShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                }
            } else {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(mediaShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            }

            Box(modifier = coverBoxModifier) {
                SizedAsyncImage(
                    url = video.coverUrl,
                    widthDp = coverWidth,
                    heightDp = coverHeight,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.42f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = SmdafIcons.Play,
                        contentDescription = "播放视频",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
                VideoDurationBadge(
                    text = video.durationText,
                    compact = false,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp),
                )
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = video.title,
                fontSize = 15.5.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.SemiBold,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp),
            )

            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = relativePublishedTime(video.publishedAtEpochSeconds),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun HorizontalVideoStatusBar(
    currentIndex: Int,
    totalCount: Int,
    loadingMore: Boolean,
    hasMore: Boolean,
    error: String?,
    onLoadMore: () -> Unit,
    onPlayUploads: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${currentIndex + 1} / $totalCount",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onPlayUploads),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = SmdafIcons.ListVideo,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = "顺序播放",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                when {
                    loadingMore -> CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 1.6.dp,
                    )
                    hasMore && error == null -> TextButton(
                        onClick = onLoadMore,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.height(26.dp),
                    ) {
                        Text(text = "更多", fontSize = 11.5.sp)
                    }
                    else -> Unit
                }
            }
        }
        if (error != null) {
            MessagePanel(
                title = "加载未完成",
                detail = error,
                actionLabel = "重试",
                onAction = onLoadMore,
            )
        }
    }
}

@Composable
private fun VideoRecommendationSectionSlot(
    video: SubscriptionVideo,
    recState: VideoRecommendationState,
    onRetry: () -> Unit,
    onPlayMix: (RecommendationBatch) -> Unit,
    onOpenRecommendedVideo: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = video to recState,
        contentKey = { it.first.bvid },
        transitionSpec = {
            (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                slideInVertically(animationSpec = SmdafMotion.quickSpatialSpring()) { it / 8 })
                .togetherWith(fadeOut(tween(140, easing = FastOutSlowInEasing)))
        },
        label = "video-recommendation-slot",
        modifier = modifier.fillMaxWidth(),
    ) { (targetVideo, targetRecState) ->
        val batch = targetRecState.batch
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = SmdafIcons.Sparkles,
                    contentDescription = targetVideo.title,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "相关推荐",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (batch != null && batch.items.isNotEmpty()) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onPlayMix(batch) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = SmdafIcons.ListVideo,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = "合集连播",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            when {
                targetRecState.loading && batch == null -> repeat(3) {
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(74.dp),
                    )
                }
                targetRecState.error != null && batch == null -> MessagePanel(
                    title = "推荐加载未完成",
                    detail = targetRecState.error,
                    actionLabel = "重试",
                    onAction = onRetry,
                )
                batch != null && batch.items.isNotEmpty() -> batch.items.forEach { rec ->
                    WalletRecommendationRow(
                        item = rec,
                        onClick = { onOpenRecommendedVideo(rec.candidate.bvid) },
                    )
                }
                else -> Unit
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WalletRecommendationRow(
    item: RecommendedVideo,
    onClick: () -> Unit,
) {
    val video = item.candidate
    SmdafFlatCard(
        shape = SmdafSquircleShape(14.dp),
        cornerRadius = 14.dp,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .width(120.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                SizedAsyncImage(
                    url = video.coverUrl,
                    widthDp = 120.dp,
                    heightDp = 68.dp,
                    modifier = Modifier.fillMaxSize(),
                )
                VideoDurationBadge(
                    text = video.durationText,
                    compact = true,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = video.title,
                    fontSize = 13.sp,
                    lineHeight = 17.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                val meta = buildString {
                    if (video.creatorName.isNotBlank()) append(video.creatorName)
                    if (video.stat.view > 0L) {
                        if (isNotEmpty()) append(" · ")
                        append("${formatViewCount(video.stat.view)}播放")
                    }
                }
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.badges.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        item.badges.forEach { badge ->
                            val highlight = badge == "官方账号" || badge == "喜好主播"
                            Surface(
                                shape = RoundedCornerShape(5.dp),
                                color = if (highlight) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f)
                                },
                            ) {
                                Text(
                                    text = badge,
                                    fontSize = 10.sp,
                                    fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (highlight) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
