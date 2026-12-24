package com.smdaf.app.feature.library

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
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.MessageSquare
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.feature.feedback.FeedbackDialog
import com.smdaf.app.navigation.LibrarySubPage
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.FadingTitle
import com.smdaf.app.ui.components.SharedVideoCover
import com.smdaf.app.ui.components.SmdafBottomSheet
import com.smdaf.app.ui.components.rememberVideoCoverClick
import com.smdaf.app.ui.components.videoCoverTransitionKey
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.withStrokeWidth
import com.smdaf.app.ui.theme.FollowPillContainerDark
import com.smdaf.app.ui.theme.FollowPillContainerLight
import com.smdaf.app.ui.theme.FollowPillContentDark
import com.smdaf.app.ui.theme.FollowPillContentLight
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight
import com.smdaf.app.ui.theme.VideoDetailDividerDark
import com.smdaf.app.ui.theme.VideoDetailDividerLight
import com.smdaf.app.ui.theme.VideoDetailPageCardDark
import com.smdaf.app.ui.theme.VideoDetailPageCardLight
import com.smdaf.app.ui.theme.VideoDetailTextPrimaryDark
import com.smdaf.app.ui.theme.VideoDetailTextPrimaryLight
import com.smdaf.app.ui.theme.VideoDetailTextSecondaryDark
import com.smdaf.app.ui.theme.VideoDetailTextSecondaryLight
import com.smdaf.app.ui.theme.clampedControlSp
import com.smdaf.app.ui.theme.fixedControlSp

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
            onCreateAndAssignCategory = { bvid, name ->
                viewModel.createCategory(name)
                viewModel.assignFavoriteCategory(bvid, name)
            },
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
        CreateFavoriteCategorySheet(
            existingCategories = state.favoriteCategories,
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
                    favorites = state.favorites,
                    onSelect = onSelectCategory,
                    modifier = Modifier.padding(top = 8.dp, bottom = 10.dp),
                )
            }
            val shownFavorites = state.filteredFavorites
            if (shownFavorites.isNotEmpty()) {
                VideoPosterRail(
                    videos = shownFavorites.take(15),
                    keyPrefix = "rail-fav",
                    showCategoryTag = state.selectedCategory == null,
                    onOpenVideo = onOpenVideo,
                )
            } else {
                FavoritesRailEmptyCard(
                    message = if (state.favorites.isEmpty()) "收藏喜欢的视频后会展示在这里" else "当前分类下暂无收藏视频",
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
    showCategoryTag: Boolean = false,
) {
    val coverBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)
    val badgeBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.78f)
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (video.creatorName.isNotBlank()) {
                        Text(
                            text = video.creatorName,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (showCategoryTag && video.category.isNotBlank()) {
                        Surface(
                            color = badgeBg,
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(
                                text = video.category,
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
            }
        }
    }
}

@Composable
private fun FavoritesRailEmptyCard(message: String) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val cardBg = if (isDark) VideoDetailPageCardDark else VideoDetailPageCardLight
    val secondaryText = if (isDark) VideoDetailTextSecondaryDark else VideoDetailTextSecondaryLight
    Surface(
        color = cardBg,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = SmdafIcons.StarOutline,
                contentDescription = null,
                tint = secondaryText,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = secondaryText,
            )
        }
    }
}

@Composable
internal fun FavoriteCategoryFilterRow(
    categories: List<String>,
    selectedCategory: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
    favorites: List<LibraryVideo> = emptyList(),
) {
    val totalCount = favorites.size
    val defaultCount = remember(favorites) { favorites.count { it.category.isBlank() } }
    val countByCategory = remember(favorites) {
        favorites.filter { it.category.isNotBlank() }.groupingBy { it.category }.eachCount()
    }
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "cat-all") {
            CategoryChip(
                label = "全部",
                count = totalCount.takeIf { it > 0 },
                selected = selectedCategory == null,
                onClick = { onSelect(null) },
            )
        }
        item(key = "cat-default") {
            CategoryChip(
                label = "默认收藏",
                count = defaultCount.takeIf { it > 0 },
                selected = selectedCategory == "",
                onClick = { onSelect("") },
            )
        }
        items(categories, key = { "cat-$it" }) { cat ->
            CategoryChip(
                label = cat,
                count = countByCategory[cat]?.takeIf { it > 0 },
                selected = selectedCategory == cat,
                onClick = { onSelect(cat) },
            )
        }
    }
}

