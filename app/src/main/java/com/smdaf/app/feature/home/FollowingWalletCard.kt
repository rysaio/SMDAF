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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.components.VideoDurationBadge
import com.smdaf.app.ui.designsystem.SmdafMotion
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.designsystem.SmdafSquircleShape
import com.smdaf.app.ui.designsystem.SmdafWalletCardSurface
import com.smdaf.app.ui.designsystem.computeWalletCardTransform
import com.smdaf.app.ui.relativePublishedTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.abs

internal val WALLET_CARD_HEIGHT = 212.dp

private val WalletCardTints = listOf(
    Color(0xFFFB7299),
    Color(0xFF3B82F6),
    Color(0xFF10B981),
    Color(0xFFF59E0B),
    Color(0xFF8B5CF6),
)

internal fun sectionSubtitle(section: FollowingAuthorSection): String =
    if (section.latestPublishedAtEpochSeconds > 0L) {
        relativePublishedTime(section.latestPublishedAtEpochSeconds)
    } else {
        ""
    }

/**
 * 缩减向 LazyColumn 上报的槽位高度，让下一张高 zIndex 横版卡片压盖前卡下半区，仅露出前卡顶部卡头或大半卡面。
 */
internal fun Modifier.walletCardOverlap(
    overlapDp: Dp,
    enabled: Boolean,
): Modifier = if (!enabled || overlapDp <= 0.dp) {
    this
} else {
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val overlapPx = overlapDp.roundToPx()
        val reportedHeight = (placeable.height - overlapPx).coerceAtLeast(1)
        layout(placeable.width, reportedHeight) {
            placeable.placeRelative(0, 0)
        }
    }
}

/**
 * 竖直钱包卡堆滚动物理变换：顶部退让卡片温和收拢并施加内部微暗景深，不改外部 alpha 以杜绝透底闪烁。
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
    cardIndex: Int,
    coverWidth: Dp,
    coverHeight: Dp,
    isListScrolling: () -> Boolean,
    onExpandAuthor: () -> Unit,
    onEnsurePreview: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val desiredVideos = if (cardIndex < 3) {
        HomeViewModel.CARD_LIST_PREVIEW_COUNT
    } else {
        HomeViewModel.COLLAPSED_PREVIEW_COUNT
    }
    LaunchedEffect(section.mid, section.videos.size, section.previewLoaded, desiredVideos) {
        if (section.mid > 0L && section.videos.size < desiredVideos && !section.previewLoaded) {
            delay(110L)
            snapshotFlow { isListScrolling() }.first { !it }
            onEnsurePreview(desiredVideos)
        }
    }

    val cardShape = remember { SmdafSquircleShape(24.dp) }
    val accentTint = WalletCardTints[(abs(section.mid) % WalletCardTints.size).toInt()]
    val cardModifier = with(sharedTransitionScope) {
        modifier
            .fillMaxWidth()
            .height(WALLET_CARD_HEIGHT)
            .sharedBounds(
                sharedContentState = rememberSharedContentState("author-card-${section.sectionKey}"),
                animatedVisibilityScope = animatedVisibilityScope,
                enter = fadeIn(tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(SmdafMotion.StandardFadeOutMillis, easing = FastOutSlowInEasing)),
                boundsTransform = SmdafMotion.WalletBoundsTransform,
                resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
                clipInOverlayDuringTransition = OverlayClip(cardShape),
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onExpandAuthor,
            )
    }

    SmdafWalletCardSurface(
        modifier = cardModifier,
        cornerRadius = 24.dp,
        elevation = if (cardIndex == 0) 14.dp else 9.dp,
        accentTint = accentTint,
        shape = cardShape,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    drawContent()
                    val layoutInfo = listState.layoutInfo
                    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.key == itemKey }
                    if (item != null) {
                        val viewportEnd = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
                        val dim = computeWalletCardTransform(
                            itemOffset = item.offset,
                            itemSize = item.size,
                            viewportEnd = viewportEnd,
                            densityPx = 1f,
                        ).dimAlpha
                        if (dim > 0.001f) {
                            drawRect(Color.Black.copy(alpha = dim))
                        }
                    }
                },
        ) {
            // 顶部卡头区（约 56dp）：下方高遮挡卡片始终完整露出头像与昵称
            WalletPassTopStrip(
                sharedTransitionScope = sharedTransitionScope,
                animatedVisibilityScope = animatedVisibilityScope,
                section = section,
            )

            // 横版卡面主体区（顶部优先 UP 露出更多面积，下方 UP 被后卡遮挡收起）
            WalletPassLandscapeBody(
                sharedTransitionScope = sharedTransitionScope,
                animatedVisibilityScope = animatedVisibilityScope,
                section = section,
                coverWidth = coverWidth,
                coverHeight = coverHeight,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
            )
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun WalletPassTopStrip(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    section: FollowingAuthorSection,
) {
    val headerModifier = with(sharedTransitionScope) {
        Modifier
            .fillMaxWidth()
            .sharedBounds(
                sharedContentState = rememberSharedContentState("author-header-${section.sectionKey}"),
                animatedVisibilityScope = animatedVisibilityScope,
                boundsTransform = SmdafMotion.WalletBoundsTransform,
                resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            )
            .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp)
    }

    Row(
        modifier = headerModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AuthorAvatar(avatarUrl = section.creatorAvatar, size = 34.dp)
        Text(
            text = section.creatorName,
            fontSize = 15.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val timeText = sectionSubtitle(section)
        if (timeText.isNotEmpty()) {
            Text(
                text = timeText,
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        if (section.videos.size > 1) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
            ) {
                Text(
                    text = "${section.videos.size}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun WalletPassLandscapeBody(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    section: FollowingAuthorSection,
    coverWidth: Dp,
    coverHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val mediaShape = remember { SmdafSquircleShape(14.dp) }
    val latest = section.videos.firstOrNull()

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        when {
            latest != null -> {
                val coverModifier = with(sharedTransitionScope) {
                    Modifier
                        .weight(0.54f)
                        .aspectRatio(16f / 9f)
                        .sharedElement(
                            sharedContentState = rememberSharedContentState("author-latest-cover-${section.sectionKey}"),
                            animatedVisibilityScope = animatedVisibilityScope,
                            boundsTransform = SmdafMotion.WalletBoundsTransform,
                        )
                        .clip(mediaShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                }
                Box(modifier = coverModifier) {
                    SizedAsyncImage(
                        url = latest.coverUrl,
                        widthDp = coverWidth,
                        heightDp = coverHeight,
                        modifier = Modifier.fillMaxSize(),
                    )
                    VideoDurationBadge(
                        text = latest.durationText,
                        compact = true,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(5.dp),
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(0.46f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = latest.title,
                        fontSize = 13.5.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    section.videos.drop(1).take(2).forEach { next ->
                        Text(
                            text = next.title,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (section.videos.size == 1 && !section.previewLoaded && section.mid > 0L) {
                        SmdafShimmerBox(
                            shape = RoundedCornerShape(5.dp),
                            modifier = Modifier
                                .fillMaxWidth(0.85f)
                                .height(13.dp),
                        )
                    }
                }
            }
            !section.previewLoaded && section.mid > 0L -> {
                SmdafShimmerBox(
                    shape = mediaShape,
                    modifier = Modifier
                        .weight(0.54f)
                        .aspectRatio(16f / 9f),
                )
                Column(
                    modifier = Modifier.weight(0.46f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(16.dp),
                    )
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .fillMaxWidth(0.7f)
                            .height(14.dp),
                    )
                }
            }
            else -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(mediaShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
            )
        }
    }
}
