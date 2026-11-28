package com.smdaf.app.feature.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.components.SlideTabPager
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.components.YouTubeVideoCard
import com.smdaf.app.ui.components.YouTubeVideoCardSkeleton
import com.smdaf.app.ui.components.switchToPage
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafIcons
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

internal const val UNSELECTED_AUTHOR_ALPHA = 0.95f

internal enum class StripRevealMode {
    NONE,
    SCROLL_BY,
    ANIMATE_TO_ITEM,
}

internal data class StripRevealAction(
    val mode: StripRevealMode,
    val deltaPx: Float = 0f,
)

/**
 * 计算头像条滚入视口的动作：
 * - 已完整位于视口内时不滚动，避免连点头像时触发 `LazyRow` 滚动动画吞掉下一次点击；
 * - 仅边缘被裁切时同步按最小差值补齐，避免惯性动画阻断连续点击；
 * - 完全不在视口内（如横滑切页后）时平滑滚入。
 */
internal fun computeStripRevealAction(
    itemOffset: Int?,
    itemSize: Int,
    viewportStart: Int,
    viewportEnd: Int,
): StripRevealAction {
    if (itemOffset == null) return StripRevealAction(StripRevealMode.ANIMATE_TO_ITEM)
    val itemEnd = itemOffset + itemSize
    return when {
        itemOffset < viewportStart -> StripRevealAction(
            mode = StripRevealMode.SCROLL_BY,
            deltaPx = (itemOffset - viewportStart).toFloat(),
        )
        itemEnd > viewportEnd -> StripRevealAction(
            mode = StripRevealMode.SCROLL_BY,
            deltaPx = (itemEnd - viewportEnd).toFloat(),
        )
        else -> StripRevealAction(StripRevealMode.NONE)
    }
}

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
    var groupSheetVisible by remember { mutableStateOf(false) }
    var editingGroupId by remember { mutableStateOf<Long?>(null) }

    FollowingScreenContent(
        state = state,
        contentPadding = contentPadding,
        onRefresh = viewModel::refresh,
        onSelectAuthor = viewModel::selectAuthor,
        onLoadMoreFollowing = viewModel::loadMoreFollowing,
        onLoadMoreDynamicFeed = viewModel::loadMoreDynamicFeed,
        onLoadMoreAuthorVideos = viewModel::loadMoreAuthorVideos,
        onOpenVideo = onOpenVideo,
        onOpenAuthor = onOpenAuthor,
        onOpenGroupManager = { targetGroupId ->
            editingGroupId = targetGroupId
            groupSheetVisible = true
        },
        onLogin = onLogin,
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
    onRefresh: () -> Unit,
    onSelectAuthor: (String) -> Unit,
    onLoadMoreFollowing: () -> Unit,
    onLoadMoreDynamicFeed: () -> Unit,
    onLoadMoreAuthorVideos: (Long) -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onOpenGroupManager: (Long?) -> Unit,
    onLogin: () -> Unit,
) {
    val authorRowState = rememberLazyListState()
    val latestState by rememberUpdatedState(state)
    val latestOnSelectAuthor by rememberUpdatedState(onSelectAuthor)
    val latestOnLoadMoreAuthorVideos by rememberUpdatedState(onLoadMoreAuthorVideos)
    var lastTriggeredAuthorCount by remember(state.lastRefreshedEpochMillis) { mutableIntStateOf(-1) }

    val authorKeys = remember(state.authorSections) { state.authorSections.map { it.sectionKey } }
    val selectedAuthorIndex = remember(authorKeys, state.selectedAuthorKey) {
        authorKeys.indexOf(state.selectedAuthorKey).takeIf { it >= 0 } ?: 0
    }
    val authorPagerState = rememberPagerState(
        initialPage = selectedAuthorIndex,
        pageCount = { state.authorSections.size.coerceAtLeast(1) },
    )

    LaunchedEffect(authorKeys) {
        if (state.authorSections.isNotEmpty() &&
            selectedAuthorIndex in 0 until authorPagerState.pageCount &&
            authorPagerState.currentPage != selectedAuthorIndex &&
            !authorPagerState.isScrollInProgress
        ) {
            authorPagerState.scrollToPage(selectedAuthorIndex)
        }
    }

    LaunchedEffect(authorPagerState) {
        snapshotFlow { authorPagerState.targetPage }
            .distinctUntilChanged()
            .collect { targetPage ->
                val targetAuthor = latestState.authorSections.getOrNull(targetPage) ?: return@collect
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
    }

    LaunchedEffect(authorRowState, authorPagerState, state.loggedIn, state.lastRefreshedEpochMillis) {
        if (!state.loggedIn) return@LaunchedEffect
        snapshotFlow {
            val info = authorRowState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val total = info.totalItemsCount
            val current = latestState
            val count = current.authorSections.size
            val nearStripEnd = total > 0 && lastVisible >= total - 4
            val nearPagerEnd = count > 0 && authorPagerState.currentPage >= count - 4
            val shouldTrigger = current.loggedIn &&
                current.followingHasMore &&
                !current.loadingMoreFollowing &&
                !current.refreshing &&
                (nearStripEnd || nearPagerEnd) &&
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
        authorRowState = authorRowState,
        authorPagerState = authorPagerState,
        contentPadding = contentPadding,
        onRefresh = {
            lastTriggeredAuthorCount = -1
            onRefresh()
        },
        onSelectAuthor = onSelectAuthor,
        onPageSettled = { settled ->
            val settledAuthor = latestState.authorSections.getOrNull(settled)
            if (settledAuthor != null && settledAuthor.sectionKey != latestState.selectedAuthorKey) {
                latestOnSelectAuthor(settledAuthor.sectionKey)
            }
        },
        onLoadMoreDynamicFeed = onLoadMoreDynamicFeed,
        onLoadMoreAuthorVideos = onLoadMoreAuthorVideos,
        onOpenVideo = onOpenVideo,
        onOpenAuthor = onOpenAuthor,
        onOpenGroupManager = onOpenGroupManager,
        onLogin = onLogin,
    )
}

@Composable
private fun HomeFeedContent(
    state: HomeUiState,
    authorRowState: LazyListState,
    authorPagerState: PagerState,
    contentPadding: PaddingValues,
    onRefresh: () -> Unit,
    onSelectAuthor: (String) -> Unit,
    onPageSettled: (Int) -> Unit,
    onLoadMoreDynamicFeed: () -> Unit,
    onLoadMoreAuthorVideos: (Long) -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onOpenGroupManager: (Long?) -> Unit,
    onLogin: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val showAuthorStrip = state.loggedIn && state.authorSections.isNotEmpty()
    val activeAuthorIndex = if (state.authorSections.isNotEmpty()) {
        authorPagerState.targetPage.coerceIn(0, state.authorSections.lastIndex)
    } else {
        -1
    }
    val activeAuthor = state.authorSections.getOrNull(activeAuthorIndex) ?: state.selectedAuthor
    val activeAuthorKey = activeAuthor?.sectionKey

    LaunchedEffect(activeAuthorIndex) {
        if (activeAuthorIndex !in state.authorSections.indices || authorRowState.isScrollInProgress) {
            return@LaunchedEffect
        }
        val info = authorRowState.layoutInfo
        if (info.totalItemsCount == 0 || info.visibleItemsInfo.isEmpty()) {
            return@LaunchedEffect
        }
        val visible = info.visibleItemsInfo.firstOrNull { it.index == activeAuthorIndex }
        val action = computeStripRevealAction(
            itemOffset = visible?.offset,
            itemSize = visible?.size ?: 0,
            viewportStart = info.viewportStartOffset,
            viewportEnd = info.viewportEndOffset,
        )
        when (action.mode) {
            StripRevealMode.NONE -> Unit
            StripRevealMode.SCROLL_BY -> authorRowState.scrollBy(action.deltaPx)
            StripRevealMode.ANIMATE_TO_ITEM -> authorRowState.animateScrollToItem(activeAuthorIndex)
        }
    }

    val bottomPadding = contentPadding.calculateBottomPadding() + 20.dp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        if (showAuthorStrip) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                        ),
                ) {
                    AuthorAvatarStrip(
                        authors = state.authorSections,
                        selectedKey = activeAuthorKey,
                        listState = authorRowState,
                        loadingMore = state.loadingMoreFollowing,
                        onSelect = { index, section ->
                            val alreadySelected = section.sectionKey == activeAuthorKey
                            if (alreadySelected && section.kind == FollowingTabKind.GROUP && section.groupId != null) {
                                onOpenGroupManager(section.groupId)
                            } else {
                                onSelectAuthor(section.sectionKey)
                                scope.launch {
                                    authorPagerState.switchToPage(index)
                                }
                            }
                        },
                        onManageGroups = { onOpenGroupManager(null) },
                    )
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                    )
                }
            }
        }

        val contentInsets = if (showAuthorStrip) {
            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
        } else {
            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(contentInsets),
        ) {
            when {
                state.checkingAccount || (state.authorSections.isEmpty() && state.refreshing) -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = bottomPadding),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.5.dp)
                    }
                }
                !state.loggedIn -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 24.dp, bottom = bottomPadding),
                    ) {
                        EmptyCanvas(
                            title = "登录 B 站",
                            actionLabel = "登录",
                            onAction = onLogin,
                        )
                    }
                }
                state.authorSections.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = 16.dp,
                                end = 16.dp,
                                top = 24.dp,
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
                    SlideTabPager(
                        pagerState = authorPagerState,
                        onPageSettled = onPageSettled,
                        modifier = Modifier.fillMaxSize(),
                        beyondViewportPageCount = 1,
                        key = { index ->
                            state.authorSections.getOrNull(index)?.sectionKey ?: "empty-$index"
                        },
                    ) { page ->
                        val section = state.authorSections.getOrNull(page) ?: return@SlideTabPager
                        AuthorVideosPage(
                            section = section,
                            homeError = state.error,
                            isRefreshing = state.refreshing && state.authorSections.isNotEmpty(),
                            bottomPadding = bottomPadding,
                            onRefresh = onRefresh,
                            onLoadMoreDynamicFeed = onLoadMoreDynamicFeed,
                            onLoadMoreAuthorVideos = onLoadMoreAuthorVideos,
                            onOpenVideo = onOpenVideo,
                            onOpenAuthor = onOpenAuthor,
                            onEditGroup = { groupId -> onOpenGroupManager(groupId) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthorVideosPage(
    section: FollowingAuthorSection,
    homeError: String?,
    isRefreshing: Boolean,
    bottomPadding: Dp,
    onRefresh: () -> Unit,
    onLoadMoreDynamicFeed: () -> Unit,
    onLoadMoreAuthorVideos: (Long) -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onEditGroup: (Long) -> Unit,
) {
    val videoListState = rememberLazyListState()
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

    SmdafVerticalFeedList(
        state = videoListState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = 0.dp,
            bottom = bottomPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        loadMoreEnabled = canLoadMore,
        onLoadMore = triggerLoadMore,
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
                    YouTubeVideoCardSkeleton()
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
                        detail = "勾选几位关注的 UP 主，即可在此聚合查看他们的更新。",
                        actionLabel = "管理成员",
                        onAction = { section.groupId?.let(onEditGroup) },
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
                    YouTubeVideoCard(
                        bvid = video.bvid,
                        title = video.title,
                        creatorName = video.creatorName,
                        creatorId = video.creatorId,
                        creatorAvatar = video.creatorAvatar.ifBlank {
                            if (isSingleAuthor) section.creatorAvatar else ""
                        },
                        coverUrl = video.coverUrl,
                        durationText = video.durationText,
                        publishedAtEpochSeconds = video.publishedAtEpochSeconds,
                        viewCount = video.viewCount,
                        transitionScene = "home:${section.sectionKey}",
                        onClick = { onOpenVideo(video.bvid, video.coverUrl) },
                        onCreatorClick = if (video.creatorId > 0L) {
                            {
                                onOpenAuthor(
                                    video.creatorId,
                                    video.creatorName,
                                    video.creatorAvatar.ifBlank {
                                        if (isSingleAuthor) section.creatorAvatar else ""
                                    },
                                )
                            }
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

@Composable
private fun AuthorAvatarStrip(
    authors: List<FollowingAuthorSection>,
    selectedKey: String?,
    listState: LazyListState,
    loadingMore: Boolean,
    onSelect: (Int, FollowingAuthorSection) -> Unit,
    onManageGroups: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 8.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.Top,
        ) {
            itemsIndexed(
                items = authors,
                key = { _, author -> author.sectionKey },
                contentType = { _, author -> author.kind.name },
            ) { index, author ->
                val selected = author.sectionKey == selectedKey
                AuthorAvatarItem(
                    section = author,
                    selected = selected,
                    onClick = { onSelect(index, author) },
                )
            }
            if (loadingMore) {
                item(key = "authors-loading-more") {
                    Box(
                        modifier = Modifier
                            .height(54.dp)
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 1.8.dp,
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onManageGroups,
                )
                .padding(start = 8.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = SmdafIcons.Plus,
                    contentDescription = "管理聚合分类",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "分类",
                fontSize = 11.sp,
                lineHeight = 14.sp,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun AuthorAvatarItem(
    section: FollowingAuthorSection,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val motion = LocalSmdafDesignTokens.current.motion
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.05f else 0.98f,
        animationSpec = motion.quickSpatialSpring(),
        label = "avatar-scale",
    )
    val contentAlpha by animateFloatAsState(
        targetValue = if (selected) 1f else UNSELECTED_AUTHOR_ALPHA,
        animationSpec = tween(durationMillis = motion.quickFadeMillis),
        label = "avatar-alpha",
    )
    val ringColor = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent

    Column(
        modifier = Modifier
            .width(74.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 3.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = contentAlpha
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .border(width = 2.dp, color = ringColor, shape = CircleShape)
                .padding(3.dp),
            contentAlignment = Alignment.Center,
        ) {
            when (section.kind) {
                FollowingTabKind.ALL -> Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = SmdafIcons.Layers,
                        contentDescription = "所有关注",
                        tint = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(22.dp),
                    )
                }
                FollowingTabKind.GROUP -> GroupAvatarCollage(
                    name = section.creatorName,
                    memberAvatars = section.memberAvatars,
                    selected = selected,
                )
                FollowingTabKind.AUTHOR -> AuthorAvatar(
                    avatarUrl = section.creatorAvatar,
                    size = 48.dp,
                )
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = section.creatorName,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun GroupAvatarCollage(
    name: String,
    memberAvatars: List<String>,
    selected: Boolean,
) {
    when {
        memberAvatars.size >= 2 -> {
            val grid = memberAvatars.take(4)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        CollageCell(grid.getOrNull(0).orEmpty(), Modifier.weight(1f).fillMaxSize())
                        CollageCell(grid.getOrNull(1).orEmpty(), Modifier.weight(1f).fillMaxSize())
                    }
                    if (grid.size > 2) {
                        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            CollageCell(grid.getOrNull(2).orEmpty(), Modifier.weight(1f).fillMaxSize())
                            CollageCell(
                                grid.getOrNull(3).orEmpty().ifBlank { grid.first() },
                                Modifier.weight(1f).fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
        memberAvatars.size == 1 -> AuthorAvatar(avatarUrl = memberAvatars.first(), size = 48.dp)
        else -> Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(
                    if (selected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant,
                ),
            contentAlignment = Alignment.Center,
        ) {
            val initial = name.trim().firstOrNull()?.toString()
            if (initial != null) {
                Text(
                    text = initial,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            } else {
                Icon(
                    imageVector = SmdafIcons.Layers,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun CollageCell(url: String, modifier: Modifier) {
    if (url.isBlank()) {
        Box(modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant))
    } else {
        SizedAsyncImage(
            url = url,
            widthDp = 24.dp,
            heightDp = 24.dp,
            modifier = modifier,
        )
    }
}
