package com.smdaf.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.feature.home.HomeEntry
import com.smdaf.app.feature.home.HomeViewModel
import com.smdaf.app.feature.search.DiscoverEntry
import com.smdaf.app.feature.search.DiscoverViewModel
import com.smdaf.app.ui.components.FeedChromeState
import com.smdaf.app.ui.components.discoverFeedBackgroundColor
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
    discoverDualColumn: Boolean,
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
    var discoverBottomReselectNonce by rememberSaveable { mutableIntStateOf(0) }
    var lastHandledHomeReselectNonce by remember { mutableIntStateOf(chromeState.homeReselectNonce) }
    val statusTopInset = WindowInsets.statusBars
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Top)
        .asPaddingValues()
        .calculateTopPadding()
    val topContentPadding = statusTopInset + HOME_TOP_BAR_HEIGHT
    // 上下边栏自动收回关闭时始终保持顶栏可见；开启后随滚动显隐，并在关注页手动展开 UP 栏时保持可见。
    val topBarVisible = !chromeState.autoCollapseBars ||
        !chromeState.topBarCollapsed ||
        chromeState.bottomBarVisible ||
        (pagerState.currentPage == FOLLOWING_PAGE && chromeState.followingStripManualExpanded)
    val topBarOffset by animateDpAsState(
        targetValue = if (topBarVisible) 0.dp else -topContentPadding,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "home-top-bar-offset",
    )

    val selectPage: (Int) -> Unit = { page ->
        chromeState.showBottomBar()
        if (pagerState.currentPage != page) {
            chromeState.collapseFollowingStripManual()
            scope.launch { pagerState.animateScrollToPage(page) }
        } else if (page == DISCOVER_PAGE) {
            discoverScrollToTopNonce += 1
        } else if (page == FOLLOWING_PAGE) {
            chromeState.toggleFollowingStripManualExpanded()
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
                    dualColumn = discoverDualColumn,
                    contentPadding = contentPadding,
                    topContentPadding = topContentPadding,
                    chromeState = chromeState,
                    isActive = pagerState.currentPage == DISCOVER_PAGE,
                    scrollToTopNonce = discoverScrollToTopNonce,
                    bottomReselectNonce = discoverBottomReselectNonce,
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
            interactive = topBarVisible,
            onSelectPage = selectPage,
            onOpenSearch = onOpenSearch,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

    LaunchedEffect(pagerState.currentPage) {
        val page = pagerState.currentPage
        chromeState.updateHomePage(page)
        if (page == DISCOVER_PAGE) {
            chromeState.collapseFollowingStripManual()
        }
    }

    LaunchedEffect(chromeState.homeReselectNonce) {
        val current = chromeState.homeReselectNonce
        if (current > lastHandledHomeReselectNonce) {
            lastHandledHomeReselectNonce = current
            if (pagerState.currentPage == DISCOVER_PAGE) {
                discoverBottomReselectNonce += 1
            }
        }
    }
}

@Composable
private fun HomeTopBar(
    selectedPage: Int,
    offsetY: Dp,
    interactive: Boolean,
    onSelectPage: (Int) -> Unit,
    onOpenSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val discoverBg = discoverFeedBackgroundColor()
    val targetBarBg = if (selectedPage == DISCOVER_PAGE) {
        discoverBg.copy(alpha = if (isDark) 0.97f else 0.98f)
    } else {
        MaterialTheme.colorScheme.background.copy(alpha = if (isDark) 0.97f else 0.98f)
    }
    val barBg by animateColorAsState(
        targetValue = targetBarBg,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "home-top-bar-bg",
    )
    val iconTint = if (isDark) Color.White else Color(0xFF0F0F0F)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .offset(y = offsetY)
            .background(barBg)
            .then(
                if (interactive) {
                    Modifier.pointerInput(Unit) { detectTapGestures { } }
                } else {
                    Modifier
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
                .padding(start = 10.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HomeTopTab(
                label = "发现",
                selected = selectedPage == DISCOVER_PAGE,
                isDark = isDark,
                onClick = { onSelectPage(DISCOVER_PAGE) },
            )
            Spacer(Modifier.size(4.dp))
            HomeTopTab(
                label = "关注",
                selected = selectedPage == FOLLOWING_PAGE,
                isDark = isDark,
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
                    tint = iconTint,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun HomeTopTab(
    label: String,
    selected: Boolean,
    isDark: Boolean,
    onClick: () -> Unit,
) {
    val pillShape = RoundedCornerShape(999.dp)
    val selectedProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "home-top-tab-selection",
    )
    val textColor = if (isDark) {
        if (selected) Color.White else Color.White.copy(alpha = 0.90f)
    } else {
        if (selected) Color(0xFF0F0F0F) else Color(0xFF0F0F0F).copy(alpha = 0.86f)
    }
    val pillContainer = if (isDark) {
        Color.White.copy(alpha = 0.11f * selectedProgress)
    } else {
        Color.Black.copy(alpha = 0.07f * selectedProgress)
    }
    val pillBorderBrush = if (isDark) {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.24f * selectedProgress),
                Color.White.copy(alpha = 0.08f * selectedProgress),
                Color.White.copy(alpha = 0.15f * selectedProgress),
            ),
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color.Black.copy(alpha = 0.14f * selectedProgress),
                Color.Black.copy(alpha = 0.06f * selectedProgress),
                Color.Black.copy(alpha = 0.10f * selectedProgress),
            ),
        )
    }
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .height(36.dp)
            .clip(pillShape)
            .background(pillContainer, pillShape)
            .then(
                if (selectedProgress > 0.01f) {
                    Modifier.border(width = 0.8.dp, brush = pillBorderBrush, shape = pillShape)
                } else {
                    Modifier
                },
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            color = textColor,
            style = TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                letterSpacing = 0.sp,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
        )
    }
}
