package com.smdaf.app.feature.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.SearchCreator
import com.smdaf.app.domain.SearchUserSort
import com.smdaf.app.domain.SearchVideoSort
import com.smdaf.app.ui.components.BiliSearchCreatorCard
import com.smdaf.app.ui.components.BiliSearchCreatorCardSkeleton
import com.smdaf.app.ui.components.BiliSearchSkeletons
import com.smdaf.app.ui.components.BiliSearchVideoCard
import com.smdaf.app.ui.components.BiliSearchVideoCardSkeleton
import com.smdaf.app.ui.components.CompactTabRow
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.LocalIsTopRoute
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SlideTabPager
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.components.lighterVideoCardContainerColor
import com.smdaf.app.ui.components.rememberFeedListState
import com.smdaf.app.ui.components.switchToPage
import com.smdaf.app.ui.designsystem.SmdafIcons
import kotlinx.coroutines.launch

@Composable
internal fun SearchResultsScreen(
    viewModel: SearchResultsViewModel,
    query: String,
    onBack: () -> Unit,
    onUpdateQueryRoute: (String) -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onLogin: () -> Unit,
) {
    val routeQuery = query.trim()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val following by viewModel.followStates.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val tabs = SearchResultTab.entries
    val pagerState = rememberPagerState(initialPage = state.selectedTab.ordinal) { tabs.size }
    val allListState = key(routeQuery) { rememberFeedListState() }
    val usersListState = key(routeQuery) { rememberFeedListState() }
    val contentPadding = PaddingValues(
        top = 4.dp,
        bottom = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
            .asPaddingValues().calculateBottomPadding() + 76.dp,
    )
    val canvasColor = lighterVideoCardContainerColor()

    LaunchedEffect(viewModel, pagerState) {
        viewModel.selectTab(tabs[pagerState.settledPage])
    }
    LaunchedEffect(viewModel, routeQuery) {
        viewModel.showResults(routeQuery)
    }

    val dismissKeyboard = {
        focusManager.clearFocus()
        keyboardController?.hide()
        Unit
    }
    val draft = if (state.submittedQuery != routeQuery && state.query.isBlank()) routeQuery else state.query
    val submit = {
        val keyword = draft.trim()
        if (keyword.isNotEmpty()) {
            dismissKeyboard()
            val bvid = videoBvid(keyword)
            val mid = authorMid(keyword)
            when {
                bvid != null -> {
                    viewModel.recordDirectSearch(keyword)
                    onOpenVideo(bvid, "")
                }
                mid != null -> {
                    viewModel.recordDirectSearch(keyword)
                    onOpenAuthor(mid, "", "")
                }
                keyword == state.submittedQuery -> viewModel.refresh(state.selectedTab)
                else -> onUpdateQueryRoute(keyword)
            }
        }
    }
    val creatorCard: @Composable (SearchCreator) -> Unit = { creator ->
        BiliSearchCreatorCard(
            creator = creator,
            query = state.submittedQuery,
            isFollowing = following[creator.mid] == true,
            isFollowLoading = creator.mid in state.followLoadingMids,
            onClick = { onOpenAuthor(creator.mid, creator.name, creator.avatarUrl) },
            onFollowClick = { viewModel.toggleFollowing(creator.mid) },
        )
    }

    Surface(Modifier.fillMaxSize(), color = canvasColor) {
        Column(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            ),
        ) {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(
                        onClick = {
                            dismissKeyboard()
                            onBack()
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = SmdafIcons.Back,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    CompactSearchBar(
                        value = draft,
                        onValueChange = viewModel::onQueryChange,
                        placeholder = "搜索视频、UP 主或 BV、AV 号",
                        onClear = { viewModel.onQueryChange("") },
                        onSubmit = submit,
                        modifier = Modifier.weight(1f),
                    )
                    SearchSubmitButton(enabled = draft.isNotBlank(), onClick = submit)
                }
            }
            CompactTabRow(
                titles = tabs.map(SearchResultTab::label),
                selectedIndex = state.selectedTab.ordinal,
                onSelect = { viewModel.selectTab(tabs[it]) },
                pagerState = pagerState,
            )
            if (state.followRequiresLogin) {
                MessagePanel(
                    title = "登录后即可关注 UP 主",
                    detail = "登录哔哩哔哩账号后可更新关注状态。",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    actionLabel = "去登录",
                    onAction = {
                        viewModel.dismissFollowMessage()
                        onLogin()
                    },
                )
            } else if (state.followError != null) {
                MessagePanel(
                    title = "更新关注失败",
                    detail = state.followError.orEmpty(),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    actionLabel = "关闭",
                    onAction = viewModel::dismissFollowMessage,
                )
            }
            BiliSearchSkeletons {
                SlideTabPager(
                    pagerState = pagerState,
                    onPageSettled = { viewModel.selectTab(tabs[it]) },
                    modifier = Modifier.weight(1f),
                    beyondViewportPageCount = 0,
                ) { index ->
                    val tab = tabs[index]
                    val active = pagerState.settledPage == index && state.selectedTab == tab
                    Column(Modifier.fillMaxSize()) {
                        when (tab) {
                            SearchResultTab.ALL -> {
                                val all = state.allTab
                                val creators = all.inlineCreators.take(2)
                                SearchSortBar(SearchVideoSort.entries, all.sort, SearchVideoSort::label) { sort ->
                                    if (sort != all.sort) {
                                        allListState.requestScrollToItem(0)
                                        viewModel.selectVideoSort(sort)
                                    }
                                }
                                SearchResultsFeed(
                                    page = all.page,
                                    listState = allListState,
                                    contentPadding = contentPadding,
                                    skeleton = all.page.showSkeleton(state.submittedQuery, routeQuery),
                                    empty = all.videos.isEmpty() && creators.isEmpty(),
                                    active = active,
                                    onRefresh = { viewModel.refresh(tab) },
                                    onRetry = { viewModel.retry(tab, routeQuery) },
                                    onLoadMore = viewModel::loadMoreAll,
                                    skeletonCard = { BiliSearchVideoCardSkeleton() },
                                ) {
                                    items(creators, key = { "creator-${it.mid}" }, contentType = { "creator" }) {
                                        creatorCard(it)
                                    }
                                    if (creators.isNotEmpty() && all.totalUserCount > creators.size) {
                                        item(key = "more-users") {
                                            SearchListAction("查看全部相关用户", showChevron = true) {
                                                viewModel.selectTab(SearchResultTab.USERS)
                                                scope.launch { pagerState.switchToPage(SearchResultTab.USERS.ordinal) }
                                            }
                                        }
                                    }
                                    if (creators.isNotEmpty() && all.videos.isNotEmpty()) {
                                        item(key = "creators-videos-divider", contentType = "divider") {
                                            HorizontalDivider(
                                                thickness = 0.5.dp,
                                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                    items(all.videos, key = { "video-${it.bvid}" }, contentType = { "video" }) { video ->
                                        BiliSearchVideoCard(
                                            video = video,
                                            query = state.submittedQuery,
                                            transitionScene = "search-results",
                                            onClick = { onOpenVideo(video.bvid, video.coverUrl) },
                                            onCreatorClick = if (video.creatorId > 0L) {
                                                { onOpenAuthor(video.creatorId, video.creatorName, video.creatorAvatar) }
                                            } else {
                                                null
                                            },
                                        )
                                    }
                                }
                            }
                            SearchResultTab.USERS -> {
                                val users = state.usersTab
                                SearchSortBar(SearchUserSort.entries, users.sort, SearchUserSort::label) { sort ->
                                    if (sort != users.sort) {
                                        usersListState.requestScrollToItem(0)
                                        viewModel.selectUserSort(sort)
                                    }
                                }
                                SearchResultsFeed(
                                    page = users.page,
                                    listState = usersListState,
                                    contentPadding = contentPadding,
                                    skeleton = users.page.showSkeleton(state.submittedQuery, routeQuery),
                                    empty = users.creators.isEmpty(),
                                    active = active,
                                    onRefresh = { viewModel.refresh(tab) },
                                    onRetry = { viewModel.retry(tab, routeQuery) },
                                    onLoadMore = viewModel::loadMoreUsers,
                                    skeletonCard = { BiliSearchCreatorCardSkeleton() },
                                ) {
                                    items(users.creators, key = { "creator-${it.mid}" }, contentType = { "creator" }) {
                                        creatorCard(it)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun <Sort> SearchSortBar(
    options: List<Sort>,
    selectedSort: Sort,
    label: (Sort) -> String,
    onSelect: (Sort) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { sort ->
            val isSelected = sort == selectedSort
            // 二级排序保持中性色调：选中为浅灰底 + 主字色加粗，粉色仅留给一级 Tab 指示条与关键词高亮。
            Surface(
                onClick = { onSelect(sort) },
                shape = CircleShape,
                color = if (isSelected) colors.surfaceVariant else Color.Transparent,
                contentColor = if (isSelected) colors.onSurface else colors.onSurfaceVariant,
                modifier = Modifier.semantics { selected = isSelected },
            ) {
                Text(
                    text = label(sort),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun SearchResultsFeed(
    page: SearchPageState,
    listState: LazyListState,
    contentPadding: PaddingValues,
    skeleton: Boolean,
    empty: Boolean,
    active: Boolean,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    skeletonCard: @Composable () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    if (skeleton) {
        Column(Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding())) {
            repeat(10) { skeletonCard() }
        }
        return
    }
    SmdafVerticalFeedList(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        isRefreshing = page.refreshing,
        onRefresh = onRefresh,
        loadMoreEnabled = active && LocalIsTopRoute.current && page.hasMore && !page.loadingMore &&
            !page.refreshing && page.error == null && page.appendError == null,
        loadMoreMinVisibleIndex = 4,
        onLoadMore = onLoadMore,
    ) {
        if (page.error != null) {
            item(key = "search-error") {
                MessagePanel(
                    title = "搜索没有完成",
                    detail = page.error,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    actionLabel = "再试一次",
                    onAction = onRetry,
                )
            }
        } else if (empty && page.hasLoaded && !page.refreshing && !page.hasMore) {
            item(key = "empty") { EmptyCanvas(title = "没有找到相关内容") }
        }
        content()
        when {
            page.loadingMore -> item(key = "loading-more") {
                Box(Modifier.fillMaxWidth().padding(14.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            page.appendError != null -> item(key = "append-retry") {
                SearchListAction("加载更多失败 · 点击重试", onClick = onLoadMore)
            }
            page.hasMore && empty && page.error == null -> item(key = "load-more") {
                SearchListAction("加载更多", onClick = onLoadMore)
            }
            page.hasLoaded && !page.hasMore && !empty -> item(key = "end") {
                Box(Modifier.fillMaxWidth().padding(14.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = "没有更多内容了",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchListAction(label: String, showChevron: Boolean = false, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = color)
        if (showChevron) {
            Icon(
                imageVector = SmdafIcons.ChevronRight,
                contentDescription = null,
                tint = color,
                modifier = Modifier.padding(start = 2.dp).size(14.dp),
            )
        }
    }
}
