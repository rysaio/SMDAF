package com.smdaf.app.feature.home

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafFlatCard
import com.smdaf.app.ui.designsystem.SmdafMotion
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.designsystem.computeWalletCardTransform
import com.smdaf.app.ui.relativePublishedTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

internal val WALLET_CARD_OVERLAP = 20.dp

internal fun sectionSubtitle(section: FollowingAuthorSection): String = when {
    section.latestPublishedAtEpochSeconds > 0L -> "${relativePublishedTime(section.latestPublishedAtEpochSeconds)}更新"
    section.previewLoading -> "正在获取最新视频…"
    section.previewLoaded -> "暂无视频投稿"
    else -> "关注 UP 主"
}

/**
 * 通过缩减向 LazyColumn 上报的槽位高度，让下一张高 zIndex 扁平卡片柔和叠盖前卡底缘留白。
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
 * C1 连续书签滚动变换：在 graphicsLayer 绘制阶段运算缩放与轻柔位移，不改外部 alpha 以杜绝透底闪烁。
 */
internal fun Modifier.walletBookmarkMotion(
    listState: LazyListState,
    itemKey: String,
): Modifier = graphicsLayer {
    val layoutInfo = listState.layoutInfo
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.key == itemKey } ?: return@graphicsLayer
    val viewportEnd = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
    val transform = computeWalletCardTransform(
        itemOffset = item.offset,
        itemSize = item.size,
        viewportEnd = viewportEnd,
        densityPx = density,
    )
    transformOrigin = TransformOrigin(0.5f, 0f)
    scaleX = transform.scale
    scaleY = transform.scale
    translationY = transform.translationY
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun FollowingAuthorWalletCard(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    section: FollowingAuthorSection,
    listState: LazyListState,
    itemKey: String,
    heroCoverWidth: Dp,
    heroCoverHeight: Dp,
    hasPreviousCard: Boolean,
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

    val tokens = LocalSmdafDesignTokens.current
    val cardShape = RoundedCornerShape(tokens.radius.card)
    val cardModifier = with(sharedTransitionScope) {
        modifier
            .fillMaxWidth()
            .sharedBounds(
                sharedContentState = rememberSharedContentState("author-card-${section.sectionKey}"),
                animatedVisibilityScope = animatedVisibilityScope,
                enter = fadeIn(tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(SmdafMotion.StandardFadeOutMillis, easing = FastOutSlowInEasing)),
                boundsTransform = SmdafMotion.SharedBoundsTransform,
                resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            )
    }

    SmdafFlatCard(
        modifier = cardModifier,
        shape = cardShape,
        cornerRadius = tokens.radius.card,
        showSoftTopShadow = hasPreviousCard,
        dimOverlayAlpha = {
            val layoutInfo = listState.layoutInfo
            val item = layoutInfo.visibleItemsInfo.firstOrNull { it.key == itemKey }
            if (item == null) {
                0f
            } else {
                val viewportEnd = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
                computeWalletCardTransform(
                    itemOffset = item.offset,
                    itemSize = item.size,
                    viewportEnd = viewportEnd,
                    densityPx = 1f,
                ).dimAlpha
            }
        },
    ) {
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

        Spacer(Modifier.height(if (hasNextCard) 30.dp else 16.dp))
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
                boundsTransform = SmdafMotion.SharedBoundsTransform,
                resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    }

    Row(
        modifier = headerModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AuthorAvatar(avatarUrl = section.creatorAvatar, size = 32.dp)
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
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = "展开作者全部视频",
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            modifier = Modifier.size(18.dp),
        )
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
    val tokens = LocalSmdafDesignTokens.current
    val mediaShape = RoundedCornerShape(tokens.radius.media)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = tokens.spacing.cardInnerHorizontal)
            .clip(mediaShape)
            .clickable(onClick = onClick),
    ) {
        val coverBoxModifier = with(sharedTransitionScope) {
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .sharedElement(
                    sharedContentState = rememberSharedContentState("author-latest-cover-$sectionKey"),
                    animatedVisibilityScope = animatedVisibilityScope,
                    boundsTransform = SmdafMotion.SharedBoundsTransform,
                )
                .clip(mediaShape)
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
        Spacer(Modifier.height(9.dp))
        Text(
            text = video.title,
            fontSize = 15.sp,
            lineHeight = 20.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

@Composable
private fun LatestVideoPlaceholder() {
    val tokens = LocalSmdafDesignTokens.current
    val mediaShape = RoundedCornerShape(tokens.radius.media)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = tokens.spacing.cardInnerHorizontal),
    ) {
        SmdafShimmerBox(
            shape = mediaShape,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f),
        )
        Spacer(Modifier.height(9.dp))
        SmdafShimmerBox(
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier
                .fillMaxWidth(0.78f)
                .height(17.dp),
        )
        Spacer(Modifier.height(6.dp))
        SmdafShimmerBox(
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier
                .fillMaxWidth(0.46f)
                .height(15.dp),
        )
    }
}
