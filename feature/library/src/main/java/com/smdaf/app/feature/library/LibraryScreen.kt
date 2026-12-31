package com.smdaf.app.feature.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.data.library.favoriteFolderStableKey
import com.smdaf.app.domain.BilibiliFavoriteFolder
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.navigation.LibrarySubPage
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.FadingTitle
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SharedVideoCover
import com.smdaf.app.ui.components.SmdafBottomSheet
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.components.StackedCollectionCover
import com.smdaf.app.ui.components.rememberVideoCoverClick
import com.smdaf.app.ui.components.videoCoverTransitionKey
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.designsystem.SmdafShimmerHost
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight
import com.smdaf.app.ui.theme.clampedControlSp
import kotlin.math.abs

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    contentPadding: PaddingValues,
    page: LibrarySubPage?,
    onOpenPage: (LibrarySubPage) -> Unit,
    onBack: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String, Boolean) -> Unit,
    onOpenFavoriteFolder: (BilibiliFavoriteFolder) -> Unit,
    onLogin: () -> Unit,
    onSettings: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    val state by viewModel.libraryState.observeAsState(viewModel.initialState)

    if (page != null) {
        LibrarySubPageView(
            page = page,
            state = state,
            contentPadding = contentPadding,
            onBack = onBack,
            onOpenVideo = onOpenVideo,
            onOpenAuthor = { mid, name, avatar -> onOpenAuthor(mid, name, avatar, false) },
            onOpenFavoriteFolder = onOpenFavoriteFolder,
            onLogin = onLogin,
            onRemoveHistory = viewModel::removeHistory,
            onClearHistory = viewModel::clearHistory,
            onSelectFolderTab = viewModel::selectFolderTab,
            onRefreshFolders = { viewModel.loadFavoriteFolders(force = true) },
            onBeginFolderSort = viewModel::beginFolderSort,
            onMoveFolder = viewModel::moveCreatedFolder,
            onCommitFolderOrder = { viewModel.commitCreatedFolderOrder() },
            onCancelFolderSort = viewModel::cancelFolderSort,
        )
    } else {
        LibraryHomeContent(
            state = state,
            contentPadding = contentPadding,
            onOpenSelfProfile = {
                if (state.loggedIn && state.currentUserMid > 0L) {
                    onOpenAuthor(state.currentUserMid, state.accountName, state.accountAvatar, true)
                } else {
                    onLogin()
                }
            },
            onOpenHistory = { onOpenPage(LibrarySubPage.HISTORY) },
            onOpenFavorites = { tab ->
                viewModel.selectFolderTab(tab)
                onOpenPage(LibrarySubPage.FAVORITES)
            },
            onOpenVideo = onOpenVideo,
            onOpenFavoriteFolder = onOpenFavoriteFolder,
            onPinFolderNearTop = viewModel::pinCreatedFolderNearTop,
            onOpenSortFolders = {
                viewModel.beginFolderSort()
                onOpenPage(LibrarySubPage.FAVORITES)
            },
            onRefreshFolders = { viewModel.loadFavoriteFolders(force = true) },
            onLogin = onLogin,
            onSettings = onSettings,
            onOpenDownloads = onOpenDownloads,
        )
    }
}

