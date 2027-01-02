package com.smdaf.app.feature.video

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.feature.video.player.ui.PlayerOverlaySidebar
import com.smdaf.app.ui.components.DownloadPartCountBadge
import com.smdaf.app.ui.components.DownloadPartsGrid
import com.smdaf.app.ui.components.FadingTitle
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.components.SmdafBottomSheet
import com.smdaf.app.ui.components.VideoDurationBadge
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.withStrokeWidth
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight

private val QueueDarkText = Color(0xFFF1F1F1)
private val QueueDarkMuted = Color(0xFFAAAAAA)
private val QueueDarkDivider = Color(0xFF383838)
private val QueueDarkActiveRow = Color(0xFF2B2B2B)
private val QueueDarkDraggedRow = Color(0xFF353535)
private val QueueDarkDanger = Color(0xFFFF6B6B)
private val QueueDraggedShape = RoundedCornerShape(8.dp)

/**
 * B 站原生合集/系列可展开面板（与播放器右上角应用「播放队列」相互独立）：
 * - 收起态仅展示合集名称，无箭头与多余说明语；
 * - 展开态顶部提供「倒序/正序」切换与「按当前顺序播放」，下方展示当前排序的剧集列表。
 */
@Composable
internal fun VideoPlaylistCard(
    playlist: PlaybackPlaylist,
    currentItemKey: String,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onSelectItem: (PlaylistItem) -> Unit,
    onToggleReverse: () -> Unit,
    onPlayInCurrentOrder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ordered = playlist.orderedItems()
    if (ordered.isEmpty()) return

    val activeIndex = playlist.indexOfItem(currentItemKey).takeIf { it >= 0 }
        ?: playlist.currentIndex.coerceIn(0, ordered.lastIndex)
    val isLocalDownloads = playlist.sourceType == PlaylistSourceType.LOCAL_DOWNLOADS

    val colors = MaterialTheme.colorScheme
    val motion = LocalSmdafDesignTokens.current.motion
    val isDark = colors.background.luminance() < 0.5f
    val headerBg = videoDetailPageCardColor()
    val listBg = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val titleText = videoDetailTitleColor()
    val primaryText = videoDetailPrimaryContentColor()
    val secondaryText = videoDetailSecondaryContentColor()
    val borderColor = videoDetailDividerColor()
    val cardBorderColor = videoDetailCardBorderColor()
    // 与相关推荐横幅一致的 12dp 圆角与细腻玻璃描边，收起/展开保持统一质感。
    val panelShape = RoundedCornerShape(12.dp)
    val creatorLabel = playlist.subtitle.ifBlank {
        ordered.getOrNull(activeIndex)?.creatorName.orEmpty()
    }
    val progressMeta = if (creatorLabel.isNotBlank()) {
        "$creatorLabel - ${activeIndex + 1} / ${ordered.size}"
    } else {
        "${activeIndex + 1} / ${ordered.size}"
    }

    Surface(
        color = if (expanded) listBg else headerBg,
        shape = panelShape,
        border = BorderStroke(0.5.dp, if (expanded) borderColor.copy(alpha = 0.90f) else cardBorderColor),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(panelShape)
            .animateContentSize(animationSpec = motion.spatialSpring()),
    ) {
        if (!expanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg)
                    .clickable(onClick = onToggleExpanded)
                    .padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FadingTitle(
                    text = if (isLocalDownloads) playlist.title else "合集 · ${playlist.title}",
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    color = titleText,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${activeIndex + 1}/${ordered.size}",
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    color = secondaryText,
                    maxLines = 1,
                )
                Icon(
                    imageVector = SmdafIcons.ChevronRight.withStrokeWidth(VIDEO_DETAIL_ICON_STROKE),
                    contentDescription = null,
                    tint = secondaryText,
                    modifier = Modifier.size(19.dp),
                )
            }
        } else {
            val listState = rememberLazyListState()
            LaunchedEffect(playlist.id, activeIndex, playlist.reverseOrder) {
                if (activeIndex in ordered.indices) {
                    listState.scrollToItem((activeIndex - 1).coerceAtLeast(0))
                }
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(headerBg)
                        .clickable(onClick = onToggleExpanded)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    FadingTitle(
                        text = playlist.title,
                        fontSize = 16.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.Bold,
                        color = primaryText,
                        maxLines = 1,
                    )
                    Text(
                        text = progressMeta,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable(onClick = onToggleReverse)
                                .padding(horizontal = 4.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = SmdafIcons.ArrowUpDown,
                                contentDescription = null,
                                tint = colors.onSurface,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = if (playlist.reverseOrder) "倒序" else "正序",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurface,
                            )
                        }
                        if (!isLocalDownloads) {
                            Surface(
                                color = colors.primary.copy(alpha = if (isDark) 0.14f else 0.09f),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onPlayInCurrentOrder),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = SmdafIcons.Play,
                                        contentDescription = null,
                                        tint = colors.primary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = "按当前顺序播放",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.primary,
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 0.75.dp, color = borderColor.copy(alpha = 0.75f))

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .background(listBg),
                ) {
                    itemsIndexed(
                        items = ordered,
                        key = { idx, item -> "${playlist.id}-$idx-${item.itemKey}" },
                    ) { index, item ->
                        PlaylistEpisodeRow(
                            index = index,
                            item = item,
                            active = index == activeIndex,
                            activeBg = headerBg,
                            primaryText = colors.onSurface,
                            mutedText = colors.onSurfaceVariant,
                            thumbPlaceholderBg = colors.surfaceVariant,
                            thumbWidth = 100.dp,
                            onSelect = onSelectItem,
                        )
                    }
                }
            }
        }
    }
}

