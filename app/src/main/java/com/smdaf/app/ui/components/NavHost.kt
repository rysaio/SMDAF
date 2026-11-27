package com.smdaf.app.ui.components

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens

/** 当前路由层是否位于栈顶，用于防止被覆盖的底层页面拦截返回键或继续播放媒体。 */
val LocalIsTopRoute = compositionLocalOf { true }

/** 顶层共享元素转场作用域，供视频卡片与详情页共享边界转场接入。 */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = staticCompositionLocalOf<SharedTransitionScope?> { null }

internal data class IndexedNavKey(
    val depth: Int,
    val rawKey: String,
) {
    val contentKey: String get() = "$depth:$rawKey"
}

internal fun <T> buildIndexedNavStack(
    backStack: List<T>,
    entryKey: (T) -> Any,
): List<IndexedNavKey> = backStack.mapIndexed { index, item ->
    IndexedNavKey(depth = index + 1, rawKey = entryKey(item).toString())
}

internal fun parseIndexedNavDepth(contentKey: Any?): Int? =
    contentKey?.toString()?.substringBefore(':')?.toIntOrNull()

/**
 * 基于 Jetpack Navigation 3 (`NavDisplay`) + `SharedTransitionLayout` 的声明式路由宿主：
 * - 由官方 `NavDisplay` 统一接管返回栈渲染、预测返回手势与 `SaveableStateHolder` 状态保存；
 * - 顶层自动建立单一 `SharedTransitionLayout` 并向下透传 `LocalSharedTransitionScope`；
 * - 通过深度前缀索引确保同路由多层压栈时 `contentKey` 全局唯一，避免状态保存冲突。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun <T> SmdafNavHost(
    backStack: List<T>,
    entryKey: (T) -> Any,
    onPop: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (entry: T) -> Unit,
) {
    if (backStack.isEmpty()) return

    val existingSharedScope = LocalSharedTransitionScope.current
    if (existingSharedScope == null) {
        SharedTransitionLayout(modifier = modifier) {
            CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                SmdafNavDisplayContent(
                    backStack = backStack,
                    entryKey = entryKey,
                    onPop = onPop,
                    modifier = Modifier.fillMaxSize(),
                    content = content,
                )
            }
        }
    } else {
        SmdafNavDisplayContent(
            backStack = backStack,
            entryKey = entryKey,
            onPop = onPop,
            modifier = modifier,
            content = content,
        )
    }
}

@Composable
private fun <T> SmdafNavDisplayContent(
    backStack: List<T>,
    entryKey: (T) -> Any,
    onPop: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (entry: T) -> Unit,
) {
    val isParentTop = LocalIsTopRoute.current
    val motion = LocalSmdafDesignTokens.current.motion
    val backgroundColor = MaterialTheme.colorScheme.background

    val keyedStack = remember(backStack) { buildIndexedNavStack(backStack, entryKey) }
    val liveEntriesByKey = remember(backStack, keyedStack) {
        keyedStack.zip(backStack).toMap()
    }
    val latestLiveEntries by rememberUpdatedState(liveEntriesByKey)
    val latestTopKey by rememberUpdatedState(keyedStack.last())
    val latestIsParentTop by rememberUpdatedState(isParentTop)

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
            val fallbackEntry = latestLiveEntries[navKey]
            NavEntry(
                key = navKey,
                contentKey = navKey.contentKey,
            ) {
                val resolvedEntry = latestLiveEntries[navKey] ?: fallbackEntry ?: return@NavEntry
                val isTopLayer = navKey == latestTopKey
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(backgroundColor),
                ) {
                    CompositionLocalProvider(LocalIsTopRoute provides (latestIsParentTop && isTopLayer)) {
                        content(resolvedEntry)
                    }
                }
            }
        },
    )
}
