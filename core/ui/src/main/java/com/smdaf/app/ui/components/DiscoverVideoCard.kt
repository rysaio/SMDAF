package com.smdaf.app.ui.components

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shadow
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
import androidx.core.graphics.get
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.smdaf.app.domain.DiscoverFeedItem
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
import com.smdaf.app.ui.theme.LocalDiscoverAmbientStrength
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

private val DiscoverCardShape = RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
private val VerticalGroupOuterShape = RoundedCornerShape(12.dp)
private val VerticalGroupInnerGap = 2.dp
private val VerticalTileTopScrim = Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.36f), Color.Transparent))
private val VerticalTileBottomScrim = Brush.verticalGradient(
    0f to Color.Transparent, 0.42f to Color.Black.copy(alpha = 0.32f), 1f to Color.Black.copy(alpha = 0.78f),
)
private val CompactCardRadius = 4.dp
private val CompactCardShape = RoundedCornerShape(CompactCardRadius)
private val CompactCoverShape = RoundedCornerShape(topStart = CompactCardRadius, topEnd = CompactCardRadius)
private val CompactCoverScrim = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.40f)))

private val DISCOVER_AVATAR_SIZE = 38.dp
private val DISCOVER_HORIZONTAL_PADDING = 16.dp
private val DISCOVER_COVER_TO_TITLE_SPACING = 11.dp
private val DISCOVER_TITLE_TO_META_SPACING = 12.35.dp
private val DISCOVER_BOTTOM_PADDING = 18.dp
private val DISCOVER_AVATAR_TO_META_SPACING = 10.dp
private val DISCOVER_META_LINE_SPACING = 4.dp
private const val COMPACT_COVER_ASPECT_RATIO = 4f / 3f
private const val COMPACT_VERTICAL_COVER_ASPECT_RATIO = 3f / 4f
private const val VERTICAL_GROUP_TILE_ASPECT_RATIO = 2f / 3f

private val DiscoverPlatformTextStyle = PlatformTextStyle(includeFontPadding = false)
private val DiscoverLineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.Both,
)

private val DiscoverTitleTextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Medium,
    fontSize = 16.5.sp,
    lineHeight = 22.sp,
    letterSpacing = 0.sp,
    platformStyle = DiscoverPlatformTextStyle,
    lineHeightStyle = DiscoverLineHeightStyle,
)

private val DiscoverCreatorTextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Medium,
    fontSize = 13.5.sp,
    lineHeight = 17.sp,
    letterSpacing = 0.sp,
    platformStyle = DiscoverPlatformTextStyle,
    lineHeightStyle = DiscoverLineHeightStyle,
)

private val CompactTitleTextStyle = DiscoverTitleTextStyle.copy(
    fontSize = 13.5.sp,
    lineHeight = 18.sp,
    fontWeight = FontWeight.Medium,
)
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

