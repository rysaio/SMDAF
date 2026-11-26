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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ThumbUp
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.SmdafPushPopHost
import com.smdaf.app.ui.components.VideoDurationBadge

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    contentPadding: PaddingValues,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String, Boolean) -> Unit,
    onLogin: () -> Unit,
    onSettings: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showCreateCategoryDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshAccount()
    }

    val subPageStack = remember(state.activeSubPage) {
        val activeSubPage = state.activeSubPage
        if (activeSubPage != null) listOf(null, activeSubPage) else listOf(null)
    }

    SmdafPushPopHost(
        backStack = subPageStack,
        entryKey = { page -> page?.name ?: "library-home" },
        onPop = viewModel::closeSubPage,
        modifier = Modifier.fillMaxSize(),
    ) { page ->
        if (page != null) {
            LibrarySubPageView(
                page = page,
                state = state,
                contentPadding = contentPadding,
                onBack = viewModel::closeSubPage,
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
                onOpenSubPage = viewModel::openSubPage,
                onSelectCategory = viewModel::selectCategory,
                onCreateCategory = { showCreateCategoryDialog = true },
                onOpenVideo = onOpenVideo,
                onSettings = onSettings,
            )
        }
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
                    Icon(Icons.Default.Settings, contentDescription = "设置")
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
            if (state.history.isEmpty()) {
                RailEmptyText("观看过的视频会出现在这里")
            } else {
                VideoPosterRail(
                    videos = state.history.take(15),
                    keyPrefix = "rail-history",
                    onOpenVideo = onOpenVideo,
                )
            }
            Spacer(Modifier.height(22.dp))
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
            if (shownFavorites.isEmpty()) {
                RailEmptyText(
                    if (state.favorites.isEmpty()) "收藏的视频会出现在这里" else "该分类下暂无视频",
                )
            } else {
                VideoPosterRail(
                    videos = shownFavorites.take(15),
                    keyPrefix = "rail-fav",
                    onOpenVideo = onOpenVideo,
                )
            }
            Spacer(Modifier.height(22.dp))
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
                icon = Icons.Default.ThumbUp,
                title = "赞过的视频",
                trailingCount = state.likedVideos.size.takeIf { it > 0 }?.let { "$it" },
                onClick = { onOpenSubPage(LibrarySubPage.LIKED) },
            )
        }

        item(key = "you-menu-followings") {
            YouMenuRow(
                icon = Icons.Default.Person,
                title = "关注列表",
                trailingCount = state.followingCreators.size.takeIf { it > 0 }?.let { "$it" },
                onClick = { onOpenSubPage(LibrarySubPage.FOLLOWINGS) },
            )
        }

        item(key = "you-menu-settings") {
            YouMenuRow(
                icon = Icons.Default.Settings,
                title = "设置",
                trailingCount = null,
                onClick = onSettings,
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
                    text = if (loggedIn) "查看个人主页 · 动态与投稿" else "点击登录以查看主页与关注",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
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
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(2.dp))
                Text(secondaryActionLabel, fontSize = 12.5.sp)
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
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun RailEmptyText(text: String) {
    Text(
        text = text,
        fontSize = 12.5.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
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
            Column(
                modifier = Modifier
                    .width(156.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onOpenVideo(video.bvid, video.coverUrl) },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f),
                ) {
                    AsyncImage(
                        model = video.coverUrl,
                        contentDescription = null,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentScale = ContentScale.Crop,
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
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    minLines = 2,
                    overflow = TextOverflow.Ellipsis,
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
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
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
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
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
