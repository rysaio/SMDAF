package com.smdaf.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.smdaf.app.ui.theme.LocalAppBrightness
import com.smdaf.app.ui.theme.NightSurfaceContainerLow
import com.smdaf.app.ui.theme.brightnessDimOverlay
import com.smdaf.app.ui.theme.computeAppDimOverlayAlpha
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos

private const val SHEET_ENTER_MILLIS = 270
private const val SHEET_EXIT_MILLIS = 200
private const val SHEET_SCRIM_ALPHA = 0.42f
private const val SHEET_DISMISS_FRACTION = 0.28f
private val SHEET_DISMISS_VELOCITY = 1100.dp
private val SHEET_TOP_GAP = 40.dp
private val SHEET_CORNER = 20.dp
private val SHEET_FLOATING_CORNER = 16.dp
private val SHEET_FLOATING_INSET = 10.dp
private val SHEET_OVERSHOOT_PAD = 48.dp
private val YOUTUBE_DARK_SHEET_SURFACE = NightSurfaceContainerLow
private val YOUTUBE_DARK_SHEET_CONTENT = Color(0xFFF1F1F1)

/**
 * 弹出曲线：前程近似匀速巡航，末段快速减速并越过终点一丝，再以余弦阻尼回落卡住。
 * 巡航速度由「巡航段 + 减速段」总位移恰为 `1 + OVERSHOOT` 反推，保证位置与速度连续。
 */
internal object SheetEnterEasing : Easing {
    private const val CRUISE_END = 0.62f
    private const val STOP_END = 0.84f
    private const val OVERSHOOT = 0.015f
    private const val BRAKE = STOP_END - CRUISE_END
    private const val VELOCITY = (1f + OVERSHOOT) / (CRUISE_END + BRAKE / 2f)

    override fun transform(fraction: Float): Float {
        val t = fraction.coerceIn(0f, 1f)
        return when {
            t <= CRUISE_END -> VELOCITY * t
            t <= STOP_END -> {
                val dt = t - CRUISE_END
                VELOCITY * CRUISE_END + VELOCITY * dt - 0.5f * (VELOCITY / BRAKE) * dt * dt
            }
            else -> {
                val u = (t - STOP_END) / (1f - STOP_END)
                1f + OVERSHOOT * (1f + cos(PI.toFloat() * u)) / 2f
            }
        }
    }
}

/** 消失曲线：前段快速加速，随后匀速滑出。 */
internal object SheetExitEasing : Easing {
    private const val ACCEL_END = 0.24f
    private const val VELOCITY = 1f / (1f - ACCEL_END / 2f)

    override fun transform(fraction: Float): Float {
        val t = fraction.coerceIn(0f, 1f)
        return if (t <= ACCEL_END) {
            0.5f * (VELOCITY / ACCEL_END) * t * t
        } else {
            VELOCITY * ACCEL_END / 2f + VELOCITY * (t - ACCEL_END)
        }
    }
}

@Stable
internal class SheetEntry {
    var content: @Composable ColumnScope.() -> Unit by mutableStateOf({})
    var onDismissRequest: () -> Unit by mutableStateOf({})
    var anchorTopPx: Int? by mutableStateOf(null)
    var heightFraction: Float? by mutableStateOf(null)
    var floating: Boolean by mutableStateOf(false)
    var darkSurface: Boolean by mutableStateOf(false)
    var containerColor: Color? by mutableStateOf(null)
    var scrollable: Boolean by mutableStateOf(true)
    var dismissing: Boolean by mutableStateOf(false)
}

/** 应用级底部弹层宿主状态：弹层在根布局同一窗口内绘制，退场期间触控即时透传到底层页面。 */
@Stable
class SmdafSheetHostState {
    internal val entries = mutableStateListOf<SheetEntry>()
}

val LocalSmdafSheetHost = staticCompositionLocalOf<SmdafSheetHostState?> { null }

/**
 * 应用内底部弹层统一入口（单态）：
 * - 默认高度随内容决定，超出可用高度时在面板内滚动（含内部 `LazyColumn` 时可传 `scrollable = false`）；
 * - `anchorTopPx`（根布局坐标）非空时面板顶部对齐该位置并铺满至屏幕底部；
 * - 点遮罩、系统返回或下拉均直接关闭，无半展开中间态；
 * - 调用方以 `if (visible) SmdafBottomSheet(...)` 控制显隐，移除后由宿主播放退场动画。
 */
