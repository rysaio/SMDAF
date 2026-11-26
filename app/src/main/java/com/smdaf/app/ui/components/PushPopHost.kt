package com.smdaf.app.ui.components

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.smdaf.app.ui.designsystem.SmdafMotion
import com.smdaf.app.ui.designsystem.computePushPopParallaxTransform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 当前路由层是否位于栈顶，用于防止被覆盖的底层页面拦截返回键或预测返回手势。 */
val LocalIsTopRoute = compositionLocalOf { true }

private data class StackLayer<T>(
    val entry: T,
    val key: Any,
)

private data class ActivePushPopTransition<T>(
    val under: StackLayer<T>,
    val top: StackLayer<T>,
    val isPop: Boolean,
    val interactive: Boolean,
)

private fun <T> stackLayerOf(
    entry: T,
    depth: Int,
    entryKey: (T) -> Any,
): StackLayer<T> = StackLayer(
    entry = entry,
    key = "$depth:${entryKey(entry)}",
)

/**
 * 统一视差推入/退出路由容器：
 * - 严格锁定层级（底层页 zIndex = 0f、顶层页 zIndex = 1f），杜绝同深度换页后退出层级翻转；
 * - 退出时右侧原页 0 -> +W，左侧外面页 -0.28W -> 0，同向向右且外面页速率恒为原页 0.28 倍；
 * - 支持 Android 预测返回跟手拖拽与取消回弹，并通过 SaveableStateHolder 保留底层页滚动位置。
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
    val saveableStateHolder = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var containerWidthPx by remember { mutableIntStateOf(0) }
    var renderedStack by remember { mutableStateOf(backStack) }
    var activeTransition by remember { mutableStateOf<ActivePushPopTransition<T>?>(null) }
    var predictiveCommittedTopKey by remember { mutableStateOf<Any?>(null) }
    var knownSaveableKeys by remember { mutableStateOf(emptySet<Any>()) }
    var reboundJob by remember { mutableStateOf<Job?>(null) }
    val progress = remember { Animatable(0f) }

    val latestBackStack by rememberUpdatedState(backStack)
    val latestOnPop by rememberUpdatedState(onPop)

    PredictiveBackHandler(
        enabled = isParentTop && enablePredictiveBack && backStack.size > 1,
    ) { backEvents ->
        reboundJob?.cancel()
        val stack = latestBackStack
        if (stack.size <= 1) return@PredictiveBackHandler
        val under = stackLayerOf(stack[stack.lastIndex - 1], stack.size - 1, entryKey)
        val top = stackLayerOf(stack.last(), stack.size, entryKey)
        var gestureTransition: ActivePushPopTransition<T>? = null
        var hasMoved = false

        try {
            backEvents.collect { event ->
                val mapped = event.progress.coerceIn(0f, 1f)
                if (!hasMoved && mapped > 0.001f) {
                    hasMoved = true
                    val next = ActivePushPopTransition(
                        under = under,
                        top = top,
                        isPop = true,
                        interactive = true,
                    )
                    gestureTransition = next
                    progress.snapTo(mapped)
                    activeTransition = next
                } else if (hasMoved) {
                    progress.snapTo(mapped)
                }
            }

            val active = gestureTransition
            if (hasMoved && active != null) {
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = SmdafMotion.navPushPopSpring(visibilityThreshold = 0.0005f),
                )
                predictiveCommittedTopKey = under.key
                latestOnPop()
            } else {
                latestOnPop()
            }
        } catch (cancelled: CancellationException) {
            val active = gestureTransition
            if (hasMoved && active != null && activeTransition === active) {
                reboundJob = scope.launch {
                    try {
                        progress.animateTo(
                            targetValue = 0f,
                            animationSpec = SmdafMotion.navPushPopSpring(visibilityThreshold = 0.0005f),
                        )
                    } finally {
                        if (activeTransition === active) {
                            activeTransition = null
                        }
                    }
                }
            }
            throw cancelled
        }
    }

    LaunchedEffect(backStack) {
        val prevStack = renderedStack
        if (backStack == prevStack) return@LaunchedEffect

        val prevTop = stackLayerOf(prevStack.last(), prevStack.size, entryKey)
        val nextTop = stackLayerOf(backStack.last(), backStack.size, entryKey)

        if (predictiveCommittedTopKey != null && predictiveCommittedTopKey == nextTop.key) {
            predictiveCommittedTopKey = null
            renderedStack = backStack
            activeTransition = null
            progress.snapTo(0f)
            return@LaunchedEffect
        }

        if (backStack.size == prevStack.size) {
            renderedStack = backStack
            if (nextTop.key != prevTop.key) {
                activeTransition = null
                progress.snapTo(0f)
            }
            return@LaunchedEffect
        }

        val isPop = backStack.size < prevStack.size
        val transition = if (isPop) {
            ActivePushPopTransition(
                under = nextTop,
                top = prevTop,
                isPop = true,
                interactive = false,
            )
        } else {
            ActivePushPopTransition(
                under = prevTop,
                top = nextTop,
                isPop = false,
                interactive = false,
            )
        }

        reboundJob?.cancel()
        predictiveCommittedTopKey = null
        renderedStack = backStack
        progress.snapTo(0f)
        activeTransition = transition

        try {
            withFrameNanos { }
            progress.animateTo(
                targetValue = 1f,
                animationSpec = SmdafMotion.navPushPopSpring(visibilityThreshold = 0.0005f),
            )
        } finally {
            if (activeTransition === transition) {
                activeTransition = null
            }
        }
    }

    val active = activeTransition
    val idleLayer = remember(backStack, renderedStack, active) {
        val prevTop = stackLayerOf(renderedStack.last(), renderedStack.size, entryKey)
        val incomingTop = stackLayerOf(backStack.last(), backStack.size, entryKey)
        if (active == null && backStack.size == renderedStack.size && incomingTop.key == prevTop.key) {
            incomingTop
        } else {
            prevTop
        }
    }

    LaunchedEffect(renderedStack, active) {
        val currentStackKeys = renderedStack.mapIndexedTo(mutableSetOf()) { index, item ->
            stackLayerOf(item, index + 1, entryKey).key
        }
        val activeKeys = buildSet {
            addAll(currentStackKeys)
            active?.let {
                add(it.under.key)
                add(it.top.key)
            }
        }
        if (active == null) {
            val staleKeys = knownSaveableKeys - currentStackKeys
            staleKeys.forEach { staleKey ->
                saveableStateHolder.removeState(staleKey)
            }
            knownSaveableKeys = currentStackKeys
        } else {
            knownSaveableKeys = knownSaveableKeys + activeKeys
        }
    }

    val shadowWidthDp = 16.dp
    val shadowWidthPx = with(density) { shadowWidthDp.toPx() }
    val backgroundColor = MaterialTheme.colorScheme.background
    val isDark = backgroundColor.luminance() < 0.5f
    val maxEdgeShadowAlpha = if (isDark) 0.34f else 0.14f
    val edgeShadowBrush = remember(isDark) {
        Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                Color.Black.copy(alpha = maxEdgeShadowAlpha),
            ),
        )
    }

    val visibleLayers = if (active == null) {
        listOf(idleLayer)
    } else {
        listOf(active.under, active.top)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor)
            .clipToBounds()
            .onSizeChanged { containerWidthPx = it.width },
    ) {
        visibleLayers.forEach { layer ->
            val isUnder = active != null && layer.key == active.under.key
            val isTopLayer = active == null || layer.key == active.top.key
            key(layer.key) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(if (isUnder) 0f else 1f)
                        .graphicsLayer {
                            val currentTransition = active
                            translationX = if (currentTransition == null) {
                                0f
                            } else {
                                val transform = computePushPopParallaxTransform(
                                    progress = progress.value,
                                    isPop = currentTransition.isPop,
                                    widthPx = containerWidthPx.toFloat(),
                                )
                                if (isUnder) transform.underOffsetX else transform.topOffsetX
                            }
                        }
                        .background(backgroundColor)
                        .drawWithContent {
                            drawContent()
                            val currentTransition = active
                            if (currentTransition != null && isUnder) {
                                val scrimAlpha = computePushPopParallaxTransform(
                                    progress = progress.value,
                                    isPop = currentTransition.isPop,
                                    widthPx = containerWidthPx.toFloat(),
                                ).underScrimAlpha
                                if (scrimAlpha > 0.001f) {
                                    drawRect(Color.Black.copy(alpha = scrimAlpha))
                                }
                            }
                        },
                ) {
                    CompositionLocalProvider(LocalIsTopRoute provides (isParentTop && isTopLayer)) {
                        saveableStateHolder.SaveableStateProvider(layer.key) {
                            content(layer.entry)
                        }
                    }
                    val blockInput = active != null && (isUnder || !active.interactive)
                    if (blockInput) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .blockTouchDuringTransition(),
                        )
                    }
                }
            }
        }

        if (active != null) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(shadowWidthDp)
                    .zIndex(0.5f)
                    .graphicsLayer {
                        val transform = computePushPopParallaxTransform(
                            progress = progress.value,
                            isPop = active.isPop,
                            widthPx = containerWidthPx.toFloat(),
                        )
                        translationX = transform.topOffsetX - shadowWidthPx
                        alpha = transform.topEdgeShadowAlpha
                    }
                    .background(edgeShadowBrush),
            )
        }
    }
}

private fun Modifier.blockTouchDuringTransition(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            event.changes.forEach { it.consume() }
        }
    }
}
