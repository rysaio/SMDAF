package com.smdaf.app.feature.home

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.SubscriptionVideo
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.components.VideoDurationBadge
import com.smdaf.app.ui.relativePublishedTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

internal val WALLET_CARD_OVERLAP = 24.dp

@OptIn(ExperimentalSharedTransitionApi::class)
internal val AuthorCardBoundsTransform = BoundsTransform { _, _ ->
    spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 340f,
        visibilityThreshold = Rect.VisibilityThreshold,
    )
}

internal fun sectionSubtitle(section: FollowingAuthorSection): String = when {
    section.latestPublishedAtEpochSeconds > 0L -> "${relativePublishedTime(section.latestPublishedAtEpochSeconds)}更新"
    section.previewLoading -> "正在获取最新视频…"
    section.previewLoaded -> "暂无视频投稿"
    else -> "关注 UP 主"
}

/**
 * 通过缩减向 LazyColumn 上报的槽位高度，让下一张高 zIndex 卡片向上覆盖本卡底部留白，
 * 形成 Apple Pay / Wallet 式叠卡遮挡，同时不影响前后其他元素间距。
 */
internal fun Modifier.walletCardOverlap(
    overlapDp: Dp,
    enabled: Boolean,
): Modifier = if (!enabled) {
    this
} else {
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val overlapPx = overlapDp.roundToPx()
        val reportedHeight = (placeable.height - overlapPx).coerceAtLeast(0)
        layout(placeable.width, reportedHeight) {
            placeable.placeRelative(0, 0)
        }
    }
}

/**
 * 悬浮书签滚动动效：在 graphicsLayer 绘制阶段读取滚动位移，零重组实现 120Hz 顺滑叠压与浮现。
 */
internal fun Modifier.walletBookmarkMotion(
    listState: LazyListState,
    itemKey: String,
): Modifier = graphicsLayer {
    val layoutInfo = listState.layoutInfo
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.key == itemKey } ?: return@graphicsLayer
    val itemSize = item.size.coerceAtLeast(1).toFloat()
    val topProgress = (-item.offset.toFloat() / itemSize).coerceIn(0f, 1f)
    val viewportEnd = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
    val bottomReveal = ((viewportEnd - item.offset).toFloat() / (itemSize * 0.6f)).coerceIn(0f, 1f)
    val enterFactor = 1f - bottomReveal

    val scale = (1f - 0.055f * topProgress) * (1f - 0.025f * enterFactor)
    transformOrigin = TransformOrigin(0.5f, 0f)
    scaleX = scale
    scaleY = scale
    translationY = if (topProgress > 0f) -item.offset * 0.24f else enterFactor * 14.dp.toPx()
    alpha = (1f - 0.30f * topProgress) * (1f - 0.14f * enterFactor)
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun FollowingAuthorWalletCard(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    section: FollowingAuthorSection,
    heroCoverWidth: Dp,
    heroCoverHeight: Dp,
    hasNextCard: Boolean,
    isListScrolling: () -> Boolean,
    onExpandAuthor: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onEnsurePreview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(section.mid, section.videos.isEmpty(), section.previewLoaded) {
        if (section.mid > 0L && section.videos.isEmpty() && !section.previewLoaded) {
            delay(120L)
            snapshotFlow { isListScrolling() }.first { !it }
            onEnsurePreview()
        }
    }

    val cardShape = RoundedCornerShape(20.dp)
    val cardModifier = with(sharedTransitionScope) {
        modifier
            .fillMaxWidth()
            .sharedBounds(
                sharedContentState = rememberSharedContentState("author-card-${section.sectionKey}"),
                animatedVisibilityScope = animatedVisibilityScope,
                enter = fadeIn(tween(220, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(180, easing = FastOutSlowInEasing)),
                boundsTransform = AuthorCardBoundsTransform,
                resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            )
    }

    Surface(
        shape = cardShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp,
        tonalElevation = 1.dp,
        border = BorderStroke(
            width = 0.75.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
        ),
        modifier = cardModifier,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            WalletAuthorHeaderBar(
                sharedTransitionScope = sharedTransitionScope,
                animatedVisibilityScope = animatedVisibilityScope,
                section = section,
                onClick = onExpandAuthor,
            )

            val latest = section.videos.firstOrNull()
            when {
                latest != null -> LatestHeroVideoContent(
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = animatedVisibilityScope,
                    sectionKey = section.sectionKey,
                    video = latest,
                    coverWidth = heroCoverWidth,
                    coverHeight = heroCoverHeight,
                    onClick = { onOpenVideo(latest.bvid, latest.coverUrl) },
                )
                !section.previewLoaded && section.mid > 0L -> LatestVideoPlaceholder()
                else -> Text(
                    text = "该 UP 主暂无视频投稿",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }

            Spacer(Modifier.height(if (hasNextCard) 34.dp else 16.dp))
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun WalletAuthorHeaderBar(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    section: FollowingAuthorSection,
    onClick: () -> Unit,
) {
    val headerModifier = with(sharedTransitionScope) {
        Modifier
            .fillMaxWidth()
            .sharedBounds(
                sharedContentState = rememberSharedContentState("author-header-${section.sectionKey}"),
                animatedVisibilityScope = animatedVisibilityScope,
                boundsTransform = AuthorCardBoundsTransform,
                resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp)
    }

    Row(
        modifier = headerModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AuthorAvatar(avatarUrl = section.creatorAvatar, size = 34.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = section.creatorName,
                fontSize = 14.5.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = sectionSubtitle(section),
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
            shape = RoundedCornerShape(999.dp),
        ) {
            Row(
                modifier = Modifier.padding(start = 9.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "全部",
                    fontSize = 11.5.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "展开作者全部视频",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun LatestHeroVideoContent(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    sectionKey: String,
    video: SubscriptionVideo,
    coverWidth: Dp,
    coverHeight: Dp,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        val coverBoxModifier = with(sharedTransitionScope) {
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .sharedElement(
                    sharedContentState = rememberSharedContentState("author-latest-cover-$sectionKey"),
                    animatedVisibilityScope = animatedVisibilityScope,
                    boundsTransform = AuthorCardBoundsTransform,
                )
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        }
        Box(modifier = coverBoxModifier) {
            SizedAsyncImage(
                url = video.coverUrl,
                widthDp = coverWidth,
                heightDp = coverHeight,
                modifier = Modifier.fillMaxSize(),
            )
            VideoDurationBadge(
                text = video.durationText,
                compact = false,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = video.title,
            fontSize = 15.sp,
            lineHeight = 21.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

@Composable
private fun LatestVideoPlaceholder() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
        )
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth(0.76f)
                .height(16.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f)),
        )
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth(0.45f)
                .height(14.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f)),
        )
    }
}
