package com.smdaf.app.feature.library

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.BilibiliFavoriteFolder
import com.smdaf.app.domain.FavoriteResourceItem
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.ui.components.CompactVideoRow
import com.smdaf.app.ui.components.CompactVideoRowSkeleton
import com.smdaf.app.ui.components.ExpandableText
import com.smdaf.app.ui.components.LocalIsTopRoute
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SmdafBottomSheet
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.components.dragReorderHandleArea
import com.smdaf.app.ui.components.rememberLazyListReorderState
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerHost
import com.smdaf.app.ui.designsystem.withStrokeWidth
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight
import com.smdaf.app.ui.theme.VideoDetailDividerDark
import com.smdaf.app.ui.theme.VideoDetailDividerLight
import com.smdaf.app.ui.theme.VideoDetailPageCardDark
import com.smdaf.app.ui.theme.VideoDetailPageCardLight
import com.smdaf.app.ui.theme.clampedControlSp

private enum class BatchTargetAction { COPY, MOVE }

/**
 * 单个收藏夹内部视频列表页面：
 * 普通态与批量管理态均复用 `CompactVideoRow`，统一使用 `SmdafVerticalFeedList` 下拉刷新与 `SmdafShimmerHost` 骨架扫光。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoriteFolderScreen(
    viewModel: FavoriteFolderViewModel,
    onBack: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onOpenPlaylist: ((PlaybackPlaylist, Int) -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val searchFocusRequester = remember { FocusRequester() }
    var deleteConfirmVisible by remember { mutableStateOf(false) }
    var pendingTargetAction by remember { mutableStateOf<BatchTargetAction?>(null) }

    LaunchedEffect(state.searchActive) {
        if (state.searchActive) {
            runCatching { searchFocusRequester.requestFocus() }
        }
    }

    BackHandler(enabled = (state.batchMode || state.searchActive) && LocalIsTopRoute.current) {
        when {
            state.batchMode -> viewModel.cancelBatchMode()
            state.searchActive -> viewModel.closeSearch()
        }
    }

    val subtitle = buildString {
        if (state.creatorName.isNotBlank() && state.isCollected) {
            append(state.creatorName)
            append(" · ")
        }
        append(if (state.isSeason) "收藏合集" else "收藏夹")
    }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            Column(Modifier.fillMaxWidth()) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = colors.surface,
                        scrolledContainerColor = colors.surface,
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                when {
                                    state.batchMode -> viewModel.cancelBatchMode()
                                    state.searchActive -> viewModel.closeSearch()
                                    else -> onBack()
                                }
                            },
                        ) {
                            Icon(SmdafIcons.Back, "返回", Modifier.size(20.dp), colors.onSurface)
                        }
                    },
                    title = {
                        when {
                            state.batchMode -> {
                                Text(
                                    text = "批量管理",
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.onSurface,
                                )
                            }
                            state.searchActive -> {
                                FolderInlineSearchField(
                                    query = state.searchQuery,
                                    focusRequester = searchFocusRequester,
                                    onQueryChange = viewModel::updateSearchQuery,
                                    onSubmit = viewModel::submitSearch,
                                    onClear = {
                                        viewModel.updateSearchQuery("")
                                        viewModel.submitSearch()
                                    },
                                )
                            }
                            else -> {
                                Column {
                                    Text(
                                        text = state.title,
                                        fontSize = 16.sp,
                                        lineHeight = 20.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = subtitle,
                                        fontSize = 11.5.sp,
                                        lineHeight = 14.sp,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        when {
                            state.batchMode -> {
                                if (state.batchActionInFlight) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.padding(end = 14.dp).size(18.dp),
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    TextButton(
                                        enabled = !state.loading && !state.refreshing,
                                        onClick = viewModel::finishBatchMode,
                                    ) {
                                        Text("完成", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                            state.searchActive -> {
                                TextButton(onClick = viewModel::submitSearch) {
                                    Text("搜索")
                                }
                            }
                            else -> {
                                if (!state.isSeason) {
                                    IconButton(onClick = viewModel::openSearch) {
                                        Icon(SmdafIcons.Search, "搜索收藏夹", Modifier.size(20.dp), colors.onSurface)
                                    }
                                }
                                if (state.canManage) {
                                    IconButton(onClick = viewModel::enterBatchMode) {
                                        Icon(SmdafIcons.BatchManage, "批量管理与排序", Modifier.size(21.dp), colors.onSurface)
                                    }
                                }
                            }
                        }
                    },
                )
                HorizontalDivider(thickness = 0.5.dp, color = colors.outline.copy(alpha = 0.45f))
                when {
                    state.batchError != null -> EditSaveErrorStrip(
                        text = state.batchError.orEmpty(),
                        onDismiss = if (!state.batchMode) viewModel::clearBatchError else null,
                    )
                    !state.batchMode && state.error != null && state.items.isNotEmpty() -> EditSaveErrorStrip(
                        text = state.error.orEmpty(),
                        actionLabel = "重试",
                        onAction = { viewModel.refresh() },
                    )
                }
            }
        },
        bottomBar = {
            if (state.batchMode) {
                BatchManageBottomBar(
                    allSelected = state.allSelected,
                    selectedCount = state.selectedCount,
                    enabled = state.selectedCount > 0 && !state.batchActionInFlight && !state.loading,
                    onToggleSelectAll = viewModel::toggleSelectAll,
                    onDelete = { deleteConfirmVisible = true },
                    onCopy = {
                        viewModel.ensureTargetFoldersLoaded()
                        pendingTargetAction = BatchTargetAction.COPY
                    },
                    onMove = {
                        viewModel.ensureTargetFoldersLoaded()
                        pendingTargetAction = BatchTargetAction.MOVE
                    },
                )
            }
        },
    ) { innerPadding ->
        if (state.batchMode) {
            BatchManageVideoList(
                state = state,
                padding = innerPadding,
                onToggleSelect = viewModel::toggleSelection,
                onMoveItem = viewModel::moveItemInBatch,
                onRefresh = { viewModel.refresh() },
                onLoadMore = viewModel::loadMore,
            )
        } else {
            NormalFolderVideoList(
                state = state,
                padding = innerPadding,
                onRefresh = { viewModel.refresh() },
                onLoadMore = viewModel::loadMore,
                onCycleSortOrder = viewModel::cycleSortOrder,
                onPlayAll = {
                    val pl = viewModel.buildPlaylist()
                    if (pl != null && onOpenPlaylist != null) {
                        onOpenPlaylist(pl, pl.currentIndex)
                    } else {
                        state.items.firstOrNull { !it.isInvalid && it.bvid.isNotBlank() }
                            ?.let { onOpenVideo(it.bvid, it.coverUrl) }
                    }
                },
                onOpenVideoItem = { item ->
                    if (item.isInvalid || item.bvid.isBlank()) {
                        Toast.makeText(context, "该视频已失效", Toast.LENGTH_SHORT).show()
                    } else {
                        val pl = viewModel.buildPlaylist(item.bvid)
                        if (pl != null && onOpenPlaylist != null) {
                            onOpenPlaylist(pl, pl.currentIndex)
                        } else {
                            onOpenVideo(item.bvid, item.coverUrl)
                        }
                    }
                },
                onOpenAuthor = onOpenAuthor,
                onRemoveSingle = viewModel::removeSingleItem,
            )
        }
    }

    if (deleteConfirmVisible) {
        AlertDialog(
            onDismissRequest = { deleteConfirmVisible = false },
            title = { Text("移出所选视频？") },
            text = { Text("将从「${state.title}」中移出已选的 ${state.selectedCount} 个视频。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteConfirmVisible = false
                        viewModel.batchRemoveSelected()
                    },
                ) { Text("移出") }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmVisible = false }) { Text("取消") }
            },
        )
    }

    pendingTargetAction?.let { action ->
        TargetFavoriteFolderPickerSheet(
            title = if (action == BatchTargetAction.MOVE) "移动到收藏夹" else "复制到收藏夹",
            folders = state.targetFolders,
            loading = state.targetFoldersLoading,
            error = state.targetFoldersError,
            onRetry = { viewModel.ensureTargetFoldersLoaded(force = true) },
            onSelect = { target ->
                pendingTargetAction = null
                viewModel.batchCopyOrMoveSelected(target, move = action == BatchTargetAction.MOVE)
            },
            onDismiss = { pendingTargetAction = null },
        )
    }
}

@Composable
private fun NormalFolderVideoList(
    state: FavoriteFolderDetailUiState,
    padding: PaddingValues,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onCycleSortOrder: () -> Unit,
    onPlayAll: () -> Unit,
    onOpenVideoItem: (FavoriteResourceItem) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onRemoveSingle: (FavoriteResourceItem) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val displayCount = state.totalCount.takeIf { it > 0 } ?: state.items.size

    SmdafShimmerHost {
        SmdafVerticalFeedList(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            isRefreshing = state.refreshing,
            onRefresh = onRefresh,
            loadMoreEnabled = !state.loading && !state.refreshing && !state.loadingMore &&
                state.hasMore && state.loadMoreError == null,
            onLoadMore = onLoadMore,
            contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val cleanIntro = state.intro.trim()
            if (cleanIntro.isNotEmpty()) {
                item(key = "fav-intro") {
                    ExpandableText(
                        text = cleanIntro,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                        collapseCharLimit = 90,
                        collapsedMaxLines = 3,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.5.sp),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            if (displayCount > 0 || state.items.isNotEmpty()) {
                item(key = "fav-controls") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (state.searchQuery.isNotBlank()) "找到 ${state.items.size} 个视频" else "共 $displayCount 个视频",
                            fontSize = 12.5.sp,
                            color = colors.onSurfaceVariant,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!state.isSeason) {
                                FolderActionPill(
                                    label = state.sortOrder.label,
                                    icon = SmdafIcons.ArrowUpDown,
                                    containerColor = colors.surfaceVariant.copy(alpha = 0.72f),
                                    contentColor = colors.onSurfaceVariant,
                                    onClick = onCycleSortOrder,
                                )
                            }
                            if (state.items.any { !it.isInvalid && it.bvid.isNotBlank() }) {
                                FolderActionPill(
                                    label = "顺序播放全部",
                                    icon = SmdafIcons.ListVideo,
                                    containerColor = colors.primaryContainer.copy(alpha = 0.7f),
                                    contentColor = colors.primary,
                                    onClick = onPlayAll,
                                )
                            }
                        }
                    }
                }
            }

            when {
                state.loading && state.items.isEmpty() -> items(7, key = { "fav-v-sk-$it" }) {
                    CompactVideoRowSkeleton()
                }
                state.error != null && state.items.isEmpty() -> item(key = "fav-v-err") {
                    MessagePanel(
                        title = "收藏夹视频没有加载出来",
                        detail = state.error,
                        modifier = Modifier.padding(16.dp),
                        actionLabel = "重试",
                        onAction = onRefresh,
                    )
                }
                state.items.isEmpty() -> Unit
                else -> {
                    items(
                        items = state.items,
                        key = { favoriteItemStableKey(it) },
                        contentType = { "fav-video-row" },
                    ) { item ->
                        CompactVideoRow(
                            bvid = item.bvid,
                            title = item.title,
                            creatorName = item.creatorName,
                            creatorId = item.creatorId,
                            creatorAvatar = item.creatorAvatar,
                            coverUrl = item.coverUrl,
                            durationText = item.durationText,
                            publishedAtEpochSeconds = item.publishedAtEpochSeconds,
                            viewCount = item.viewCount,
                            danmakuCount = item.danmakuCount,
                            middleLineText = item.creatorName,
                            transitionScene = "favorite-folder:${state.folderId}",
                            onClick = { onOpenVideoItem(item) },
                            onCreatorClick = if (item.creatorId > 0L) {
                                { onOpenAuthor(item.creatorId, item.creatorName, item.creatorAvatar) }
                            } else {
                                null
                            },
                            removeActionLabel = if (state.canManage) "移出此收藏夹" else null,
                            onRemove = if (state.canManage) ({ onRemoveSingle(item) }) else null,
                            modifier = if (item.isInvalid) Modifier.alpha(0.55f) else Modifier,
                        )
                    }
                    if (state.loadingMore || state.loadMoreError != null) {
                        item(key = "fav-v-footer") {
                            FolderPaginationFooter(
                                loadingMore = state.loadingMore,
                                hasMore = state.hasMore,
                                error = state.loadMoreError,
                                itemCount = state.items.size,
                                onLoadMore = onLoadMore,
                                onRetry = onLoadMore,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BatchManageVideoList(
    state: FavoriteFolderDetailUiState,
    padding: PaddingValues,
    onToggleSelect: (FavoriteResourceItem) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val listState = rememberLazyListState()
    val reorderState = rememberLazyListReorderState(
        listState = listState,
        canDragIndex = { state.canDragInBatch && it in state.items.indices },
        canDropAtIndex = { state.canDragInBatch && it in state.items.indices },
        onMove = onMoveItem,
    )

    SmdafShimmerHost {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .dragReorderHandleArea(reorderState = reorderState, enabled = state.canDragInBatch),
            contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp),
        ) {
            when {
                (state.loading || state.refreshing) && state.items.isEmpty() -> items(7, key = { "fav-batch-sk-$it" }) {
                    CompactVideoRowSkeleton()
                }
                state.error != null && state.items.isEmpty() -> item(key = "fav-batch-err") {
                    MessagePanel(
                        title = "收藏夹视频没有加载出来",
                        detail = state.error,
                        modifier = Modifier.padding(16.dp),
                        actionLabel = "重试",
                        onAction = onRefresh,
                    )
                }
                else -> {
                    itemsIndexed(
                        items = state.items,
                        key = { _, item -> favoriteItemStableKey(item) },
                        contentType = { _, _ -> "fav-batch-row" },
                    ) { _, item ->
                        val key = favoriteItemStableKey(item)
                        val dragging = reorderState.draggingKey == key
                        val selected = key in state.selectedKeys
                        CompactVideoRow(
                            bvid = item.bvid,
                            title = item.title,
                            creatorName = item.creatorName,
                            creatorId = item.creatorId,
                            creatorAvatar = item.creatorAvatar,
                            coverUrl = item.coverUrl,
                            durationText = item.durationText,
                            publishedAtEpochSeconds = item.publishedAtEpochSeconds,
                            viewCount = item.viewCount,
                            danmakuCount = item.danmakuCount,
                            middleLineText = item.creatorName,
                            coverWidthDp = 132.dp,
                            rowAlignment = Alignment.CenterVertically,
                            enableVideoTransition = false,
                            showMoreButton = false,
                            transitionScene = "favorite-folder-batch:${state.folderId}",
                            onClick = { onToggleSelect(item) },
                            leadingContent = { BatchCircleCheckbox(selected = selected) },
                            trailingContent = if (state.canCustomSort) {
                                {
                                    Box(
                                        modifier = Modifier.size(44.dp),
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
                            } else {
                                null
                            },
                            modifier = Modifier
                                .zIndex(if (dragging) 1f else 0f)
                                .graphicsLayer {
                                    translationY = reorderState.offsetForKey(key)
                                    scaleX = if (dragging) 1.015f else 1f
                                    scaleY = if (dragging) 1.015f else 1f
                                }
                                .background(if (dragging) colors.surfaceVariant.copy(alpha = 0.65f) else Color.Transparent),
                        )
                    }
                    if (state.hasMore || state.loadMoreError != null) {
                        item(key = "fav-batch-footer") {
                            FolderPaginationFooter(
                                loadingMore = state.loadingMore,
                                hasMore = state.hasMore && !state.batchActionInFlight,
                                error = state.loadMoreError,
                                itemCount = state.items.size,
                                onLoadMore = onLoadMore,
                                onRetry = onLoadMore,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BatchCircleCheckbox(selected: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(if (selected) colors.primary else Color.Transparent)
            .border(
                BorderStroke(1.6.dp, if (selected) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.55f)),
                CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = SmdafIcons.Check.withStrokeWidth(2.6f),
                contentDescription = "已选中",
                tint = colors.onPrimary,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

@Composable
private fun BatchManageBottomBar(
    allSelected: Boolean,
    selectedCount: Int,
    enabled: Boolean,
    onToggleSelectAll: () -> Unit,
    onDelete: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val actionColor = if (enabled) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.45f)
    Surface(color = colors.surface) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            HorizontalDivider(thickness = 0.5.dp, color = colors.outline.copy(alpha = 0.4f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onToggleSelectAll)
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BatchCircleCheckbox(selected = allSelected)
                    Text(
                        text = if (selectedCount > 0) "全选 ($selectedCount)" else "全选",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(enabled = enabled, onClick = onDelete) {
                        Text("删除", fontSize = 14.5.sp, color = actionColor)
                    }
                    TextButton(enabled = enabled, onClick = onCopy) {
                        Text("复制到", fontSize = 14.5.sp, color = actionColor)
                    }
                    TextButton(enabled = enabled, onClick = onMove) {
                        Text("移动到", fontSize = 14.5.sp, color = actionColor)
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderInlineSearchField(
    query: String,
    focusRequester: FocusRequester,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val fieldBg = if (isDark) VideoDetailPageCardDark else VideoDetailPageCardLight
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(CircleShape)
            .background(fieldBg)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(
                    text = "搜索收藏夹内视频",
                    fontSize = 13.5.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = colors.onSurface,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                ),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
            )
        }
        if (query.isNotEmpty()) {
            IconButton(onClick = onClear, modifier = Modifier.size(28.dp)) {
                Icon(SmdafIcons.Close, "清除搜索", Modifier.size(16.dp), colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun FolderActionPill(
    label: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
        modifier = Modifier.clip(CircleShape).clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, Modifier.size(13.5.dp), contentColor)
            Text(
                text = label,
                fontSize = clampedControlSp(12f),
                fontWeight = FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun FolderPaginationFooter(
    loadingMore: Boolean,
    hasMore: Boolean,
    error: String?,
    itemCount: Int,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
) {
    LaunchedEffect(itemCount, hasMore, loadingMore, error) {
        if (hasMore && !loadingMore && error == null) onLoadMore()
    }
    when {
        error != null -> MessagePanel(
            title = "加载更多未完成",
            detail = error,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            actionLabel = "重试",
            onAction = onRetry,
        )
        loadingMore -> Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        }
        else -> Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun TargetFavoriteFolderPickerSheet(
    title: String,
    folders: List<BilibiliFavoriteFolder>,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onSelect: (BilibiliFavoriteFolder) -> Unit,
    onDismiss: () -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val sheetBg = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val dividerColor = if (isDark) VideoDetailDividerDark else VideoDetailDividerLight
    SmdafBottomSheet(onDismissRequest = onDismiss, containerColor = sheetBg, scrollable = false) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(
                text = title,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            )
            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
            when {
                loading && folders.isEmpty() -> Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                error != null && folders.isEmpty() -> MessagePanel(
                    title = "目标收藏夹没有加载出来",
                    detail = error,
                    modifier = Modifier.padding(16.dp),
                    actionLabel = "重试",
                    onAction = onRetry,
                )
                folders.isEmpty() -> Spacer(Modifier.height(24.dp))
                else -> LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    contentPadding = PaddingValues(vertical = 6.dp),
                ) {
                    items(folders, key = { it.id }) { folder ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(folder) }
                                .padding(horizontal = 18.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = folder.title,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = "${folder.mediaCount} 个视频",
                                fontSize = 12.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