@Composable
fun SmdafBottomSheet(
    onDismissRequest: () -> Unit,
    anchorTopPx: Int? = null,
    heightFraction: Float? = null,
    floating: Boolean = false,
    darkSurface: Boolean = false,
    containerColor: Color? = null,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val host = checkNotNull(LocalSmdafSheetHost.current) { "SmdafBottomSheet 需置于 SmdafSheetHost 之下" }
    val entry = remember(host) {
        SheetEntry().apply {
            this.content = content
            this.onDismissRequest = onDismissRequest
            this.anchorTopPx = anchorTopPx
            this.heightFraction = heightFraction
            this.floating = floating
            this.darkSurface = darkSurface
            this.containerColor = containerColor
            this.scrollable = scrollable
        }
    }
    DisposableEffect(host, entry) {
        host.entries.add(entry)
        onDispose { entry.dismissing = true }
    }
    SideEffect {
        entry.content = content
        entry.onDismissRequest = onDismissRequest
        entry.anchorTopPx = anchorTopPx
        entry.heightFraction = heightFraction
        entry.floating = floating
        entry.darkSurface = darkSurface
        entry.containerColor = containerColor
        entry.scrollable = scrollable
    }
}

/** 放在根布局最上层、与页面同一坐标系（铺满窗口）的弹层宿主。 */
@Composable
fun SmdafSheetHost(state: SmdafSheetHostState, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize()) {
        state.entries.forEach { entry ->
            key(entry) {
                SheetLayer(entry = entry, onRemoved = { state.entries.remove(entry) })
            }
        }
    }
}

@Stable
private class SheetDragState(private val scope: CoroutineScope) {
    var offset by mutableFloatStateOf(0f)
        private set
    private var settleJob: Job? = null

    /** 返回实际消耗的位移（面板不可上越静止位）。 */
    fun dragBy(delta: Float): Float {
        settleJob?.cancel()
        val previous = offset
        offset = (offset + delta).coerceAtLeast(0f)
        return offset - previous
    }

    fun springBack() {
        settleJob?.cancel()
        settleJob = scope.launch {
            animate(offset, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { value, _ ->
                offset = value
            }
        }
    }

    fun reset() {
        settleJob?.cancel()
        offset = 0f
    }
}

/** 解析底部弹层容器对应前景色，确保明暗模式下未显式指定颜色的文本与图标均继承自面板语义色。 */
internal fun sheetContentColor(colorScheme: ColorScheme): Color =
    colorScheme.contentColorFor(colorScheme.surfaceContainerLow).takeOrElse { colorScheme.onSurface }

@Composable
private fun SheetLayer(entry: SheetEntry, onRemoved: () -> Unit) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val reveal = remember { Animatable(0f) }
    val drag = remember(scope) { SheetDragState(scope) }
    var sheetHeightPx by remember { mutableIntStateOf(0) }
    val dismissing = entry.dismissing
    val measured = sheetHeightPx > 0

    LaunchedEffect(dismissing, measured) {
        if (dismissing) {
            if (sheetHeightPx > 0 && drag.offset > 0f) {
                reveal.snapTo((reveal.value - drag.offset / sheetHeightPx).coerceIn(0f, 1f))
                drag.reset()
            }
            val exitDuration = (SHEET_EXIT_MILLIS * reveal.value.coerceIn(0f, 1f)).toInt().coerceAtLeast(60)
            reveal.animateTo(0f, tween(exitDuration, easing = SheetExitEasing))
            onRemoved()
        } else if (measured) {
            reveal.animateTo(1f, tween(SHEET_ENTER_MILLIS, easing = SheetEnterEasing))
        }
    }
    BackHandler(enabled = !dismissing) { entry.onDismissRequest() }

