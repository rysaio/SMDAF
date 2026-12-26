package com.smdaf.app.feature.author

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.AuthorDynamicImage
import com.smdaf.app.domain.AuthorDynamicItem
import com.smdaf.app.domain.AuthorDynamicType
import com.smdaf.app.ui.biliFitThumbnailUrl
import com.smdaf.app.ui.components.*
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime

@Composable
internal fun AuthorDynamicsList(
    state: AuthorUiState,
    listState: LazyListState,
    detectedRatios: MutableMap<String, Float>,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenImages: (List<SmdafImageViewerItem>, Int) -> Unit,
    modifier: Modifier = Modifier,
) = LazyColumn(state = listState, modifier = modifier.fillMaxSize(), contentPadding = PaddingValues(top = 2.dp, bottom = 28.dp)) {
    when {
        state.dynamicsLoading && state.dynamics.isEmpty() -> item(key = "d-load") {
            Row(Modifier.fillMaxWidth().padding(vertical = 36.dp), Arrangement.Center) { CircularProgressIndicator() }
        }
        state.dynamicsError != null && state.dynamics.isEmpty() -> item(key = "d-err") {
            MessagePanel("动态没有加载出来", state.dynamicsError.orEmpty(), Modifier.padding(16.dp), "重试", onRetry)
        }
        state.dynamicsLoaded && state.dynamics.isEmpty() -> Unit
        else -> {
            items(state.dynamics, key = { "dyn-${it.id}" }, contentType = { "author-dynamic" }) { item ->
                AuthorDynamicCard(item, detectedRatios, onOpenVideo, onOpenImages)
            }
            item(key = "d-footer") {
                AuthorPaginationFooter(
                    state.dynamicsLoadingMore, state.dynamicsHasMore, state.dynamicsError,
                    state.dynamics.size, onLoadMore, onRetry,
                )
            }
        }
    }
}

