package com.smdaf.app.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.feature.home.HomeEntry
import com.smdaf.app.feature.home.HomeViewModel
import com.smdaf.app.feature.search.DiscoverEntry
import com.smdaf.app.feature.search.DiscoverViewModel
import com.smdaf.app.ui.components.FeedChromeState
import com.smdaf.app.ui.designsystem.SmdafIcons
import kotlinx.coroutines.launch

private const val DISCOVER_PAGE = 0
private const val FOLLOWING_PAGE = 1
private val HOME_TOP_BAR_HEIGHT = 52.dp

/**
 * 顶栏内容高度固定为 [HOME_TOP_BAR_HEIGHT]；上方只插入
 * `statusBars ∪ displayCutout` 的顶部安全区，因此刘海、挖孔、灵动岛和平板状态栏
 * 都通过系统 WindowInsets 对齐到摄像头/挖孔下方，不依赖硬编码状态栏高度。
 */

/**
 * 首页组装层：顶栏药丸切页 + 发现/关注两个独立子页。
 *
 * 关注页内部保持原样，只通过外层追加顶栏高度；发现页复用同一公共顶栏与搜索入口。
 */
@Composable
fun HomeRootScreen(
    homeViewModel: HomeViewModel,
    discoverViewModel: DiscoverViewModel,
    contentPadding: PaddingValues,
    chromeState: FeedChromeState,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onLogin: () -> Unit,
    onOpenAllSubscriptions: () -> Unit,
    onOpenSearch: () -> Unit,
) {
    val pagerState = rememberPagerState(
        initialPage = chromeState.homePage.coerceIn(DISCOVER_PAGE, FOLLOWING_PAGE),
    ) { 2 }
    val scope = rememberCoroutineScope()
    var discoverScrollToTopNonce by rememberSaveable { mutableIntStateOf(0) }
    val statusTopInset = WindowInsets.statusBars
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Top)
        .asPaddingValues()
        .calculateTopPadding()
    val topContentPadding = statusTopInset + HOME_TOP_BAR_HEIGHT
    // 关注页顶栏常驻在 52dp 原高度；发现页沿用滚动隐藏，避免关注页回滑时顶栏与头像栏叠加过高。
    val topBarVisible = pagerState.currentPage == FOLLOWING_PAGE ||
        !chromeState.topBarCollapsed ||
        chromeState.bottomBarVisible
    val topBarOffset by animateDpAsState(
        targetValue = if (topBarVisible) 0.dp else -topContentPadding,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "home-top-bar-offset",
    )

    val selectPage: (Int) -> Unit = { page ->
        if (pagerState.currentPage != page) {
            chromeState.updateTopBarCollapsed(false)
            chromeState.showBottomBar()
            scope.launch { pagerState.animateScrollToPage(page) }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            beyondViewportPageCount = 1,
        ) { page ->
            when (page) {
                DISCOVER_PAGE -> DiscoverEntry(
                    viewModel = discoverViewModel,
                    contentPadding = contentPadding,
                    topContentPadding = topContentPadding,
                    chromeState = chromeState,
                    isActive = pagerState.currentPage == DISCOVER_PAGE,
                    scrollToTopNonce = discoverScrollToTopNonce,
                    onOpenVideo = onOpenVideo,
                    onOpenAuthor = onOpenAuthor,
                )
                else -> HomeEntry(
                    viewModel = homeViewModel,
                    contentPadding = contentPadding,
                    chromeState = chromeState,
                    topChromeHeight = HOME_TOP_BAR_HEIGHT,
                    isActive = pagerState.currentPage == FOLLOWING_PAGE,
                    horizontalPagerEnabled = true,
                    compactStripRevealEnabled = false,
                    onOpenVideo = onOpenVideo,
                    onOpenAuthor = onOpenAuthor,
                    onLogin = onLogin,
                    onOpenAllSubscriptions = onOpenAllSubscriptions,
                )
            }
        }

        HomeTopBar(
            selectedPage = pagerState.currentPage,
            offsetY = topBarOffset,
            onSelectPage = selectPage,
            onOpenSearch = onOpenSearch,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

    LaunchedEffect(pagerState.currentPage) {
        val page = pagerState.currentPage
        chromeState.updateHomePage(page)
        if (page == DISCOVER_PAGE) {
            chromeState.updateTopBarCollapsed(false)
        }
    }

    LaunchedEffect(chromeState.homeReselectNonce) {
        if (chromeState.homeReselectNonce > 0 && pagerState.currentPage == DISCOVER_PAGE) {
            discoverScrollToTopNonce += 1
        }
    }
}

@Composable
private fun HomeTopBar(
    selectedPage: Int,
    offsetY: Dp,
    onSelectPage: (Int) -> Unit,
    onOpenSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dim = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Column(
        modifier = modifier
            .fillMaxWidth()
            .offset(y = offsetY)
            .background(
                if (dim) {
                    MaterialTheme.colorScheme.background.copy(alpha = 0.97f)
                } else {
                    MaterialTheme.colorScheme.background.copy(alpha = 0.98f)
                },
            ),
    ) {
        Spacer(
            Modifier.windowInsetsTopHeight(
                WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top),
            ),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(HOME_TOP_BAR_HEIGHT)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HomePill(
                label = "发现",
                selected = selectedPage == DISCOVER_PAGE,
                onClick = { onSelectPage(DISCOVER_PAGE) },
            )
            Spacer(Modifier.size(6.dp))
            HomePill(
                label = "关注",
                selected = selectedPage == FOLLOWING_PAGE,
                onClick = { onSelectPage(FOLLOWING_PAGE) },
            )
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = onOpenSearch,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = SmdafIcons.Search,
                    contentDescription = "搜索",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
    }
}

@Composable
private fun HomePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val container = if (selected) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
    }
    val content = if (selected) {
        MaterialTheme.colorScheme.surface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .height(31.dp)
            .background(container, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            color = content,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}
