package com.smdaf.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.smdaf.app.navigation.VideoLaunchRect
import com.smdaf.app.navigation.VideoTransitionSeed
import kotlin.math.roundToInt

/**
 * 顶层注入的视频封面转场预备回调（兼容轻量仅封面入口）。
 */
val LocalPrepareVideoTransition =
    staticCompositionLocalOf<(bvid: String, key: String, placeholderCacheKey: String) -> Unit> {
        { _, _, _ -> }
    }

/**
 * 顶层注入的完整视频卡片转场种子回调（第 0 帧标题/UP 预填与原封面位置矩形采集）。
 */
val LocalPrepareVideoTransitionSeed =
    staticCompositionLocalOf<(bvid: String, seed: VideoTransitionSeed) -> Unit> {
        { _, _ -> }
    }

/** 点击视频时读取封面在根布局中的当前位置。 */
class VideoLaunchRectHolder {
    var coordinates: LayoutCoordinates? = null

    fun launchRect(): VideoLaunchRect {
        val bounds = coordinates?.takeIf { it.isAttached }?.boundsInRoot() ?: return VideoLaunchRect()
        return VideoLaunchRect(
            leftPx = bounds.left,
            topPx = bounds.top,
            widthPx = bounds.width,
            heightPx = bounds.height,
        )
    }
}

/** 按来源场景与 `bvid` 拼装全局唯一的封面标识 key。 */
fun videoCoverTransitionKey(scene: String, bvid: String): String {
    val cleanScene = scene.trim()
    val cleanBvid = bvid.trim()
    if (cleanScene.isEmpty() || cleanBvid.isEmpty()) return ""
    return "video-cover:$cleanScene:$cleanBvid"
}

/** 按来源场景与 `bvid` 拼装全局唯一的卡片标识 key。 */
fun videoCardTransitionKey(scene: String, bvid: String): String {
    val cleanScene = scene.trim()
    val cleanBvid = bvid.trim()
    if (cleanScene.isEmpty() || cleanBvid.isEmpty()) return ""
    return "video-card:$cleanScene:$cleanBvid"
}

/** 计算与 [SizedAsyncImage] 一致的 Coil 内存缓存 key。 */
@Composable
fun rememberVideoCoverCacheKey(
    url: String,
    widthDp: Dp,
    heightDp: Dp,
    resolutionMultiplier: Float = 1f,
    minEdgePx: Int = 0,
    preserveAspectRatio: Boolean = false,
): String {
    if (url.isBlank()) return ""
    val density = LocalDensity.current
    val rawWidthPx = with(density) { widthDp.toPx() }.roundToInt().coerceAtLeast(1)
    val rawHeightPx = with(density) { heightDp.toPx() }.roundToInt().coerceAtLeast(1)
    return remember(url, rawWidthPx, rawHeightPx, resolutionMultiplier, minEdgePx, preserveAspectRatio) {
        resolveSmdafImageSpec(
            url = url,
            widthPx = rawWidthPx,
            heightPx = rawHeightPx,
            resolutionMultiplier = resolutionMultiplier,
            minEdgePx = minEdgePx,
            preserveAspectRatio = preserveAspectRatio,
        ).url
    }
}

/** 为紧凑横卡点击动作登记缓存占位与路由跳转。 */
@Composable
fun rememberVideoCoverClick(
    bvid: String,
    transitionKey: String,
    coverUrl: String,
    widthDp: Dp,
    heightDp: Dp,
    onClick: () -> Unit,
): () -> Unit {
    val prepare by rememberUpdatedState(LocalPrepareVideoTransition.current)
    val latestOnClick by rememberUpdatedState(onClick)
    val cacheKey = rememberVideoCoverCacheKey(coverUrl, widthDp, heightDp)
    return remember(bvid, transitionKey, cacheKey) {
        {
            if (transitionKey.isNotBlank()) {
                prepare(bvid, transitionKey, cacheKey)
            }
            latestOnClick()
        }
    }
}

/**
 * 为全宽视频卡片点击动作登记第 0 帧元信息与原封面位置矩形（独立视频画布由此平移起势）。
 */