@Composable
private fun AuthorDynamicCard(
    item: AuthorDynamicItem,
    detectedRatios: MutableMap<String, Float>,
    onOpenVideo: (String, String) -> Unit,
    onOpenImages: (List<SmdafImageViewerItem>, Int) -> Unit,
) {
    val images = item.resolvedImages
    val colors = MaterialTheme.colorScheme
    val hasForward = item.type == AuthorDynamicType.FORWARD && (
        item.forwardText.isNotBlank() || item.forwardVideoBvid.isNotBlank() ||
            item.forwardImages.isNotEmpty() || item.forwardAuthorName.isNotBlank()
        )

    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            AuthorAvatar(item.authorAvatar, 36.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    item.authorName.ifBlank { "UP 主" }, fontSize = 14.sp, lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    item.publishedText.ifBlank { relativePublishedTime(item.publishedAtEpochSeconds) },
                    fontSize = 11.5.sp, lineHeight = 14.sp, color = colors.onSurfaceVariant,
                )
            }
            if (item.typeLabel.isNotBlank()) {
                Surface(color = colors.surfaceVariant, shape = RoundedCornerShape(5.dp)) {
                    Text(item.typeLabel, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), color = colors.onSurfaceVariant, fontSize = 10.5.sp, lineHeight = 14.sp)
                }
            }
        }

        if (item.title.isNotBlank()) {
            Text(item.title, Modifier.padding(top = 8.dp), color = colors.onSurface, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
        }
        if (item.text.isNotBlank()) {
            ExpandableText(
                text = item.text, modifier = Modifier.padding(top = if (item.title.isNotBlank()) 4.dp else 8.dp),
                collapseCharLimit = 140, collapsedMaxLines = 5,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.5.sp),
                color = colors.onSurface,
            )
        }
        if (item.videoBvid.isNotBlank()) {
            Spacer(Modifier.height(9.dp))
            DynamicVideoAttachment(
                bvid = item.videoBvid, transitionScene = "author-dyn:${item.id}",
                title = item.videoTitle.ifBlank { "查看视频" }, creatorName = item.authorName,
                creatorAvatar = item.authorAvatar, coverUrl = item.videoCoverUrl,
                durationText = item.videoDurationText, playCountText = item.videoPlayCountText,
                danmakuCountText = item.videoDanmakuCountText, badgeText = item.videoBadgeText,
                videoWidth = item.videoWidth, videoHeight = item.videoHeight,
                isVerticalVideo = item.isVerticalVideo, publishedAtEpochSeconds = item.publishedAtEpochSeconds,
                detectedRatios = detectedRatios, onClick = { onOpenVideo(item.videoBvid, item.videoCoverUrl) },
            )
        }
        if (images.isNotEmpty()) {
            Spacer(Modifier.height(9.dp))
            DynamicImageGallery(images, detectedRatios, onOpenImages)
        }
        if (hasForward) {
            Spacer(Modifier.height(9.dp))
            Surface(color = colors.surfaceVariant.copy(alpha = 0.55f), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    if (item.forwardAuthorName.isNotBlank()) {
                        Text("@${item.forwardAuthorName}", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = colors.primary)
                    }
                    if (item.forwardText.isNotBlank()) {
                        ExpandableText(
                            text = item.forwardText, modifier = Modifier.padding(top = 4.dp),
                            collapseCharLimit = 90, collapsedMaxLines = 3,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.5.sp),
                            color = colors.onSurface,
                        )
                    }
                    if (item.forwardVideoBvid.isNotBlank()) {
                        Spacer(Modifier.height(7.dp))
                        DynamicVideoAttachment(
                            bvid = item.forwardVideoBvid, transitionScene = "author-dyn-fwd:${item.id}",
                            title = item.forwardVideoTitle.ifBlank { "查看原视频" }, creatorName = item.forwardAuthorName,
                            coverUrl = item.forwardCoverUrl, durationText = item.forwardVideoDurationText,
                            videoWidth = item.forwardVideoWidth, videoHeight = item.forwardVideoHeight,
                            isVerticalVideo = item.forwardIsVerticalVideo, detectedRatios = detectedRatios,
                            onClick = { onOpenVideo(item.forwardVideoBvid, item.forwardCoverUrl) },
                        )
                    }
                    if (item.forwardImages.isNotEmpty()) {
                        Spacer(Modifier.height(7.dp))
                        DynamicImageGallery(item.forwardImages, detectedRatios, onOpenImages)
                    }
                }
            }
        }

        val stats = listOfNotNull(
            item.forwardCount.takeIf { it > 0L }?.let { SmdafIcons.ShareOutline to it },
            item.commentCount.takeIf { it > 0L }?.let { SmdafIcons.Comment to it },
            item.likeCount.takeIf { it > 0L }?.let { SmdafIcons.ThumbUpOutline to it },
        )
        if (stats.isNotEmpty()) {
            val tint = colors.onSurfaceVariant.copy(alpha = 0.85f)
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(22.dp), Alignment.CenterVertically) {
                stats.forEach { (icon, count) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(icon, null, Modifier.size(14.dp), tint)
                        Text(formatViewCount(count), fontSize = 11.5.sp, color = tint)
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 12.dp), 0.5.dp, colors.outline.copy(alpha = 0.45f))
    }
}

