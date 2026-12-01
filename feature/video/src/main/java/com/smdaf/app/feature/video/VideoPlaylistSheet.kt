package com.smdaf.app.feature.video

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.components.VideoDurationBadge
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafIcons

/**
 * YouTube 风格单态可展开视频合集面板：
 * - 收起态仅展示合集名称，无箭头与多余说明语；
 * - 展开态采用小曲率细边线方框，上部浅色头部 + 下方贴合背景的深色列表，当前播放项与头部同色并标示 ▶。
 */
@Composable
internal fun VideoPlaylistCard(
    playlist: PlaybackPlaylist,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onSelectItem: (PlaylistItem) -> Unit,
    onToggleReverse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ordered = playlist.orderedItems()
    if (ordered.isEmpty()) return

    val colors = MaterialTheme.colorScheme
    val motion = LocalSmdafDesignTokens.current.motion
    val isDark = colors.background.luminance() < 0.5f
    val headerBg = if (isDark) colors.surfaceVariant else colors.surface
    val listBg = colors.background
    val activeRowBg = headerBg
    val borderColor = colors.outline.copy(alpha = if (isDark) 0.95f else 0.85f)
    val panelShape = RoundedCornerShape(6.dp)
    val creatorLabel = playlist.subtitle.ifBlank {
        ordered.getOrNull(playlist.currentIndex)?.creatorName.orEmpty()
    }
    val progressMeta = if (creatorLabel.isNotBlank()) {
        "$creatorLabel - ${playlist.currentIndex + 1} / ${ordered.size}"
    } else {
        "${playlist.currentIndex + 1} / ${ordered.size}"
    }

    Surface(
        color = if (expanded) listBg else headerBg,
        shape = panelShape,
        border = BorderStroke(0.75.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(panelShape)
            .animateContentSize(animationSpec = motion.spatialSpring()),
    ) {
        if (!expanded) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg)
                    .clickable(onClick = onToggleExpanded)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
            ) {
                Text(
                    text = playlist.title,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            val listState = rememberLazyListState()
            LaunchedEffect(playlist.id, playlist.currentIndex, playlist.reverseOrder) {
                if (playlist.currentIndex in ordered.indices) {
                    listState.scrollToItem((playlist.currentIndex - 1).coerceAtLeast(0))
                }
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(headerBg)
                        .clickable(onClick = onToggleExpanded)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = playlist.title,
                        fontSize = 16.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = progressMeta,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                    Row(
                        modifier = Modifier.padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable(onClick = onToggleReverse)
                                .padding(horizontal = 4.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = SmdafIcons.ArrowUpDown,
                                contentDescription = null,
                                tint = colors.onSurface,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = if (playlist.reverseOrder) "倒序" else "正序",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurface,
                            )
                        }
                    }
                }

                HorizontalDivider(
                    thickness = 0.75.dp,
                    color = borderColor.copy(alpha = 0.75f),
                )

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .background(listBg),
                ) {
                    itemsIndexed(
                        items = ordered,
                        key = { idx, item -> "${playlist.id}-$idx-${item.bvid}" },
                    ) { index, item ->
                        val isPlaying = index == playlist.currentIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (isPlaying) activeRowBg else Color.Transparent)
                                .clickable { onSelectItem(item) }
                                .padding(start = 4.dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.width(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isPlaying) {
                                    Icon(
                                        imageVector = SmdafIcons.Play,
                                        contentDescription = null,
                                        tint = colors.onSurface,
                                        modifier = Modifier.size(14.dp),
                                    )
                                } else {
                                    Text(
                                        text = "${index + 1}",
                                        fontSize = 12.sp,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(Modifier.width(4.dp))
                            Box(
                                modifier = Modifier
                                    .width(100.dp)
                                    .aspectRatio(16f / 9f)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(colors.surfaceVariant),
                            ) {
                                SizedAsyncImage(
                                    url = item.coverUrl,
                                    widthDp = 100.dp,
                                    heightDp = 56.dp,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                VideoDurationBadge(
                                    text = item.durationText,
                                    compact = true,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(3.dp),
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    fontSize = 13.5.sp,
                                    lineHeight = 18.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (item.creatorName.isNotBlank()) {
                                    Text(
                                        text = item.creatorName,
                                        fontSize = 11.5.sp,
                                        lineHeight = 15.sp,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
