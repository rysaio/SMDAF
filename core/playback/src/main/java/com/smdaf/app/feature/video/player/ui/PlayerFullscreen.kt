package com.smdaf.app.feature.video.player.ui

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Point
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.OrientationEventListener
import android.view.Surface
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay

enum class PlayerFullscreenMode {
    LANDSCAPE,
    PORTRAIT,
}

internal enum class PhysicalOrientation {
    PORTRAIT,
    LANDSCAPE,
}

internal enum class PlayerOrientationOverride {
    NONE,
    /** 用户在横握手机时主动退出全屏，锁定竖屏详情页直至手机转回竖屏。 */
    FORCED_PORTRAIT_DETAIL,
    /** 用户在竖握手机时主动点击进入横向全屏，锁定横向全屏直至手机转到横屏。 */
    FORCED_LANDSCAPE_FULLSCREEN,
}

internal const val SENSOR_ORIENTATION_DEBOUNCE_MS = 180L

internal data class PlayerOrientationState(
    val fullscreenMode: PlayerFullscreenMode? = null,
    val override: PlayerOrientationOverride = PlayerOrientationOverride.NONE,
    val lastPhysicalOrientation: PhysicalOrientation? = null,
) {
    val isFullscreen: Boolean
        get() = fullscreenMode != null

    val isPortraitFullscreen: Boolean
        get() = fullscreenMode == PlayerFullscreenMode.PORTRAIT

    fun onEnterVideoRoute(
        systemAutoRotateEnabled: Boolean,
        currentConfigLandscape: Boolean,
        allowAutoFullscreen: Boolean = true,
    ): PlayerOrientationState = if (allowAutoFullscreen && systemAutoRotateEnabled && currentConfigLandscape) {
        PlayerOrientationState(
            fullscreenMode = PlayerFullscreenMode.LANDSCAPE,
            override = PlayerOrientationOverride.NONE,
            lastPhysicalOrientation = PhysicalOrientation.LANDSCAPE,
        )
    } else {
        PlayerOrientationState(
            fullscreenMode = null,
            override = PlayerOrientationOverride.NONE,
            lastPhysicalOrientation = if (currentConfigLandscape) {
                PhysicalOrientation.LANDSCAPE
            } else {
                PhysicalOrientation.PORTRAIT
            },
        )
    }

    fun onLeaveVideoRoute(): PlayerOrientationState = PlayerOrientationState()

    fun onManualEnterFullscreen(portraitVideo: Boolean): PlayerOrientationState = if (portraitVideo) {
        copy(
            fullscreenMode = PlayerFullscreenMode.PORTRAIT,
            override = PlayerOrientationOverride.NONE,
        )
    } else {
        copy(
            fullscreenMode = PlayerFullscreenMode.LANDSCAPE,
            override = if (lastPhysicalOrientation == PhysicalOrientation.LANDSCAPE) {
                PlayerOrientationOverride.NONE
            } else {
                PlayerOrientationOverride.FORCED_LANDSCAPE_FULLSCREEN
            },
        )
    }

    fun onManualExitFullscreen(currentConfigLandscape: Boolean = false): PlayerOrientationState {
        val physicallyLandscape = lastPhysicalOrientation == PhysicalOrientation.LANDSCAPE ||
            (lastPhysicalOrientation == null && currentConfigLandscape)
        return copy(
            fullscreenMode = null,
            override = if (physicallyLandscape) {
                PlayerOrientationOverride.FORCED_PORTRAIT_DETAIL
            } else {
                PlayerOrientationOverride.NONE
            },
        )
    }

    fun onSensorOrientationChanged(
        physical: PhysicalOrientation,
        systemAutoRotateEnabled: Boolean,
        allowAutoFullscreen: Boolean = true,
    ): PlayerOrientationState {
        val nextOverride = when (override) {
            PlayerOrientationOverride.FORCED_PORTRAIT_DETAIL ->
                if (physical == PhysicalOrientation.PORTRAIT) PlayerOrientationOverride.NONE else override
            PlayerOrientationOverride.FORCED_LANDSCAPE_FULLSCREEN ->
                if (physical == PhysicalOrientation.LANDSCAPE) PlayerOrientationOverride.NONE else override
            PlayerOrientationOverride.NONE -> PlayerOrientationOverride.NONE
        }
        val updated = copy(lastPhysicalOrientation = physical, override = nextOverride)
        if (!systemAutoRotateEnabled || nextOverride != PlayerOrientationOverride.NONE) {
            return updated
        }
        return when (physical) {
            PhysicalOrientation.LANDSCAPE -> when {
                !allowAutoFullscreen -> updated
                fullscreenMode == null || fullscreenMode == PlayerFullscreenMode.PORTRAIT ->
                    updated.copy(fullscreenMode = PlayerFullscreenMode.LANDSCAPE)
                else -> updated
            }
            PhysicalOrientation.PORTRAIT -> when (fullscreenMode) {
                PlayerFullscreenMode.LANDSCAPE -> updated.copy(fullscreenMode = null)
                null, PlayerFullscreenMode.PORTRAIT -> updated
            }
        }
    }
}

