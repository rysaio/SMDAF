package com.smdaf.app.feature.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.data.feed.CreatorGroup
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.designsystem.SmdafIcons

/**
 * YouTube「所有订阅频道」风格右侧滑入边栏页：
 * - 顶栏：`← 所有订阅频道` + 展开式搜索图标 `🔍` + `⋮`（管理聚合分类）；
 * - 下拉筛选胶囊：按「全部关注」或自定义分类筛选；
 * - 列表项：高清头像 + 昵称/分类标识（点击直达作者页）+ 右侧紧凑胶囊（已关注 `∨` 弹出设分类/进主页/取关，取关后显示 `+ 关注` 可一键回关）。
 */
@Composable
internal fun AllSubscriptionsOverlay(
    visible: Boolean,
    creators: List<FollowedCreator>,
    groups: List<CreatorGroup>,
    unfollowedMids: Set<Long>,
    followBusyMids: Set<Long>,
    followActionError: String?,
    followingHasMore: Boolean,
    loadingMoreFollowing: Boolean,
    bottomPadding: Dp,
    onDismiss: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onToggleFollow: (Long) -> Unit,
    onClearFollowError: () -> Unit,
    onOpenGroupManager: (Long?) -> Unit,
    onCreateGroup: (String) -> Unit,
    onToggleGroupMember: (Long, Long) -> Unit,
    onLoadMoreFollowing: () -> Unit,
) {
    BackHandler(enabled = visible, onBack = onDismiss)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(170, easing = FastOutSlowInEasing)),
        exit = fadeOut(tween(140, easing = FastOutSlowInEasing)),
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f))
                .clickable(onClick = onDismiss),
        )
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInHorizontally(tween(210, easing = FastOutSlowInEasing)) { it },
        exit = slideOutHorizontally(tween(170, easing = FastOutSlowInEasing)) { it },
        modifier = Modifier.fillMaxSize(),
    ) {
        AllSubscriptionsPanel(
            creators = creators,
            groups = groups,
            unfollowedMids = unfollowedMids,
            followBusyMids = followBusyMids,
            followActionError = followActionError,
            followingHasMore = followingHasMore,
            loadingMoreFollowing = loadingMoreFollowing,
            bottomPadding = bottomPadding,
            onDismiss = onDismiss,
            onOpenAuthor = onOpenAuthor,
            onToggleFollow = onToggleFollow,
            onClearFollowError = onClearFollowError,
            onOpenGroupManager = onOpenGroupManager,
            onCreateGroup = onCreateGroup,
            onToggleGroupMember = onToggleGroupMember,
            onLoadMoreFollowing = onLoadMoreFollowing,
        )
    }
}

