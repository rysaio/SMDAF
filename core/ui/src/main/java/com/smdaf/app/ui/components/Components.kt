package com.smdaf.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VisibilityThreshold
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.smdaf.app.domain.SearchCreator
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.ui.biliFitThumbnailUrl
import com.smdaf.app.ui.biliThumbnailUrl
import com.smdaf.app.ui.computeHighResThumbnailSizePx
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import com.smdaf.app.ui.theme.clampedControlSp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** 统一的缩略图请求规格，保证预取、列表卡片与播放器封面命中同一缓存键。 */
data class SmdafImageSpec(
    val url: String,
    val widthPx: Int,
    val heightPx: Int,
)

/** 将 B 站图床明文 `http://` 规范为 `https://`，确保不同接口返回同图命中同一 Coil 内存/磁盘缓存键。 */
fun normalizeBilibiliImageUrl(url: String): String {
    val trimmed = url.trim()
    if (trimmed.startsWith("http://", ignoreCase = true) && ".hdslb.com/" in trimmed) {
        return "https://${trimmed.substring(7)}"
    }
    return trimmed
}

/** 全宽视频卡片与播放器封面共用的窗口像素宽度基准，杜绝跨 DPI 往返舍入导致的缓存键分叉。 */
@Composable
fun videoCoverContainerWidthPx(): Int {
    val density = LocalDensity.current
    val minWidthPx = with(density) { 320.dp.roundToPx() }
    return LocalWindowInfo.current.containerSize.width.coerceAtLeast(minWidthPx)
}

fun resolveSmdafImageSpec(
    url: String,
    widthPx: Int,
    heightPx: Int,
    resolutionMultiplier: Float = 1f,
    minEdgePx: Int = 0,
    preserveAspectRatio: Boolean = false,
): SmdafImageSpec {
    val normalized = normalizeBilibiliImageUrl(url)
    if (normalized.isBlank()) return SmdafImageSpec("", 1, 1)
    val (targetW, targetH) = computeHighResThumbnailSizePx(
        widthPx = widthPx.coerceAtLeast(1),
        heightPx = heightPx.coerceAtLeast(1),
        resolutionMultiplier = resolutionMultiplier,
        minEdgePx = minEdgePx,
    )
    val resolvedUrl = if (preserveAspectRatio) {
        biliFitThumbnailUrl(normalized, targetW)
    } else {
        biliThumbnailUrl(normalized, targetW, targetH)
    }
    return SmdafImageSpec(resolvedUrl, targetW, targetH)
}

/** 全宽视频封面与播放器封面共用的高画质规格（同源缓存键，零二次下载）。 */
fun resolveVideoCoverSpec(
    url: String,
    containerWidthPx: Int,
): SmdafImageSpec {
    val safeWidth = containerWidthPx.coerceAtLeast(1)
    val safeHeight = (safeWidth / YOUTUBE_CARD_COVER_ASPECT_RATIO).roundToInt().coerceAtLeast(1)
    return resolveSmdafImageSpec(
        url = url,
        widthPx = safeWidth,
        heightPx = safeHeight,
        resolutionMultiplier = VIDEO_COVER_RESOLUTION_MULTIPLIER,
        minEdgePx = VIDEO_COVER_MIN_EDGE_PX,
        preserveAspectRatio = true,
    )
}

fun smdafImageRequest(
    context: android.content.Context,
    spec: SmdafImageSpec,
    scale: Scale = Scale.FILL,
    placeholderMemoryCacheKey: String = "",
): ImageRequest = ImageRequest.Builder(context)
    .data(spec.url.ifBlank { null })
    .size(spec.widthPx, spec.heightPx)
    .scale(scale)
    .precision(Precision.INEXACT)
    .allowHardware(true)
    .allowRgb565(false)
    .crossfade(false)
    .apply {
        if (spec.url.isNotBlank()) {
            memoryCacheKey(spec.url)
            diskCacheKey(spec.url)
        }
        if (placeholderMemoryCacheKey.isNotBlank()) {
            placeholderMemoryCacheKey(placeholderMemoryCacheKey)
        }
    }
    .build()

/**
 * 统一高画质缩略图组件：
 * - 同步计算像素尺寸与 B 站 WebP 规格，首帧直接命中内存缓存，零测量闪烁；
 * - 启用 ARGB_8888 + GPU `FilterQuality.High` 采样，提升清晰度与层次感；
 * - 空链接与加载错误由容器底色或可选 `fallback` 统一兜底，无需调用侧重复判空。
 */