@Composable
fun rememberVideoCardClick(
    bvid: String,
    transitionScene: String,
    title: String,
    creatorName: String,
    creatorId: Long,
    creatorAvatar: String,
    coverUrl: String,
    publishedAtEpochSeconds: Long,
    viewCount: Long,
    widthDp: Dp,
    heightDp: Dp,
    resolutionMultiplier: Float = 1.25f,
    minEdgePx: Int = 720,
    preserveAspectRatio: Boolean = true,
    coverCacheKeyOverride: String = "",
    launchRectProvider: () -> VideoLaunchRect = { VideoLaunchRect() },
    preferBottomReveal: Boolean = false,
    onClick: () -> Unit,
): () -> Unit {
    val prepareSeed by rememberUpdatedState(LocalPrepareVideoTransitionSeed.current)
    val latestRectProvider by rememberUpdatedState(launchRectProvider)
    val latestOnClick by rememberUpdatedState(onClick)
    val cardKey = videoCardTransitionKey(transitionScene, bvid)
    val coverKey = videoCoverTransitionKey(transitionScene, bvid)
    val computedCacheKey = rememberVideoCoverCacheKey(
        url = if (coverCacheKeyOverride.isBlank()) coverUrl else "",
        widthDp = widthDp,
        heightDp = heightDp,
        resolutionMultiplier = resolutionMultiplier,
        minEdgePx = minEdgePx,
        preserveAspectRatio = preserveAspectRatio,
    )
    val cacheKey = coverCacheKeyOverride.ifBlank { computedCacheKey }
    return remember(
        bvid,
        title,
        creatorName,
        creatorId,
        creatorAvatar,
        publishedAtEpochSeconds,
        viewCount,
        cardKey,
        coverKey,
        cacheKey,
        preferBottomReveal,
    ) {
        {
            prepareSeed(
                bvid,
                VideoTransitionSeed(
                    title = title,
                    creatorName = creatorName,
                    creatorId = creatorId,
                    creatorAvatar = creatorAvatar,
                    publishedAtEpochSeconds = publishedAtEpochSeconds,
                    viewCount = viewCount,
                    cardTransitionKey = cardKey,
                    coverTransitionKey = coverKey,
                    coverPlaceholderKey = cacheKey,
                    launchRect = latestRectProvider(),
                    preferBottomReveal = preferBottomReveal,
                ),
            )
            latestOnClick()
        }
    }
}

/**
 * 统一 16:9 外部视频封面容器原语：
 * 与播放页独立视频画布完全分离（不共享渲染节点），仅负责高质量列表封面展示与时长徽标。
 */
@Composable
fun SharedVideoCover(
    coverUrl: String,
    widthDp: Dp,
    heightDp: Dp,
    shape: Shape,
    modifier: Modifier = Modifier,
    aspectRatio: Float = 16f / 9f,
    contentScale: ContentScale = ContentScale.Crop,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    resolutionMultiplier: Float = 1f,
    minEdgePx: Int = 0,
    @Suppress("UNUSED_PARAMETER") transitionKey: String = "",
    durationText: String = "",
    compactBadge: Boolean = true,
    badgePadding: Dp = if (compactBadge) 4.dp else 8.dp,
    imageSpecOverride: SmdafImageSpec? = null,
    onImageSuccess: (() -> Unit)? = null,
    overlayContent: (@Composable BoxScope.() -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .aspectRatio(aspectRatio)
            .clip(shape)
            .background(containerColor),
    ) {
        SizedAsyncImage(
            url = coverUrl,
            widthDp = widthDp,
            heightDp = heightDp,
            contentScale = contentScale,
            resolutionMultiplier = resolutionMultiplier,
            minEdgePx = minEdgePx,
            preserveAspectRatio = contentScale == ContentScale.Fit,
            imageSpecOverride = imageSpecOverride,
            onImageSuccess = onImageSuccess,
            modifier = Modifier.fillMaxSize(),
        )
        if (overlayContent != null) {
            overlayContent()
        }
        if (durationText.isNotBlank()) {
            VideoDurationBadge(
                text = durationText,
                compact = compactBadge,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(badgePadding),
            )
        }
    }
}
