package com.smdaf.app.feature.author

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Scale
import com.smdaf.app.domain.AuthorCollectionSummary
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.ui.components.*
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import com.smdaf.app.ui.theme.clampedControlSp
import kotlin.math.roundToInt

private val VIDEO_ROW_COVER_W = 148.dp
private val VIDEO_ROW_COVER_H = 83.dp
private val VIDEO_ROW_COVER_SHAPE = RoundedCornerShape(8.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthorScreen(
    viewModel: AuthorViewModel,
    onBack: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenPlaylist: ((PlaybackPlaylist, Int) -> Unit)? = null,
    onLogin: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pagerState = rememberPagerState(initialPage = state.selectedTab.ordinal, pageCount = { 3 })
    val videosListState = rememberFeedListState()
    val dynamicsListState = rememberLazyListState()
    val pullState = rememberPullToRefreshState()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val pinnedTopBarPx = with(LocalDensity.current) { (statusBarTop + AUTHOR_TOP_BAR_HEIGHT).toPx() }
    val navSpring = LocalSmdafDesignTokens.current.motion.navSpring(IntOffset.VisibilityThreshold)

    var headerHeightPx by remember(state.mid) { mutableIntStateOf(0) }
    var headerOffsetPx by remember(state.mid) { mutableFloatStateOf(0f) }
    var viewerState by remember { mutableStateOf<Pair<List<SmdafImageViewerItem>, Int>?>(null) }
    var lastCollection by remember(state.mid) { mutableStateOf<AuthorCollectionSummary?>(null) }
    val detectedRatios = remember(state.mid) { mutableStateMapOf<String, Float>() }
    if (state.activeCollection != null) lastCollection = state.activeCollection

    val maxCollapsePx = (headerHeightPx - pinnedTopBarPx).coerceAtLeast(0f)
    LaunchedEffect(maxCollapsePx) { headerOffsetPx = headerOffsetPx.coerceIn(-maxCollapsePx, 0f) }

    val nestedScroll = remember(maxCollapsePx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y >= 0f || maxCollapsePx <= 0f) return Offset.Zero
                val (next, used) = computeHeaderScrollDelta(headerOffsetPx, available.y, -maxCollapsePx)
                headerOffsetPx = next
                return Offset(0f, used)
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y <= 0f || maxCollapsePx <= 0f) return Offset.Zero
                val (next, used) = computeHeaderScrollDelta(headerOffsetPx, available.y, -maxCollapsePx)
                headerOffsetPx = next
                return Offset(0f, used)
            }
        }
    }

    val topBarAlpha = if (maxCollapsePx > 0f) (((-headerOffsetPx / maxCollapsePx) - 0.55f) / 0.45f).coerceIn(0f, 1f) else 0f
    val showVideosTab = !(state.isSelf && !state.videosLoading && state.videos.isEmpty() && (state.profile.videoCount ?: 0) <= 0)
    val refreshing = (state.profileLoading || state.videosLoading) && (state.videos.isNotEmpty() || state.dynamics.isNotEmpty())
    val openViewer: (List<SmdafImageViewerItem>, Int) -> Unit = { items, i ->
        if (items.isNotEmpty()) viewerState = items to i.coerceIn(0, items.lastIndex)
    }

    BackHandler(enabled = state.activeCollection != null && LocalIsTopRoute.current) { viewModel.closeCollection() }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { viewModel.refresh(force = true) },
            state = pullState,
            modifier = Modifier.fillMaxSize(),
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullState,
                    isRefreshing = refreshing,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = statusBarTop + 8.dp),
                )
            },
        ) {
            Column(Modifier.fillMaxSize().nestedScroll(nestedScroll)) {
                Box(
                    Modifier.fillMaxWidth().clipToBounds().layout { measurable, constraints ->
                        val p = measurable.measure(constraints)
                        val h = (p.height + headerOffsetPx).roundToInt()
                            .coerceIn(pinnedTopBarPx.roundToInt().coerceAtMost(p.height), p.height)
                        layout(p.width, h) { p.placeRelative(0, headerOffsetPx.roundToInt()) }
                    },
                ) {
                    Column(Modifier.fillMaxWidth().onSizeChanged { headerHeightPx = it.height }) {
                        AuthorProfileHeader(
                            profile = state.profile, statusBarTop = statusBarTop, isSelf = state.isSelf,
                            loading = state.profileLoading, isFollowed = state.isFollowed,
                            followLoading = state.followLoading, onToggleFollow = viewModel::toggleFollow,
                            onPreviewImage = { if (it.isNotBlank()) openViewer(listOf(SmdafImageViewerItem(it)), 0) },
                        )
                        if (state.followError != null && !state.isSelf) {
                            MessagePanel(
                                title = "关注操作未完成", detail = state.followError.orEmpty(),
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                actionLabel = if (state.followRequiresLogin) "去登录" else "关闭",
                            ) {
                                val goLogin = state.followRequiresLogin
                                viewModel.clearFollowError()
                                if (goLogin) onLogin()
                            }
                        }
                        if (state.profileError != null) {
                            MessagePanel(
                                title = "部分资料加载失败", detail = state.profileError.orEmpty(),
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                actionLabel = "重试",
                            ) { viewModel.refresh(force = true) }
                        }
                    }
                }

                if (!showVideosTab) {
                    CompactTabRow(listOf("动态"), 0, { viewModel.selectTab(AuthorTab.DYNAMICS) }, fillWidth = false)
                    AuthorDynamicsList(
                        state, dynamicsListState, detectedRatios, viewModel::retryDynamics,
                        viewModel::loadMoreDynamics, onOpenVideo, openViewer, Modifier.weight(1f),
                    )
                } else {
                    CompactTabRow(
                        titles = listOf("视频", "合集", "动态"),
                        selectedIndex = state.selectedTab.ordinal,
                        onSelect = { viewModel.selectTab(AuthorTab.entries[it]) },
                        pagerState = pagerState,
                        fillWidth = true,
                    )
                    SlideTabPager(
                        pagerState = pagerState,
                        onPageSettled = { p -> AuthorTab.entries[p].let { if (state.selectedTab != it) viewModel.selectTab(it) } },
                        modifier = Modifier.weight(1f),
                    ) { page ->
                        when (page) {
                            0 -> AuthorVideosTab(state, videosListState, viewModel, onOpenVideo, onOpenPlaylist)
                            1 -> AuthorCollectionsTab(state, viewModel::retryCollections, viewModel::openCollection)
                            else -> AuthorDynamicsList(
                                state, dynamicsListState, detectedRatios, viewModel::retryDynamics,
                                viewModel::loadMoreDynamics, onOpenVideo, openViewer, Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }

        AuthorFloatingTopBar(state.profile, topBarAlpha, onBack, Modifier.align(Alignment.TopCenter))

        AnimatedVisibility(
            visible = state.activeCollection != null,
            enter = slideInHorizontally(navSpring) { it },
            exit = slideOutHorizontally(navSpring) { it },
            modifier = Modifier.fillMaxSize(),
        ) {
            lastCollection?.let { summary ->
                AuthorCollectionDetailView(summary, state, viewModel, viewModel::closeCollection, onOpenVideo, onOpenPlaylist)
            }
        }
    }

    viewerState?.let { (images, index) -> SmdafImageViewerDialog(images, index) { viewerState = null } }
}

@Composable
private fun AuthorVideosTab(
    state: AuthorUiState,
    listState: LazyListState,
    viewModel: AuthorViewModel,
    onOpenVideo: (String, String) -> Unit,
    onOpenPlaylist: ((PlaybackPlaylist, Int) -> Unit)?,
) = SmdafVerticalFeedList(
    modifier = Modifier.fillMaxSize(),
    state = listState,
    contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
) {
    when {
        state.videosLoading && state.videos.isEmpty() -> items(7, key = { "v-sk-$it" }) { AuthorVideoRowSkeleton() }
        state.videosError != null && state.videos.isEmpty() -> item(key = "v-err") {
            MessagePanel("投稿视频没有加载出来", state.videosError.orEmpty(), Modifier.padding(16.dp), "重试", viewModel::retryVideos)
        }
        state.videos.isEmpty() -> Unit
        else -> {
            item(key = "v-play-all") {
                val count = state.profile.videoCount ?: state.videos.size
                val plus = if (state.profile.videoCount == null && state.videosHasMore) "+" else ""
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                    Arrangement.SpaceBetween, Alignment.CenterVertically,
                ) {
                    Text("投稿视频 ($count$plus)", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AuthorActionPill(
                        label = "顺序播放全部", icon = SmdafIcons.ListVideo,
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                        contentColor = MaterialTheme.colorScheme.primary,
                    ) {
                        val pl = viewModel.buildUploadsPlaylist()
                        if (pl != null && onOpenPlaylist != null) onOpenPlaylist(pl, 0)
                        else state.videos.firstOrNull()?.let { onOpenVideo(it.bvid, it.coverUrl) }
                    }
                }
            }
            items(state.videos, key = { "av-${it.bvid}" }, contentType = { "author-video-row" }) { v ->
                AuthorVideoRow(
                    bvid = v.bvid, title = v.title,
                    creatorName = v.creatorName.ifBlank { state.profile.name },
                    creatorId = v.creatorId.takeIf { it > 0L } ?: state.mid,
                    creatorAvatar = v.creatorAvatar.ifBlank { state.profile.avatarUrl },
                    coverUrl = v.coverUrl, durationText = v.durationText,
                    publishedAtEpochSeconds = v.publishedAtEpochSeconds, viewCount = v.viewCount,
                    danmakuCount = v.danmakuCount, transitionScene = "author-videos:${state.mid}",
                    onClick = { onOpenVideo(v.bvid, v.coverUrl) },
                )
            }
            item(key = "v-footer") {
                AuthorPaginationFooter(
                    state.videosLoadingMore, state.videosHasMore, state.videosError,
                    state.videos.size, viewModel::loadMoreVideos, viewModel::retryVideos,
                )
            }
        }
    }
}

@Composable
internal fun AuthorActionPill(
    label: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    Surface(shape = CircleShape, color = containerColor, modifier = Modifier.clip(CircleShape).clickable(onClick = onClick)) {
        Row(
            Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
            Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
        ) {
            Icon(icon, null, Modifier.size(13.5.dp), contentColor)
            Text(label, fontSize = clampedControlSp(12f), fontWeight = FontWeight.Medium, color = contentColor, maxLines = 1, softWrap = false)
        }
    }
}

/** UP 主投稿与合集详情通用的单列紧凑横向视频行。 */
@Composable
internal fun AuthorVideoRow(
    bvid: String,
    title: String,
    creatorName: String,
    creatorId: Long,
    creatorAvatar: String,
    coverUrl: String,
    durationText: String,
    publishedAtEpochSeconds: Long,
    viewCount: Long,
    transitionScene: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danmakuCount: Long = 0L,
) {
    val colors = MaterialTheme.colorScheme
    val boundsRef = remember(bvid) { VideoLaunchRectHolder() }
    val handleClick = rememberVideoCardClick(
        bvid = bvid, transitionScene = transitionScene, title = title, creatorName = creatorName,
        creatorId = creatorId, creatorAvatar = creatorAvatar, coverUrl = coverUrl,
        publishedAtEpochSeconds = publishedAtEpochSeconds, viewCount = viewCount,
        widthDp = VIDEO_ROW_COVER_W, heightDp = VIDEO_ROW_COVER_H,
        resolutionMultiplier = 1.25f, minEdgePx = 360, preserveAspectRatio = false,
        launchRectProvider = boundsRef::launchRect, preferBottomReveal = true, onClick = onClick,
    )
    val published = remember(publishedAtEpochSeconds) {
        if (publishedAtEpochSeconds > 0L) relativePublishedTime(publishedAtEpochSeconds) else ""
    }
    var showOptions by remember(bvid) { mutableStateOf(false) }

    Row(
        modifier = modifier.fillMaxWidth().clickable(onClick = handleClick)
            .padding(start = 14.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.Top,
    ) {
        SharedVideoCover(
            coverUrl = coverUrl, widthDp = VIDEO_ROW_COVER_W, heightDp = VIDEO_ROW_COVER_H,
            shape = VIDEO_ROW_COVER_SHAPE, resolutionMultiplier = 1.25f, minEdgePx = 360,
            durationText = durationText, compactBadge = true,
            modifier = Modifier.width(VIDEO_ROW_COVER_W)
                .border(0.5.dp, colors.outline.copy(alpha = 0.25f), VIDEO_ROW_COVER_SHAPE)
                .onPlaced { boundsRef.coordinates = it },
        )
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f).heightIn(min = VIDEO_ROW_COVER_H), Arrangement.SpaceBetween) {
            FadingTitle(
                text = title, maxLines = 2, fontSize = 14.sp, lineHeight = 19.sp,
                fontWeight = FontWeight.Medium, color = colors.onSurface, modifier = Modifier.padding(end = 8.dp),
            )
            Column(Modifier.padding(top = 4.dp)) {
                if (published.isNotEmpty()) {
                    Text(published, fontSize = 11.5.sp, lineHeight = 15.sp, color = colors.onSurfaceVariant, maxLines = 1)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        if (viewCount > 0L) {
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                                AuthorPlayOutlineIcon(colors.onSurfaceVariant.copy(alpha = 0.85f), Modifier.size(9.5.dp))
                                Text(formatViewCount(viewCount), fontSize = 11.5.sp, lineHeight = 15.sp, color = colors.onSurfaceVariant, maxLines = 1, softWrap = false)
                            }
                        }
                        if (danmakuCount > 0L) {
                            Text("${formatViewCount(danmakuCount)} 弹幕", fontSize = 11.5.sp, lineHeight = 15.sp, color = colors.onSurfaceVariant, maxLines = 1, softWrap = false)
                        }
                    }
                    IconButton(onClick = { showOptions = true }, modifier = Modifier.size(28.dp)) {
                        Icon(SmdafIcons.MoreVertical, "视频选项", Modifier.size(17.dp), colors.onSurfaceVariant.copy(alpha = 0.78f))
                    }
                }
            }
        }
    }

    if (showOptions) {
        VideoCardOptionsSheet(
            bvid = bvid, title = title, creatorName = creatorName, creatorId = creatorId,
            coverUrl = coverUrl, durationText = durationText, publishedAtEpochSeconds = publishedAtEpochSeconds,
            onCreatorClick = null, onDismiss = { showOptions = false },
        )
    }
}