/**
 * 将加速度计角度（0..359°）归类为竖握或横握，31..59° / 121..239° / 301..329° 作为迟滞死区与倒置忽略区返回 null。
 */
internal fun classifyPhysicalOrientation(
    degrees: Int,
    naturalOrientationOffsetDegrees: Int = 0,
): PhysicalOrientation? {
    if (degrees < 0) return null
    val normalized = ((degrees + naturalOrientationOffsetDegrees) % 360 + 360) % 360
    return when {
        normalized <= 30 || normalized >= 330 -> PhysicalOrientation.PORTRAIT
        normalized in 60..120 || normalized in 240..300 -> PhysicalOrientation.LANDSCAPE
        else -> null
    }
}

/**
 * 决策 Activity 的 `requestedOrientation`：
 * - 非视频页恢复 `UNSPECIFIED`，完整保留系统页面自由旋转能力；
 * - 视频页非全屏时锁定 `PORTRAIT`，杜绝详情页随重力横向旋转，且横握下退出全屏立即回到竖屏详情；
 * - 视频页全屏时按横/竖全屏锁定对应传感器方向。
 */
internal fun resolveActivityRequestedOrientation(
    isVideoSessionActive: Boolean,
    fullscreenMode: PlayerFullscreenMode?,
): Int = when {
    !isVideoSessionActive -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    fullscreenMode == PlayerFullscreenMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    fullscreenMode == PlayerFullscreenMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
}

/** 应用级视频全屏与方向协调器，供 SmdafApp 持有以在全屏切集期间零闪烁保持全屏状态。 */
@Stable
class PlayerFullscreenController {
    internal var state by mutableStateOf(PlayerOrientationState())
        private set

    val fullscreenMode: PlayerFullscreenMode?
        get() = state.fullscreenMode

    val isFullscreen: Boolean
        get() = state.isFullscreen

    val isPortraitFullscreen: Boolean
        get() = state.isPortraitFullscreen

    fun enterFullscreen(portraitVideo: Boolean) {
        state = state.onManualEnterFullscreen(portraitVideo)
    }

    fun exitFullscreen(currentConfigLandscape: Boolean = false) {
        state = state.onManualExitFullscreen(currentConfigLandscape)
    }

    internal fun onEnterVideoRoute(
        systemAutoRotateEnabled: Boolean,
        currentConfigLandscape: Boolean,
        allowAutoFullscreen: Boolean,
    ) {
        state = state.onEnterVideoRoute(
            systemAutoRotateEnabled = systemAutoRotateEnabled,
            currentConfigLandscape = currentConfigLandscape,
            allowAutoFullscreen = allowAutoFullscreen,
        )
    }

    internal fun onLeaveVideoRoute() {
        state = state.onLeaveVideoRoute()
    }

    internal fun onSensorOrientationSettled(
        physical: PhysicalOrientation,
        systemAutoRotateEnabled: Boolean,
        allowAutoFullscreen: Boolean,
    ) {
        state = state.onSensorOrientationChanged(
            physical = physical,
            systemAutoRotateEnabled = systemAutoRotateEnabled,
            allowAutoFullscreen = allowAutoFullscreen,
        )
    }
}

@Composable
fun rememberPlayerFullscreenController(): PlayerFullscreenController =
    remember { PlayerFullscreenController() }

/**
 * 应用根部视频方向与全屏沉浸式系统栏托管：
 * - 非视频页释放 `SCREEN_ORIENTATION_UNSPECIFIED`，保留页面自由旋转；
 * - 视频页内监听系统自动旋转开关与物理陀螺仪/加速度计，横握自动切横向全屏、转回竖握自动回竖屏详情；
 * - 横握下点击退出全屏立即回到竖屏详情并抑制同方向重复触发，直至手机转回竖屏后恢复自动感应；
 * - 全屏状态下切换视频时组件不销毁，全屏方向与沉浸式系统栏零闪烁持续保持。
 */
