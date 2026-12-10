package com.smdaf.app.ui.components

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.smdaf.app.ui.designsystem.LocalSmdafShimmer
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import com.smdaf.app.ui.theme.DiscoverCardMetaDark
import com.smdaf.app.ui.theme.DiscoverCardMetaLight
import com.smdaf.app.ui.theme.DiscoverCardSurfaceDark
import com.smdaf.app.ui.theme.DiscoverCardSurfaceLight
import com.smdaf.app.ui.theme.DiscoverCardTitleDark
import com.smdaf.app.ui.theme.DiscoverCardTitleLight
import com.smdaf.app.ui.theme.DiscoverFeedBackgroundDark
import com.smdaf.app.ui.theme.DiscoverFeedBackgroundLight
import com.valentinilk.shimmer.ShimmerBounds
import com.valentinilk.shimmer.rememberShimmer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private val CoverAmbientArgbCache = LruCache<String, Int>(160)
private val DefaultAmbientFrostDark = Color(0xFF2B2E36)
private val DefaultAmbientFrostLight = Color(0xFFEEEFF4)

private val DiscoverCardShape = RoundedCornerShape(
    topStart = 0.dp,
    topEnd = 0.dp,
    bottomStart = 16.dp,
    bottomEnd = 16.dp,
)

private val DISCOVER_AVATAR_SIZE = 38.dp
private val DISCOVER_HORIZONTAL_PADDING = 16.dp
private val DISCOVER_COVER_TO_TITLE_SPACING = 11.dp
private val DISCOVER_TITLE_TO_META_SPACING = 13.dp
private val DISCOVER_BOTTOM_PADDING = 18.dp
private val DISCOVER_AVATAR_TO_META_SPACING = 10.dp
private val DISCOVER_META_LINE_SPACING = 4.dp
private const val COMPACT_COVER_ASPECT_RATIO = 4f / 3f

private val DiscoverPlatformTextStyle = PlatformTextStyle(includeFontPadding = false)
private val DiscoverLineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.Both,
)

private val DiscoverTitleTextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.SemiBold,
    fontSize = 17.sp,
    lineHeight = 23.sp,
    letterSpacing = 0.sp,
    platformStyle = DiscoverPlatformTextStyle,
    lineHeightStyle = DiscoverLineHeightStyle,
)

private val DiscoverCreatorTextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Normal,
    fontSize = 13.5.sp,
    lineHeight = 17.sp,
    letterSpacing = 0.sp,
    platformStyle = DiscoverPlatformTextStyle,
    lineHeightStyle = DiscoverLineHeightStyle,
)

private val CompactTitleTextStyle = DiscoverTitleTextStyle.copy(fontSize = 15.5.sp, lineHeight = 21.sp)
private val CompactCreatorTextStyle = DiscoverCreatorTextStyle.copy(fontSize = 12.sp, lineHeight = 16.sp)

private val DiscoverStatsTextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Normal,
    fontSize = 13.sp,
    lineHeight = 17.sp,
    letterSpacing = 0.sp,
    platformStyle = DiscoverPlatformTextStyle,
    lineHeightStyle = DiscoverLineHeightStyle,
)

/** 发现页画布底色（深色模式 `#0F0F0F`，浅色模式 `#F2F2F4`）。 */
@Composable
fun discoverFeedBackgroundColor(): Color {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (isDark) DiscoverFeedBackgroundDark else DiscoverFeedBackgroundLight
}

/** 发现页视频卡片容器底色（深色模式 `#212121`，浅色模式 `#FFFFFF`）。 */
@Composable
fun discoverVideoCardContainerColor(): Color {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (isDark) DiscoverCardSurfaceDark else DiscoverCardSurfaceLight
}

