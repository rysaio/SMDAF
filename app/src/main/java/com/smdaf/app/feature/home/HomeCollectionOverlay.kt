package com.smdaf.app.feature.home

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.components.VideoDurationBadge
import com.smdaf.app.ui.designsystem.SmdafFrostedTopBar
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafMotion
import com.smdaf.app.ui.designsystem.SmdafSquircleShape
import com.smdaf.app.ui.relativePublishedTime
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/** B 站原生视频合集展开后的大封面纵向浏览层。 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun HomeCollectionOverlay(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    expanded: ExpandedHomeCollection,
    coverWidth: Dp,
    coverHeight: Dp,
    onClose: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenItem: (PlaylistItem) -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val hazeState = rememberHazeState()
    val listState = rememberLazyListState()
    val latestExpanded by rememberUpdatedState(expanded)

    val dismissOffsetY = remember(expanded.transitionKey) { Animatable(0f) }
    val dismissThresholdPx = with(density) { 115.dp.toPx() }
    val dismissProgress = (dismissOffsetY.value / (dismissThresholdPx * 2.2f)).coerceIn(0f, 1f)

    val settleDismissDrag: (Float) -> Unit = { velocityY ->
        scope.launch {
            if (dismissOffsetY.value >= dismissThresholdPx || velocityY > 950f) {
                onClose()
            } else {
                dismissOffsetY.animateTo(0f, SmdafMotion.walletDismissReboundSpring())
            }
        }
    }

    val dismissNestedScroll = remember(expanded.transitionKey) {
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
                val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
                if (source == NestedScrollSource.UserInput && available.y > 0f && atTop) {
                    val next = (dismissOffsetY.value + available.y * 0.72f).coerceAtLeast(0f)
                    scope.launch { dismissOffsetY.snapTo(next) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (dismissOffsetY.value > 0f) {
                    if (dismissOffsetY.value >= dismissThresholdPx || available.y > 950f) {
                        onClose()
                    } else {
                        dismissOffsetY.animateTo(0f, SmdafMotion.walletDismissReboundSpring())
                    }
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    LaunchedEffect(listState, expanded.transitionKey) {
        snapshotFlow {
            val current = latestExpanded
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val total = info.totalItemsCount
            current.hasMore &&
                !current.loading &&
                !current.loadingMore &&
                current.error == null &&
                total > 0 &&
                lastVisible >= total - 4
        }
            .distinctUntilChanged()
            .filter { it }
            .collect { onLoadMore() }
    }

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

    val headerFrostedTarget by remember(listState) {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 32f).coerceIn(0f, 1f)
        }
    }
    val headerFrosted by animateFloatAsState(
        targetValue = headerFrostedTarget,
        animationSpec = tween(durationMillis = SmdafMotion.QuickFadeMillis),
        label = "collection-header-frosted",
    )

    val dynamicCorner = ((dismissProgress * 2.2f).coerceIn(0f, 1f) * 24f).dp
    val sheetShape = remember(dynamicCorner) { SmdafSquircleShape(dynamicCorner) }

    val sharedContainerModifier = with(sharedTransitionScope) {
        Modifier
            .fillMaxSize()
            .sharedBounds(
                sharedContentState = rememberSharedContentState("playlist-container-${expanded.transitionKey}"),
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
            .background(Color.Black.copy(alpha = 0.22f * (1f - dismissProgress))),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            shape = sheetShape,
            modifier = sharedContainerModifier
                .graphicsLayer {
                    val scale = 1f - 0.06f * dismissProgress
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
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .hazeSource(state = hazeState),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = topBarHeightDp + 12.dp,
                        bottom = bottomSafeInset + 32.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    if (expanded.loading && expanded.videos.isEmpty()) {
                        item(key = "collection-loading") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 72.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(strokeWidth = 2.5.dp)
                            }
                        }
                    } else if (expanded.error != null && expanded.videos.isEmpty()) {
                        item(key = "collection-error") {
                            MessagePanel(
                                title = "加载失败",
                                detail = expanded.error,
                                actionLabel = "重试",
                                onAction = onLoadMore,
                            )
                        }
                    } else {
                        itemsIndexed(
                            items = expanded.videos,
                            key = { idx, item -> "${expanded.transitionKey}:$idx:${item.bvid}" },
                            contentType = { _, _ -> "collection-large-video" },
                        ) { index, item ->
                            CollectionLargeCoverItem(
                                sharedTransitionScope = sharedTransitionScope,
                                animatedVisibilityScope = animatedVisibilityScope,
                                transitionKey = expanded.transitionKey,
                                isHeroItem = index == 0,
                                item = item,
                                coverWidth = coverWidth,
                                coverHeight = coverHeight,
                                onClick = { onOpenItem(item) },
                            )
                        }

                        if (expanded.loadingMore) {
                            item(key = "collection-loading-more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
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

                SmdafFrostedTopBar(
                    hazeState = hazeState,
                    frostedFraction = headerFrosted,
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
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        IconButton(onClick = onClose) {
                            Icon(
                                imageVector = SmdafIcons.Back,
                                contentDescription = "返回",
                            )
                        }
                        Text(
                            text = expanded.collection.title,
                            fontSize = 17.sp,
                            lineHeight = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        val count = maxOf(expanded.collection.totalCount, expanded.videos.size)
                        if (count > 0) {
                            Text(
                                text = "$count",
                                fontSize = 12.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun CollectionLargeCoverItem(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    transitionKey: String,
    isHeroItem: Boolean,
    item: PlaylistItem,
    coverWidth: Dp,
    coverHeight: Dp,
    onClick: () -> Unit,
) {
    val coverShape = remember { SmdafSquircleShape(14.dp) }
    val coverModifier = if (isHeroItem) {
        with(sharedTransitionScope) {
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .sharedElement(
                    sharedContentState = rememberSharedContentState("playlist-cover-$transitionKey"),
                    animatedVisibilityScope = animatedVisibilityScope,
                    boundsTransform = SmdafMotion.WalletBoundsTransform,
                )
                .clip(coverShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
        }
    } else {
        Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(coverShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
    ) {
        Box(modifier = coverModifier) {
            SizedAsyncImage(
                url = item.coverUrl,
                widthDp = coverWidth,
                heightDp = coverHeight,
                modifier = Modifier.fillMaxSize(),
            )
            VideoDurationBadge(
                text = item.durationText,
                compact = false,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp),
            )
        }

        Spacer(Modifier.height(10.dp))

        Text(
            text = item.title,
            fontSize = 15.5.sp,
            lineHeight = 21.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        if (item.publishedAtEpochSeconds > 0L) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = relativePublishedTime(item.publishedAtEpochSeconds),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
