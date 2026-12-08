package com.smdaf.app.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** 紧凑底栏固定内容高度（不含系统导航栏安全区）。 */
val ROOT_BOTTOM_BAR_HEIGHT: Dp = 44.dp

/**
 * 依据列表竖向滚动增量计算底栏显隐与防抖累计值：
 * - 位于列表顶部时强制显示底栏；
 * - 向下浏览（`deltaY < 0`）累计超过阈值则隐藏底栏；
 * - 向上回看（`deltaY > 0`）累计超过阈值则显示底栏；
 * - 反向滚动时重置累计值，保证上划立即响应。
 */
internal fun resolveBottomBarVisibility(
    currentVisible: Boolean,
    accumulatedDeltaPx: Float,
    deltaY: Float,
    isAtTop: Boolean,
    thresholdPx: Float,
): Pair<Boolean, Float> {
    if (isAtTop) return true to 0f
    if (deltaY == 0f || thresholdPx <= 0f) return currentVisible to accumulatedDeltaPx
    val sameDirection = (accumulatedDeltaPx >= 0f && deltaY > 0f) ||
        (accumulatedDeltaPx <= 0f && deltaY < 0f)
    val nextAccumulated = if (sameDirection) accumulatedDeltaPx + deltaY else deltaY
    return when {
        nextAccumulated <= -thresholdPx -> false to 0f
        nextAccumulated >= thresholdPx -> true to 0f
        else -> currentVisible to nextAccumulated
    }
}

/**
 * 依据列表首项索引与偏移判定顶部头像栏是否进入收缩态（离散布尔，避免滚动期间逐像素触发重组与重排）：
 * - 离开首项（`firstVisibleItemIndex > 0`）或首项偏移超过 `thresholdPx` 时返回 `true`；
 * - 位于顶部 `<= thresholdPx` 内返回 `false`。
 */
fun shouldCollapseTopBar(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    thresholdPx: Float,
): Boolean {
    if (firstVisibleItemIndex > 0) return true
    val effectiveThreshold = thresholdPx.coerceAtLeast(0f)
    return firstVisibleItemScrollOffset > effectiveThreshold
}

/**
 * 零延迟双击检测器：
 * 首次点击立即放行（不引入 `combinedClickable` 的 300ms 单击等待），
 * 若窗口期内再次点击同一目标则返回 `true` 并重置计数，避免三连击重复触发。
 */
class DoubleTapTracker(
    private val windowMillis: Long = 320L,
) {
    private var lastKey: String? = null
    private var lastTapMillis: Long = 0L

    fun registerTap(key: String, nowMillis: Long): Boolean {
        val elapsed = nowMillis - lastTapMillis
        if (lastKey == key && elapsed in 1L..windowMillis) {
            lastKey = null
            lastTapMillis = 0L
            return true
        }
        lastKey = key
        lastTapMillis = nowMillis
        return false
    }
}

/**
 * 根页与关注页共享的上下栏显隐和主页键回顶刷新状态。
 */
@Stable
class FeedChromeState {
    var autoCollapseBars: Boolean by mutableStateOf(false)
        private set

    var topBarCollapsed: Boolean by mutableStateOf(false)
        private set

    var bottomBarVisible: Boolean by mutableStateOf(true)
        private set

    /** 关注页列表是否已下滑越过首个视频顶部（独立于上下边栏自动收回开关）。 */
    var followingPastFirstVideo: Boolean by mutableStateOf(false)
        private set

    /** 关注页下滑收回 UP 栏后，通过单击顶栏「关注」键手动切换初始态弹出/缩回。 */
    var followingStripManualExpanded: Boolean by mutableStateOf(false)
        private set

    /** 首页横向二级页：0 = 发现，1 = 关注。 */
    var homePage: Int by mutableIntStateOf(1)
        private set

    var homeReselectNonce: Int by mutableIntStateOf(0)
        private set

    var bottomBarReturnRevealNonce: Int by mutableIntStateOf(0)
        private set

    private var accumulatedDeltaPx: Float by mutableFloatStateOf(0f)
    private var stripDismissDeltaPx: Float by mutableFloatStateOf(0f)

    fun updateAutoCollapseBars(enabled: Boolean) {
        if (autoCollapseBars == enabled) return
        autoCollapseBars = enabled
        if (!enabled) {
            bottomBarVisible = true
            accumulatedDeltaPx = 0f
        }
    }

    fun updateHomePage(page: Int) {
        if (homePage != page) homePage = page
    }

    fun updateTopBarCollapsed(collapsed: Boolean) {
        if (topBarCollapsed != collapsed) {
            topBarCollapsed = collapsed
        }
    }

    fun updateFollowingPastFirstVideo(pastFirstVideo: Boolean) {
        if (followingPastFirstVideo != pastFirstVideo) {
            followingPastFirstVideo = pastFirstVideo
        }
        if (!pastFirstVideo && followingStripManualExpanded) {
            followingStripManualExpanded = false
            stripDismissDeltaPx = 0f
        }
    }