@Composable
fun SizedAsyncImage(
    url: String,
    widthDp: Dp,
    heightDp: Dp,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
    resolutionMultiplier: Float = 1f,
    minEdgePx: Int = 0,
    preserveAspectRatio: Boolean = contentScale == ContentScale.Fit,
    fallback: Painter? = null,
    imageSpecOverride: SmdafImageSpec? = null,
    onImageSuccess: (() -> Unit)? = null,
) {
    val effectiveUrl = imageSpecOverride?.url ?: url
    if (effectiveUrl.isBlank()) {
        Box(modifier = modifier)
        return
    }
    val context = LocalContext.current
    val density = LocalDensity.current
    val spec = if (imageSpecOverride != null) {
        imageSpecOverride
    } else {
        val rawWidthPx = with(density) { widthDp.toPx() }.roundToInt().coerceAtLeast(1)
        val rawHeightPx = with(density) { heightDp.toPx() }.roundToInt().coerceAtLeast(1)
        remember(url, rawWidthPx, rawHeightPx, resolutionMultiplier, minEdgePx, preserveAspectRatio) {
            resolveSmdafImageSpec(
                url = url,
                widthPx = rawWidthPx,
                heightPx = rawHeightPx,
                resolutionMultiplier = resolutionMultiplier,
                minEdgePx = minEdgePx,
                preserveAspectRatio = preserveAspectRatio,
            )
        }
    }
    val scale = if (contentScale == ContentScale.Fit) Scale.FIT else Scale.FILL
    val request = remember(context, spec, scale) {
        smdafImageRequest(context = context, spec = spec, scale = scale)
    }
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        placeholder = fallback,
        error = fallback,
        fallback = fallback,
        modifier = modifier,
        contentScale = contentScale,
        filterQuality = FilterQuality.High,
        onSuccess = if (onImageSuccess != null) ({ onImageSuccess() }) else null,
    )
}

@Composable
fun AuthorAvatar(
    avatarUrl: String,
    size: Dp,
    modifier: Modifier = Modifier,
    decodeSize: Dp = size,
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
                imageVector = SmdafIcons.Profile,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size * 0.56f),
            )
        }
    } else {
        SizedAsyncImage(
            url = avatarUrl,
            widthDp = decodeSize,
            heightDp = decodeSize,
            resolutionMultiplier = 1.6f,
            minEdgePx = 200,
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
            .clip(RoundedCornerShape(if (compact) 4.dp else 6.dp))
            .background(Color.Black.copy(alpha = 0.78f))
            .padding(
                horizontal = if (compact) 4.5.dp else 6.dp,
                vertical = if (compact) 1.5.dp else 2.5.dp,
            ),
        color = Color.White,
        fontSize = clampedControlSp(if (compact) 10f else 11f),
        lineHeight = clampedControlSp(if (compact) 12f else 13.5f),
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
fun SearchVideoRow(
    video: SearchVideo,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    transitionScene: String = "",
    onCreatorClick: (() -> Unit)? = null,
) {
    val transitionKey = videoCoverTransitionKey(transitionScene, video.bvid)
    val handleClick = rememberVideoCoverClick(
        bvid = video.bvid,
        transitionKey = transitionKey,
        coverUrl = video.coverUrl,
        widthDp = 144.dp,
        heightDp = 81.dp,
        onClick = onClick,
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = handleClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        SharedVideoCover(
            coverUrl = video.coverUrl,
            widthDp = 144.dp,
            heightDp = 81.dp,
            shape = RoundedCornerShape(8.dp),
            transitionKey = transitionKey,
            durationText = video.durationText,
            compactBadge = true,
            modifier = Modifier.width(144.dp),
        )
        Spacer(Modifier.width(11.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 81.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            FadingTitle(
                text = video.title,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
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
                            imageVector = SmdafIcons.ChevronRight,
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
            imageVector = SmdafIcons.ChevronRight,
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
    val motion = LocalSmdafDesignTokens.current.motion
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
            animationSpec = motion.spatialSpring(IntSize.VisibilityThreshold),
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
    val motion = LocalSmdafDesignTokens.current.motion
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
                enter = fadeIn(tween(durationMillis = motion.quickFadeMillis, easing = FastOutSlowInEasing)),
            ) {
                content()
            }
        }
    }
}
