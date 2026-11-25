package com.smdaf.app.feature.home

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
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
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafMotion
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.designsystem.SmdafSquircleShape
import com.smdaf.app.ui.designsystem.SmdafWalletCardSurface
import com.smdaf.app.ui.relativePublishedTime

internal fun sectionSubtitle(section: FollowingAuthorSection): String = when {
    section.latestPublishedAtEpochSeconds > 0L -> "${relativePublishedTime(section.latestPublishedAtEpochSeconds)}更新"
    section.previewLoading -> "正在同步动态…"
    section.previewLoaded -> "暂无视频投稿"
    else -> "关注 UP 主"
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun FollowingAuthorWalletCard(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    section: FollowingAuthorSection,
    heroCoverWidth: Dp,
    heroCoverHeight: Dp,
    elevation: Dp,
    innerParallaxX: Float,
    isCentered: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSmdafDesignTokens.current
    val cardShape = remember(tokens.radius.walletCard) { SmdafSquircleShape(tokens.radius.walletCard) }
    val showStackLayers = section.videos.size > 1 || (!section.previewLoaded && section.mid > 0L)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
    ) {
        if (showStackLayers) {
            WalletStackedBackEdges(
                shape = cardShape,
                isCentered = isCentered,
            )
        }

        val sharedCardModifier = with(sharedTransitionScope) {
            Modifier
                .fillMaxWidth()
                .sharedBounds(
                    sharedContentState = rememberSharedContentState("author-card-${section.sectionKey}"),
                    animatedVisibilityScope = animatedVisibilityScope,
                    enter = fadeIn(tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing)),
                    exit = fadeOut(tween(SmdafMotion.StandardFadeOutMillis, easing = FastOutSlowInEasing)),
                    boundsTransform = SmdafMotion.WalletBoundsTransform,
                    resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
                    clipInOverlayDuringTransition = OverlayClip(cardShape),
                )
        }

        SmdafWalletCardSurface(
            modifier = sharedCardModifier,
            cornerRadius = tokens.radius.walletCard,
            elevation = elevation,
            shape = cardShape,
        ) {
            CreatorPassHeader(
                sharedTransitionScope = sharedTransitionScope,
                animatedVisibilityScope = animatedVisibilityScope,
                section = section,
            )

            CreatorPassVisualCover(
                sharedTransitionScope = sharedTransitionScope,
                animatedVisibilityScope = animatedVisibilityScope,
                section = section,
                coverWidth = heroCoverWidth,
                coverHeight = heroCoverHeight,
                innerParallaxX = innerParallaxX,
            )

            Spacer(Modifier.height(12.dp))

            CreatorPassVideoPreviewList(section = section)

            Spacer(Modifier.height(10.dp))

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.24f),
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (isCentered) "轻触展开全部视频" else "点击居中查看",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                )
                Icon(
                    imageVector = SmdafIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun WalletStackedBackEdges(
    shape: SmdafSquircleShape,
    isCentered: Boolean,
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val backColor1 = if (isDark) Color(0xFF282C34) else Color(0xFFE7E9EE)
    val backColor2 = if (isDark) Color(0xFF22262E) else Color(0xFFDFE2E8)
    val edgeAlpha = if (isCentered) 1f else 0.75f

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .offset(y = (-13).dp)
            .height(28.dp)
            .graphicsLayer { alpha = edgeAlpha }
            .clip(shape)
            .background(backColor2)
            .border(
                BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.26f)),
                shape = shape,
            ),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .offset(y = (-7).dp)
            .height(28.dp)
            .graphicsLayer { alpha = edgeAlpha }
            .clip(shape)
            .background(backColor1)
            .border(
                BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.34f)),
                shape = shape,
            ),
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun CreatorPassHeader(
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
            .padding(start = 16.dp, end = 14.dp, top = 15.dp, bottom = 12.dp)
    }

    Row(
        modifier = headerModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AuthorAvatar(avatarUrl = section.creatorAvatar, size = 38.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = section.creatorName,
                fontSize = 16.sp,
                lineHeight = 20.sp,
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
        val countBadge = when {
            section.videos.isEmpty() -> "UP 主"
            section.hasMore -> "${section.videos.size}+ 投稿"
            else -> "${section.videos.size} 投稿"
        }
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = SmdafIcons.Layers,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = countBadge,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun CreatorPassVisualCover(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    section: FollowingAuthorSection,
    coverWidth: Dp,
    coverHeight: Dp,
    innerParallaxX: Float,
) {
    val tokens = LocalSmdafDesignTokens.current
    val mediaShape = remember(tokens.radius.walletMedia) {
        SmdafSquircleShape(tokens.radius.walletMedia)
    }
    val latest = section.videos.firstOrNull()

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
    ) {
        when {
            latest != null -> {
                val coverModifier = with(sharedTransitionScope) {
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 10f)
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
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = 1.12f
                                scaleY = 1.12f
                                translationX = innerParallaxX
                            },
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    0.55f to Color.Transparent,
                                    1f to Color.Black.copy(alpha = 0.56f),
                                ),
                            ),
                    )
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Surface(
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.22f),
                            ) {
                                Text(
                                    text = "最新投稿",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = latest.title,
                                fontSize = 13.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        VideoDurationBadge(
                            text = latest.durationText,
                            compact = true,
                        )
                    }
                }
            }
            !section.previewLoaded && section.mid > 0L -> {
                SmdafShimmerBox(
                    shape = mediaShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 10f),
                )
            }
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 10f)
                        .clip(mediaShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "暂无视频投稿",
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun CreatorPassVideoPreviewList(section: FollowingAuthorSection) {
    val previewVideos = section.videos.take(HomeViewModel.CARD_LIST_PREVIEW_COUNT)
    val needsExtraPreviewShimmer = !section.previewLoaded && section.mid > 0L && previewVideos.size <= 1

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text(
            text = "近期视频列表",
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
        )
        when {
            previewVideos.isEmpty() && !section.previewLoaded && section.mid > 0L -> {
                repeat(2) {
                    PassVideoShimmerRow()
                }
            }
            previewVideos.isEmpty() -> {
                Text(
                    text = "等待作者发布新视频",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> {
                previewVideos.forEachIndexed { idx, video ->
                    PassVideoCompactRow(
                        index = idx + 1,
                        video = video,
                    )
                }
                if (needsExtraPreviewShimmer) {
                    PassVideoShimmerRow()
                }
            }
        }
    }
}

@Composable
private fun PassVideoCompactRow(
    index: Int,
    video: SubscriptionVideo,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = index.toString(),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = video.title,
            fontSize = 12.5.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (video.durationText.isNotBlank()) {
            Text(
                text = video.durationText,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PassVideoShimmerRow() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SmdafShimmerBox(
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.size(20.dp),
        )
        SmdafShimmerBox(
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier
                .weight(1f)
                .height(14.dp),
        )
        SmdafShimmerBox(
            shape = RoundedCornerShape(5.dp),
            modifier = Modifier
                .width(34.dp)
                .height(12.dp),
        )
    }
}
