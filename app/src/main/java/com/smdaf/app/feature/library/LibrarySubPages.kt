package com.smdaf.app.feature.library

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.VideoDurationBadge
import com.smdaf.app.ui.relativePublishedTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibrarySubPageView(
    page: LibrarySubPage,
    state: LibraryUiState,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onLogin: () -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onRemoveFavorite: (String) -> Unit,
    onClearFavorites: () -> Unit,
    onSelectCategory: (String?) -> Unit,
    onAssignCategory: (String, String) -> Unit,
    onCreateCategory: () -> Unit,
    onDeleteCategory: (String) -> Unit,
    onRemoveLiked: (String) -> Unit,
    onClearLiked: () -> Unit,
    onFollowingsFilterChange: (String) -> Unit,
    onLoadMoreFollowings: () -> Unit,
    onRetryFollowings: () -> Unit,
) {
    val title = when (page) {
        LibrarySubPage.HISTORY -> "历史浏览"
        LibrarySubPage.FAVORITES -> "收藏夹"
        LibrarySubPage.LIKED -> "赞过的视频"
        LibrarySubPage.FOLLOWINGS -> "关注列表"
    }
    val hasClearAction = when (page) {
        LibrarySubPage.HISTORY -> state.history.isNotEmpty()
        LibrarySubPage.FAVORITES -> state.favorites.isNotEmpty()
        LibrarySubPage.LIKED -> state.likedVideos.isNotEmpty()
        LibrarySubPage.FOLLOWINGS -> false
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        topBar = {
            TopAppBar(
                title = { Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回我的")
                    }
                },
                actions = {
                    if (page == LibrarySubPage.FAVORITES) {
                        IconButton(onClick = onCreateCategory) {
                            Icon(Icons.Default.Add, contentDescription = "新建分类")
                        }
                    }
                    if (hasClearAction) {
                        TextButton(
                            onClick = {
                                when (page) {
                                    LibrarySubPage.HISTORY -> onClearHistory()
                                    LibrarySubPage.FAVORITES -> onClearFavorites()
                                    LibrarySubPage.LIKED -> onClearLiked()
                                    LibrarySubPage.FOLLOWINGS -> Unit
                                }
                            },
                        ) {
                            Text("清空")
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        when (page) {
            LibrarySubPage.HISTORY -> VideoListSubPage(
                videos = state.history,
                timePrefix = "浏览于",
                emptyTitle = "暂无浏览记录",
                emptyDetail = "播放视频后会自动记录在这里",
                padding = innerPadding,
                onOpenVideo = onOpenVideo,
                onOpenAuthor = onOpenAuthor,
                onRemove = onRemoveHistory,
            )
            LibrarySubPage.LIKED -> VideoListSubPage(
                videos = state.likedVideos,
                timePrefix = "赞于",
                emptyTitle = "还没有赞过的视频",
                emptyDetail = "在视频详情页点赞后会出现在这里",
                padding = innerPadding,
                onOpenVideo = onOpenVideo,
                onOpenAuthor = onOpenAuthor,
                onRemove = onRemoveLiked,
            )
            LibrarySubPage.FAVORITES -> FavoritesSubPage(
                state = state,
                padding = innerPadding,
                onOpenVideo = onOpenVideo,
                onOpenAuthor = onOpenAuthor,
                onSelectCategory = onSelectCategory,
                onAssignCategory = onAssignCategory,
                onDeleteCategory = onDeleteCategory,
                onRemove = onRemoveFavorite,
            )
            LibrarySubPage.FOLLOWINGS -> FollowingsSubPage(
                state = state,
                padding = innerPadding,
                onOpenAuthor = onOpenAuthor,
                onLogin = onLogin,
                onFilterChange = onFollowingsFilterChange,
                onLoadMore = onLoadMoreFollowings,
                onRetry = onRetryFollowings,
            )
        }
    }
}

@Composable
private fun VideoListSubPage(
    videos: List<LibraryVideo>,
    timePrefix: String,
    emptyTitle: String,
    emptyDetail: String,
    padding: PaddingValues,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onRemove: (String) -> Unit,
) {
    if (videos.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            EmptyCanvas(title = emptyTitle, detail = emptyDetail)
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items(videos, key = { it.bvid }) { video ->
            LibraryVideoRow(
                video = video,
                timePrefix = timePrefix,
                onClick = { onOpenVideo(video.bvid, video.coverUrl) },
                onCreatorClick = if (video.creatorId > 0L) {
                    { onOpenAuthor(video.creatorId, video.creatorName, "") }
                } else {
                    null
                },
                onRemove = { onRemove(video.bvid) },
            )
        }
    }
}

@Composable
private fun FavoritesSubPage(
    state: LibraryUiState,
    padding: PaddingValues,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onSelectCategory: (String?) -> Unit,
    onAssignCategory: (String, String) -> Unit,
    onDeleteCategory: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    val shown = state.filteredFavorites
    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
        FavoriteCategoryFilterRow(
            categories = state.favoriteCategories,
            selectedCategory = state.selectedCategory,
            onSelect = onSelectCategory,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        val activeCustomCategory = state.selectedCategory?.takeIf { it.isNotBlank() }
        if (activeCustomCategory != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "分类：$activeCustomCategory (${shown.size})",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    onClick = { onDeleteCategory(activeCustomCategory) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(28.dp),
                ) {
                    Text("删除此分类", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
            }
        }

        if (shown.isEmpty()) {
            EmptyCanvas(
                title = if (state.favorites.isEmpty()) "收藏夹还是空的" else "该分类下暂无视频",
                detail = "在视频详情页点击收藏即可添加到这里",
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(shown, key = { it.bvid }) { video ->
                    var menuExpanded by remember(video.bvid) { mutableStateOf(false) }
                    LibraryVideoRow(
                        video = video,
                        timePrefix = if (video.category.isNotBlank()) "${video.category} · 收藏于" else "收藏于",
                        onClick = { onOpenVideo(video.bvid, video.coverUrl) },
                        onCreatorClick = if (video.creatorId > 0L) {
                            { onOpenAuthor(video.creatorId, video.creatorName, "") }
                        } else {
                            null
                        },
                        trailingContent = {
                            if (state.favoriteCategories.isNotEmpty()) {
                                Box {
                                    TextButton(
                                        onClick = { menuExpanded = true },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                        modifier = Modifier.height(28.dp),
                                    ) {
                                        Text("分类", fontSize = 11.5.sp)
                                    }
                                    DropdownMenu(
                                        expanded = menuExpanded,
                                        onDismissRequest = { menuExpanded = false },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("默认收藏") },
                                            onClick = {
                                                onAssignCategory(video.bvid, "")
                                                menuExpanded = false
                                            },
                                        )
                                        state.favoriteCategories.forEach { cat ->
                                            DropdownMenuItem(
                                                text = { Text(cat) },
                                                onClick = {
                                                    onAssignCategory(video.bvid, cat)
                                                    menuExpanded = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        },
                        onRemove = { onRemove(video.bvid) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FollowingsSubPage(
    state: LibraryUiState,
    padding: PaddingValues,
    onOpenAuthor: (Long, String, String) -> Unit,
    onLogin: () -> Unit,
    onFilterChange: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
) {
    if (!state.loggedIn) {
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            EmptyCanvas(
                title = "登录后查看关注列表",
                actionLabel = "登录 B 站",
                onAction = onLogin,
            )
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
        OutlinedTextField(
            value = state.followingsFilterQuery,
            onValueChange = onFilterChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = if (state.followingsFilterQuery.isNotEmpty()) {
                {
                    IconButton(onClick = { onFilterChange("") }) {
                        Icon(Icons.Default.Close, contentDescription = "清除筛选")
                    }
                }
            } else {
                null
            },
            placeholder = { Text("筛选已关注的 UP 主", fontSize = 13.sp) },
            shape = RoundedCornerShape(24.dp),
        )

        if (state.followingsError != null && state.followingCreators.isEmpty()) {
            MessagePanel(
                title = "关注列表加载失败",
                detail = state.followingsError,
                actionLabel = "重试",
                onAction = onRetry,
                modifier = Modifier.padding(14.dp),
            )
            return
        }

        val creators = state.filteredFollowings
        if (state.followingsLoading && state.followingCreators.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return
        }

        if (creators.isEmpty()) {
            EmptyCanvas(
                title = if (state.followingsFilterQuery.isBlank()) "暂无关注 UP 主" else "没有匹配的 UP 主",
            )
            return
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        ) {
            items(creators, key = { it.mid }) { creator ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onOpenAuthor(creator.mid, creator.name, creator.avatarUrl) }
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AuthorAvatar(avatarUrl = creator.avatarUrl, size = 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = creator.name,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (creator.sign.isNotBlank()) {
                            Text(
                                text = creator.sign,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state.followingsHasMore && state.followingsFilterQuery.isBlank()) {
                item(key = "followings-load-more") {
                    LaunchedEffect(state.followingCreators.size) { onLoadMore() }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        if (state.followingsLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        } else {
                            TextButton(onClick = onLoadMore) { Text("加载更多") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryVideoRow(
    video: LibraryVideo,
    timePrefix: String,
    onClick: () -> Unit,
    onCreatorClick: (() -> Unit)?,
    onRemove: () -> Unit,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 7.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box {
            AsyncImage(
                model = video.coverUrl,
                contentDescription = null,
                modifier = Modifier
                    .width(144.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentScale = ContentScale.Crop,
            )
            VideoDurationBadge(
                text = video.durationText,
                compact = true,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp),
            )
        }
        Spacer(Modifier.width(11.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 81.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = video.title,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Column(modifier = Modifier.padding(top = 4.dp)) {
                if (onCreatorClick != null && video.creatorName.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .clickable(onClick = onCreatorClick)
                            .padding(vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = video.creatorName,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "进入作者主页",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                } else if (video.creatorName.isNotBlank()) {
                    Text(
                        text = video.creatorName,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (video.viewedAtEpochMillis > 0L) {
                    Text(
                        text = "$timePrefix ${relativePublishedTime(video.viewedAtEpochMillis / 1000L)}",
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
        if (trailingContent != null) {
            trailingContent()
        }
        IconButton(
            onClick = onRemove,
            modifier = Modifier.size(32.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = "移除记录",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}