    fun toggleFollowingStripManualExpanded() {
        if (!followingPastFirstVideo) {
            followingStripManualExpanded = false
            stripDismissDeltaPx = 0f
            return
        }
        val next = !followingStripManualExpanded
        followingStripManualExpanded = next
        stripDismissDeltaPx = 0f
        if (next) {
            showBottomBar()
        }
    }

    fun collapseFollowingStripManual() {
        followingStripManualExpanded = false
        stripDismissDeltaPx = 0f
    }

    fun onVerticalScrollDelta(
        deltaY: Float,
        isAtTop: Boolean,
        thresholdPx: Float,
    ) {
        if (followingStripManualExpanded) {
            when {
                isAtTop -> {
                    followingStripManualExpanded = false
                    stripDismissDeltaPx = 0f
                }
                deltaY < 0f && thresholdPx > 0f -> {
                    stripDismissDeltaPx += deltaY
                    if (stripDismissDeltaPx <= -thresholdPx) {
                        followingStripManualExpanded = false
                        stripDismissDeltaPx = 0f
                    }
                }
                deltaY > 0f -> {
                    stripDismissDeltaPx = 0f
                }
            }
        }
        if (!autoCollapseBars) {
            bottomBarVisible = true
            accumulatedDeltaPx = 0f
            return
        }
        val (nextVisible, nextAccumulated) = resolveBottomBarVisibility(
            currentVisible = bottomBarVisible,
            accumulatedDeltaPx = accumulatedDeltaPx,
            deltaY = deltaY,
            isAtTop = isAtTop,
            thresholdPx = thresholdPx,
        )
        bottomBarVisible = nextVisible
        accumulatedDeltaPx = nextAccumulated
    }

    fun showBottomBar() {
        bottomBarVisible = true
        accumulatedDeltaPx = 0f
    }

    /** 回到最外层首页时确保底栏可见并触发一次自底部均匀滑出，表明已处于顶层页面。 */
    fun revealBottomBarFromReturn() {
        bottomBarVisible = true
        accumulatedDeltaPx = 0f
        bottomBarReturnRevealNonce += 1
    }

    /** 点击底栏当前首页键：留在当前二级页，由宿主决定回顶或刷新。 */
    fun requestHomeReselect() {
        topBarCollapsed = false
        bottomBarVisible = true
        followingStripManualExpanded = false
        accumulatedDeltaPx = 0f
        stripDismissDeltaPx = 0f
        homeReselectNonce += 1
    }
}

/**
 * 创建不拦截手势消费的 `NestedScrollConnection`，仅旁路观测列表滚动方向以驱动底栏显隐，
 * 由列表自身处理惯性滑行。
 */
@Composable
fun rememberFeedChromeNestedScroll(
    chromeState: FeedChromeState?,
    isAtTopProvider: () -> Boolean,
    thresholdDp: Dp = 22.dp,
): NestedScrollConnection {
    val thresholdPx = with(LocalDensity.current) { thresholdDp.toPx() }
    return remember(chromeState, thresholdPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (chromeState != null && available.y != 0f) {
                    chromeState.onVerticalScrollDelta(
                        deltaY = available.y,
                        isAtTop = isAtTopProvider(),
                        thresholdPx = thresholdPx,
                    )
                }
                return Offset.Zero
            }
        }
    }
}

/** 判定手势位移是否已明确进入水平滑动（超出 touchSlop 且横向位移大于纵向位移）。 */
internal fun isHorizontalSlopExceeded(
    totalDx: Float,
    totalDy: Float,
    touchSlop: Float,
): Boolean {
    if (touchSlop < 0f) return false
    val absDx = abs(totalDx)
    val absDy = abs(totalDy)
    return absDx > touchSlop && absDx > absDy
}

/**
 * 纯竖向列表水平滑动防误触守卫：
 * 当列表外无横向 Pager 时，若手指横向滑动超过系统 `touchSlop`，在 `PointerEventPass.Initial` 阶段消费后续移动与抬手事件，
 * 避免全宽卡片内的 `clickable` 在抬手时把左右滑动误判为点击；不影响正常单击与竖向滚动/下拉刷新。
 */
internal fun Modifier.consumeHorizontalDragToPreventClick(): Modifier = pointerInput(Unit) {
    val touchSlop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var totalDx = 0f
        var totalDy = 0f
        var horizontalLocked = false
        var verticalLocked = false
        val pointerId = down.id
        while (true) {
            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
            if (!change.pressed) {
                if (horizontalLocked) {
                    change.consume()
                }
                break
            }
            val delta = change.position - change.previousPosition
            totalDx += delta.x
            totalDy += delta.y
            if (!horizontalLocked && !verticalLocked) {
                if (isHorizontalSlopExceeded(totalDx, totalDy, touchSlop)) {
                    horizontalLocked = true
                } else if (abs(totalDy) > touchSlop && abs(totalDy) >= abs(totalDx)) {
                    verticalLocked = true
                }
            }
            if (horizontalLocked) {
                change.consume()
            }
        }
    }
}
