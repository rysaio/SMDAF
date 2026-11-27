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
import androidx.compose.runtime.snapshots.Snapshot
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

internal enum class PushPopLayerRole {
    OCCLUDED_ROOT,
    UNDER,
    TOP,
    IDLE,
}

internal data class PlannedLayer<T>(
    val entry: T,
    val key: Any,
    val role: PushPopLayerRole,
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
 * 规划当前需要挂载的路由层：
 * 始终保持深度 1 的根页面（首页/发现/我的）热态挂载；当被上层页面完全遮挡时标记为 OCCLUDED_ROOT（alpha = 0），
 * 退出视频页或搜索结果页返回根页面时零冷重建、零毛玻璃与高度重测闪烁。
 */
internal fun <T> resolvePushPopMountedLayers(
    rootEntry: T,
    rootKey: Any,
    idleEntry: T,
    idleKey: Any,
    underEntry: T?,
    underKey: Any?,
    topEntry: T?,
    topKey: Any?,
): List<PlannedLayer<T>> {
    if (underEntry != null && underKey != null && topEntry != null && topKey != null) {
        return buildList {
            if (rootKey != underKey && rootKey != topKey) {
                add(PlannedLayer(rootEntry, rootKey, PushPopLayerRole.OCCLUDED_ROOT))
            }
            add(PlannedLayer(underEntry, underKey, PushPopLayerRole.UNDER))
            add(PlannedLayer(topEntry, topKey, PushPopLayerRole.TOP))
        }
    }
    return buildList {
        if (rootKey != idleKey) {
            add(PlannedLayer(rootEntry, rootKey, PushPopLayerRole.OCCLUDED_ROOT))
        }
        add(PlannedLayer(idleEntry, idleKey, PushPopLayerRole.IDLE))
    }
}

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
            Snapshot.withMutableSnapshot {
                predictiveCommittedTopKey = null
                renderedStack = backStack
                activeTransition = null
            }
            progress.snapTo(0f)
            return@LaunchedEffect
        }

        if (backStack.size == prevStack.size) {
            Snapshot.withMutableSnapshot {
                renderedStack = backStack
                if (nextTop.key != prevTop.key) {
                    activeTransition = null
                }
            }
            if (nextTop.key != prevTop.key) {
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
        // 先将进度归零，再原子切换 renderedStack 与 activeTransition，
        // 避免 snapTo 挂起期间先渲染一帧 activeTransition == null 造成目标页全屏闪现。
        progress.snapTo(0f)
        Snapshot.withMutableSnapshot {
            predictiveCommittedTopKey = null
            renderedStack = backStack
            activeTransition = transition
        }

        withFrameNanos { }
        progress.animateTo(
            targetValue = 1f,
            animationSpec = SmdafMotion.navPushPopSpring(visibilityThreshold = 0.0005f),
        )
        if (activeTransition === transition) {
            activeTransition = null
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

    val rootLayer = remember(renderedStack) {
        stackLayerOf(renderedStack.first(), 1, entryKey)
    }
    val mountedLayers = resolvePushPopMountedLayers(
        rootEntry = rootLayer.entry,
        rootKey = rootLayer.key,
        idleEntry = idleLayer.entry,
        idleKey = idleLayer.key,
        underEntry = active?.under?.entry,
        underKey = active?.under?.key,
        topEntry = active?.top?.entry,
        topKey = active?.top?.key,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor)
            .clipToBounds()
            .onSizeChanged { containerWidthPx = it.width },
    ) {
        mountedLayers.forEach { layer ->
            val isOccluded = layer.role == PushPopLayerRole.OCCLUDED_ROOT
            val isUnder = layer.role == PushPopLayerRole.UNDER
            val isTopLayer = layer.role == PushPopLayerRole.IDLE || layer.role == PushPopLayerRole.TOP
            key(layer.key) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(
                            when (layer.role) {
                                PushPopLayerRole.OCCLUDED_ROOT -> -1f
                                PushPopLayerRole.UNDER -> 0f
                                PushPopLayerRole.TOP, PushPopLayerRole.IDLE -> 1f
                            },
                        )
                        .graphicsLayer {
                            alpha = if (isOccluded) 0f else 1f
                            val currentTransition = active
                            translationX = if (currentTransition == null || isOccluded) {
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
                            if (isOccluded) return@drawWithContent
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
                    val blockInput = isOccluded || (active != null && (isUnder || !active.interactive))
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