/** 非全屏/竖屏全屏「播放队列」底部弹层（由 VideoScreen 或根全屏层按需挂载）。 */
@Composable
fun PlaybackQueueSheet(
    playlist: PlaybackPlaylist?,
    darkSurface: Boolean,
    anchorTopPx: Int?,
    heightFraction: Float?,
    onSelectItem: (PlaylistItem) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onRemoveItem: ((Int) -> Unit)? = null,
    onDismiss: () -> Unit,
    currentItemKey: String? = null,
) {
    SmdafBottomSheet(
        onDismissRequest = onDismiss,
        anchorTopPx = anchorTopPx,
        heightFraction = heightFraction,
        floating = true,
        darkSurface = darkSurface,
        scrollable = false,
    ) {
        PlaybackQueueContent(
            playlist = playlist,
            currentItemKey = currentItemKey,
            darkSurface = darkSurface,
            visible = true,
            onSelectItem = { item ->
                onDismiss()
                onSelectItem(item)
            },
            onMoveItem = onMoveItem,
            onRemoveItem = onRemoveItem,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = true),
        )
    }
}

/** 横屏全屏「播放队列」右侧滑出侧边栏（直接复用 PlayerOverlaySidebar 壳子）。 */
@Composable
fun PlaybackQueueSidebar(
    visible: Boolean,
    playlist: PlaybackPlaylist?,
    onSelectItem: (PlaylistItem) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onRemoveItem: ((Int) -> Unit)? = null,
    onDismiss: () -> Unit,
    currentItemKey: String? = null,
) {
    PlayerOverlaySidebar(
        visible = visible,
        onDismiss = onDismiss,
        widthFraction = 0.46f,
        scrollable = false,
    ) {
        PlaybackQueueContent(
            playlist = playlist,
            currentItemKey = currentItemKey,
            darkSurface = true,
            visible = visible,
            onSelectItem = { item ->
                onDismiss()
                onSelectItem(item)
            },
            onMoveItem = onMoveItem,
            onRemoveItem = onRemoveItem,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun PlaybackQueueContent(
    playlist: PlaybackPlaylist?,
    currentItemKey: String?,
    darkSurface: Boolean,
    visible: Boolean,
    onSelectItem: (PlaylistItem) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onRemoveItem: ((Int) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val ordered = playlist?.orderedItems().orEmpty()
    val activeIndex = if (ordered.isEmpty() || playlist == null) {
        0
    } else {
        currentItemKey?.takeIf { it.isNotBlank() }?.let { key ->
            playlist.indexOfItem(key).takeIf { it >= 0 }
        } ?: playlist.currentIndex.coerceIn(0, ordered.lastIndex)
    }
    val canEdit = ordered.isNotEmpty() && onRemoveItem != null
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(visible, canEdit) {
        if (!visible || !canEdit) {
            editing = false
        }
    }
    BackHandler(enabled = visible && editing) { editing = false }

    val colors = MaterialTheme.colorScheme
    val isDark = darkSurface || colors.background.luminance() < 0.5f
    val primaryText = if (darkSurface) QueueDarkText else colors.onSurface
    val mutedText = if (darkSurface) QueueDarkMuted else colors.onSurfaceVariant
    val dangerTint = if (darkSurface) QueueDarkDanger else colors.error
    val dividerColor = if (darkSurface) QueueDarkDivider else colors.outline.copy(alpha = 0.4f)
    val activeRowBg = when {
        darkSurface -> QueueDarkActiveRow
        isDark -> colors.surfaceVariant.copy(alpha = 0.65f)
        else -> colors.surfaceVariant.copy(alpha = 0.72f)
    }
    val draggedRowBg = when {
        darkSurface -> QueueDarkDraggedRow
        isDark -> colors.surfaceContainerHigh
        else -> colors.surface
    }
    val thumbBg = if (darkSurface) Color(0xFF1F1F1F) else colors.surfaceVariant
    val subtitle = when {
        playlist == null || ordered.isEmpty() -> ""
        editing -> ""
        playlist.sourceType.isNativeCollectionOrSeries || playlist.sourceType == PlaylistSourceType.LOCAL_DOWNLOADS ->
            "${playlist.title} · ${activeIndex + 1} / ${ordered.size}"
        else -> "${activeIndex + 1} / ${ordered.size} 个视频"
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "播放队列",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        fontSize = 12.5.sp,
                        color = mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (canEdit) {
                TextButton(
                    onClick = { editing = !editing },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = if (editing) "完成" else "编辑",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (editing) primaryText else mutedText,
                    )
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = dividerColor)

        if (playlist == null || ordered.isEmpty()) {
            Spacer(modifier = Modifier.fillMaxWidth().weight(1f, fill = true))
            return
        }

        val listState = rememberLazyListState()
        val reorderState = rememberQueueReorderState(listState = listState, onMove = onMoveItem)
        LaunchedEffect(editing) {
            if (editing) reorderState.endDrag()
        }
        val itemKeys = remember(ordered) { uniqueQueueKeys(ordered) }
        LaunchedEffect(playlist.id, activeIndex) {
            if (!reorderState.isDragging && activeIndex in ordered.indices) {
                listState.scrollToItem((activeIndex - 1).coerceAtLeast(0))
            }
        }

        val density = LocalDensity.current
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = true)
                .then(
                    if (editing) {
                        Modifier
                    } else {
                        Modifier.queueDragReorderHandleArea(reorderState = reorderState)
                    },
                ),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 6.dp),
            ) {
                itemsIndexed(
                    items = ordered,
                    key = { idx, _ -> itemKeys[idx] },
                ) { index, item ->
                    val itemKey = itemKeys[index]
                    val dragging = !editing && reorderState.draggingKey == itemKey
                    val liftScale by animateFloatAsState(
                        targetValue = if (dragging) 1.02f else 1f,
                        label = "queue-drag-scale",
                    )
                    val liftElevation by animateDpAsState(
                        targetValue = if (dragging) 10.dp else 0.dp,
                        label = "queue-drag-elevation",
                    )
                    val itemModifier = if (dragging) {
                        Modifier
                            .zIndex(1f)
                            .graphicsLayer {
                                translationY = reorderState.offsetForKey(itemKey)
                                scaleX = liftScale
                                scaleY = liftScale
                                shadowElevation = with(density) { liftElevation.toPx() }
                                shape = QueueDraggedShape
                                clip = true
                            }
                    } else {
                        Modifier
                            .animateItem()
                            .graphicsLayer {
                                shape = RectangleShape
                                clip = false
                            }
                    }
                    PlaylistEpisodeRow(
                        index = index,
                        item = item,
                        active = index == activeIndex,
                        activeBg = activeRowBg,
                        primaryText = primaryText,
                        mutedText = mutedText,
                        thumbPlaceholderBg = thumbBg,
                        thumbWidth = 92.dp,
                        showDragHandle = !editing,
                        editing = editing,
                        dangerTint = dangerTint,
                        onRemove = if (editing && onRemoveItem != null) {
                            { onRemoveItem(index) }
                        } else {
                            null
                        },
                        dragging = dragging,
                        draggedBg = draggedRowBg,
                        onSelect = onSelectItem,
                        darkSurface = darkSurface,
                        modifier = itemModifier,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaylistEpisodeRow(
    index: Int,
    item: PlaylistItem,
    active: Boolean,
    activeBg: Color,
    primaryText: Color,
    mutedText: Color,
    thumbPlaceholderBg: Color,
    thumbWidth: Dp,
    onSelect: (PlaylistItem) -> Unit,
    darkSurface: Boolean = false,
    modifier: Modifier = Modifier,
    showDragHandle: Boolean = false,
    editing: Boolean = false,
    dangerTint: Color = mutedText,
    onRemove: (() -> Unit)? = null,
    dragging: Boolean = false,
    draggedBg: Color = activeBg,
) {
    val rowBg = when {
        dragging -> draggedBg
        active -> activeBg
        else -> Color.Transparent
    }
    var expanded by remember(item.bvid, active) { mutableStateOf(active) }
    Column(modifier.fillMaxWidth().background(rowBg)) {
        val hasTrailingAction = showDragHandle || (editing && onRemove != null)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !dragging && !editing) {
                    if (item.hasDownloadParts) expanded = !expanded else onSelect(item)
                }
                .padding(
                    start = 6.dp,
                    end = if (hasTrailingAction) 4.dp else 12.dp,
                    top = 7.dp,
                    bottom = 7.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.width(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (active) {
                    Icon(
                        imageVector = SmdafIcons.Play,
                        contentDescription = "当前播放",
                        tint = primaryText,
                        modifier = Modifier.size(14.dp),
                    )
                } else {
                    Text(
                        text = "${index + 1}",
                        fontSize = 12.sp,
                        color = mutedText,
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .width(thumbWidth)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(5.dp))
                    .background(thumbPlaceholderBg),
            ) {
                SizedAsyncImage(
                    url = item.coverUrl,
                    widthDp = thumbWidth,
                    heightDp = thumbWidth * 9f / 16f,
                    modifier = Modifier.fillMaxSize(),
                )
                val badge = Modifier.align(Alignment.BottomEnd).padding(3.dp)
                if (item.downloadParts.size > 1) {
                    DownloadPartCountBadge(item.downloadParts.size, badge)
                } else {
                    VideoDurationBadge(text = item.durationText, compact = true, modifier = badge)
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                FadingTitle(
                    text = item.title.ifBlank { item.bvid },
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = primaryText,
                    maxLines = 2,
                )
                if (item.creatorName.isNotBlank()) {
                    Text(
                        text = item.creatorName,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        color = mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
            if (item.hasDownloadParts && !editing) {
                Icon(
                    if (expanded) SmdafIcons.ChevronUp else SmdafIcons.ChevronDown,
                    if (expanded) "收起分 P" else "展开分 P",
                    Modifier.size(16.dp), mutedText,
                )
            }
            if (editing && onRemove != null) {
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.size(width = 40.dp, height = 44.dp),
                ) {
                    Icon(
                        imageVector = SmdafIcons.Trash,
                        contentDescription = "从播放队列删除",
                        tint = dangerTint,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else if (showDragHandle) {
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier.size(width = 40.dp, height = 44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = SmdafIcons.DragHandle,
                        contentDescription = "拖动调整播放顺序",
                        tint = if (dragging) primaryText else mutedText.copy(alpha = 0.78f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        if (item.hasDownloadParts && expanded && !editing) {
            DownloadPartsGrid(
                parts = item.downloadParts,
                currentDownloadKey = item.downloadKey.takeIf { active },
                onSelect = { onSelect(item.selectPart(it)) },
                darkSurface = darkSurface,
                modifier = Modifier.padding(start = 34.dp, end = 12.dp, bottom = 8.dp),
            )
        }
    }
}
