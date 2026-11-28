package com.smdaf.app.ui.components

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.smdafTranslucentBar

/**
 * 极简微透模糊底栏（对照 YouTube 参考图）：
 * - 去除文字说明、紧凑收窄至 `44.dp` 高，深色模式下基本纯黑并隐约透出背后视频模糊色彩；
 * - 单击零延迟切签；在关注页双击底栏（或连点关注图标）立即触发当前选项回顶刷新。
 */
@Composable
fun RootBottomBar(
    selected: AppRoute,
    onSelectFollowing: () -> Unit,
    onSelectSearch: () -> Unit,
    onSelectLibrary: () -> Unit,
    onDoubleTapFollowing: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val doubleTapTracker = remember { DoubleTapTracker() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .smdafTranslucentBar()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                if (selected == AppRoute.Following &&
                    doubleTapTracker.registerTap("bottom-bar-blank", SystemClock.uptimeMillis())
                ) {
                    onDoubleTapFollowing()
                }
            }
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
                icon = SmdafIcons.Home,
                contentDescription = "关注",
                onClick = {
                    val isDoubleTap = doubleTapTracker.registerTap(
                        key = "tab-following",
                        nowMillis = SystemClock.uptimeMillis(),
                    )
                    if (selected != AppRoute.Following) {
                        onSelectFollowing()
                    }
                    if (isDoubleTap) {
                        onDoubleTapFollowing()
                    }
                },
            )
            CompactBottomNavItem(
                selected = selected == AppRoute.Search,
                icon = SmdafIcons.Discover,
                contentDescription = "发现",
                onClick = {
                    doubleTapTracker.registerTap("tab-search", SystemClock.uptimeMillis())
                    onSelectSearch()
                },
            )
            CompactBottomNavItem(
                selected = selected == AppRoute.Library,
                icon = SmdafIcons.Profile,
                contentDescription = "我的",
                onClick = {
                    doubleTapTracker.registerTap("tab-library", SystemClock.uptimeMillis())
                    onSelectLibrary()
                },
            )
        }
    }
}

@Composable
private fun RowScope.CompactBottomNavItem(
    selected: Boolean,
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