@Composable
fun PlayerFullscreenHost(
    controller: PlayerFullscreenController,
    isVideoRoute: Boolean,
    holdVideoOrientation: Boolean = isVideoRoute,
    allowAutoFullscreen: Boolean = true,
    onWillExitFullscreen: () -> Unit = {},
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val configuration = LocalConfiguration.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isConfigLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    var systemAutoRotate by remember(context) { mutableStateOf(readSystemAutoRotate(context)) }
    var rawPhysicalOrientation by remember { mutableStateOf<PhysicalOrientation?>(null) }
    val routeTracker = remember { VideoRouteTracker() }

    // 路由进入/离开视频页时同步状态：从横屏普通页直接点进视频且开启系统自动旋转时一步进入横向全屏
    if (isVideoRoute != routeTracker.wasVideoRoute) {
        routeTracker.wasVideoRoute = isVideoRoute
        if (isVideoRoute) {
            val latestAutoRotate = readSystemAutoRotate(context)
            systemAutoRotate = latestAutoRotate
            rawPhysicalOrientation = null
            controller.onEnterVideoRoute(
                systemAutoRotateEnabled = latestAutoRotate,
                currentConfigLandscape = isConfigLandscape,
                allowAutoFullscreen = allowAutoFullscreen,
            )
        } else {
            rawPhysicalOrientation = null
            controller.onLeaveVideoRoute()
        }
    }

    // 监听系统「自动旋转」快捷开关实时变更
    DisposableEffect(context, isVideoRoute) {
        if (!isVideoRoute) return@DisposableEffect onDispose {}
        systemAutoRotate = readSystemAutoRotate(context)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                systemAutoRotate = readSystemAutoRotate(context)
            }
        }
        val uri = Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION)
        val registered = runCatching {
            context.contentResolver.registerContentObserver(uri, false, observer)
            true
        }.getOrDefault(false)
        onDispose {
            if (registered) {
                runCatching { context.contentResolver.unregisterContentObserver(observer) }
            }
        }
    }

    // 仅在视频页且前台恢复态启用物理方向传感器监听，避免后台耗电
    val naturalOffsetDegrees = remember(activity) {
        activity?.let(::naturalOrientationOffsetDegrees) ?: 0
    }
    DisposableEffect(context, isVideoRoute, lifecycleOwner, naturalOffsetDegrees) {
        if (!isVideoRoute) return@DisposableEffect onDispose {}
        val listener = object : OrientationEventListener(context.applicationContext) {
            override fun onOrientationChanged(orientation: Int) {
                val classified = classifyPhysicalOrientation(orientation, naturalOffsetDegrees) ?: return
                if (rawPhysicalOrientation != classified) {
                    rawPhysicalOrientation = classified
                }
            }
        }
        val enableIfSupported = {
            if (listener.canDetectOrientation()) listener.enable()
        }
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            enableIfSupported()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    systemAutoRotate = readSystemAutoRotate(context)
                    enableIfSupported()
                }
                Lifecycle.Event.ON_PAUSE -> listener.disable()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            listener.disable()
        }
    }

    // 物理方向防抖提交（180ms 稳定后触发自动横屏全屏 / 回竖屏详情，或解除手动覆盖锁）
    val latestAutoRotate by rememberUpdatedState(systemAutoRotate)
    val latestAllowAutoFullscreen by rememberUpdatedState(allowAutoFullscreen)
    val latestOnWillExitFullscreen by rememberUpdatedState(onWillExitFullscreen)
    LaunchedEffect(isVideoRoute, rawPhysicalOrientation) {
        val candidate = rawPhysicalOrientation ?: return@LaunchedEffect
        if (!isVideoRoute) return@LaunchedEffect
        delay(SENSOR_ORIENTATION_DEBOUNCE_MS)
        val wasFullscreen = controller.isFullscreen
        val predicted = controller.state.onSensorOrientationChanged(
            physical = candidate,
            systemAutoRotateEnabled = latestAutoRotate,
            allowAutoFullscreen = latestAllowAutoFullscreen,
        )
        if (wasFullscreen && !predicted.isFullscreen) {
            latestOnWillExitFullscreen()
        }
        controller.onSensorOrientationSettled(
            physical = candidate,
            systemAutoRotateEnabled = latestAutoRotate,
            allowAutoFullscreen = latestAllowAutoFullscreen,
        )
    }

    // 在视频页内打开系统自动旋转开关时，若手机本就横握则立刻响应
    LaunchedEffect(isVideoRoute, systemAutoRotate, allowAutoFullscreen) {
        if (!isVideoRoute || !systemAutoRotate) return@LaunchedEffect
        val settled = controller.state.lastPhysicalOrientation ?: rawPhysicalOrientation ?: return@LaunchedEffect
        val wasFullscreen = controller.isFullscreen
        val predicted = controller.state.onSensorOrientationChanged(
            physical = settled,
            systemAutoRotateEnabled = true,
            allowAutoFullscreen = allowAutoFullscreen,
        )
        if (wasFullscreen && !predicted.isFullscreen) {
            latestOnWillExitFullscreen()
        }
        controller.onSensorOrientationSettled(
            physical = settled,
            systemAutoRotateEnabled = true,
            allowAutoFullscreen = allowAutoFullscreen,
        )
    }

    // 统一驱动 Activity 方向：全屏切集期间目标方向不变，零重新锁定与闪烁
    val targetOrientation = resolveActivityRequestedOrientation(
        isVideoSessionActive = holdVideoOrientation,
        fullscreenMode = if (isVideoRoute) controller.fullscreenMode else null,
    )
    LaunchedEffect(activity, targetOrientation) {
        if (activity != null && activity.requestedOrientation != targetOrientation) {
            activity.requestedOrientation = targetOrientation
        }
    }
    DisposableEffect(activity) {
        onDispose {
            if (activity != null && activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    // 统一驱动全屏沉浸式系统栏与刘海短边延伸（仅按 Boolean 键控，横/竖全屏互切不反复显隐系统栏）
    PlayerFullscreenSystemBars(fullscreen = isVideoRoute && controller.isFullscreen)
}

@Composable
private fun PlayerFullscreenSystemBars(fullscreen: Boolean) {
    val activity = LocalActivity.current
    val view = LocalView.current
    DisposableEffect(activity, view, fullscreen) {
        if (activity == null || !fullscreen) return@DisposableEffect onDispose {}
        val window = activity.window
        val controller = WindowCompat.getInsetsController(window, view)
        val insets = ViewCompat.getRootWindowInsets(view)
        val systemBars = WindowInsetsCompat.Type.systemBars()
        val statusWasVisible = insets?.isVisible(WindowInsetsCompat.Type.statusBars()) != false
        val navWasVisible = insets?.isVisible(WindowInsetsCompat.Type.navigationBars()) != false
        val lightNavigation = controller.isAppearanceLightNavigationBars
        val previousBehavior = controller.systemBarsBehavior
        val previousCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode
        } else {
            0
        }

        var changedCutoutMode = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            previousCutoutMode == WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        ) {
            changedCutoutMode = true
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        controller.isAppearanceLightNavigationBars = false
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(systemBars)
        onDispose {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && changedCutoutMode) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = previousCutoutMode
                }
            }
            controller.isAppearanceLightNavigationBars = lightNavigation
            controller.systemBarsBehavior = previousBehavior
            if (statusWasVisible) controller.show(WindowInsetsCompat.Type.statusBars())
            if (navWasVisible) controller.show(WindowInsetsCompat.Type.navigationBars())
        }
    }
}

