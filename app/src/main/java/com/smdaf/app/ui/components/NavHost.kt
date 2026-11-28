package com.smdaf.app.ui.components

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.OverlayScene
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.ui.NavDisplay
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens

/** 当前路由层是否位于栈顶，用于防止被覆盖的底层页面拦截返回键或继续播放媒体。 */
val LocalIsTopRoute = compositionLocalOf { true }

internal data class IndexedNavKey(
    val depth: Int,
    val rawKey: String,
) {
    val contentKey: String get() = "$depth:$rawKey"
}

internal class NavEntrySlot<T>(val value: T)

internal fun <T> buildIndexedNavStack(
    backStack: List<T>,
    entryKey: (T) -> Any,
): List<IndexedNavKey> = backStack.mapIndexed { index, item ->
    IndexedNavKey(depth = index + 1, rawKey = entryKey(item).toString())
}

internal fun <T> resolveNavEntrySlot(
    navKey: IndexedNavKey,
    liveEntries: Map<IndexedNavKey, NavEntrySlot<T>>,
    fallback: NavEntrySlot<T>?,
): NavEntrySlot<T>? = liveEntries[navKey] ?: fallback

internal fun parseIndexedNavDepth(contentKey: Any?): Int? =
    contentKey?.toString()?.substringBefore(':')?.toIntOrNull()

/**
 * Navigation 3 原生 `OverlayScene`：
 * 使栈顶覆层路由（如独立视频页）叠加在底层页面之上而不销毁底层页面，
 * 消除视频页返回时上级页面重建、Haze 顶栏重刷与底栏延迟弹出问题。
 */
private class FullscreenOverlayScene<T : Any>(
    override val key: Any,
    private val entry: NavEntry<T>,
    override val previousEntries: List<NavEntry<T>>,
    override val overlaidEntries: List<NavEntry<T>>,
) : OverlayScene<T> {
    override val entries: List<NavEntry<T>> = listOf(entry)
    override val content: @Composable () -> Unit = {
        Box(modifier = Modifier.fillMaxSize()) {
            entry.Content()
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FullscreenOverlayScene<*>) return false
        return key == other.key && entries == other.entries
    }

    override fun hashCode(): Int = key.hashCode() * 31 + entries.hashCode()
}

private class OverlayRouteSceneStrategy<T : Any>(
    private val isOverlayEntry: (NavEntry<T>) -> Boolean,
) : SceneStrategy<T> {
    override fun SceneStrategyScope<T>.calculateScene(
        entries: List<NavEntry<T>>,
    ): Scene<T>? {
        if (entries.size <= 1) return null
        val last = entries.last()
        if (!isOverlayEntry(last)) return null
        val below = entries.dropLast(1)
        return FullscreenOverlayScene(
            key = last.contentKey,
            entry = last,
            previousEntries = below,
            overlaidEntries = below,
        )
    }
}

/**
 * 基于 Jetpack Navigation 3 (`NavDisplay` + `OverlayScene`) 的声明式路由宿主：
 * - 普通页面走标准单窗格视差推拉与 `SaveableStateHolder` 状态保存；
 * - 标记为 `isOverlayRoute` 的路由（视频页）以原生 `OverlayScene` 覆层展示，底层页面全程保活零卸载；
 * - 彻底去除全站 `SharedTransitionLayout`，避免 `LookaheadScope` 双遍测量拖慢信息流。
 */
@Composable
fun <T> SmdafNavHost(
    backStack: List<T>,
    entryKey: (T) -> Any,
    onPop: () -> Unit,
    modifier: Modifier = Modifier,
    entryMetadata: (T) -> Map<String, Any> = { emptyMap() },
    transparentContainer: (T) -> Boolean = { false },
    isOverlayRoute: (T) -> Boolean = { false },
    content: @Composable (entry: T) -> Unit,
) {
    if (backStack.isEmpty()) return

    val isParentTop = LocalIsTopRoute.current
    val motion = LocalSmdafDesignTokens.current.motion
    val backgroundColor = MaterialTheme.colorScheme.background

    val keyedStack = remember(backStack) { buildIndexedNavStack(backStack, entryKey) }
    val liveEntriesByKey = remember(backStack, keyedStack) {
        keyedStack.zip(backStack) { key, entry -> key to NavEntrySlot(entry) }.toMap()
    }
    val latestLiveEntries by rememberUpdatedState(liveEntriesByKey)
    val latestTopKey by rememberUpdatedState(keyedStack.last())
    val latestIsParentTop by rememberUpdatedState(isParentTop)
    val latestIsOverlayRoute by rememberUpdatedState(isOverlayRoute)

    val sceneStrategy = remember {
        OverlayRouteSceneStrategy<IndexedNavKey> { navEntry ->
            val slot = latestLiveEntries.entries
                .firstOrNull { it.key.contentKey == navEntry.contentKey }
                ?.value
            slot != null && latestIsOverlayRoute(slot.value)
        }.then(SinglePaneSceneStrategy())
    }

    val popTransform = {
        val slideSpec = motion.navSpring(IntOffset.VisibilityThreshold)
        (slideInHorizontally(animationSpec = slideSpec) { width -> -width / 4 } +
            fadeIn(
                animationSpec = tween(motion.standardFadeInMillis),
                initialAlpha = 0.86f,
            )) togetherWith
            slideOutHorizontally(animationSpec = slideSpec) { width -> width }
    }

    NavDisplay(
        backStack = keyedStack,
        onBack = {
            if (isParentTop) onPop()
        },
        sceneStrategy = sceneStrategy,
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor),
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
        ),
        transitionSpec = {
            val initialDepth = parseIndexedNavDepth(initialState.entries.lastOrNull()?.contentKey)
            val targetDepth = parseIndexedNavDepth(targetState.entries.lastOrNull()?.contentKey)
            if (initialDepth != null && targetDepth != null && initialDepth == targetDepth) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val slideSpec = motion.navSpring(IntOffset.VisibilityThreshold)
                slideInHorizontally(animationSpec = slideSpec) { width -> width } togetherWith
                    (slideOutHorizontally(animationSpec = slideSpec) { width -> -width / 4 } +
                        fadeOut(
                            animationSpec = tween(motion.standardFadeOutMillis),
                            targetAlpha = 0.86f,
                        ))
            }
        },
        popTransitionSpec = { popTransform() },
        predictivePopTransitionSpec = { _ -> popTransform() },
        entryProvider = { navKey ->
            val fallbackSlot = latestLiveEntries[navKey]
            val metadata = if (fallbackSlot != null) entryMetadata(fallbackSlot.value) else emptyMap()
            NavEntry(
                key = navKey,
                contentKey = navKey.contentKey,
                metadata = metadata,
            ) {
                val resolvedSlot = resolveNavEntrySlot(
                    navKey = navKey,
                    liveEntries = latestLiveEntries,
                    fallback = fallbackSlot,
                ) ?: return@NavEntry
                val isTopLayer = navKey == latestTopKey
                val isTransparent = transparentContainer(resolvedSlot.value)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (isTransparent) Modifier else Modifier.background(backgroundColor)),
                ) {
                    CompositionLocalProvider(
                        LocalIsTopRoute provides (latestIsParentTop && isTopLayer),
                    ) {
                        content(resolvedSlot.value)
                    }
                }
            }
        },
    )
}
