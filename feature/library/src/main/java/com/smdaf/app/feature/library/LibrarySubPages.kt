package com.smdaf.app.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.smdaf.app.data.library.favoriteFolderStableKey
import com.smdaf.app.domain.BilibiliFavoriteFolder
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.navigation.LibrarySubPage
import com.smdaf.app.ui.components.CompactVideoRow
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.FadingTitle
import com.smdaf.app.ui.components.LocalIsTopRoute
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.components.StackedCollectionCover
import com.smdaf.app.ui.components.dragReorderHandleArea
import com.smdaf.app.ui.components.rememberLazyListReorderState
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.designsystem.SmdafShimmerHost
import com.smdaf.app.ui.relativePublishedTime
import com.smdaf.app.ui.theme.FavoriteRemoveRedDark
import com.smdaf.app.ui.theme.FavoriteRemoveRedLight
import com.smdaf.app.ui.theme.FollowPillContainerDark
import com.smdaf.app.ui.theme.FollowPillContainerLight
import com.smdaf.app.ui.theme.FollowPillContentDark
import com.smdaf.app.ui.theme.FollowPillContentLight
import com.smdaf.app.ui.theme.LibraryBackgroundDark
import com.smdaf.app.ui.theme.LibraryBackgroundLight
import com.smdaf.app.ui.theme.VideoDetailPageCardDark
import com.smdaf.app.ui.theme.VideoDetailPageCardLight
import com.smdaf.app.ui.theme.VideoDetailTextPrimaryDark
import com.smdaf.app.ui.theme.VideoDetailTextPrimaryLight
import com.smdaf.app.ui.theme.clampedControlSp

private val COLLECTION_STYLE_COVER_W = 152.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibrarySubPageView(
    page: LibrarySubPage,
    state: LibraryUiState,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onOpenFavoriteFolder: (BilibiliFavoriteFolder) -> Unit,
    onLogin: () -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onSelectFolderTab: (FavoriteFolderTab) -> Unit,
    onRefreshFolders: () -> Unit,
    onBeginFolderSort: () -> Unit,
    onMoveFolder: (Int, Int) -> Unit,
    onCommitFolderOrder: () -> Unit,
    onCancelFolderSort: () -> Unit,
) {
    val folderSortMode = page == LibrarySubPage.FAVORITES && state.folderSortMode
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val pageBackground = if (isDark) LibraryBackgroundDark else LibraryBackgroundLight

    BackHandler(enabled = folderSortMode && LocalIsTopRoute.current) {
        onCancelFolderSort()
    }

    val title = when {
        folderSortMode -> "收藏夹排序"
        page == LibrarySubPage.FAVORITES -> "收藏夹"
        else -> "历史浏览"
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        containerColor = pageBackground,
        topBar = {
            Column(Modifier.fillMaxWidth()) {
                TopAppBar(
                    title = { Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = pageBackground,
                        scrolledContainerColor = pageBackground,
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                if (folderSortMode) onCancelFolderSort() else onBack()
                            },
                        ) {
                            Icon(SmdafIcons.Back, contentDescription = "返回")
                        }
                    },
                    actions = {
                        when {
                            page == LibrarySubPage.HISTORY && state.history.isNotEmpty() -> {
                                TextButton(onClick = onClearHistory) { Text("清空") }
                            }
                            folderSortMode -> {
                                if (state.folderSortSubmitting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.padding(end = 14.dp).size(18.dp),
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    TextButton(onClick = onCommitFolderOrder) {
                                        Text("完成")
                                    }
                                }
                            }
                            page == LibrarySubPage.FAVORITES &&
                                state.activeFolderTab == FavoriteFolderTab.CREATED &&
                                state.canSortCreatedFolders -> {
                                IconButton(onClick = onBeginFolderSort) {
                                    Icon(SmdafIcons.BatchManage, contentDescription = "收藏夹排序")
                                }
                            }
                        }
                    },
                )
                if (folderSortMode && state.folderSortError != null) {
                    EditSaveErrorStrip(text = state.folderSortError)
                }
            }
        },
    ) { innerPadding ->
        when (page) {
            LibrarySubPage.FAVORITES -> AllFavoritesSubPage(
                state = state,
                sortMode = folderSortMode,
                padding = innerPadding,
                onOpenFolder = onOpenFavoriteFolder,
                onSelectTab = onSelectFolderTab,
                onRefresh = onRefreshFolders,
                onLogin = onLogin,
                onMoveFolder = onMoveFolder,
            )
            LibrarySubPage.HISTORY -> HistorySubPage(
                videos = state.history,
                padding = innerPadding,
                onOpenVideo = onOpenVideo,
                onOpenAuthor = onOpenAuthor,
                onRemove = onRemoveHistory,
            )
        }
    }
}

