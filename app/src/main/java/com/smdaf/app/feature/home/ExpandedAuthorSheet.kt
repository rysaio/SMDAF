package com.smdaf.app.feature.home

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.SubscriptionVideo
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.components.VideoDurationBadge
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafGlassStyle
import com.smdaf.app.ui.designsystem.SmdafMotion
import com.smdaf.app.ui.designsystem.smdafGlassSurface
import com.smdaf.app.ui.relativePublishedTime
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun ExpandedAuthorSheet(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    section: FollowingAuthorSection,
    heroCoverWidth: Dp,
    heroCoverHeight: Dp,
    onCollapse: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: () -> Unit,
    onLoadMore: () -> Unit,
) {
    val gridState = rememberLazyGridState()
    val latestSection by rememberUpdatedState(section)
    val sheetHazeState = rememberHazeState()
    val tokens = LocalSmdafDesignTokens.current
    val density = LocalDensity.current
    val containerWidthPx = LocalWindowInfo.current.containerSize.width
    val screenWidth = with(density) { containerWidthPx.toDp() }
    val gridCoverWidth = ((screenWidth - tokens.spacing.pageHorizontal * 2 - tokens.spacing.gridGap) / 2f)
        .coerceAtLeast(120.dp)
    val gridCoverHeight = gridCoverWidth * 9f / 16f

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
        statusBarTop + 56.dp
    }

    LaunchedEffect(
        gridState,
        section.sectionKey,
        section.videos.size,
        section.hasMore,
        section.loadingMore,
        section.error,
    ) {
        snapshotFlow {
            val info = gridState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val total = info.totalItemsCount
            val current = latestSection
            current.mid > 0L &&
                current.hasMore &&
                !current.loadingMore &&
                current.error == null &&
                ((total > 0 && lastVisible >= total - 4) || current.videos.size <= 1)
        }
            .distinctUntilChanged()
            .filter { it }
            .collect { onLoadMore() }
    }

    val containerModifier = with(sharedTransitionScope) {
        Modifier
            .fillMaxSize()
            .sharedBounds(
                sharedContentState = rememberSharedContentState("author-card-${section.sectionKey}"),
                animatedVisibilityScope = animatedVisibilityScope,
                enter = fadeIn(tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(SmdafMotion.StandardFadeOutMillis, easing = FastOutSlowInEasing)),
                boundsTransform = SmdafMotion.SharedBoundsTransform,
                resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            )
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = containerModifier,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = gridState,
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(state = sheetHazeState),
                contentPadding = PaddingValues(
                    start = tokens.spacing.pageHorizontal,
                    end = tokens.spacing.pageHorizontal,
                    top = topBarHeightDp + 10.dp,
                    bottom = bottomSafeInset + 24.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(tokens.spacing.gridGap),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    section.videos.isEmpty() && section.loadingMore -> {
                        item(
                            key = "expanded-initial-loading",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                    }
                    section.videos.isEmpty() && section.error != null -> {
                        item(
                            key = "expanded-initial-error",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            MessagePanel(
                                title = "视频加载失败",
                                detail = section.error,
                                actionLabel = "重试",
                                onAction = onLoadMore,
                            )
                        }
                    }
                    section.videos.isEmpty() -> {
                        item(
                            key = "expanded-empty",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            EmptyCanvas(title = "该 UP 主暂无视频投稿")
                        }
                    }
                    else -> {
                        itemsIndexed(
                            items = section.videos,
                            key = { _, video -> "expanded-${section.sectionKey}-${video.bvid}" },
                            contentType = { _, _ -> "expanded-grid-video" },
                        ) { index, video ->
                            val isLatest = index == 0
                            ExpandedAuthorVideoTile(
                                sharedTransitionScope = sharedTransitionScope,
                                animatedVisibilityScope = animatedVisibilityScope,
                                sectionKey = section.sectionKey,
                                video = video,
                                isSharedLatest = isLatest,
                                coverWidth = if (isLatest) heroCoverWidth else gridCoverWidth,
                                coverHeight = if (isLatest) heroCoverHeight else gridCoverHeight,
                                onClick = { onOpenVideo(video.bvid, video.coverUrl) },
                                modifier = if (isLatest) {
                                    Modifier
                                } else {
                                    Modifier.animateItem(
                                        fadeInSpec = tween(
                                            SmdafMotion.StandardFadeInMillis,
                                            easing = FastOutSlowInEasing,
                                        ),
                                    )
                                },
                            )
                        }

                        item(
                            key = "expanded-footer",
                            span = { GridItemSpan(maxLineSpan) },
                            contentType = "expanded-footer",
                        ) {
                            ExpandedAuthorFooter(
                                section = section,
                                onLoadMore = onLoadMore,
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
                    .onSizeChanged { topBarHeightPx = it.height },
            )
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
        val headerModifier = with(sharedTransitionScope) {
            Modifier
                .fillMaxWidth()
                .sharedBounds(
                    sharedContentState = rememberSharedContentState("author-header-${section.sectionKey}"),
                    animatedVisibilityScope = animatedVisibilityScope,
                    boundsTransform = SmdafMotion.SharedBoundsTransform,
                    resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
                )
                .padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 6.dp)
        }

        Row(
            modifier = headerModifier,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onCollapse) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回关注列表",
                )
            }
            AuthorAvatar(avatarUrl = section.creatorAvatar, size = 32.dp)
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
                val subtitle = when {
                    section.videos.isNotEmpty() && !section.hasMore -> "共 ${section.videos.size} 个视频"
                    section.videos.isNotEmpty() -> "已加载 ${section.videos.size} 个视频 · ${sectionSubtitle(section)}"
                    else -> sectionSubtitle(section)
                }
                Text(
                    text = subtitle,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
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
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.30f),
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun ExpandedAuthorVideoTile(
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
    val mediaShape = RoundedCornerShape(LocalSmdafDesignTokens.current.radius.media)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(mediaShape)
            .clickable(onClick = onClick),
    ) {
        val coverBoxModifier = if (isSharedLatest) {
            with(sharedTransitionScope) {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .sharedElement(
                        sharedContentState = rememberSharedContentState("author-latest-cover-$sectionKey"),
                        animatedVisibilityScope = animatedVisibilityScope,
                        boundsTransform = SmdafMotion.SharedBoundsTransform,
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
            VideoDurationBadge(
                text = video.durationText,
                compact = true,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = video.title,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = relativePublishedTime(video.publishedAtEpochSeconds),
            fontSize = 11.sp,
            lineHeight = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun ExpandedAuthorFooter(
    section: FollowingAuthorSection,
    onLoadMore: () -> Unit,
) {
    when {
        section.error != null -> MessagePanel(
            title = "加载更早视频未完成",
            detail = section.error,
            actionLabel = "重试",
            onAction = onLoadMore,
            modifier = Modifier.padding(top = 6.dp),
        )
        section.loadingMore -> Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                text = "正在加载更早投稿…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        section.hasMore && section.mid > 0L -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            contentAlignment = Alignment.Center,
        ) {
            TextButton(onClick = onLoadMore) {
                Text(
                    text = "加载更早视频",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        else -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "已展示该 UP 主全部投稿",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