@Composable
internal fun AuthorVideoRowSkeleton(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.Top) {
        SmdafShimmerBox(Modifier.size(VIDEO_ROW_COVER_W, VIDEO_ROW_COVER_H), VIDEO_ROW_COVER_SHAPE)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f).height(VIDEO_ROW_COVER_H).padding(vertical = 2.dp), Arrangement.SpaceBetween) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                SmdafShimmerBox(Modifier.fillMaxWidth(0.92f).height(13.dp), RoundedCornerShape(4.dp))
                SmdafShimmerBox(Modifier.fillMaxWidth(0.64f).height(13.dp), RoundedCornerShape(4.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                SmdafShimmerBox(Modifier.fillMaxWidth(0.36f).height(10.dp), RoundedCornerShape(4.dp))
                SmdafShimmerBox(Modifier.fillMaxWidth(0.52f).height(10.dp), RoundedCornerShape(4.dp))
            }
        }
    }
}

@Composable
internal fun AuthorPlayOutlineIcon(color: Color, modifier: Modifier = Modifier) {
    Spacer(
        modifier = modifier.drawWithCache {
            val path = Path().apply {
                moveTo(size.width * 0.22f, size.height * 0.14f)
                lineTo(size.width * 0.86f, size.height * 0.50f)
                lineTo(size.width * 0.22f, size.height * 0.86f)
                close()
            }
            val stroke = Stroke((size.width * 0.13f).coerceAtLeast(1.1f), join = StrokeJoin.Round, cap = StrokeCap.Round)
            onDrawBehind { drawPath(path = path, color = color, style = stroke) }
        },
    )
}