/** 编辑态或单条操作通用失败提示条；普通态可点击右侧关闭或随下次操作清除。 */
@Composable
internal fun EditSaveErrorStrip(
    text: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val accent = if (isDark) FavoriteRemoveRedDark else FavoriteRemoveRedLight
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(accent.copy(alpha = if (isDark) 0.16f else 0.10f))
            .padding(start = 16.dp, end = if (onDismiss != null || onAction != null) 8.dp else 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            TextButton(onClick = onAction) {
                Text(actionLabel, fontSize = 12.5.sp, color = accent, fontWeight = FontWeight.SemiBold)
            }
        }
        if (onDismiss != null) {
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(SmdafIcons.Close, contentDescription = "关闭提示", tint = accent, modifier = Modifier.size(15.dp))
            }
        }
    }
}

/**
 * 全部收藏夹页面：严格区分「我创建的」与「我收藏的」，仅「我创建的」支持按 B 站接口规则拖动排序。
 */
@Composable
private fun AllFavoritesSubPage(
    state: LibraryUiState,
    sortMode: Boolean,
    padding: PaddingValues,
    onOpenFolder: (BilibiliFavoriteFolder) -> Unit,
    onSelectTab: (FavoriteFolderTab) -> Unit,
    onRefresh: () -> Unit,
    onLogin: () -> Unit,
    onMoveFolder: (Int, Int) -> Unit,
) {
    if (!state.loggedIn) {
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            EmptyCanvas(
                title = "登录后查看收藏夹",
                actionLabel = "去登录",
                onAction = onLogin,
            )
        }
        return
    }

    val listState = rememberLazyListState()
    val showTabs = !sortMode && (state.hasCollectedFolders || state.collectedFoldersError != null)
    val effectiveTab = if (sortMode || !showTabs) FavoriteFolderTab.CREATED else state.activeFolderTab
    val shownFolders = when (effectiveTab) {
        FavoriteFolderTab.CREATED -> state.createdFolders
        FavoriteFolderTab.COLLECTED -> state.collectedFolders
    }
    val minDraggableIdx = state.pinTargetIndexForCreated()
    val canDrag = sortMode && !state.folderSortSubmitting
    val reorderState = rememberLazyListReorderState(
        listState = listState,
        canDragIndex = { idx -> canDrag && idx >= minDraggableIdx && idx in shownFolders.indices },
        canDropAtIndex = { idx -> canDrag && idx >= minDraggableIdx && idx in shownFolders.indices },
        onMove = onMoveFolder,
    )

    SmdafShimmerHost {
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (showTabs) {
                FavoriteFolderTabChips(
                    selected = effectiveTab,
                    onSelect = onSelectTab,
                    modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
                )
            }

            if (sortMode) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .dragReorderHandleArea(reorderState = reorderState, enabled = canDrag),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
                ) {
                    itemsIndexed(
                        items = shownFolders,
                        key = { _, folder -> favoriteFolderStableKey(folder) },
                        contentType = { _, _ -> "favorite-collection-row" },
                    ) { index, folder ->
                        val key = favoriteFolderStableKey(folder)
                        val dragging = reorderState.draggingKey == key
                        val draggable = index >= minDraggableIdx
                        FavoriteCollectionStyleRow(
                            folder = folder,
                            showDragHandle = draggable,
                            isDragging = dragging,
                            onClick = null,
                            modifier = Modifier
                                .zIndex(if (dragging) 1f else 0f)
                                .graphicsLayer {
                                    translationY = reorderState.offsetForKey(key)
                                    scaleX = if (dragging) 1.015f else 1f
                                    scaleY = if (dragging) 1.015f else 1f
                                },
                        )
                    }
                }
            } else {
                val activeError = if (effectiveTab == FavoriteFolderTab.COLLECTED) {
                    state.collectedFoldersError
                } else {
                    state.favoriteFoldersError
                }
                SmdafVerticalFeedList(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    isRefreshing = state.favoriteFoldersRefreshing,
                    onRefresh = onRefresh,
                    contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
                ) {
                    when {
                        state.favoriteFoldersLoading && shownFolders.isEmpty() -> items(
                            count = 6,
                            key = { "fav-col-sk-$it" },
                        ) {
                            FavoriteCollectionRowSkeleton()
                        }
                        activeError != null && shownFolders.isEmpty() -> item(key = "fav-col-err") {
                            MessagePanel(
                                title = "收藏夹没有加载出来",
                                detail = activeError,
                                modifier = Modifier.padding(16.dp),
                                actionLabel = "重试",
                                onAction = onRefresh,
                            )
                        }
                        shownFolders.isEmpty() -> Unit
                        else -> items(
                            items = shownFolders,
                            key = { folder -> favoriteFolderStableKey(folder) },
                            contentType = { "favorite-collection-row" },
                        ) { folder ->
                            FavoriteCollectionStyleRow(
                                folder = folder,
                                showDragHandle = false,
                                isDragging = false,
                                onClick = { onOpenFolder(folder) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteFolderTabChips(
    selected: FavoriteFolderTab,
    onSelect: (FavoriteFolderTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(FavoriteFolderTab.entries, key = { it.name }) { tab ->
            val active = tab == selected
            val container = when {
                active && isDark -> FollowPillContainerDark
                active -> FollowPillContainerLight
                isDark -> VideoDetailPageCardDark
                else -> VideoDetailPageCardLight
            }
            val content = when {
                active && isDark -> FollowPillContentDark
                active -> FollowPillContentLight
                isDark -> VideoDetailTextPrimaryDark
                else -> VideoDetailTextPrimaryLight
            }
            Surface(
                color = container,
                shape = CircleShape,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onSelect(tab) },
            ) {
                Text(
                    text = tab.label,
                    fontSize = clampedControlSp(12.5f),
                    lineHeight = clampedControlSp(16f),
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = content,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun FavoriteCollectionStyleRow(
    folder: BilibiliFavoriteFolder,
    showDragHandle: Boolean,
    isDragging: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val badgeKind = when {
        folder.isSeason -> "合集"
        folder.isCollected -> "收藏"
        else -> "收藏夹"
    }
    val subLine = remember(folder.updatedAtEpochSeconds, folder.isCollected, folder.creatorName, folder.isPrivate) {
        buildString {
            if (folder.isCollected) {
                if (folder.creatorName.isNotBlank()) append(folder.creatorName)
                if (folder.updatedAtEpochSeconds > 0L) {
                    if (isNotEmpty()) append(" · ")
                    append(relativePublishedTime(folder.updatedAtEpochSeconds))
                }
            } else {
                append(if (folder.isPrivate) "私密" else "公开")
                if (folder.updatedAtEpochSeconds > 0L) {
                    append(" · ")
                    append(relativePublishedTime(folder.updatedAtEpochSeconds))
                }
            }
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(if (isDragging) colors.surfaceVariant.copy(alpha = 0.55f) else Color.Transparent)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 14.dp, end = if (showDragHandle) 6.dp else 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        StackedCollectionCover(
            primaryCoverUrl = folder.coverUrl,
            secondaryCoverUrl = folder.secondaryCoverUrl,
            itemCount = folder.mediaCount,
            widthDp = COLLECTION_STYLE_COVER_W,
            cornerRadius = 8.dp,
            badgeText = "$badgeKind ${folder.mediaCount}个视频",
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(top = 5.dp)) {
            FadingTitle(
                text = folder.title,
                maxLines = 2,
                fontSize = 15.5.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
            )
            if (subLine.isNotEmpty()) {
                Text(
                    text = subLine,
                    modifier = Modifier.padding(top = 10.dp),
                    color = colors.onSurfaceVariant,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showDragHandle) {
            Box(
                modifier = Modifier
                    .padding(top = 26.dp)
                    .size(40.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = SmdafIcons.DragLines,
                    contentDescription = "拖动排序",
                    tint = colors.onSurfaceVariant.copy(alpha = 0.82f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun FavoriteCollectionRowSkeleton() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.width(COLLECTION_STYLE_COVER_W), horizontalAlignment = Alignment.CenterHorizontally) {
            SmdafShimmerBox(Modifier.fillMaxWidth(0.88f).height(5.dp), RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
            Spacer(Modifier.height(1.5.dp))
            SmdafShimmerBox(Modifier.width(COLLECTION_STYLE_COVER_W).height(86.dp), RoundedCornerShape(8.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SmdafShimmerBox(Modifier.fillMaxWidth(0.75f).height(15.dp), RoundedCornerShape(4.dp))
            SmdafShimmerBox(Modifier.fillMaxWidth(0.32f).height(12.dp), RoundedCornerShape(4.dp))
        }
    }
}

@Composable
private fun HistorySubPage(
    videos: List<LibraryVideo>,
    padding: PaddingValues,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onRemove: (String) -> Unit,
) {
    if (videos.isEmpty()) {
        Spacer(modifier = Modifier.fillMaxSize().padding(padding))
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items(videos, key = { it.bvid }) { video ->
            val viewedText = remember(video.viewedAtEpochMillis) {
                if (video.viewedAtEpochMillis > 0L) {
                    "浏览于 ${relativePublishedTime(video.viewedAtEpochMillis / 1000L)}"
                } else {
                    null
                }
            }
            CompactVideoRow(
                bvid = video.bvid,
                title = video.title,
                creatorName = video.creatorName,
                creatorId = video.creatorId,
                creatorAvatar = "",
                coverUrl = video.coverUrl,
                durationText = video.durationText,
                publishedAtEpochSeconds = video.viewedAtEpochMillis / 1000L,
                viewCount = 0L,
                middleLineText = video.creatorName,
                bottomLineText = viewedText,
                transitionScene = "library-sub:HISTORY",
                onClick = { onOpenVideo(video.bvid, video.coverUrl) },
                onCreatorClick = if (video.creatorId > 0L) {
                    { onOpenAuthor(video.creatorId, video.creatorName, "") }
                } else {
                    null
                },
                removeActionLabel = "删除此条浏览记录",
                onRemove = { onRemove(video.bvid) },
                showFavoriteAction = true,
            )
        }
    }
}

@Composable
internal fun LibraryOptionRow(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