/** 动态内视频卡片：支持常规 16:9 横屏与竖屏视频（结合 API 尺寸与封面自然比例自动识别）。 */
@Composable
private fun DynamicVideoAttachment(
    bvid: String,
    transitionScene: String,
    title: String,
    creatorName: String,
    coverUrl: String,
    durationText: String,
    videoWidth: Int,
    videoHeight: Int,
    isVerticalVideo: Boolean,
    detectedRatios: MutableMap<String, Float>,
    onClick: () -> Unit,
    creatorAvatar: String = "",
    playCountText: String = "",
    danmakuCountText: String = "",
    badgeText: String = "",
    publishedAtEpochSeconds: Long = 0L,
) {
    val colors = MaterialTheme.colorScheme
    val ratioKey = "video:$bvid"
    val effectiveRatio = (if (videoWidth > 0 && videoHeight > 0) videoWidth.toFloat() / videoHeight else null) ?: detectedRatios[ratioKey]
    val isPortrait = isVerticalVideo || (effectiveRatio != null && effectiveRatio < 0.92f)
    val coverFitUrl = remember(coverUrl, isPortrait) {
        normalizeBilibiliImageUrl(coverUrl).let { if (it.isBlank()) "" else biliFitThumbnailUrl(it, if (isPortrait) 640 else 960) }
    }
    val boundsRef = remember(bvid) { VideoLaunchRectHolder() }
    val handleClick = rememberVideoCardClick(
        bvid = bvid, transitionScene = transitionScene, title = title, creatorName = creatorName,
        creatorId = 0L, creatorAvatar = creatorAvatar, coverUrl = coverUrl,
        publishedAtEpochSeconds = publishedAtEpochSeconds, viewCount = 0L,
        widthDp = if (isPortrait) 212.dp else 320.dp, heightDp = if (isPortrait) 320.dp else 180.dp,
        resolutionMultiplier = 1f, minEdgePx = 0, preserveAspectRatio = true,
        coverCacheKeyOverride = coverFitUrl, launchRectProvider = boundsRef::launchRect,
        preferBottomReveal = true, onClick = onClick,
    )
    val coverModifier = if (isPortrait) {
        Modifier.fillMaxWidth(0.58f).widthIn(max = 224.dp)
            .aspectRatio((effectiveRatio ?: (9f / 16f)).coerceIn(0.56f, 0.80f))
            .clip(RoundedCornerShape(10.dp))
            .border(0.5.dp, colors.outline.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
    } else {
        Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
    }

    val cardContent: @Composable () -> Unit = {
        Box(coverModifier.background(colors.surfaceVariant).onPlaced { boundsRef.coordinates = it }) {
            if (coverFitUrl.isNotBlank()) {
                AuthorFitAsyncImage(
                    url = coverFitUrl, contentDescription = title,
                    onRatioDetected = { detectedRatios[ratioKey] = it }, modifier = Modifier.fillMaxSize(),
                )
            }
            if (isPortrait) {
                val label = badgeText.takeIf { it.isNotBlank() && it != "投稿视频" } ?: "竖屏视频"
                Surface(
                    color = Color.Black.copy(alpha = 0.56f), shape = RoundedCornerShape(5.dp),
                    modifier = Modifier.align(Alignment.TopStart).padding(7.dp),
                ) {
                    Text(label, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), color = Color.White, fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
            Icon(
                SmdafIcons.Play, "播放视频",
                Modifier.align(Alignment.Center).size(if (isPortrait) 44.dp else 40.dp)
                    .clip(CircleShape).background(Color.Black.copy(alpha = 0.52f)).padding(if (isPortrait) 10.dp else 8.dp),
                Color.White,
            )
            if (playCountText.isNotBlank() || danmakuCountText.isNotBlank() || durationText.isNotBlank()) {
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.70f))))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    Arrangement.SpaceBetween, Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (playCountText.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                AuthorPlayOutlineIcon(Color.White.copy(alpha = 0.92f), Modifier.size(9.5.dp))
                                Text(playCountText, fontSize = 11.sp, color = Color.White.copy(alpha = 0.94f), maxLines = 1, softWrap = false)
                            }
                        }
                        if (!isPortrait && danmakuCountText.isNotBlank()) {
                            Text("$danmakuCountText 弹幕", fontSize = 11.sp, color = Color.White.copy(alpha = 0.88f), maxLines = 1, softWrap = false)
                        }
                    }
                    if (durationText.isNotBlank()) {
                        if (isPortrait) Text(durationText, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, softWrap = false)
                        else VideoDurationBadge(durationText, compact = true)
                    }
                }
            }
        }
        if (title.isNotBlank()) {
            val titlePadding = if (isPortrait) Modifier.padding(top = 6.dp) else Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
            FadingTitle(title, maxLines = 2, modifier = titlePadding, color = colors.onSurface, fontSize = 13.5.sp, lineHeight = 18.5.sp, fontWeight = FontWeight.Medium)
        }
    }

    if (isPortrait) {
        Column(Modifier.fillMaxWidth().clickable(onClick = handleClick)) { cardContent() }
    } else {
        Surface(
            shape = RoundedCornerShape(10.dp), color = colors.surfaceVariant.copy(alpha = 0.52f),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = handleClick),
        ) { Column(Modifier.fillMaxWidth()) { cardContent() } }
    }
}