@Composable
private fun CategoryChip(
    label: String,
    count: Int?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val containerColor = when {
        selected && isDark -> FollowPillContainerDark
        selected -> FollowPillContainerLight
        isDark -> VideoDetailPageCardDark
        else -> VideoDetailPageCardLight
    }
    val contentColor = when {
        selected && isDark -> FollowPillContentDark
        selected -> FollowPillContentLight
        isDark -> VideoDetailTextPrimaryDark
        else -> VideoDetailTextPrimaryLight
    }
    Surface(
        color = containerColor,
        shape = CircleShape,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                fontSize = clampedControlSp(12.5f),
                lineHeight = clampedControlSp(16f),
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
            )
            if (count != null) {
                Text(
                    text = "$count",
                    fontSize = clampedControlSp(11.5f),
                    lineHeight = clampedControlSp(15f),
                    fontWeight = FontWeight.Normal,
                    color = contentColor.copy(alpha = if (selected) 0.72f else 0.62f),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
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

private val SUGGESTED_CATEGORY_NAMES = listOf("稍后再看", "教程", "音乐", "精选")

@Composable
private fun CreateFavoriteCategorySheet(
    existingCategories: List<String>,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val sheetBg = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val cardBg = if (isDark) VideoDetailPageCardDark else VideoDetailPageCardLight
    val primaryText = if (isDark) VideoDetailTextPrimaryDark else VideoDetailTextPrimaryLight
    val secondaryText = if (isDark) VideoDetailTextSecondaryDark else VideoDetailTextSecondaryLight
    val dividerColor = if (isDark) VideoDetailDividerDark else VideoDetailDividerLight
    val accentColor = MaterialTheme.colorScheme.primary
    val quickSuggestions = remember(existingCategories) {
        SUGGESTED_CATEGORY_NAMES.filterNot { it in existingCategories }
    }
    val canSubmit = name.trim().isNotEmpty()
    val createBg = when {
        !canSubmit -> cardBg
        isDark -> FollowPillContainerDark
        else -> FollowPillContainerLight
    }
    val createContent = when {
        !canSubmit -> secondaryText.copy(alpha = 0.6f)
        isDark -> FollowPillContentDark
        else -> FollowPillContentLight
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    val submit = {
        val trimmed = name.trim()
        if (trimmed.isNotEmpty()) {
            onConfirm(trimmed)
        }
    }

    SmdafBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = sheetBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 26.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 10.dp, top = 2.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "新建收藏分类",
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = primaryText,
                )
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = SmdafIcons.Close.withStrokeWidth(2.0f),
                        contentDescription = "关闭",
                        tint = secondaryText,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(cardBg)
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (name.isEmpty()) {
                            Text(
                                text = "例如：教程、音乐、稍后再看",
                                fontSize = 13.5.sp,
                                color = secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = name,
                            onValueChange = { name = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = primaryText,
                                fontSize = 14.5.sp,
                                lineHeight = 20.sp,
                            ),
                            cursorBrush = SolidColor(accentColor),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { submit() }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester),
                        )
                    }
                    Surface(
                        onClick = submit,
                        enabled = canSubmit,
                        shape = CircleShape,
                        color = createBg,
                        contentColor = createContent,
                        modifier = Modifier
                            .height(38.dp)
                            .defaultMinSize(minWidth = 62.dp),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "创建",
                                fontSize = fixedControlSp(13.5f),
                                lineHeight = fixedControlSp(17f),
                                fontWeight = FontWeight.SemiBold,
                                color = createContent,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }

                if (quickSuggestions.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(quickSuggestions, key = { it }) { suggestion ->
                            Surface(
                                color = cardBg,
                                shape = CircleShape,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { name = suggestion },
                            ) {
                                Text(
                                    text = "+ $suggestion",
                                    fontSize = 12.5.sp,
                                    lineHeight = 16.sp,
                                    color = secondaryText,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