@Composable
private fun LibraryHomeContent(
    state: LibraryUiState,
    contentPadding: PaddingValues,
    onOpenSelfProfile: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenFavorites: (FavoriteFolderTab) -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenFavoriteFolder: (BilibiliFavoriteFolder) -> Unit,
    onPinFolderNearTop: (BilibiliFavoriteFolder) -> Unit,
    onOpenSortFolders: () -> Unit,
    onRefreshFolders: () -> Unit,
    onLogin: () -> Unit,
    onSettings: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    var menuFolder by remember { mutableStateOf<BilibiliFavoriteFolder?>(null) }

    SmdafShimmerHost {
        SmdafVerticalFeedList(
            modifier = Modifier.fillMaxSize(),
            isRefreshing = state.favoriteFoldersRefreshing,
            onRefresh = if (state.loggedIn) onRefreshFolders else null,
            refreshIndicatorTopPadding = contentPadding.calculateTopPadding(),
            contentPadding = PaddingValues(
                top = contentPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding() + 28.dp,
            ),
        ) {
            item(key = "you-topbar") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                ) {
                    IconButton(onClick = onOpenDownloads) {
                        Icon(SmdafIcons.Download, contentDescription = "下载")
                    }
                    IconButton(onClick = onSettings) {
                        Icon(SmdafIcons.Settings, contentDescription = "设置")
                    }
                }
            }

            item(key = "you-channel-header") {
                YouProfileHeader(
                    loggedIn = state.loggedIn,
                    name = state.accountName,
                    avatarUrl = state.accountAvatar,
                    onClick = onOpenSelfProfile,
                )
                Spacer(Modifier.height(14.dp))
            }

            item(key = "you-history-rail") {
                HistoryRailHeader(
                    title = "历史浏览",
                    actionLabel = if (state.history.isNotEmpty()) "查看全部" else null,
                    onAction = onOpenHistory,
                )
                if (state.history.isNotEmpty()) {
                    VideoPosterRail(
                        videos = state.history.take(15),
                        keyPrefix = "rail-history",
                        onOpenVideo = onOpenVideo,
                    )
                }
                Spacer(Modifier.height(14.dp))
            }

            item(key = "you-favorites-header") {
                FavoritesSectionHeader(
                    title = "收藏夹",
                    enableSwipeUp = true,
                    onOpen = { onOpenFavorites(FavoriteFolderTab.CREATED) },
                )
            }

            when {
                !state.loggedIn -> item(key = "you-fav-login") {
                    MineFavoritesLoginGate(onLogin = onLogin)
                }
                state.favoriteFoldersLoading && state.createdFolders.isEmpty() -> items(
                    count = 3,
                    key = { "you-fav-sk-$it" },
                ) {
                    MineFavoriteFolderRowSkeleton()
                }
                state.favoriteFoldersError != null && state.createdFolders.isEmpty() -> item(key = "you-fav-err") {
                    MessagePanel(
                        title = "收藏夹没有加载出来",
                        detail = state.favoriteFoldersError,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        actionLabel = "重试",
                        onAction = onRefreshFolders,
                    )
                }
                else -> {
                    items(
                        items = state.previewCreatedFolders,
                        key = { "mine-fav-${favoriteFolderStableKey(it)}" },
                        contentType = { "mine-favorite-folder" },
                    ) { folder ->
                        MineFavoriteFolderRow(
                            folder = folder,
                            onClick = { onOpenFavoriteFolder(folder) },
                            onMoreClick = { menuFolder = folder },
                        )
                    }
                    if (state.previewCollectedFolders.isNotEmpty()) {
                        item(key = "you-collected-header") {
                            Spacer(Modifier.height(12.dp))
                            FavoritesSectionHeader(
                                title = "我收藏的",
                                enableSwipeUp = false,
                                onOpen = { onOpenFavorites(FavoriteFolderTab.COLLECTED) },
                            )
                        }
                        items(
                            items = state.previewCollectedFolders,
                            key = { "mine-sub-${favoriteFolderStableKey(it)}" },
                            contentType = { "mine-favorite-folder" },
                        ) { folder ->
                            MineFavoriteFolderRow(
                                folder = folder,
                                onClick = { onOpenFavoriteFolder(folder) },
                                onMoreClick = null,
                            )
                        }
                    }
                }
            }
        }
    }

    menuFolder?.let { target ->
        MineFavoriteFolderOptionsSheet(
            folder = target,
            canSort = state.canSortCreatedFolders,
            canPin = state.canPinCreatedFolder(target),
            onOpen = {
                menuFolder = null
                onOpenFavoriteFolder(target)
            },
            onPinNearTop = {
                menuFolder = null
                onPinFolderNearTop(target)
            },
            onSortFolders = {
                menuFolder = null
                onOpenSortFolders()
            },
            onDismiss = { menuFolder = null },
        )
    }
}