/** 独立预览或未由根容器托管时的单页全屏兜底实现。 */
@Composable
fun PlayerFullscreen(portrait: Boolean?, onExit: () -> Unit) {
    val activity = LocalActivity.current
    BackHandler(enabled = portrait != null, onBack = onExit)
    PlayerFullscreenSystemBars(fullscreen = portrait != null)
    DisposableEffect(activity, portrait) {
        if (activity == null || portrait == null) return@DisposableEffect onDispose {}
        val previousOrientation = activity.requestedOrientation
        activity.requestedOrientation = if (portrait) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        onDispose {
            activity.requestedOrientation = previousOrientation
        }
    }
}

private class VideoRouteTracker(var wasVideoRoute: Boolean = false)

private fun readSystemAutoRotate(context: Context): Boolean = runCatching {
    Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
}.getOrDefault(false)

private fun naturalOrientationOffsetDegrees(activity: Activity): Int {
    val rotation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        activity.display?.rotation
    } else {
        @Suppress("DEPRECATION")
        activity.windowManager.defaultDisplay?.rotation
    } ?: Surface.ROTATION_0
    val isDisplayLandscape = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val bounds = activity.windowManager.maximumWindowMetrics.bounds
        bounds.width() > bounds.height()
    } else {
        val size = Point()
        @Suppress("DEPRECATION")
        activity.windowManager.defaultDisplay?.getRealSize(size)
        if (size.x > 0 && size.y > 0) {
            size.x > size.y
        } else {
            activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        }
    }
    val naturallyLandscape =
        ((rotation == Surface.ROTATION_0 || rotation == Surface.ROTATION_180) && isDisplayLandscape) ||
            ((rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) && !isDisplayLandscape)
    return if (naturallyLandscape) 90 else 0
}
