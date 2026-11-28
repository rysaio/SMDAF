package com.smdaf.app.ui.components

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.smdaf.app.navigation.VideoTransitionSeed
import com.smdaf.app.ui.biliThumbnailUrl
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import kotlin.math.roundToInt

/**
 * 顶层注入的视频封面共享转场预备回调（兼容轻量仅封面共享场景）。
 */
val LocalPrepareVideoTransition =
    staticCompositionLocalOf<(bvid: String, key: String, placeholderCacheKey: String) -> Unit> {
        { _, _, _ -> }
    }

/**
 * 顶层注入的完整视频卡片转场种子回调（双层整卡+封面共享边界与第 0 帧标题/UP 预填）。
 */
val LocalPrepareVideoTransitionSeed =
    staticCompositionLocalOf<(bvid: String, seed: VideoTransitionSeed) -> Unit> {
        { _, _ -> }
    }

/** 按来源场景与 `bvid` 拼装全局唯一的共享封面 key，避免同视频在多列/多页并存时发生碰撞。 */
fun videoCoverTransitionKey(scene: String, bvid: String): String {
    val cleanScene = scene.trim()
    val cleanBvid = bvid.trim()
    if (cleanScene.isEmpty() || cleanBvid.isEmpty()) return ""
    return "video-cover:$cleanScene:$cleanBvid"
}

/** 按来源场景与 `bvid` 拼装全局唯一的共享整卡容器 key，支撑从卡片标题栏处上下延展。 */
fun videoCardTransitionKey(scene: String, bvid: String): String {
    val cleanScene = scene.trim()
    val cleanBvid = bvid.trim()
    if (cleanScene.isEmpty() || cleanBvid.isEmpty()) return ""
    return "video-card:$cleanScene:$cleanBvid"
}

/** 计算与 [SizedAsyncImage] 一致的 Coil 内存缓存 key，供播放页首帧无缝承接。 */
@Composable
fun rememberVideoCoverCacheKey(
    url: String,
    widthDp: Dp,
    heightDp: Dp,
): String {
    if (url.isBlank()) return ""
    val density = LocalDensity.current
    val widthPx = with(density) { widthDp.toPx() }.roundToInt().coerceAtLeast(1)
    val heightPx = with(density) { heightDp.toPx() }.roundToInt().coerceAtLeast(1)
    return remember(url, widthPx, heightPx) {
        biliThumbnailUrl(url, widthPx, heightPx)
    }
}

/**
 * 为紧凑横卡点击动作挂接共享封面登记逻辑。
 */
@Composable
fun rememberVideoCoverClick(
    bvid: String,
    transitionKey: String,
    coverUrl: String,
    widthDp: Dp,
    heightDp: Dp,
    onClick: () -> Unit,
): () -> Unit {
    val prepare = LocalPrepareVideoTransition.current
    val cacheKey = rememberVideoCoverCacheKey(coverUrl, widthDp, heightDp)
    return {
        if (transitionKey.isNotBlank()) {
            prepare(bvid, transitionKey, cacheKey)
        }
        onClick()
    }
}

/**
 * 为全宽视频卡片点击动作挂接双层共享边界与第 0 帧预填信息登记逻辑。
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
    onClick: () -> Unit,
): () -> Unit {
    val prepareSeed = LocalPrepareVideoTransitionSeed.current
    val cardKey = videoCardTransitionKey(transitionScene, bvid)
    val coverKey = videoCoverTransitionKey(transitionScene, bvid)
    val cacheKey = rememberVideoCoverCacheKey(coverUrl, widthDp, heightDp)
    return {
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
            ),
        )
        onClick()
    }
}

/**
 * 为视频卡片根容器与播放页根容器施加共享容器边界（`RemeasureToBounds`），实现上下延展展开。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedVideoCardBounds(
    transitionKey: String,
    clipShape: Shape,
): Modifier {
    if (transitionKey.isBlank()) return this
    val sharedScope = LocalSharedTransitionScope.current ?: return this
    val animatedScope = LocalRootNavAnimatedScope.current ?: return this
    return with(sharedScope) {
        this@sharedVideoCardBounds.sharedBounds(
            sharedContentState = rememberSharedContentState(key = transitionKey),
            animatedVisibilityScope = animatedScope,
            clipInOverlayDuringTransition = OverlayClip(clipShape),
            resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
        )
    }
}

/**
 * 为视频封面或播放器容器施加基于 Compose 原生 `SharedTransitionScope.sharedBounds` 的共享边界转场。
 * 在 Preview 或非共享入口（`transitionKey` 为空）下自动退化为无操作 Modifier。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedVideoCoverBounds(
    transitionKey: String,
    clipShape: Shape,
): Modifier {
    if (transitionKey.isBlank()) return this
    val sharedScope = LocalSharedTransitionScope.current ?: return this
    val animatedScope = LocalRootNavAnimatedScope.current ?: return this
    val motion = LocalSmdafDesignTokens.current.motion
    return with(sharedScope) {
        this@sharedVideoCoverBounds.sharedBounds(
            sharedContentState = rememberSharedContentState(key = transitionKey),
            animatedVisibilityScope = animatedScope,
            boundsTransform = { _, _ -> motion.spatialSpring() },
            clipInOverlayDuringTransition = OverlayClip(clipShape),
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(
                contentScale = ContentScale.Crop,
                alignment = Alignment.Center,
            ),
        )
    }
}

/** 在共享容器展开动画期间保持目标文本使用最终宽度排版，避免动画途中频繁换行重排。 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.skipToLookaheadIfShared(): Modifier {
    val sharedScope = LocalSharedTransitionScope.current ?: return this
    return with(sharedScope) {
        this@skipToLookaheadIfShared.skipToLookaheadSize()
    }
}

/**
 * 统一 16:9 视频封面容器原语：
 * 收口共享元素边界、圆角裁切、Coil 定尺 WebP 缩略图加载与时长徽标，
 * 确保各页视频卡片与播放页之间一镜到底且首帧零闪烁。
 */
@Composable
fun SharedVideoCover(
    coverUrl: String,
    widthDp: Dp,
    heightDp: Dp,
    shape: Shape,
    modifier: Modifier = Modifier,
    transitionKey: String = "",
    durationText: String = "",
    compactBadge: Boolean = true,
    badgePadding: Dp = if (compactBadge) 4.dp else 8.dp,
    overlayContent: (@Composable BoxScope.() -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .aspectRatio(16f / 9f)
            .sharedVideoCoverBounds(transitionKey = transitionKey, clipShape = shape)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        SizedAsyncImage(
            url = coverUrl,
            widthDp = widthDp,
            heightDp = heightDp,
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
