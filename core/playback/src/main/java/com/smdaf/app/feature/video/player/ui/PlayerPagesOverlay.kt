package com.smdaf.app.feature.video.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.VideoPage
import com.smdaf.app.ui.components.SmdafBottomSheet

private val PagesDarkText = Color(0xFFF1F1F1)
private val PagesDarkMuted = Color(0xFFAAAAAA)
private val PagesDarkActiveRow = Color(0xFF2B2B2B)
private val PagesDarkDivider = Color(0xFF383838)

/** 横屏全屏态右侧多 P 选集侧边栏（内核无关）。 */
@Composable
fun BoxScope.PlayerPagesSidebar(
    visible: Boolean,
    pages: List<VideoPage>,
    currentCid: Long,
    onSelectPage: (VideoPage) -> Unit,
    onDismiss: () -> Unit,
) {
    PlayerOverlaySidebar(
        visible = visible && pages.size > 1,
        onDismiss = onDismiss,
        widthFraction = 0.40f,
        scrollable = false,
    ) {
        PlayerPagesListContent(
            pages = pages,
            currentCid = currentCid,
            darkSurface = true,
            onSelectPage = { page ->
                onDismiss()
                onSelectPage(page)
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = true),
        )
    }
}

/** 竖屏全屏或详情页「全部选集」底部弹层。 */
@Composable
fun PlayerPagesSheet(
    pages: List<VideoPage>,
    currentCid: Long,
    darkSurface: Boolean,
    anchorTopPx: Int? = null,
    heightFraction: Float? = null,
    onSelectPage: (VideoPage) -> Unit,
    onDismiss: () -> Unit,
) {
    if (pages.size <= 1) return
    SmdafBottomSheet(
        onDismissRequest = onDismiss,
        anchorTopPx = anchorTopPx,
        heightFraction = heightFraction,
        floating = true,
        darkSurface = darkSurface,
        scrollable = false,
    ) {
        PlayerPagesListContent(
            pages = pages,
            currentCid = currentCid,
            darkSurface = darkSurface,
            onSelectPage = { page ->
                onDismiss()
                onSelectPage(page)
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = true),
        )
    }
}

@Composable
private fun PlayerPagesListContent(
    pages: List<VideoPage>,
    currentCid: Long,
    darkSurface: Boolean,
    onSelectPage: (VideoPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val primaryText = if (darkSurface) PagesDarkText else colors.onSurface
    val mutedText = if (darkSurface) PagesDarkMuted else colors.onSurfaceVariant
    val activeBg = if (darkSurface) PagesDarkActiveRow else colors.surfaceVariant.copy(alpha = 0.72f)
    val dividerColor = if (darkSurface) PagesDarkDivider else colors.outline.copy(alpha = 0.45f)
    val activeIndex = pages.indexOfFirst { it.cid == currentCid }.coerceAtLeast(0)
    val listState = rememberLazyListState()

    LaunchedEffect(activeIndex, pages.size) {
        if (activeIndex in pages.indices) {
            listState.scrollToItem((activeIndex - 1).coerceAtLeast(0))
        }
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "分集选集",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = primaryText,
            )
            val activePageNum = pages.getOrNull(activeIndex)?.page ?: (activeIndex + 1)
            Text(
                text = "P$activePageNum / ${pages.size}",
                fontSize = 12.5.sp,
                color = mutedText,
            )
        }
        HorizontalDivider(thickness = 0.75.dp, color = dividerColor)
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp),
        ) {
            itemsIndexed(
                items = pages,
                key = { _, page -> page.cid },
            ) { _, page ->
                val selected = page.cid == currentCid
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) activeBg else Color.Transparent)
                        .clickable { onSelectPage(page) }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "P${page.page}",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) colors.primary else mutedText,
                        maxLines = 1,
                    )
                    Text(
                        text = page.part,
                        fontSize = 13.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) colors.primary else primaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (page.durationSeconds > 0L) {
                        Text(
                            text = playerTime(page.durationSeconds * 1_000L),
                            fontSize = 12.sp,
                            color = mutedText,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