@Composable
private fun FavoritesSectionHeader(
    title: String,
    enableSwipeUp: Boolean,
    onOpen: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (enableSwipeUp) {
                    Modifier.favoritesHeaderTrigger(onOpen)
                } else {
                    Modifier.clickable(onClick = onOpen)
                },
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = if (enableSwipeUp) 21.sp else 18.sp,
            lineHeight = if (enableSwipeUp) 26.sp else 23.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(3.dp))
        Icon(
            imageVector = SmdafIcons.ChevronRight,
            contentDescription = "进入$title",
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(if (enableSwipeUp) 20.dp else 18.dp),
        )
    }
}

private fun Modifier.favoritesHeaderTrigger(
    onOpen: () -> Unit,
): Modifier = composed {
    val latestOnOpen by rememberUpdatedState(onOpen)
    val swipeThresholdPx = with(LocalDensity.current) { 24.dp.toPx() }
    val touchSlopPx = LocalViewConfiguration.current.touchSlop
    pointerInput(swipeThresholdPx, touchSlopPx) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var cumulativeDx = 0f
            var cumulativeDy = 0f
            var movedBeyondSlop = false
            var lockedUpward = false
            var triggered = false
            while (true) {
                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null || !change.pressed) {
                    if (!triggered && !movedBeyondSlop && change != null && !change.isConsumed) {
                        latestOnOpen()
                    }
                    break
                }
                val delta = change.positionChange()
                cumulativeDx += delta.x
                cumulativeDy += delta.y
                if (abs(cumulativeDx) > touchSlopPx || abs(cumulativeDy) > touchSlopPx) {
                    movedBeyondSlop = true
                }
                if (!lockedUpward && cumulativeDy < -touchSlopPx && abs(cumulativeDy) > abs(cumulativeDx) * 1.15f) {
                    lockedUpward = true
                }
                if (lockedUpward) {
                    change.consume()
                    if (!triggered && cumulativeDy <= -swipeThresholdPx) {
                        triggered = true
                        latestOnOpen()
                    }
                }
            }
        }
    }
}

