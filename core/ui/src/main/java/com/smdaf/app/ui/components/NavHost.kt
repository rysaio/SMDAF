package com.smdaf.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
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
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.OverlayScene
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.scene.rememberSceneState
import androidx.navigation3.ui.NavDisplay
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.navigation.tab
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafMotionTokens
import com.smdaf.app.ui.theme.LocalAppBrightness
import com.smdaf.app.ui.theme.brightnessDimOverlay
import com.smdaf.app.ui.theme.computeAppDimOverlayAlpha

/** 当前路由层是否位于栈顶，用于防止被覆盖的底层页面拦截返回键或继续播放媒体。 */
val LocalIsTopRoute = compositionLocalOf { true }

internal data class IndexedNavKey<T>(
    val depth: Int,
    val rawKey: String,
    val entry: T,
) {
    val contentKey: String get() = "$depth:$rawKey"
}

internal fun <T> buildIndexedNavStack(
    backStack: List<T>,
    entryKey: (T) -> Any,
): List<IndexedNavKey<T>> = backStack.mapIndexed { index, item ->
    IndexedNavKey(depth = index + 1, rawKey = entryKey(item).toString(), entry = item)
}

internal fun parseIndexedNavDepth(contentKey: Any?): Int? =
    contentKey?.toString()?.substringBefore(':')?.toIntOrNull()

/** 解析活跃路由对应的栈深度（1-based）；同路由重入时精确命中栈顶实例，视频退出期间指向下层已激活父页。 */
internal fun resolveActiveNavDepth(backStack: List<AppRoute>, active: AppRoute): Int =
    backStack.indexOfLast { it == active } + 1

internal const val ROUTE_METADATA = "com.smdaf.app.route"

private typealias RouteKey = IndexedNavKey<AppRoute>
private typealias RouteEntry = NavEntry<RouteKey>

/** 视频作为独立覆层。其上打开的 UP 主页等普通子页在同一层内推入、回退。 */
private class VideoOverlayScene(
    override val entries: List<RouteEntry>,
    override val previousEntries: List<RouteEntry>,
    override val overlaidEntries: List<RouteEntry>,
    render: @Composable (List<RouteEntry>) -> Unit,
) : OverlayScene<RouteKey> {
    override val key: Any = entries.first().contentKey
    override val content: @Composable () -> Unit = { key(key) { render(entries) } }

    override fun equals(other: Any?): Boolean =
        other is VideoOverlayScene && entries == other.entries &&
            previousEntries == other.previousEntries && overlaidEntries == other.overlaidEntries

    override fun hashCode(): Int = key.hashCode()
}

internal class VideoOverlayStrategy(
    private val render: @Composable (List<RouteEntry>) -> Unit,
) : SceneStrategy<RouteKey> {
    override fun SceneStrategyScope<RouteKey>.calculateScene(entries: List<RouteEntry>): Scene<RouteKey>? {
        val start = entries.indexOfLast { it.metadata[ROUTE_METADATA] is AppRoute.Video }
        if (start <= 0) return null
        return VideoOverlayScene(entries.drop(start), entries.dropLast(1), entries.take(start), render)
    }
}

internal enum class PageMotion { PUSH, POP, NONE }

internal fun pageMotion(fromDepth: Int?, toDepth: Int?, returning: Boolean, switchingTabs: Boolean): PageMotion = when {
    returning || (fromDepth != null && toDepth != null && toDepth < fromDepth) -> PageMotion.POP
    fromDepth == toDepth && !switchingTabs -> PageMotion.NONE
    else -> PageMotion.PUSH
}

private fun AnimatedContentTransitionScope<Scene<IndexedNavKey<AppRoute>>>.pageTransform(
    returning: Boolean,
    motion: SmdafMotionTokens,
): ContentTransform {
    val from = initialState.entries.lastOrNull()
    val to = targetState.entries.lastOrNull()
    val fromDepth = parseIndexedNavDepth(from?.contentKey)
    val toDepth = parseIndexedNavDepth(to?.contentKey)
    val fromTab = (from?.metadata?.get(ROUTE_METADATA) as? AppRoute)?.tab
    val toTab = (to?.metadata?.get(ROUTE_METADATA) as? AppRoute)?.tab
    val kind = pageMotion(fromDepth, toDepth, returning, fromTab != null && toTab != null && fromTab != toTab)
    val slide = motion.navSpring(IntOffset.VisibilityThreshold)
    return when (kind) {
        PageMotion.POP -> (slideInHorizontally(slide) { -it / 4 } +
            fadeIn(tween(motion.standardFadeInMillis), initialAlpha = 0.86f)) togetherWith
            slideOutHorizontally(slide) { it }
        PageMotion.PUSH -> slideInHorizontally(slide) { it } togetherWith
            (slideOutHorizontally(slide) { -it / 4 } + fadeOut(tween(motion.standardFadeOutMillis), targetAlpha = 0.86f))
        PageMotion.NONE -> EnterTransition.None togetherWith ExitTransition.None
    }
}

