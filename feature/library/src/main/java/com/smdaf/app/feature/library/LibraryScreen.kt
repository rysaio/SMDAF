package com.smdaf.app.feature.library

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.livedata.observeAsState
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.MessageSquare
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.feature.feedback.FeedbackDialog
import com.smdaf.app.ui.components.FadingTitle
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.SharedVideoCover
import com.smdaf.app.navigation.LibrarySubPage
import com.smdaf.app.ui.components.rememberVideoCoverClick
import com.smdaf.app.ui.components.videoCoverTransitionKey
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.theme.clampedControlSp

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    contentPadding: PaddingValues,
    page: LibrarySubPage?,
    onOpenPage: (LibrarySubPage) -> Unit,
    onBack: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String, Boolean) -> Unit,
    onLogin: () -> Unit,
    onSettings: () -> Unit,
) {
    val state by viewModel.libraryState.observeAsState(viewModel.initialState)
    var showCreateCategoryDialog by remember { mutableStateOf(false) }
    var showFeedback by remember { mutableStateOf(false) }

    LaunchedEffect(page, state.currentUserMid) {
        if (page == LibrarySubPage.FOLLOWINGS) viewModel.ensureFollowingsLoaded()
    }

    if (page != null) {
        LibrarySubPageView(
            page = page,
            state = state,
            contentPadding = contentPadding,
            onBack = onBack,
            onOpenVideo = onOpenVideo,
            onOpenAuthor = { mid, name, avatar -> onOpenAuthor(mid, name, avatar, false) },
            onLogin = onLogin,
            onRemoveHistory = viewModel::removeHistory,
            onClearHistory = viewModel::clearHistory,
            onRemoveFavorite = viewModel::removeFavorite,
            onClearFavorites = viewModel::clearFavorites,
            onSelectCategory = viewModel::selectCategory,
            onAssignCategory = viewModel::assignFavoriteCategory,
            onCreateCategory = { showCreateCategoryDialog = true },
            onDeleteCategory = viewModel::deleteCategory,
            onRemoveLiked = viewModel::removeLiked,
            onClearLiked = viewModel::clearLiked,
            onFollowingsFilterChange = viewModel::onFollowingsFilterChange,
            onLoadMoreFollowings = { viewModel.loadFollowings(reset = false) },
            onRetryFollowings = { viewModel.loadFollowings(reset = true) },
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
            onOpenSubPage = onOpenPage,
            onSelectCategory = viewModel::selectCategory,
            onCreateCategory = { showCreateCategoryDialog = true },
            onOpenVideo = onOpenVideo,
            onSettings = onSettings,
            onOpenFeedback = { showFeedback = true },
        )
    }

    if (showCreateCategoryDialog) {
        NewCategoryDialog(
            onConfirm = { name ->
                viewModel.createCategory(name)
                showCreateCategoryDialog = false
            },
            onDismiss = { showCreateCategoryDialog = false },
        )
    }
    if (showFeedback) {
        FeedbackDialog(onDismiss = { showFeedback = false })
    }
}

