package com.smdaf.app.ui.components

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.rememberTransition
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 当前路由层是否位于栈顶，用于防止被覆盖的底层页面拦截返回键或预测返回手势。 */
val LocalIsTopRoute = compositionLocalOf { true }

private data class RouteLayer<T>(
    val entry: T,
    val depth: Int,
    val key: String,
)

private fun <T> routeLayerOf(
    entry: T,
    depth: Int,
    entryKey: (T) -> Any,
): RouteLayer<T> = RouteLayer(
    entry = entry,
    depth = depth,
    key = "$depth:${entryKey(entry)}",
)

/**
 * 基于 Compose 官方 `SeekableTransitionState` + `AnimatedContent` 的声明式推入/退出路由容器：
 * - 不手搓帧驱动动画与触控屏蔽遮罩，过渡期间不冻结触控；
 * - 原生衔接 Android 预测返回跟手拖拽，并通过 `SaveableStateHolder` 保留底层页滚动位置。
 */
@Composable
fun <T> SmdafPushPopHost(
    backStack: List<T>,
    entryKey: (T) -> Any,
    onPop: () -> Unit,
    modifier: Modifier = Modifier,
    enablePredictiveBack: Boolean = true,
    content: @Composable (entry: T) -> Unit,
) {
    if (backStack.isEmpty()) return

    val isParentTop = LocalIsTopRoute.current
    val motion = LocalSmdafDesignTokens.current.motion
    val saveableStateHolder = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()

    val currentTop = routeLayerOf(backStack.last(), backStack.size, entryKey)
    val transitionState = remember { SeekableTransitionState(currentTop) }
    val transition = rememberTransition(transitionState, label = "push-pop-route")
    var knownSaveableKeys by remember { mutableStateOf(emptySet<String>()) }

    val latestBackStack by rememberUpdatedState(backStack)
    val latestOnPop by rememberUpdatedState(onPop)

    PredictiveBackHandler(
        enabled = isParentTop && enablePredictiveBack && backStack.size > 1,
    ) { backEvents ->
        val stack = latestBackStack
        if (stack.size <= 1) return@PredictiveBackHandler
        val under = routeLayerOf(stack[stack.lastIndex - 1], stack.size - 1, entryKey)
        val top = routeLayerOf(stack.last(), stack.size, entryKey)
        var hasMoved = false

        try {
            backEvents.collect { event ->
                val progress = event.progress.coerceIn(0f, 1f)
                if (!hasMoved && progress > 0f) {
                    hasMoved = true
                }
                if (hasMoved) {
                    transitionState.seekTo(fraction = progress, targetState = under)
                }
            }
            if (hasMoved) {
                transitionState.animateTo(under)
            }
            latestOnPop()
        } catch (cancelled: CancellationException) {
            if (hasMoved) {
                scope.launch {
                    transitionState.animateTo(top)
                }
            }
            throw cancelled
        }
    }

    LaunchedEffect(currentTop.key, currentTop.depth) {
        val current = transitionState.currentState
        val target = transitionState.targetState
        if (current.key == currentTop.key && target.key == currentTop.key) {
            return@LaunchedEffect
        }
        if (currentTop.depth == target.depth) {
            transitionState.snapTo(currentTop)
        } else {
            transitionState.animateTo(currentTop)
        }
    }

    val isTransitionIdle = transition.currentState.key == transition.targetState.key
    LaunchedEffect(backStack, isTransitionIdle) {
        val stackKeys = backStack.mapIndexedTo(mutableSetOf()) { index, item ->
            routeLayerOf(item, index + 1, entryKey).key
        }
        if (isTransitionIdle) {
            val staleKeys = knownSaveableKeys - stackKeys
            staleKeys.forEach(saveableStateHolder::removeState)
            knownSaveableKeys = stackKeys
        } else {
            knownSaveableKeys = knownSaveableKeys + stackKeys
        }
    }

    val liveEntriesByKey = backStack.mapIndexed { index, item ->
        routeLayerOf(item, index + 1, entryKey).let { it.key to it.entry }
    }.toMap()
    val backgroundColor = MaterialTheme.colorScheme.background
    transition.AnimatedContent(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor),
        contentKey = { it.key },
        transitionSpec = {
            val slideSpec = motion.navSpring(IntOffset.VisibilityThreshold)
            when {
                targetState.depth > initialState.depth -> {
                    slideInHorizontally(animationSpec = slideSpec) { width -> width } togetherWith
                        (slideOutHorizontally(animationSpec = slideSpec) { width -> -width / 4 } +
                            fadeOut(
                                animationSpec = tween(motion.standardFadeOutMillis),
                                targetAlpha = 0.86f,
                            ))
                }
                targetState.depth < initialState.depth -> {
                    (slideInHorizontally(animationSpec = slideSpec) { width -> -width / 4 } +
                        fadeIn(
                            animationSpec = tween(motion.standardFadeInMillis),
                            initialAlpha = 0.86f,
                        )) togetherWith
                        slideOutHorizontally(animationSpec = slideSpec) { width -> width }
                }
                else -> EnterTransition.None togetherWith ExitTransition.None
            }.apply {
                targetContentZIndex = targetState.depth.toFloat()
            }
        },
    ) { layer ->
        val resolvedEntry = liveEntriesByKey[layer.key] ?: layer.entry
        val isTopLayer = layer.key == currentTop.key
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(backgroundColor),
        ) {
            CompositionLocalProvider(LocalIsTopRoute provides (isParentTop && isTopLayer)) {
                saveableStateHolder.SaveableStateProvider(layer.key) {
                    content(resolvedEntry)
                }
            }
        }
    }
}