/** 图文动态画廊：单图按原比例自适应，2/4 图 2 列方阵，其余 3 列方阵，点击打开全屏查看器。 */
@Composable
private fun DynamicImageGallery(
    images: List<AuthorDynamicImage>,
    detectedRatios: MutableMap<String, Float>,
    onImageClick: (List<SmdafImageViewerItem>, Int) -> Unit,
) {
    if (images.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val viewerItems = remember(images) {
        images.map { img ->
            val url = normalizeBilibiliImageUrl(img.url)
            SmdafImageViewerItem(url, biliFitThumbnailUrl(url, if (images.size == 1) 960 else 480), img.width, img.height)
        }
    }

    if (images.size == 1) {
        val img = images.first()
        val ratioKey = "img:${viewerItems.first().url}"
        val rawRatio = img.aspectRatio ?: detectedRatios[ratioKey]
        val isLong = img.isLongImage || (rawRatio != null && rawRatio <= 1f / 2.2f)
        val displayRatio = if (isLong) 0.58f else (rawRatio?.coerceIn(0.56f, 2.1f) ?: (4f / 3f))
        val widthMod = when {
            isLong -> Modifier.fillMaxWidth(0.60f).widthIn(max = 224.dp)
            rawRatio != null && rawRatio < 0.92f -> Modifier.fillMaxWidth(0.66f).widthIn(max = 244.dp)
            rawRatio != null && rawRatio <= 1.12f -> Modifier.fillMaxWidth(0.74f).widthIn(max = 268.dp)
            else -> Modifier.fillMaxWidth()
        }
        Box(widthMod.aspectRatio(displayRatio).clip(RoundedCornerShape(10.dp)).background(colors.surfaceVariant).clickable { onImageClick(viewerItems, 0) }) {
            AuthorFitAsyncImage(
                url = viewerItems.first().thumbnailUrl, contentDescription = "动态图片",
                alignment = if (isLong) Alignment.TopCenter else Alignment.Center,
                onRatioDetected = if (img.aspectRatio == null) ({ detectedRatios[ratioKey] = it }) else null,
                modifier = Modifier.fillMaxSize(),
            )
            resolveImageTag(img, isLong).takeIf { it.isNotEmpty() }?.let { DynamicImageTag(it, Modifier.align(Alignment.BottomEnd).padding(6.dp)) }
        }
        return
    }

    val shown = images.take(9)
    val extra = (images.size - shown.size).coerceAtLeast(0)
    val cols = if (shown.size == 2 || shown.size == 4) 2 else 3
    Column(if (shown.size == 4) Modifier.fillMaxWidth(0.78f) else Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp)) {
        shown.chunked(cols).forEachIndexed { r, row ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp)) {
                row.forEachIndexed { c, img ->
                    val idx = r * cols + c
                    Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(8.dp)).background(colors.surfaceVariant).clickable { onImageClick(viewerItems, idx) }) {
                        AuthorFitAsyncImage(
                            url = viewerItems[idx].thumbnailUrl, contentDescription = "动态图片 ${idx + 1}",
                            alignment = if (img.isLongImage) Alignment.TopCenter else Alignment.Center, modifier = Modifier.fillMaxSize(),
                        )
                        if (extra > 0 && idx == shown.lastIndex) {
                            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.48f)), Alignment.Center) {
                                Text("+$extra", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            resolveImageTag(img, img.isLongImage).takeIf { it.isNotEmpty() }?.let {
                                DynamicImageTag(it, Modifier.align(Alignment.BottomEnd).padding(5.dp))
                            }
                        }
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private fun resolveImageTag(img: AuthorDynamicImage, isLong: Boolean): String = when {
    img.isGif -> "GIF"
    img.liveUrl.isNotBlank() -> "实况"
    isLong -> "长图"
    else -> ""
}

@Composable
private fun DynamicImageTag(text: String, modifier: Modifier = Modifier) {
    Surface(color = Color.Black.copy(alpha = 0.62f), shape = RoundedCornerShape(4.dp), modifier = modifier) {
        Text(text, Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp), color = Color.White, fontSize = 9.5.sp, lineHeight = 12.sp, fontWeight = FontWeight.Medium)
    }
}