private val VerticalTileTitleTextStyle = DiscoverTitleTextStyle.copy(
    fontSize = 14.sp,
    lineHeight = 18.5.sp,
    shadow = Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 1.5f), 4f),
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
    isVertical: Boolean = false,
    onInterested: (() -> Unit)? = null,
    onNotInterested: (() -> Unit)? = null,
    onBlockCreator: (() -> Unit)? = null,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val ambientStrength = LocalDiscoverAmbientStrength.current
    val titleColor = if (isDark) DiscoverCardTitleDark else DiscoverCardTitleLight
    val metaColor = if (isDark) DiscoverCardMetaDark else DiscoverCardMetaLight
    val moreIconTint = if (isDark) Color(0xFFEAEAEA) else Color(0xFF1A1A1A)

    val containerWidthPx = with(LocalDensity.current) { coverWidth.roundToPx() }
    val coverAspectRatio = when {
        compact && isVertical -> COMPACT_VERTICAL_COVER_ASPECT_RATIO
        compact -> COMPACT_COVER_ASPECT_RATIO
        else -> YOUTUBE_CARD_COVER_ASPECT_RATIO
    }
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
        preferBottomReveal = true,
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
        mutableStateOf(false)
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
    val cardShape = if (compact) CompactCardShape else DiscoverCardShape
    val badgeInset = if (compact) 7.dp else 10.dp
    // 标准字号下，一行约容纳 11 个汉字。窄屏和大屏仍保留可读的字号范围。
    val typeScale = if (compact) (coverWidth / 172.dp).coerceIn(0.92f, 1.12f) else 1f
    val titleStyle = if (compact) CompactTitleTextStyle else DiscoverTitleTextStyle
    val creatorStyle = if (compact) CompactCreatorTextStyle else DiscoverCreatorTextStyle

    Surface(
        onClick = handleCardClick,
        color = Color.Transparent,
        shape = cardShape,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            SharedVideoCover(
                coverUrl = coverUrl,
                widthDp = coverWidth,
                heightDp = coverHeight,
                shape = if (compact) CompactCoverShape else RectangleShape,
                aspectRatio = coverAspectRatio,
                contentScale = if (compact) ContentScale.Crop else ContentScale.Fit,
                containerColor = Color.Black,
                resolutionMultiplier = VIDEO_COVER_RESOLUTION_MULTIPLIER,
                minEdgePx = VIDEO_COVER_MIN_EDGE_PX,
                durationText = "",
                imageSpecOverride = coverSpec,
                onImageSuccess = { coverReady = true },
                overlayContent = {
                    if (coverReady) Spacer(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.055f)))
                    if (compact && (formattedViews.isNotEmpty() || durationText.isNotBlank())) {
                        Spacer(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(30.dp)
                                .background(CompactCoverScrim),
                        )
                    }
                    if (durationText.isNotBlank()) {
                        DiscoverCoverBadge(
                            text = durationText,
                            compact = compact,
                            typeScale = typeScale,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(badgeInset),
                        )
                    }
                    if (compact && formattedViews.isNotEmpty()) {
                        DiscoverCoverBadge(
                            text = formattedViews,
                            compact = true,
                            typeScale = typeScale,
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
                    .background(containerColor)
                    .then(
                        if (coverReady && cachedRawAmbientArgb != null) {
                            Modifier.background(
                                discoverInfoGradient(animatedAmbientColor, isDark, ambientStrength),
                            )
                        } else Modifier,
                    )
                    .padding(
                        start = if (compact) 9.dp else DISCOVER_HORIZONTAL_PADDING,
                        end = if (compact) 4.dp else DISCOVER_HORIZONTAL_PADDING,
                        top = if (compact) 6.dp else DISCOVER_COVER_TO_TITLE_SPACING,
                        bottom = if (compact) 5.dp else DISCOVER_BOTTOM_PADDING,
                    ),
            ) {
                FadingTitle(
                    text = title,
                    style = titleStyle,
                    fontSize = titleStyle.fontSize * typeScale,
                    lineHeight = titleStyle.lineHeight * typeScale,
                    color = titleColor,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth().padding(end = if (compact) 5.dp else 0.dp),
                )

                Spacer(Modifier.height(if (compact) 3.dp else DISCOVER_TITLE_TO_META_SPACING))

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
                                style = creatorStyle,
                                fontSize = creatorStyle.fontSize * typeScale,
                                lineHeight = creatorStyle.lineHeight * typeScale,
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
                            tint = if (compact) metaColor else moreIconTint,
                            modifier = if (compact) {
                                Modifier.fillMaxWidth().wrapContentWidth(Alignment.End).size(15.dp)
                            } else {
                                Modifier.size(20.dp)
                            },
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
            onInterested = onInterested,
            onNotInterested = onNotInterested,
            onBlockCreator = onBlockCreator,
        )
    }
}