    val dismissVelocityPx = with(density) { SHEET_DISMISS_VELOCITY.toPx() }
    val settle: (Float) -> Unit = { velocity ->
        if (drag.offset > sheetHeightPx * SHEET_DISMISS_FRACTION || velocity > dismissVelocityPx) {
            entry.onDismissRequest()
        } else {
            drag.springBack()
        }
    }
    val nestedConnection = remember(drag, settle) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (available.y < 0f && drag.offset > 0f) Offset(0f, drag.dragBy(available.y)) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    Offset(0f, drag.dragBy(available.y))
                } else {
                    Offset.Zero
                }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (drag.offset <= 0f) return Velocity.Zero
                settle(available.y)
                return available
            }
        }
    }

    // 遮罩：退场期间不挂任何指针处理，触控即时落到底层页面
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                val shown = reveal.value.coerceIn(0f, 1f)
                val pulled = if (sheetHeightPx > 0) 1f - drag.offset / sheetHeightPx else 1f
                drawRect(Color.Black, alpha = SHEET_SCRIM_ALPHA * shown * pulled.coerceIn(0f, 1f))
            }
            .then(
                if (dismissing) Modifier else Modifier.pointerInput(entry) {
                    detectTapGestures { entry.onDismissRequest() }
                },
            ),
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val containerPx = constraints.maxHeight
        val topLimitPx = WindowInsets.statusBars.getTop(density) + with(density) { SHEET_TOP_GAP.roundToPx() }
        val bottomInsetPx = WindowInsets.navigationBars.union(WindowInsets.ime).getBottom(density)
        val floatingMarginPx = if (entry.floating) with(density) { SHEET_FLOATING_INSET.roundToPx() } else 0
        val anchor = entry.anchorTopPx
        val fraction = entry.heightFraction
        val fixedHeight = fraction != null || anchor != null
        val heightModifier = with(density) {
            when {
                fraction != null -> {
                    val targetPx = ((containerPx * fraction.coerceIn(0.25f, 0.9f)).toInt() -
                        if (entry.floating) (bottomInsetPx + floatingMarginPx) else 0)
                        .coerceAtLeast(160.dp.roundToPx())
                    Modifier.height(targetPx.toDp())
                }
                anchor != null -> {
                    val top = anchor.coerceIn(topLimitPx, (containerPx * 0.68f).toInt())
                    val targetPx = (containerPx - top -
                        if (entry.floating) (bottomInsetPx + floatingMarginPx) else 0)
                        .coerceAtLeast(160.dp.roundToPx())
                    Modifier.height(targetPx.toDp())
                }
                else -> {
                    val maxPx = (containerPx - topLimitPx -
                        if (entry.floating) (bottomInsetPx + floatingMarginPx) else 0)
                        .coerceAtLeast(0)
                    Modifier.heightIn(max = maxPx.toDp())
                }
            }
        }
        val colorScheme = MaterialTheme.colorScheme
        val surfaceColor = entry.containerColor ?: if (entry.darkSurface) YOUTUBE_DARK_SHEET_SURFACE else colorScheme.surfaceContainerLow
        val contentColor = if (entry.darkSurface) YOUTUBE_DARK_SHEET_CONTENT else sheetContentColor(colorScheme)
        val handleColor = if (entry.darkSurface) {
            Color.White.copy(alpha = 0.28f)
        } else {
            colorScheme.onSurfaceVariant.copy(alpha = 0.36f)
        }
        val overshootPadPx = with(density) { SHEET_OVERSHOOT_PAD.toPx() }
        val sheetShape = if (entry.floating) {
            RoundedCornerShape(SHEET_FLOATING_CORNER)
        } else {
            RoundedCornerShape(topStart = SHEET_CORNER, topEnd = SHEET_CORNER)
        }
        val outerPositionModifier = if (entry.floating) {
            Modifier
                .windowInsetsPadding(
                    WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom),
                )
                .padding(horizontal = SHEET_FLOATING_INSET)
                .padding(bottom = SHEET_FLOATING_INSET)
        } else {
            Modifier
        }
        val innerBottomInsetModifier = if (entry.floating) {
            Modifier
        } else {
            Modifier.windowInsetsPadding(
                WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom),
            )
        }
        val appDimAlpha = computeAppDimOverlayAlpha(LocalAppBrightness.current)
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .onSizeChanged { sheetHeightPx = it.height }
                    .graphicsLayer {
                        alpha = if (sheetHeightPx == 0) 0f else 1f
                        translationY = (1f - reveal.value) * sheetHeightPx + drag.offset
                    }
                    .then(outerPositionModifier)
                    .then(heightModifier)
                    // 贴底弹层在越过终点的阻尼段向下补一截同色底，悬浮圆角卡不补底
                    .then(
                        if (entry.floating) Modifier else Modifier.drawBehind {
                            drawRect(surfaceColor, topLeft = Offset(0f, size.height - 1f), size = Size(size.width, overshootPadPx))
                        },
                    )
                    .clip(sheetShape)
                    .brightnessDimOverlay(appDimAlpha)
                    .background(surfaceColor)
                    .then(
                        if (dismissing) Modifier else Modifier
                            .pointerInput(entry) { detectTapGestures { } }
                            .draggable(
                                state = rememberDraggableState { delta -> drag.dragBy(delta) },
                                orientation = Orientation.Vertical,
                                onDragStopped = { velocity -> settle(velocity) },
                            ),
                    )
                    .then(innerBottomInsetModifier),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 10.dp, bottom = 8.dp)
                        .size(width = 36.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(handleColor),
                )
                val scrollModifier = if (entry.scrollable) {
                    Modifier.verticalScroll(rememberScrollState())
                } else {
                    Modifier
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = fixedHeight)
                        .nestedScroll(nestedConnection)
                        .then(scrollModifier),
                    content = entry.content,
                )
            }
        }
    }
}
