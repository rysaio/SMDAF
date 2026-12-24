package com.smdaf.app.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.luminance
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
import com.smdaf.app.ui.theme.clampedControlSp
import com.smdaf.app.ui.components.rememberFeedListState
import com.smdaf.app.ui.components.switchToPage
import com.smdaf.app.ui.designsystem.SmdafIcons
import kotlinx.coroutines.launch

private const val SearchSkeletonCount = 10
private val SearchGroupInset = 6.dp
private val SearchGroupCornerRadius = 10.dp
private val SearchGroupGap = 5.dp
private val SearchLightBackground = Color(0xFFF2F2F4)
private val SearchLightCardSurface = Color(0xFFFFFFFF)
private val SearchDarkBackground = Color(0xFF101010)
private val SearchDarkCardSurface = Color(0xFF17181A)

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
    val colors = MaterialTheme.colorScheme
    val darkTheme = colors.background.luminance() < 0.5f
    val canvasColor = lighterVideoCardContainerColor()
    val allBackground = if (darkTheme) SearchDarkBackground else SearchLightBackground
    val allCardColor = if (darkTheme) SearchDarkCardSurface else SearchLightCardSurface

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
                    viewModel.recordDirectSearch(directSearchHistoryToken(keyword, bvid))
                    onOpenVideo(bvid, "")
                }
                mid != null -> {
                    viewModel.recordDirectSearch(directSearchHistoryToken(keyword, "uid:$mid"))
                    onOpenAuthor(mid, "", "")
                }
                keyword == state.submittedQuery -> viewModel.refresh(state.selectedTab)
                else -> onUpdateQueryRoute(keyword)
            }
        }
    }
    val creatorCard: @Composable (SearchCreator, Boolean) -> Unit = { creator, inlineResult ->
        BiliSearchCreatorCard(
            creator = creator,
            query = state.submittedQuery,
            isFollowing = following[creator.mid] == true,
            isFollowLoading = creator.mid in state.followLoadingMids,
            onClick = { onOpenAuthor(creator.mid, creator.name, creator.avatarUrl) },
            onFollowClick = { viewModel.toggleFollowing(creator.mid) },
            inlineResult = inlineResult,
        )
    }

    Surface(Modifier.fillMaxSize(), color = colors.surface) {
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
                    val tabBackground = if (tab == SearchResultTab.ALL) allBackground else canvasColor
                    Column(Modifier.fillMaxSize().background(tabBackground)) {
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
                                    skeletonCard = { skeletonIndex ->
                                        SearchResultGroup(
                                            color = allCardColor,
                                            first = skeletonIndex == 0,
                                            last = skeletonIndex == SearchSkeletonCount - 1,
                                        ) {
                                            BiliSearchVideoCardSkeleton()
                                        }
                                    },
                                ) {
                                    if (creators.isNotEmpty()) {
                                        item(key = "inline-creators", contentType = "creator-group") {
                                            val bottomGap = if (all.videos.isNotEmpty()) SearchGroupGap else 0.dp
                                            SearchResultGroup(color = allCardColor, modifier = Modifier.padding(bottom = bottomGap)) {
                                                creators.forEachIndexed { creatorIndex, creator ->
                                                    if (creatorIndex > 0) SearchResultDivider()
                                                    key(creator.mid) { creatorCard(creator, true) }
                                                }
                                                if (all.totalUserCount > creators.size) {
                                                    SearchResultDivider()
                                                    SearchListAction("查看全部相关用户", showChevron = true) {
                                                        viewModel.selectTab(SearchResultTab.USERS)
                                                        scope.launch { pagerState.switchToPage(SearchResultTab.USERS.ordinal) }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    itemsIndexed(
                                        items = all.videos,
                                        key = { _, video -> "video-${video.bvid}" },
                                        contentType = { _, _ -> "video" },
                                    ) { videoIndex, video ->
                                        SearchResultGroup(
                                            color = allCardColor,
                                            first = videoIndex == 0,
                                            last = videoIndex == all.videos.lastIndex,
                                        ) {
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
                                        creatorCard(it, false)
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
private fun SearchResultGroup(
    color: Color,
    modifier: Modifier = Modifier,
    first: Boolean = true,
    last: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val topRadius = if (first) SearchGroupCornerRadius else 0.dp
    val bottomRadius = if (last) SearchGroupCornerRadius else 0.dp
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = SearchGroupInset),
        shape = RoundedCornerShape(topRadius, topRadius, bottomRadius, bottomRadius),
        color = color,
    ) {
        Column {
            if (!first) SearchResultDivider()
            content()
        }
    }
}

@Composable
private fun SearchResultDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 8.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outline,
    )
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
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = clampedControlSp(12f),
                        lineHeight = clampedControlSp(15f),
                    ),
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false,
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
    skeletonCard: @Composable (Int) -> Unit,
    content: LazyListScope.() -> Unit,
) {
    if (skeleton) {
        Column(Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding())) {
            repeat(SearchSkeletonCount) { skeletonCard(it) }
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
