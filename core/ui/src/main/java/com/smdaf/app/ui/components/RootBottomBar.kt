package com.smdaf.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import com.smdaf.app.navigation.AppNavigator
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.navigation.tab
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.smdafTranslucentBar
import com.smdaf.app.ui.theme.LocalAppBrightness
import com.smdaf.app.ui.theme.brightnessDimOverlay
import com.smdaf.app.ui.theme.computeAppDimOverlayAlpha

/**
 * 极简微透模糊底栏（对照 YouTube 参考图）：
 * - 去除文字说明、紧凑收窄至 `44.dp` 高，深色模式下基本纯黑并隐约透出背后视频模糊色彩；
 * - 单击切页，关注页重选主页键回顶。
 */
@Composable
fun RootBottomBar(
    selected: AppRoute,
    onSelectFollowing: () -> Unit,
    onSelectLibrary: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val dimAlpha = computeAppDimOverlayAlpha(LocalAppBrightness.current)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .brightnessDimOverlay(dimAlpha)
            .smdafTranslucentBar()
            .then(
                if (enabled) {
                    Modifier.pointerInput(Unit) { detectTapGestures { } }
                } else {
                    Modifier
                },
            )
            .windowInsetsPadding(
                WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            ),
    ) {
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(ROOT_BOTTOM_BAR_HEIGHT),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompactBottomNavItem(
                selected = selected == AppRoute.Following,
                enabled = enabled,
                icon = SmdafIcons.Home,
                contentDescription = "关注",
                onClick = onSelectFollowing,
            )
            CompactBottomNavItem(
                selected = selected == AppRoute.Library,
                enabled = enabled,
                icon = SmdafIcons.Profile,
                contentDescription = "我的",
                onClick = onSelectLibrary,
            )
        }
    }
}

@Composable
private fun RowScope.CompactBottomNavItem(
    selected: Boolean,
    enabled: Boolean,
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val tint = if (selected) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
    }
    Box(
        modifier = Modifier
            .weight(1f)
            .height(ROOT_BOTTOM_BAR_HEIGHT)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (selected) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
                    else Color.Transparent,
                )
                .padding(horizontal = 16.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
fun BoxScope.RootTabsBar(
    current: AppRoute,
    selected: AppRoute,
    chromeState: FeedChromeState,
    navigator: AppNavigator,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(current) {
        if (current.tab == null) return@LaunchedEffect
        if (current != AppRoute.Search) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
        if (current != AppRoute.Following) {
            chromeState.showBottomBar()
        }
    }

    val selectRootTab: (AppRoute) -> Unit = { target ->
        chromeState.showBottomBar()
        navigator.selectRoot(target)
    }

    val navBottomInset = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
        .asPaddingValues()
        .calculateBottomPadding()
    val bottomBarShown = current.tab != null && chromeState.bottomBarVisible
    val returnRevealNonce = chromeState.bottomBarReturnRevealNonce
    val density = LocalDensity.current
    val fallbackBarHeightPx = with(density) { (ROOT_BOTTOM_BAR_HEIGHT + navBottomInset).toPx() }
    var measuredBarHeightPx by remember { mutableIntStateOf(0) }
    val bottomBarOffsetFraction = remember { Animatable(if (bottomBarShown) 0f else 1f) }
    var lastHandledReturnRevealNonce by remember { mutableIntStateOf(returnRevealNonce) }

    LaunchedEffect(bottomBarShown, returnRevealNonce) {
        val isReturnReveal = returnRevealNonce > lastHandledReturnRevealNonce
        if (isReturnReveal) {
            lastHandledReturnRevealNonce = returnRevealNonce
        }
        if (bottomBarShown) {
            if (isReturnReveal) {
                bottomBarOffsetFraction.snapTo(1f)
            }
            bottomBarOffsetFraction.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = if (isReturnReveal) 200 else 180,
                    easing = LinearEasing,
                ),
            )
        } else {
            bottomBarOffsetFraction.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
            )
        }
    }

    val barOnscreen by remember { derivedStateOf { bottomBarOffsetFraction.value < 0.99f } }
    // 位于根 Tab 页期间保持底栏与 Haze 节点常驻，仅滑出屏外并禁用点击，消除藏起后再呼出的重建闪烁
    val keepMounted = current.tab != null || bottomBarShown || barOnscreen
    if (keepMounted) {
        val barHeightPx = if (measuredBarHeightPx > 0) measuredBarHeightPx.toFloat() else fallbackBarHeightPx
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onSizeChanged { measuredBarHeightPx = it.height }
                .graphicsLayer {
                    translationY = barHeightPx * bottomBarOffsetFraction.value
                },
        ) {
            RootBottomBar(
                selected = selected.tab ?: selected,
                enabled = bottomBarShown,
                onSelectFollowing = {
                    when {
                        selected == AppRoute.Following -> chromeState.requestHomeReselect()
                        selected == AppRoute.AllSubscriptions -> navigator.back()
                        else -> selectRootTab(AppRoute.Following)
                    }
                },
                onSelectLibrary = { selectRootTab(AppRoute.Library) },
            )
        }
    }
}
