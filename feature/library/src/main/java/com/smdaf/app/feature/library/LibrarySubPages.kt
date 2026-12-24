package com.smdaf.app.feature.library

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.navigation.LibrarySubPage
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.FadingTitle
import com.smdaf.app.ui.components.FavoriteCategorySheet
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SharedVideoCover
import com.smdaf.app.ui.components.SmdafBottomSheet
import com.smdaf.app.ui.components.rememberVideoCoverClick
import com.smdaf.app.ui.components.videoCoverTransitionKey
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.relativePublishedTime
import com.smdaf.app.ui.theme.FavoriteRemoveRedDark
import com.smdaf.app.ui.theme.FavoriteRemoveRedLight
import com.smdaf.app.ui.theme.LibraryBackgroundDark
import com.smdaf.app.ui.theme.LibraryBackgroundLight
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight
import com.smdaf.app.ui.theme.VideoDetailPageCardDark
import com.smdaf.app.ui.theme.VideoDetailPageCardLight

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
    onCreateAndAssignCategory: (String, String) -> Unit,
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

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val pageBackground = if (isDark) LibraryBackgroundDark else LibraryBackgroundLight

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        containerColor = pageBackground,
        topBar = {
            TopAppBar(
                title = { Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = pageBackground,
                    scrolledContainerColor = pageBackground,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(SmdafIcons.Back, contentDescription = "返回我的")
                    }
                },
                actions = {
                    if (page == LibrarySubPage.FAVORITES) {
                        IconButton(onClick = onCreateCategory) {
                            Icon(SmdafIcons.Plus, contentDescription = "新建分类")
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
                transitionScene = "library-sub:HISTORY",
                videos = state.history,
                timePrefix = "浏览于",
                removeActionLabel = "删除此条浏览记录",
                emptyTitle = "暂无浏览记录",
                padding = innerPadding,
                onOpenVideo = onOpenVideo,
                onOpenAuthor = onOpenAuthor,
                onRemove = onRemoveHistory,
            )
            LibrarySubPage.LIKED -> VideoListSubPage(
                transitionScene = "library-sub:LIKED",
                videos = state.likedVideos,
                timePrefix = "赞于",
                removeActionLabel = "从赞过列表移除",
                emptyTitle = "暂无赞过的视频",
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
                onCreateAndAssignCategory = onCreateAndAssignCategory,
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
    transitionScene: String,
    videos: List<LibraryVideo>,
    timePrefix: String,
    removeActionLabel: String,
    emptyTitle: String,
    padding: PaddingValues,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onRemove: (String) -> Unit,
) {
    if (videos.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            EmptyCanvas(title = emptyTitle)
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(videos, key = { it.bvid }) { video ->
            LibraryVideoRow(
                video = video,
                transitionScene = transitionScene,
                timePrefix = timePrefix,
                removeActionLabel = removeActionLabel,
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
    onCreateAndAssignCategory: (String, String) -> Unit,
    onDeleteCategory: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    val shown = state.filteredFavorites
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val cardBg = if (isDark) VideoDetailPageCardDark else VideoDetailPageCardLight
    val removeColor = if (isDark) FavoriteRemoveRedDark else FavoriteRemoveRedLight
    var categoryTargetVideo by remember { mutableStateOf<LibraryVideo?>(null) }

    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
        FavoriteCategoryFilterRow(
            categories = state.favoriteCategories,
            selectedCategory = state.selectedCategory,
            favorites = state.favorites,
            onSelect = onSelectCategory,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        val activeCustomCategory = state.selectedCategory?.takeIf { it.isNotBlank() }
        if (activeCustomCategory != null) {
            Surface(
                color = cardBg,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "$activeCustomCategory · ${shown.size} 个视频",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onDeleteCategory(activeCustomCategory) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "删除分类",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = removeColor,
                        )
                    }
                }
            }
        }

        if (shown.isEmpty()) {
            EmptyCanvas(
                title = if (state.favorites.isEmpty()) "暂无收藏" else "该分类下暂无视频",
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(shown, key = { it.bvid }) { video ->
                    LibraryVideoRow(
                        video = video,
                        transitionScene = "library-sub:FAVORITES",
                        timePrefix = "收藏于",
                        categoryTag = video.category.takeIf { it.isNotBlank() && state.selectedCategory == null },
                        removeActionLabel = "移出收藏夹",
                        onClick = { onOpenVideo(video.bvid, video.coverUrl) },
                        onCreatorClick = if (video.creatorId > 0L) {
                            { onOpenAuthor(video.creatorId, video.creatorName, "") }
                        } else {
                            null
                        },
                        onChangeCategory = { categoryTargetVideo = video },
                        onRemove = { onRemove(video.bvid) },
                    )
                }
            }
        }
    }

    categoryTargetVideo?.let { target ->
        FavoriteCategorySheet(
            currentCategory = target.category,
            categories = state.favoriteCategories,
            onSelectCategory = { cat -> onAssignCategory(target.bvid, cat) },
            onCreateCategory = { name -> onCreateAndAssignCategory(target.bvid, name) },
            onRemoveFavorite = { onRemove(target.bvid) },
            onDismiss = { categoryTargetVideo = null },
        )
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
            leadingIcon = { Icon(SmdafIcons.Search, contentDescription = null) },
            trailingIcon = if (state.followingsFilterQuery.isNotEmpty()) {
                {
                    IconButton(onClick = { onFilterChange("") }) {
                        Icon(SmdafIcons.Close, contentDescription = "清除筛选")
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
                        imageVector = SmdafIcons.ChevronRight,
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
    transitionScene: String,
    timePrefix: String,
    removeActionLabel: String,
    onClick: () -> Unit,
    onCreatorClick: (() -> Unit)?,
    onRemove: () -> Unit,
    categoryTag: String? = null,
    onChangeCategory: (() -> Unit)? = null,
) {
    val transitionKey = videoCoverTransitionKey(transitionScene, video.bvid)
    val handleClick = rememberVideoCoverClick(
        bvid = video.bvid,
        transitionKey = transitionKey,
        coverUrl = video.coverUrl,
        widthDp = 148.dp,
        heightDp = 83.dp,
        onClick = onClick,
    )
    var optionsVisible by remember(video.bvid) { mutableStateOf(false) }
    val coverBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)
    val badgeBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.78f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = handleClick)
            .padding(start = 2.dp, end = 0.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.Top,
    ) {
        SharedVideoCover(
            coverUrl = video.coverUrl,
            widthDp = 148.dp,
            heightDp = 83.dp,
            shape = RoundedCornerShape(8.dp),
            transitionKey = transitionKey,
            durationText = video.durationText,
            compactBadge = true,
            badgePadding = 5.dp,
            modifier = Modifier
                .width(148.dp)
                .border(0.5.dp, coverBorderColor, RoundedCornerShape(8.dp)),
        )
        Spacer(Modifier.width(11.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 83.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            FadingTitle(
                text = video.title,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    letterSpacing = (-0.15).sp,
                    fontWeight = FontWeight.Medium,
                ),
                maxLines = 2,
            )
            Column(
                modifier = Modifier.padding(top = 5.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (video.creatorName.isNotBlank()) {
                        Text(
                            text = video.creatorName,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .then(
                                    if (onCreatorClick != null) {
                                        Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .clickable(onClick = onCreatorClick)
                                    } else {
                                        Modifier
                                    },
                                ),
                        )
                    }
                    if (!categoryTag.isNullOrBlank()) {
                        Surface(
                            color = badgeBg,
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(
                                text = categoryTag,
                                fontSize = 10.sp,
                                lineHeight = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
                if (video.viewedAtEpochMillis > 0L) {
                    Text(
                        text = "$timePrefix ${relativePublishedTime(video.viewedAtEpochMillis / 1000L)}",
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        IconButton(
            onClick = { optionsVisible = true },
            modifier = Modifier.size(32.dp),
        ) {
            Icon(
                imageVector = SmdafIcons.MoreVertical,
                contentDescription = "更多选项",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }

    if (optionsVisible) {
        LibraryVideoOptionsSheet(
            video = video,
            removeActionLabel = removeActionLabel,
            onCreatorClick = onCreatorClick,
            onChangeCategory = onChangeCategory,
            onRemove = onRemove,
            onDismiss = { optionsVisible = false },
        )
    }
}

@Composable
private fun LibraryVideoOptionsSheet(
    video: LibraryVideo,
    removeActionLabel: String,
    onCreatorClick: (() -> Unit)?,
    onChangeCategory: (() -> Unit)?,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val sheetBg = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val dangerColor = if (isDark) FavoriteRemoveRedDark else FavoriteRemoveRedLight

    SmdafBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = sheetBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
        ) {
            FadingTitle(
                text = video.title,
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

            if (onChangeCategory != null) {
                LibraryOptionRow(
                    icon = SmdafIcons.StarOutline,
                    label = if (video.category.isNotBlank()) "更改收藏分类（当前：${video.category}）" else "更改收藏分类",
                    onClick = {
                        onDismiss()
                        onChangeCategory()
                    },
                )
            }

            if (onCreatorClick != null && video.creatorId > 0L) {
                LibraryOptionRow(
                    icon = SmdafIcons.Profile,
                    label = if (video.creatorName.isNotBlank()) "前往 ${video.creatorName} 的主页" else "前往 UP 主主页",
                    onClick = {
                        onDismiss()
                        onCreatorClick()
                    },
                )
            }

            LibraryOptionRow(
                icon = SmdafIcons.Copy,
                label = "复制 BV 号（${video.bvid}）",
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("BV号", video.bvid))
                    Toast.makeText(context, "已复制 ${video.bvid}", Toast.LENGTH_SHORT).show()
                    onDismiss()
                },
            )

            LibraryOptionRow(
                icon = SmdafIcons.Trash,
                label = removeActionLabel,
                tint = dangerColor,
                onClick = {
                    onDismiss()
                    onRemove()
                },
            )
        }
    }
}

@Composable
private fun LibraryOptionRow(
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