@Composable
private fun AllSubscriptionsPanel(
    creators: List<FollowedCreator>,
    groups: List<CreatorGroup>,
    unfollowedMids: Set<Long>,
    followBusyMids: Set<Long>,
    followActionError: String?,
    followingHasMore: Boolean,
    loadingMoreFollowing: Boolean,
    bottomPadding: Dp,
    onDismiss: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onToggleFollow: (Long) -> Unit,
    onClearFollowError: () -> Unit,
    onOpenGroupManager: (Long?) -> Unit,
    onCreateGroup: (String) -> Unit,
    onToggleGroupMember: (Long, Long) -> Unit,
    onLoadMoreFollowing: () -> Unit,
) {
    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedGroupId by remember { mutableStateOf<Long?>(null) }
    var filterMenuExpanded by remember { mutableStateOf(false) }
    var overflowMenuExpanded by remember { mutableStateOf(false) }
    var actionTargetCreator by remember { mutableStateOf<FollowedCreator?>(null) }

    val groupsByMid = remember(groups) {
        buildMap<Long, List<CreatorGroup>> {
            groups.forEach { group ->
                group.memberMids.forEach { mid ->
                    put(mid, get(mid).orEmpty() + group)
                }
            }
        }
    }

    val selectedGroup = remember(groups, selectedGroupId) {
        selectedGroupId?.let { id -> groups.firstOrNull { it.id == id } }
    }

    val filteredCreators = remember(creators, searchQuery, selectedGroup) {
        val memberSet = selectedGroup?.memberMids?.toHashSet()
        val query = searchQuery.trim()
        creators.filter { creator ->
            val groupMatch = memberSet == null || creator.mid in memberSet
            val queryMatch = query.isBlank() || creator.name.contains(query, ignoreCase = true)
            groupMatch && queryMatch
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            ),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 顶栏（对照参考图：← 所有订阅频道   🔍 ⋮）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = SmdafIcons.Back,
                        contentDescription = "返回",
                        modifier = Modifier.size(21.dp),
                    )
                }
                Text(
                    text = "所有订阅频道",
                    style = MaterialTheme.typography.titleMedium,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 4.dp),
                )
                IconButton(
                    onClick = {
                        searchExpanded = !searchExpanded
                        if (!searchExpanded) searchQuery = ""
                    },
                ) {
                    Icon(
                        imageVector = if (searchExpanded) SmdafIcons.Close else SmdafIcons.Search,
                        contentDescription = "搜索关注",
                        modifier = Modifier.size(20.dp),
                    )
                }
                Box {
                    IconButton(onClick = { overflowMenuExpanded = true }) {
                        Icon(
                            imageVector = SmdafIcons.MoreVertical,
                            contentDescription = "更多",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = overflowMenuExpanded,
                        onDismissRequest = { overflowMenuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("管理自定义分类") },
                            onClick = {
                                overflowMenuExpanded = false
                                onOpenGroupManager(null)
                            },
                        )
                    }
                }
            }

            AnimatedVisibility(visible = searchExpanded) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    placeholder = { Text("搜索关注的 UP 主") },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                )
            }

            // 紧凑筛选下拉胶囊（对照参考图「相关度（从高到低）∨」位置）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { filterMenuExpanded = true },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = selectedGroup?.let { "${it.name} (${it.memberMids.size})" }
                                    ?: "全部关注 (${creators.size})",
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Icon(
                                imageVector = SmdafIcons.ChevronDown,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = filterMenuExpanded,
                        onDismissRequest = { filterMenuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("全部关注 (${creators.size})") },
                            onClick = {
                                selectedGroupId = null
                                filterMenuExpanded = false
                            },
                        )
                        groups.forEach { group ->
                            DropdownMenuItem(
                                text = { Text("${group.name} (${group.memberMids.size})") },
                                onClick = {
                                    selectedGroupId = group.id
                                    filterMenuExpanded = false
                                },
                            )
                        }
                        HorizontalDivider(thickness = 0.5.dp)
                        DropdownMenuItem(
                            text = { Text("+ 新建 / 管理分类") },
                            onClick = {
                                filterMenuExpanded = false
                                onOpenGroupManager(null)
                            },
                        )
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenGroupManager(null) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = SmdafIcons.Layers,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "分类管理",
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (followActionError != null) {
                MessagePanel(
                    title = "关注操作未完成",
                    detail = followActionError,
                    actionLabel = "关闭",
                    onAction = onClearFollowError,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                )
            }

            SmdafVerticalFeedList(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(top = 4.dp, bottom = bottomPadding + 16.dp),
                loadMoreEnabled = followingHasMore && !loadingMoreFollowing && searchQuery.isBlank(),
                onLoadMore = onLoadMoreFollowing,
                blockHorizontalDragClick = true,
            ) {
                if (filteredCreators.isEmpty()) {
                    item(key = "subs-empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (searchQuery.isNotBlank()) "未找到匹配的 UP 主" else "当前分类暂无 UP 主",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(
                        items = filteredCreators,
                        key = { "sub-creator-${it.mid}" },
                        contentType = { "sub-creator-row" },
                    ) { creator ->
                        val isFollowed = creator.mid !in unfollowedMids
                        val isBusy = creator.mid in followBusyMids
                        val memberGroups = groupsByMid[creator.mid].orEmpty()
                        SubscriptionCreatorRow(
                            creator = creator,
                            memberGroups = memberGroups,
                            isFollowed = isFollowed,
                            isBusy = isBusy,
                            onOpenAuthor = { onOpenAuthor(creator.mid, creator.name, creator.avatarUrl) },
                            onActionPillClick = {
                                if (isFollowed) {
                                    actionTargetCreator = creator
                                } else {
                                    onToggleFollow(creator.mid)
                                }
                            },
                        )
                    }
                }

                if (followingHasMore || loadingMoreFollowing) {
                    item(key = "subs-load-more") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (loadingMoreFollowing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                TextButton(onClick = onLoadMoreFollowing) {
                                    Text("加载更多关注 UP")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val target = actionTargetCreator
    if (target != null) {
        CreatorManageSheet(
            creator = target,
            groups = groups,
            isFollowed = target.mid !in unfollowedMids,
            isBusy = target.mid in followBusyMids,
            onOpenAuthor = {
                actionTargetCreator = null
                onOpenAuthor(target.mid, target.name, target.avatarUrl)
            },
            onToggleGroup = { groupId -> onToggleGroupMember(groupId, target.mid) },
            onCreateGroup = onCreateGroup,
            onToggleFollow = {
                onToggleFollow(target.mid)
                actionTargetCreator = null
            },
            onDismiss = { actionTargetCreator = null },
        )
    }
}