@Composable
fun SmdafNavHost(
    backStack: List<AppRoute>,
    active: AppRoute,
    entryKey: (AppRoute) -> Any,
    onPop: () -> Unit,
    bottomBar: @Composable BoxScope.() -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (entry: AppRoute) -> Unit,
) {
    if (backStack.isEmpty()) return

    val isParentTop = LocalIsTopRoute.current
    val motion = LocalSmdafDesignTokens.current.motion
    val backgroundColor = MaterialTheme.colorScheme.background

    val keyedStack = remember(backStack) { buildIndexedNavStack(backStack, entryKey) }
    val activeDepth = remember(backStack, active) { resolveActiveNavDepth(backStack, active) }
    val renderEntry by rememberUpdatedState(content)
    val latestActiveDepth by rememberUpdatedState(activeDepth)
    val latestPop by rememberUpdatedState(onPop)
    val latestIsParentTop by rememberUpdatedState(isParentTop)
    val entries = rememberDecoratedNavEntries(
        backStack = keyedStack,
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        entryProvider = { navKey ->
            val entry = navKey.entry
            NavEntry(
                key = navKey,
                contentKey = navKey.contentKey,
                metadata = mapOf(ROUTE_METADATA to entry),
            ) {
                val isTopLayer = navKey.depth == latestActiveDepth
                val latestIsTopLayer by rememberUpdatedState(isTopLayer)
                val isTransparent = entry is AppRoute.Video
                val dimAlpha = if (isTransparent) 0f else computeAppDimOverlayAlpha(LocalAppBrightness.current)
                // 非透明页面固定承接命中边界（杜绝点击穿透到 overlaidEntries / 上级页面），且在退居非栈顶时于 Initial 阶段拦截残留触控。
                val opaqueTouchBarrier = if (isTransparent) {
                    Modifier
                } else {
                    Modifier
                        .background(backgroundColor)
                        .semantics(mergeDescendants = false) { isTraversalGroup = true }
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (!latestIsTopLayer) event.changes.forEach { it.consume() }
                                }
                            }
                        }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .brightnessDimOverlay(dimAlpha)
                        .then(opaqueTouchBarrier),
                ) {
                    CompositionLocalProvider(
                        LocalIsTopRoute provides (latestIsParentTop && isTopLayer),
                    ) {
                        if (navKey.depth > 1) {
                            // 统一以非预测性 BackHandler 承接返回，避免侧滑返回到一半可拉回的预测性交互动画
                            BackHandler(enabled = latestIsParentTop && isTopLayer) {
                                latestPop()
                            }
                        }
                        renderEntry(entry)
                    }
                }
            }
        },
    )
    val renderPages: @Composable (List<RouteEntry>) -> Unit = remember(motion) {
        { pages ->
            NavDisplay(
                entries = pages,
                onBack = { if (latestIsParentTop) latestPop() },
                modifier = Modifier.fillMaxSize(),
                transitionSpec = { pageTransform(false, motion) },
                popTransitionSpec = { pageTransform(true, motion) },
                predictivePopTransitionSpec = { _ -> EnterTransition.None togetherWith ExitTransition.None },
            )
        }
    }
    val strategies = remember(renderPages) { listOf(VideoOverlayStrategy(renderPages), SinglePaneSceneStrategy()) }
    val scenes = rememberSceneState(entries, strategies, onBack = onPop)
    Box(modifier.fillMaxSize().background(backgroundColor)) {
        // 底栏固定在列表之上，视频始终从它们上方展开。
        renderPages(scenes.overlayScenes.lastOrNull()?.overlaidEntries ?: scenes.entries)
        bottomBar()
        for (overlay in scenes.overlayScenes.asReversed()) overlay.content()
    }
}