@Composable
private fun LibraryHomeContent(
    state: LibraryUiState,
    contentPadding: PaddingValues,
    onOpenSelfProfile: () -> Unit,
    onOpenSubPage: (LibrarySubPage) -> Unit,
    onSelectCategory: (String?) -> Unit,
    onCreateCategory: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onSettings: () -> Unit,
    onOpenFeedback: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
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
            RailHeader(
                title = "历史浏览",
                actionLabel = if (state.history.isNotEmpty()) "查看全部" else null,
                onAction = { onOpenSubPage(LibrarySubPage.HISTORY) },
            )
            if (state.history.isNotEmpty()) {
                VideoPosterRail(
                    videos = state.history.take(15),
                    keyPrefix = "rail-history",
                    onOpenVideo = onOpenVideo,
                )
            }
            Spacer(Modifier.height(18.dp))
        }

        item(key = "you-favorites-rail") {
            RailHeader(
                title = "收藏夹",
                secondaryActionLabel = "新建分类",
                onSecondaryAction = onCreateCategory,
                actionLabel = if (state.favorites.isNotEmpty()) "查看全部" else null,
                onAction = { onOpenSubPage(LibrarySubPage.FAVORITES) },
            )
            if (state.favoriteCategories.isNotEmpty() || state.favorites.isNotEmpty()) {
                FavoriteCategoryFilterRow(
                    categories = state.favoriteCategories,
                    selectedCategory = state.selectedCategory,
                    onSelect = onSelectCategory,
                    modifier = Modifier.padding(top = 8.dp, bottom = 10.dp),
                )
            }
            val shownFavorites = state.filteredFavorites
            if (shownFavorites.isNotEmpty()) {
                VideoPosterRail(
                    videos = shownFavorites.take(15),
                    keyPrefix = "rail-fav",
                    onOpenVideo = onOpenVideo,
                )
            }
            Spacer(Modifier.height(18.dp))
        }

        item(key = "you-menu-divider") {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        item(key = "you-menu-liked") {
            YouMenuRow(
                icon = SmdafIcons.ThumbUp,
                title = "赞过的视频",
                trailingCount = state.likedVideos.size.takeIf { it > 0 }?.let { "$it" },
                onClick = { onOpenSubPage(LibrarySubPage.LIKED) },
            )
        }

        item(key = "you-menu-followings") {
            YouMenuRow(
                icon = SmdafIcons.Profile,
                title = "关注列表",
                trailingCount = state.followingCreators.size.takeIf { it > 0 }?.let { "$it" },
                onClick = { onOpenSubPage(LibrarySubPage.FOLLOWINGS) },
            )
        }

        item(key = "you-menu-feedback") {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            YouMenuRow(
                icon = Lucide.MessageSquare,
                title = "应用内反馈",
                trailingCount = null,
                onClick = onOpenFeedback,
            )
        }
    }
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
private fun RailHeader(
    title: String,
    actionLabel: String?,
    onAction: () -> Unit,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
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
        if (secondaryActionLabel != null && onSecondaryAction != null) {
            TextButton(
                onClick = onSecondaryAction,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.height(30.dp),
            ) {
                Icon(SmdafIcons.Plus, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(2.dp))
                Text(secondaryActionLabel, fontSize = clampedControlSp(12.5f), maxLines = 1, softWrap = false)
            }
            Spacer(Modifier.width(4.dp))
        }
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
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                widthDp = 156.dp,
                heightDp = 88.dp,
                onClick = { onOpenVideo(video.bvid, video.coverUrl) },
            )
            Column(
                modifier = Modifier
                    .width(156.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = handleClick),
            ) {
                SharedVideoCover(
                    coverUrl = video.coverUrl,
                    widthDp = 156.dp,
                    heightDp = 88.dp,
                    shape = RoundedCornerShape(10.dp),
                    transitionKey = transitionKey,
                    durationText = video.durationText,
                    compactBadge = true,
                    badgePadding = 5.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                FadingTitle(
                    text = video.title,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Medium,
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
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun FavoriteCategoryFilterRow(
    categories: List<String>,
    selectedCategory: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "cat-all") {
            CategoryChip(
                label = "全部",
                selected = selectedCategory == null,
                onClick = { onSelect(null) },
            )
        }
        item(key = "cat-default") {
            CategoryChip(
                label = "默认收藏",
                selected = selectedCategory == "",
                onClick = { onSelect("") },
            )
        }
        items(categories, key = { "cat-$it" }) { cat ->
            CategoryChip(
                label = cat,
                selected = selectedCategory == cat,
                onClick = { onSelect(cat) },
            )
        }
    }
}

@Composable
private fun CategoryChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        color = if (selected) {
            MaterialTheme.colorScheme.onSurface
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
        },
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            fontSize = clampedControlSp(12.5f),
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun YouMenuRow(
    icon: ImageVector,
    title: String,
    trailingCount: String?,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(21.dp),
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        if (trailingCount != null) {
            Text(
                text = trailingCount,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 6.dp),
            )
        }
        Icon(
            imageVector = SmdafIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun NewCategoryDialog(
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建收藏分类", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                placeholder = { Text("例如：教程、音乐、稍后再看") },
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = name.trim().isNotEmpty(),
            ) {
                Text("创建")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