@Composable
private fun MineFavoriteFolderRow(
    folder: BilibiliFavoriteFolder,
    onClick: () -> Unit,
    onMoreClick: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val subtitle = remember(folder.isCollected, folder.isSeason, folder.isPrivate, folder.creatorName, folder.mediaCount) {
        buildFavoriteFolderMeta(folder)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = if (onMoreClick != null) 6.dp else 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StackedCollectionCover(
            primaryCoverUrl = folder.coverUrl,
            secondaryCoverUrl = folder.secondaryCoverUrl,
            itemCount = folder.mediaCount,
            widthDp = 148.dp,
            cornerRadius = 10.dp,
            badgeIcon = SmdafIcons.ListVideo,
            badgeText = folder.mediaCount.takeIf { it > 0 }?.toString(),
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            FadingTitle(
                text = folder.title,
                maxLines = 2,
                fontSize = 15.5.sp,
                lineHeight = 20.5.sp,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 5.dp),
                )
            }
        }
        if (onMoreClick != null) {
            IconButton(
                onClick = onMoreClick,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = SmdafIcons.MoreHorizontal,
                    contentDescription = "收藏夹选项",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

@Composable
private fun MineFavoriteFolderRowSkeleton() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(148.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            SmdafShimmerBox(Modifier.fillMaxWidth(0.88f).height(5.dp), RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
            Spacer(Modifier.height(1.5.dp))
            SmdafShimmerBox(Modifier.width(148.dp).height(83.dp), RoundedCornerShape(10.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SmdafShimmerBox(Modifier.fillMaxWidth(0.68f).height(15.dp), RoundedCornerShape(4.dp))
            SmdafShimmerBox(Modifier.fillMaxWidth(0.40f).height(12.dp), RoundedCornerShape(4.dp))
        }
    }
}

@Composable
private fun MineFavoritesLoginGate(onLogin: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "登录后查看收藏夹",
            fontSize = 13.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(
            shape = CircleShape,
            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.8f)),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .clip(CircleShape)
                .clickable(onClick = onLogin),
        ) {
            Text(
                text = "去登录",
                fontSize = clampedControlSp(12.5f),
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun MineFavoriteFolderOptionsSheet(
    folder: BilibiliFavoriteFolder,
    canSort: Boolean,
    canPin: Boolean,
    onOpen: () -> Unit,
    onPinNearTop: () -> Unit,
    onSortFolders: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val sheetBg = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    SmdafBottomSheet(onDismissRequest = onDismiss, containerColor = sheetBg) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
        ) {
            FadingTitle(
                text = folder.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
            )
            Spacer(Modifier.height(6.dp))
            LibraryOptionRow(
                icon = SmdafIcons.ListVideo,
                label = "打开收藏夹",
                onClick = onOpen,
            )
            if (canPin) {
                LibraryOptionRow(
                    icon = SmdafIcons.ScrollToTop,
                    label = "置顶到常用位置",
                    onClick = onPinNearTop,
                )
            }
            if (canSort) {
                LibraryOptionRow(
                    icon = SmdafIcons.ArrowUpDown,
                    label = "调整收藏夹排序",
                    onClick = onSortFolders,
                )
            }
        }
    }
}

internal fun buildFavoriteFolderMeta(folder: BilibiliFavoriteFolder): String =
    if (folder.isCollected) {
        val kind = if (folder.isSeason) "收藏合集" else "收藏的收藏夹"
        if (folder.creatorName.isNotBlank()) "$kind · ${folder.creatorName}" else "$kind · ${folder.mediaCount} 个视频"
    } else {
        val visibility = if (folder.isPrivate) "私密" else "公开"
        "$visibility · ${folder.mediaCount} 个视频"
    }

@Composable
private fun YouProfileHeader(
    loggedIn: Boolean,
    name: String,
    avatarUrl: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AuthorAvatar(avatarUrl = avatarUrl, size = 56.dp)
        Column(Modifier.weight(1f)) {
            Text(
                text = if (loggedIn) name.ifBlank { "我的主页" } else "未登录账号",
                fontSize = 20.sp,
                lineHeight = 25.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (loggedIn) "个人主页" else "点击登录",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = SmdafIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun HistoryRailHeader(
    title: String,
    actionLabel: String?,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null) {
            Surface(
                shape = CircleShape,
                border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.8f)),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onAction),
            ) {
                Text(
                    text = actionLabel,
                    fontSize = clampedControlSp(12f),
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun VideoPosterRail(
    videos: List<LibraryVideo>,
    keyPrefix: String,
    onOpenVideo: (String, String) -> Unit,
) {
    val coverBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        items(
            items = videos,
            key = { "$keyPrefix-${it.bvid}" },
            contentType = { "poster-card" },
        ) { video ->
            val transitionKey = videoCoverTransitionKey("library-$keyPrefix", video.bvid)
            val handleClick = rememberVideoCoverClick(
                bvid = video.bvid,
                transitionKey = transitionKey,
                coverUrl = video.coverUrl,
                widthDp = 164.dp,
                heightDp = 92.dp,
                onClick = { onOpenVideo(video.bvid, video.coverUrl) },
            )
            Column(
                modifier = Modifier
                    .width(164.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = handleClick),
            ) {
                SharedVideoCover(
                    coverUrl = video.coverUrl,
                    widthDp = 164.dp,
                    heightDp = 92.dp,
                    shape = RoundedCornerShape(10.dp),
                    transitionKey = transitionKey,
                    durationText = video.durationText,
                    compactBadge = true,
                    badgePadding = 5.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(0.5.dp, coverBorderColor, RoundedCornerShape(10.dp)),
                )
                Spacer(Modifier.height(7.dp))
                FadingTitle(
                    text = video.title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontSize = 13.5.sp,
                        lineHeight = 18.sp,
                        letterSpacing = (-0.15).sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 2,
                    minLines = 2,
                )
                if (video.creatorName.isNotBlank()) {
                    Text(
                        text = video.creatorName,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        }
    }
}