/** 发现页单列与双列共用的视频卡片。 */
@Composable
fun DiscoverVideoCard(
    bvid: String,
    title: String,
    creatorName: String,
    creatorId: Long,
    creatorAvatar: String,
    coverUrl: String,
    durationText: String,
    publishedAtEpochSeconds: Long,
    viewCount: Long,
    transitionScene: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onCreatorClick: (() -> Unit)? = null,
    containerColor: Color = discoverVideoCardContainerColor(),
    compact: Boolean = false,
    coverWidth: Dp = videoCardCoverWidth(),
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val titleColor = if (isDark) DiscoverCardTitleDark else DiscoverCardTitleLight
    val metaColor = if (isDark) DiscoverCardMetaDark else DiscoverCardMetaLight
    val moreIconTint = if (isDark) Color(0xFFEAEAEA) else Color(0xFF1A1A1A)

    val containerWidthPx = with(LocalDensity.current) { coverWidth.roundToPx() }
    val coverAspectRatio = if (compact) COMPACT_COVER_ASPECT_RATIO else YOUTUBE_CARD_COVER_ASPECT_RATIO
    val coverHeight = coverWidth / coverAspectRatio
    val coverSpec = remember(coverUrl, containerWidthPx) {
        resolveVideoCoverSpec(url = coverUrl, containerWidthPx = containerWidthPx)
    }
    val coverBoundsRef = remember(bvid) { VideoLaunchRectHolder() }
    val handleCardClick = rememberVideoCardClick(
        bvid = bvid,
        transitionScene = transitionScene,
        title = title,
        creatorName = creatorName,
        creatorId = creatorId,
        creatorAvatar = creatorAvatar,
        coverUrl = coverUrl,
        publishedAtEpochSeconds = publishedAtEpochSeconds,
        viewCount = viewCount,
        widthDp = coverWidth,
        heightDp = coverHeight,
        resolutionMultiplier = VIDEO_COVER_RESOLUTION_MULTIPLIER,
        minEdgePx = VIDEO_COVER_MIN_EDGE_PX,
        preserveAspectRatio = true,
        coverCacheKeyOverride = coverSpec.url,
        launchRectProvider = coverBoundsRef::launchRect,
        onClick = onClick,
    )
    var optionsSheetVisible by remember(bvid) { mutableStateOf(false) }
    val formattedViews = remember(viewCount) {
        if (viewCount > 0L) formatViewCount(viewCount) else ""
    }
    val cleanCreator = remember(creatorName) { creatorName.trim() }
    val creatorLink = if (onCreatorClick != null && creatorId > 0L) {
        Modifier.clickable(onClick = onCreatorClick)
    } else {
        Modifier
    }
    val context = LocalContext.current
    var cachedRawAmbientArgb by remember(coverSpec.url) {
        mutableStateOf(
            coverSpec.url.takeIf { it.isNotBlank() }?.let { CoverAmbientArgbCache.get(it) },
        )
    }
    var coverReady by remember(coverSpec.url) {
        mutableStateOf(cachedRawAmbientArgb != null)
    }
    LaunchedEffect(coverSpec.url, coverReady) {
        val url = coverSpec.url
        if (!coverReady || url.isBlank() || cachedRawAmbientArgb != null) return@LaunchedEffect
        val sampled = withContext(Dispatchers.IO) {
            sampleCoverBottomAmbientArgb(context, url)
                ?: run {
                    delay(120)
                    sampleCoverBottomAmbientArgb(context, url)
                }
        }
        if (sampled != null) {
            CoverAmbientArgbCache.put(url, sampled)
            cachedRawAmbientArgb = sampled
        }
    }
    val targetAmbientColor = remember(cachedRawAmbientArgb, isDark) {
        val raw = cachedRawAmbientArgb?.let(::Color)
            ?: if (isDark) DefaultAmbientFrostDark else DefaultAmbientFrostLight
        tuneAmbientCoverColor(rawColor = raw, isDark = isDark)
    }
    val animatedAmbientColor by animateColorAsState(
        targetValue = targetAmbientColor,
        animationSpec = tween(durationMillis = 280),
        label = "discover-card-ambient",
    )
    val badgeInset = if (compact) 5.dp else 10.dp
    val cardRimColor = if (isDark) {
        Color.White.copy(alpha = 0.06f)
    } else {
        Color.White.copy(alpha = 0.60f)
    }
    val cardInteraction = remember { MutableInteractionSource() }

    Surface(
        onClick = handleCardClick,
        interactionSource = cardInteraction,
        color = Color.Transparent,
        shape = DiscoverCardShape,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            SharedVideoCover(
                coverUrl = coverUrl,
                widthDp = coverWidth,
                heightDp = coverHeight,
                shape = RectangleShape,
                aspectRatio = coverAspectRatio,
                contentScale = if (compact) ContentScale.Crop else ContentScale.Fit,
                containerColor = Color.Black,
                resolutionMultiplier = VIDEO_COVER_RESOLUTION_MULTIPLIER,
                minEdgePx = VIDEO_COVER_MIN_EDGE_PX,
                durationText = "",
                imageSpecOverride = coverSpec,
                onImageSuccess = { coverReady = true },
                overlayContent = {
                    if (durationText.isNotBlank()) {
                        DiscoverCoverBadge(
                            text = durationText,
                            compact = compact,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(badgeInset),
                        )
                    }
                    if (compact && formattedViews.isNotEmpty()) {
                        DiscoverCoverBadge(
                            text = formattedViews,
                            compact = true,
                            showPlayIcon = true,
                            modifier = Modifier.align(Alignment.BottomStart).padding(badgeInset),
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .onPlaced { coverBoundsRef.coordinates = it },
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(containerColor.copy(alpha = if (isDark) 0.88f else 0.90f))
                    .drawWithCache {
                        val verticalGradient = if (isDark) {
                            val topTint = lerp(Color(0xFF1C1E22), animatedAmbientColor, 0.28f).copy(alpha = 0.86f)
                            val midTint = lerp(Color(0xFF22242A), animatedAmbientColor, 0.42f).copy(alpha = 0.88f)
                            val bottomTint = lerp(Color(0xFF272A30), animatedAmbientColor, 0.46f).copy(alpha = 0.94f)
                            Brush.verticalGradient(
                                0.00f to topTint,
                                0.48f to midTint,
                                1.00f to bottomTint,
                            )
                        } else {
                            val topTint = lerp(Color(0xFFEEEEF2), animatedAmbientColor, 0.62f).copy(alpha = 0.92f)
                            val midTint = lerp(Color(0xFFF1F1F5), animatedAmbientColor, 0.30f).copy(alpha = 0.90f)
                            val bottomTint = Color(0xFFF5F5F7).copy(alpha = 0.94f)
                            Brush.verticalGradient(
                                0.00f to topTint,
                                0.52f to midTint,
                                1.00f to bottomTint,
                            )
                        }
                        val radialGlow = Brush.radialGradient(
                            colors = if (isDark) {
                                listOf(
                                    animatedAmbientColor.copy(alpha = 0.17f),
                                    Color.White.copy(alpha = 0.02f),
                                    Color.Transparent,
                                )
                            } else {
                                listOf(
                                    animatedAmbientColor.copy(alpha = 0.28f),
                                    Color.White.copy(alpha = 0.14f),
                                    Color.Transparent,
                                )
                            },
                            center = Offset(size.width * 0.42f, 0f),
                            radius = (size.width * 0.85f).coerceAtLeast(1f),
                        )
                        val bottomSheen = Brush.verticalGradient(
                            colors = if (isDark) {
                                listOf(Color.Transparent, Color.White.copy(alpha = 0.025f))
                            } else {
                                listOf(Color.Transparent, Color.White.copy(alpha = 0.20f))
                            },
                        )
                        val rPx = 16.dp.toPx()
                        val strokePx = 0.7.dp.toPx()
                        val halfStroke = strokePx * 0.5f
                        val w = size.width
                        val h = size.height
                        val safeR = minOf(rPx, w * 0.5f, h.coerceAtLeast(1f))
                        val uRimPath = Path().apply {
                            moveTo(halfStroke, 0f)
                            lineTo(halfStroke, (h - safeR).coerceAtLeast(0f))
                            arcTo(
                                rect = Rect(
                                    left = halfStroke,
                                    top = (h - 2f * safeR + halfStroke).coerceAtLeast(0f),
                                    right = (2f * safeR - halfStroke).coerceAtLeast(halfStroke + 1f),
                                    bottom = (h - halfStroke).coerceAtLeast(halfStroke + 1f),
                                ),
                                startAngleDegrees = 180f,
                                sweepAngleDegrees = -90f,
                                forceMoveTo = false,
                            )
                            lineTo((w - safeR).coerceAtLeast(safeR), (h - halfStroke).coerceAtLeast(halfStroke + 1f))
                            arcTo(
                                rect = Rect(
                                    left = (w - 2f * safeR + halfStroke).coerceAtLeast(0f),
                                    top = (h - 2f * safeR + halfStroke).coerceAtLeast(0f),
                                    right = (w - halfStroke).coerceAtLeast(1f),
                                    bottom = (h - halfStroke).coerceAtLeast(halfStroke + 1f),
                                ),
                                startAngleDegrees = 90f,
                                sweepAngleDegrees = -90f,
                                forceMoveTo = false,
                            )
                            lineTo((w - halfStroke).coerceAtLeast(0f), 0f)
                        }
                        val rimStroke = Stroke(width = strokePx)
                        onDrawBehind {
                            drawRect(verticalGradient)
                            drawRect(radialGlow)
                            drawRect(bottomSheen)
                            drawPath(path = uRimPath, color = cardRimColor, style = rimStroke)
                        }
                    }
                    .indication(cardInteraction, LocalIndication.current)
                    .padding(
                        start = if (compact) 9.dp else DISCOVER_HORIZONTAL_PADDING,
                        end = if (compact) 9.dp else DISCOVER_HORIZONTAL_PADDING,
                        top = if (compact) 7.dp else DISCOVER_COVER_TO_TITLE_SPACING,
                        bottom = if (compact) 8.dp else DISCOVER_BOTTOM_PADDING,
                    ),
            ) {
                FadingTitle(
                    text = title,
                    style = if (compact) CompactTitleTextStyle else DiscoverTitleTextStyle,
                    color = titleColor,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(if (compact) 6.dp else DISCOVER_TITLE_TO_META_SPACING))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!compact) {
                        Box(Modifier.clip(CircleShape).then(creatorLink)) {
                            AuthorAvatar(avatarUrl = creatorAvatar, size = DISCOVER_AVATAR_SIZE)
                        }
                        Spacer(Modifier.width(DISCOVER_AVATAR_TO_META_SPACING))
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = if (compact) 2.dp else 8.dp),
                        verticalArrangement = Arrangement.spacedBy(DISCOVER_META_LINE_SPACING),
                    ) {
                        if (cleanCreator.isNotEmpty()) {
                            Text(
                                text = cleanCreator,
                                style = if (compact) CompactCreatorTextStyle else DiscoverCreatorTextStyle,
                                modifier = if (compact) creatorLink else Modifier,
                                color = metaColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!compact && (formattedViews.isNotEmpty() || publishedAtEpochSeconds > 0L)) {
                            val formattedTime = remember(publishedAtEpochSeconds) {
                                if (publishedAtEpochSeconds > 0L) relativePublishedTime(publishedAtEpochSeconds) else ""
                            }
                            DiscoverVideoStatsRow(
                                formattedViews = formattedViews,
                                formattedTime = formattedTime,
                                metaColor = metaColor,
                            )
                        }
                    }

                    IconButton(
                        onClick = { optionsSheetVisible = true },
                        modifier = Modifier.size(if (compact) 28.dp else 34.dp),
                    ) {
                        Icon(
                            imageVector = if (compact) SmdafIcons.MoreVertical else SmdafIcons.MoreHorizontal,
                            contentDescription = "更多选项",
                            tint = moreIconTint,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }

    if (optionsSheetVisible) {
        VideoCardOptionsSheet(
            bvid = bvid,
            title = title,
            creatorName = creatorName,
            creatorId = creatorId,
            coverUrl = coverUrl,
            durationText = durationText,
            publishedAtEpochSeconds = publishedAtEpochSeconds,
            onCreatorClick = onCreatorClick,
            onDismiss = { optionsSheetVisible = false },
        )
    }
}

@Composable
private fun DiscoverCoverBadge(
    text: String,
    compact: Boolean,
    modifier: Modifier = Modifier,
    showPlayIcon: Boolean = false,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.72f))
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (showPlayIcon) DiscoverPlayOutlineIcon(Color.White, Modifier.size(10.dp))
        Text(
            text = text,
            color = Color.White,
            fontSize = if (compact) 10.5.sp else 11.5.sp,
            lineHeight = if (compact) 13.sp else 13.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun DiscoverVideoStatsRow(
    formattedViews: String,
    formattedTime: String,
    metaColor: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (formattedViews.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                DiscoverPlayOutlineIcon(
                    color = metaColor,
                    modifier = Modifier.size(10.dp),
                )
                Text(
                    text = formattedViews,
                    style = DiscoverStatsTextStyle,
                    color = metaColor,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (formattedTime.isNotEmpty()) {
            Text(
                text = formattedTime,
                style = DiscoverStatsTextStyle,
                color = metaColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DiscoverPlayOutlineIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Spacer(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val path = Path().apply {
                moveTo(w * 0.22f, h * 0.14f)
                lineTo(w * 0.86f, h * 0.50f)
                lineTo(w * 0.22f, h * 0.86f)
                close()
            }
            val stroke = Stroke(
                width = (w * 0.13f).coerceAtLeast(1.1f),
                join = StrokeJoin.Round,
                cap = StrokeCap.Round,
            )
            onDrawBehind {
                drawPath(path = path, color = color, style = stroke)
            }
        },
    )
}

/** 与 [DiscoverVideoCard] 等比例的发现页加载骨架卡片。 */
@Composable
fun DiscoverVideoCardSkeleton(
    modifier: Modifier = Modifier,
    containerColor: Color = discoverVideoCardContainerColor(),
    compact: Boolean = false,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val sharedShimmer = LocalSmdafShimmer.current ?: rememberShimmer(shimmerBounds = ShimmerBounds.Window)
    CompositionLocalProvider(LocalSmdafShimmer provides sharedShimmer) {
        Surface(
            color = Color.Transparent,
            shape = DiscoverCardShape,
            modifier = modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SmdafShimmerBox(
                    shape = RectangleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(if (compact) COMPACT_COVER_ASPECT_RATIO else YOUTUBE_CARD_COVER_ASPECT_RATIO),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            brush = Brush.verticalGradient(
                                colors = if (isDark) {
                                    listOf(
                                        containerColor.copy(alpha = 0.88f),
                                        Color(0xFF2A2C32).copy(alpha = 0.92f),
                                    )
                                } else {
                                    listOf(
                                        Color(0xFFEEEEF2).copy(alpha = 0.92f),
                                        Color(0xFFF5F5F7).copy(alpha = 0.94f),
                                    )
                                },
                            ),
                        )
                        .padding(
                            start = if (compact) 9.dp else DISCOVER_HORIZONTAL_PADDING,
                            end = if (compact) 9.dp else DISCOVER_HORIZONTAL_PADDING,
                            top = if (compact) 7.dp else DISCOVER_COVER_TO_TITLE_SPACING,
                            bottom = if (compact) 8.dp else DISCOVER_BOTTOM_PADDING,
                        ),
                ) {
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .fillMaxWidth(0.84f)
                            .height(if (compact) 15.dp else 17.dp),
                    )
                    Spacer(Modifier.height(if (compact) 6.dp else DISCOVER_TITLE_TO_META_SPACING))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!compact) {
                            SmdafShimmerBox(shape = CircleShape, modifier = Modifier.size(DISCOVER_AVATAR_SIZE))
                            Spacer(Modifier.width(DISCOVER_AVATAR_TO_META_SPACING))
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SmdafShimmerBox(
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier
                                    .fillMaxWidth(0.36f)
                                    .height(13.dp),
                            )
                            if (!compact) {
                                SmdafShimmerBox(
                                    shape = RoundedCornerShape(4.dp),
                                    modifier = Modifier
                                        .fillMaxWidth(0.46f)
                                        .height(12.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun sampleCoverBottomAmbientArgb(
    context: android.content.Context,
    url: String,
): Int? {
    val request = ImageRequest.Builder(context)
        .data(url)
        .diskCacheKey(url)
        .size(24, 14)
        .allowHardware(false)
        .memoryCachePolicy(CachePolicy.DISABLED)
        .networkCachePolicy(CachePolicy.DISABLED)
        .diskCachePolicy(CachePolicy.READ_ONLY)
        .build()
    val result = runCatching { context.imageLoader.execute(request) }.getOrNull() as? SuccessResult
        ?: return null
    val bitmap = (result.drawable as? BitmapDrawable)?.bitmap ?: return null
    if (bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE) return null
    return extractBottomAmbientArgb(bitmap)
}

private fun extractBottomAmbientArgb(bitmap: Bitmap): Int? {
    val w = bitmap.width
    val h = bitmap.height
    if (w <= 0 || h <= 0) return null
    val startY = (h * 0.55f).toInt().coerceIn(0, h - 1)
    var sumR = 0L
    var sumG = 0L
    var sumB = 0L
    var count = 0L
    var fallbackR = 0L
    var fallbackG = 0L
    var fallbackB = 0L
    var fallbackCount = 0L
    for (y in startY until h) {
        for (x in 0 until w) {
            val px = bitmap.getPixel(x, y)
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            fallbackR += r
            fallbackG += g
            fallbackB += b
            fallbackCount++
            if (maxOf(r, g, b) >= 22) {
                sumR += r
                sumG += g
                sumB += b
                count++
            }
        }
    }
    val finalCount = if (count > 0L) count else fallbackCount
    if (finalCount <= 0L) return null
    val avgR = ((if (count > 0L) sumR else fallbackR) / finalCount).toInt().coerceIn(0, 255)
    val avgG = ((if (count > 0L) sumG else fallbackG) / finalCount).toInt().coerceIn(0, 255)
    val avgB = ((if (count > 0L) sumB else fallbackB) / finalCount).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (avgR shl 16) or (avgG shl 8) or avgB
}

/**
 * 将封面提取色柔和化为低纯度微透磨砂光染底色：
 * 深色模式控制在低饱和炭灰发光段，浅色模式控制在柔和粉彩/珠光白段，避免霓虹过饱和或纯色生硬感。
 */
internal fun tuneAmbientCoverColor(rawColor: Color, isDark: Boolean): Color {
    val r = rawColor.red.coerceIn(0f, 1f)
    val g = rawColor.green.coerceIn(0f, 1f)
    val b = rawColor.blue.coerceIn(0f, 1f)
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val l = (max + min) * 0.5f
    val s = if (delta < 1e-4f) {
        0f
    } else {
        delta / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-4f)
    }
    val h = when {
        delta < 1e-4f -> 0f
        max == r -> ((g - b) / delta + if (g < b) 6f else 0f) * 60f
        max == g -> ((b - r) / delta + 2f) * 60f
        else -> ((r - g) / delta + 4f) * 60f
    }
    val targetS = when {
        s < 0.04f -> s
        isDark -> s.coerceIn(0.08f, 0.28f)
        else -> s.coerceIn(0.08f, 0.30f)
    }
    val targetL = if (isDark) {
        (0.20f + l * 0.07f).coerceIn(0.20f, 0.27f)
    } else {
        (0.90f + l * 0.045f).coerceIn(0.90f, 0.945f)
    }
    return hslToColor(h = h, s = targetS, l = targetL)
}

private fun hslToColor(h: Float, s: Float, l: Float): Color {
    val c = (1f - abs(2f * l - 1f)) * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = l - c * 0.5f
    val (r1, g1, b1) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(
        red = (r1 + m).coerceIn(0f, 1f),
        green = (g1 + m).coerceIn(0f, 1f),
        blue = (b1 + m).coerceIn(0f, 1f),
        alpha = 1f,
    )
}