@Composable
internal fun AuthorFitAsyncImage(
    url: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    crossfade: Boolean = false,
    onRatioDetected: ((Float) -> Unit)? = null,
) {
    val context = LocalContext.current
    AsyncImage(
        model = remember(context, url, crossfade) {
            ImageRequest.Builder(context).data(url).scale(Scale.FIT).allowHardware(true).crossfade(crossfade).build()
        },
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        alignment = alignment,
        filterQuality = FilterQuality.High,
        onSuccess = onRatioDetected?.let { cb ->
            { r -> r.result.drawable.let { if (it.intrinsicWidth > 0 && it.intrinsicHeight > 0) cb(it.intrinsicWidth.toFloat() / it.intrinsicHeight) } }
        },
        modifier = modifier,
    )
}

@Composable
internal fun AuthorPaginationFooter(
    loadingMore: Boolean,
    hasMore: Boolean,
    error: String?,
    itemCount: Int,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
) {
    LaunchedEffect(itemCount, hasMore, loadingMore, error) { if (hasMore && !loadingMore && error == null) onLoadMore() }
    when {
        error != null -> MessagePanel("加载更多未完成", error, Modifier.padding(horizontal = 20.dp, vertical = 12.dp), "重试", onRetry)
        loadingMore -> Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), Arrangement.Center) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        }
        else -> Spacer(Modifier.height(12.dp))
    }
}
