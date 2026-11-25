package com.smdaf.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.smdaf.app.domain.SearchCreator
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.domain.SubscriptionVideo
import com.smdaf.app.ui.biliThumbnailUrl
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * 显式传入像素尺寸与 B 站 WebP 缩略图后缀的图片组件：
 * 使用同步尺寸解析，使列表复用时能在首帧直接命中内存缓存，避免等待测量的灰底闪烁。
 */
@Composable
fun SizedAsyncImage(
    url: String,
    widthDp: Dp,
    heightDp: Dp,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
) {
    if (url.isBlank()) {
        Box(modifier = modifier)
        return
    }
    val context = LocalContext.current
    val density = LocalDensity.current
    val widthPx = with(density) { widthDp.toPx() }.roundToInt().coerceAtLeast(1)
    val heightPx = with(density) { heightDp.toPx() }.roundToInt().coerceAtLeast(1)
    val thumbUrl = remember(url, widthPx, heightPx) {
        biliThumbnailUrl(url, widthPx, heightPx)
    }
    val request = remember(thumbUrl, widthPx, heightPx, context) {
        ImageRequest.Builder(context)
            .data(thumbUrl)
            .size(widthPx, heightPx)
            .memoryCacheKey(thumbUrl)
            .diskCacheKey(thumbUrl)
            .crossfade(false)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = contentScale,
    )
}

@Composable
fun AuthorAvatar(
    avatarUrl: String,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    if (avatarUrl.isBlank()) {
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size * 0.56f),
            )
        }
    } else {
        SizedAsyncImage(
            url = avatarUrl,
            widthDp = size,
            heightDp = size,
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
    }
}

@Composable
fun VideoDurationBadge(
    text: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    if (text.isBlank()) return
    Text(
        text = text,
        modifier = modifier
            .clip(RoundedCornerShape(if (compact) 4.dp else 5.dp))
            .background(Color.Black.copy(alpha = 0.68f))
            .padding(
                horizontal = if (compact) 4.dp else 6.dp,
                vertical = if (compact) 1.5.dp else 2.5.dp,
            ),
        color = Color.White,
        fontSize = if (compact) 10.sp else 11.sp,
        lineHeight = if (compact) 12.sp else 13.sp,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
fun SubscribeVideoCard(
    video: SubscriptionVideo,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
    ) {
        Box {
            AsyncImage(
                model = video.coverUrl,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentScale = ContentScale.Crop,
            )
            VideoDurationBadge(
                text = video.durationText,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = video.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(7.dp))
        Text(
            text = "${video.creatorName} · ${relativePublishedTime(video.publishedAtEpochSeconds)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun SearchVideoRow(
    video: SearchVideo,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onCreatorClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box {
            SizedAsyncImage(
                url = video.coverUrl,
                widthDp = 144.dp,
                heightDp = 81.dp,
                modifier = Modifier
                    .width(144.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
            VideoDurationBadge(
                text = video.durationText,
                compact = true,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp),
            )
        }
        Spacer(Modifier.width(11.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 81.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = video.title,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Column(modifier = Modifier.padding(top = 4.dp)) {
                if (onCreatorClick != null && video.creatorName.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .clickable(onClick = onCreatorClick)
                            .padding(vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = video.creatorName,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "进入作者主页",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                } else if (video.creatorName.isNotBlank()) {
                    Text(
                        text = video.creatorName,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val meta = buildString {
                    if (video.viewCount > 0) append("${formatViewCount(video.viewCount)} 播放")
                    if (video.publishedAtEpochSeconds > 0) {
                        if (isNotEmpty()) append(" · ")
                        append(relativePublishedTime(video.publishedAtEpochSeconds))
                    }
                }
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun SearchCreatorRow(
    creator: SearchCreator,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AuthorAvatar(avatarUrl = creator.avatarUrl, size = 46.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = creator.name,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val stats = "${formatViewCount(creator.followerCount)} 粉丝 · ${creator.videoCount} 投稿"
            Text(
                text = stats,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            if (creator.sign.isNotBlank()) {
                Text(
                    text = creator.sign,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun MessagePanel(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.09f),
        shape = RoundedCornerShape(14.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            if (actionLabel != null && onAction != null) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onAction)
                        .padding(8.dp),
                )
            }
        }
    }
}

@Composable
fun EmptyCanvas(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = title,
            fontSize = 18.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (detail != null) {
            Text(
                text = detail,
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(18.dp))
            Surface(
                color = MaterialTheme.colorScheme.primary,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.clickable(onClick = onAction),
            ) {
                Text(
                    text = actionLabel,
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                )
            }
        }
    }
}

@Composable
fun SurfacePlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

/** 通用可折叠文本：支持按字数阈值和视觉行数双条件自动折叠与展开。 */
@Composable
fun ExpandableText(
    text: String,
    modifier: Modifier = Modifier,
    collapseCharLimit: Int = 120,
    collapsedMaxLines: Int = 4,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    color: Color = MaterialTheme.colorScheme.onSurface,
    expandLabel: String = "展开",
    collapseLabel: String = "收起",
) {
    var expanded by remember(text, collapseCharLimit, collapsedMaxLines) { mutableStateOf(false) }
    var visualOverflow by remember(text, collapseCharLimit, collapsedMaxLines) { mutableStateOf(false) }
    val exceedsLimit = text.length > collapseCharLimit
    val canToggle = exceedsLimit || visualOverflow
    val shownText = if (!expanded && exceedsLimit) {
        text.take(collapseCharLimit).trimEnd() + "…"
    } else {
        text
    }

    Column(
        modifier = modifier.animateContentSize(
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = 420f,
                visibilityThreshold = IntSize.VisibilityThreshold,
            ),
        ),
    ) {
        Text(
            text = shownText,
            style = style,
            color = color,
            maxLines = if (expanded) Int.MAX_VALUE else collapsedMaxLines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { layoutResult ->
                if (!expanded && layoutResult.hasVisualOverflow) {
                    visualOverflow = true
                }
            },
        )
        if (canToggle) {
            Text(
                text = if (expanded) collapseLabel else expandLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 2.dp, horizontal = 2.dp),
            )
        }
    }
}

/** 推入新页面时先渲染纯底色/轻量占位，待过渡动画落定后再温和挂载内容。 */
@Composable
fun DeferredPageContent(
    key: Any,
    delayMillis: Long = 220L,
    placeholder: @Composable () -> Unit = { Box(Modifier.fillMaxSize()) },
    content: @Composable () -> Unit,
) {
    var ready by remember(key) { mutableStateOf(delayMillis <= 0L) }
    LaunchedEffect(key) {
        if (!ready) {
            delay(delayMillis)
            ready = true
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (!ready) {
            placeholder()
        } else {
            var visible by remember(key) { mutableStateOf(false) }
            LaunchedEffect(key) { visible = true }
            AnimatedVisibility(
                visible = visible,
                enter = fadeIn(tween(durationMillis = 180, easing = FastOutSlowInEasing)),
            ) {
                content()
            }
        }
    }
}