/** 单列发现页 2×2 / 1×2 竖屏拼图卡片：仅外围四角圆角、内角直角，格内只留标题与右上角三点。 */
@Composable
fun DiscoverVerticalGroupCard(
    items: List<DiscoverFeedItem>,
    transitionScene: String,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onInterested: ((DiscoverFeedItem) -> Unit)? = null,
    onNotInterested: (DiscoverFeedItem) -> Unit,
    onBlockCreator: (Long, String) -> Unit,
    modifier: Modifier = Modifier,
    groupWidth: Dp = videoCardCoverWidth(),
) {
    if (items.isEmpty()) return
    val tileW = ((groupWidth - VerticalGroupInnerGap) / 2f).coerceAtLeast(1.dp)
    val tileH = tileW / VERTICAL_GROUP_TILE_ASPECT_RATIO
    val scale = (tileW / 184.dp).coerceIn(0.92f, 1.12f)
    val (tileWPx, tileHPx) = with(LocalDensity.current) { tileW.roundToPx().coerceAtLeast(1) to tileH.roundToPx().coerceAtLeast(1) }

    Column(modifier.fillMaxWidth().clip(VerticalGroupOuterShape), Arrangement.spacedBy(VerticalGroupInnerGap)) {
        items.chunked(2).forEach { rowItems ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(VerticalGroupInnerGap)) {
                rowItems.forEach { item ->
                    val v = item.candidate
                    key(v.bvid) {
                        val coverSpec = remember(v.coverUrl, tileWPx, tileHPx) {
                            resolveSmdafImageSpec(v.coverUrl, tileWPx, tileHPx, VIDEO_COVER_RESOLUTION_MULTIPLIER, VIDEO_COVER_MIN_EDGE_PX, true)
                        }
                        val bounds = remember(v.bvid) { VideoLaunchRectHolder() }
                        val open = rememberVideoCardClick(
                            v.bvid, transitionScene, v.title, v.creatorName, v.creatorId, v.creatorAvatar, v.coverUrl,
                            v.publishedAtEpochSeconds, v.stat.view, tileW, tileH, VIDEO_COVER_RESOLUTION_MULTIPLIER,
                            VIDEO_COVER_MIN_EDGE_PX, true, coverSpec.url, bounds::launchRect, true,
                        ) { onOpenVideo(v.bvid, v.coverUrl) }
                        var menuOpen by remember(v.bvid) { mutableStateOf(false) }

                        Box(Modifier.weight(1f).aspectRatio(VERTICAL_GROUP_TILE_ASPECT_RATIO).background(Color.Black).clickable(onClick = open).onPlaced { bounds.coordinates = it }) {
                            SizedAsyncImage(v.coverUrl, tileW, tileH, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, resolutionMultiplier = VIDEO_COVER_RESOLUTION_MULTIPLIER, minEdgePx = VIDEO_COVER_MIN_EDGE_PX, preserveAspectRatio = true, imageSpecOverride = coverSpec)
                            Spacer(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(44.dp).background(VerticalTileTopScrim))
                            Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(84.dp).background(VerticalTileBottomScrim))
                            IconButton(onClick = { menuOpen = true }, modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(34.dp)) {
                                Icon(SmdafIcons.MoreHorizontalDots, "更多选项", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                            Text(
                                v.title, Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(10.dp),
                                color = Color.White, fontSize = VerticalTileTitleTextStyle.fontSize * scale,
                                lineHeight = VerticalTileTitleTextStyle.lineHeight * scale, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, style = VerticalTileTitleTextStyle,
                            )
                        }
                        if (menuOpen) VideoCardOptionsSheet(
                            v.bvid, v.title, v.creatorName, v.creatorId, v.coverUrl, v.durationText, v.publishedAtEpochSeconds,
                            onCreatorClick = if (v.creatorId > 0L) ({ onOpenAuthor(v.creatorId, v.creatorName, v.creatorAvatar) }) else null,
                            onDismiss = { menuOpen = false },
                            onInterested = onInterested?.let { action -> { action(item) } },
                            onNotInterested = { onNotInterested(item) },
                            onBlockCreator = if (v.creatorId > 0L) ({ onBlockCreator(v.creatorId, v.creatorName) }) else null,
                        )
                    }
                }
            }
        }
    }
}

private fun discoverInfoGradient(ambient: Color, isDark: Boolean, ambientStrength: Float): Brush {
    val titleBase = if (isDark) Color(0xFF212121) else Color(0xFFF5F5F7)
    val footerBase = if (isDark) Color(0xFF262729) else Color(0xFFFBFBFC)
    val strength = ambientStrength.coerceIn(0f, 1.5f)
    val titleMix = if (isDark) 0.025f else 0.05f
    val middleMix = if (isDark) 0.12f else 0.20f
    val footerMix = if (isDark) 0.26f else 0.40f
    return Brush.verticalGradient(
        0f to titleBase,
        0.28f to lerp(titleBase, ambient, titleMix * strength),
        0.62f to lerp(
            lerp(titleBase, footerBase, 0.42f),
            ambient,
            middleMix * strength,
        ),
        1f to lerp(footerBase, ambient, footerMix * strength),
    )
}

@Composable
private fun DiscoverCoverBadge(
    text: String,
    compact: Boolean,
    typeScale: Float,
    modifier: Modifier = Modifier,
    showPlayIcon: Boolean = false,
) {
    Row(
        modifier = if (compact) modifier else modifier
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
            fontSize = if (compact) 11.sp * typeScale else 11.5.sp,
            lineHeight = if (compact) 14.sp * typeScale else 13.5.sp,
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
            shape = if (compact) CompactCardShape else DiscoverCardShape,
            modifier = modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SmdafShimmerBox(
                    shape = if (compact) CompactCoverShape else RectangleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(if (compact) COMPACT_COVER_ASPECT_RATIO else YOUTUBE_CARD_COVER_ASPECT_RATIO),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(containerColor)
                        .padding(
                            start = if (compact) 9.dp else DISCOVER_HORIZONTAL_PADDING,
                            end = if (compact) 9.dp else DISCOVER_HORIZONTAL_PADDING,
                            top = if (compact) 6.dp else DISCOVER_COVER_TO_TITLE_SPACING,
                            bottom = if (compact) 5.dp else DISCOVER_BOTTOM_PADDING,
                        ),
                ) {
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .fillMaxWidth(0.84f)
                            .height(if (compact) 13.5.dp else 16.5.dp),
                    )
                    Spacer(Modifier.height(if (compact) 3.dp else DISCOVER_TITLE_TO_META_SPACING))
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
            val px = bitmap[x, y]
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
        (0.84f + l * 0.08f).coerceIn(0.86f, 0.89f)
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
