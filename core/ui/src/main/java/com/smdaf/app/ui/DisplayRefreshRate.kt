package com.smdaf.app.ui

import android.app.Activity
import android.os.Build
import android.view.Display
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class DisplayModeSpec(
    val modeId: Int,
    val physicalWidth: Int,
    val physicalHeight: Int,
    val refreshRate: Float,
)

/**
 * 仅在同一物理分辨率下选择设备支持的最高刷新率模式（如 60 / 90 / 120 / 144Hz），
 * 避免降分辨率换高刷。
 */
internal fun selectPreferredDisplayMode(
    currentWidth: Int,
    currentHeight: Int,
    modes: List<DisplayModeSpec>,
): DisplayModeSpec? = modes
    .asSequence()
    .filter { it.physicalWidth == currentWidth && it.physicalHeight == currentHeight }
    .maxByOrNull { it.refreshRate }

/**
 * 面向高帧率视频播放（如 50 / 59.94 / 60 / 120fps）的同分辨率刷新率协商：
 * - 优先选择视频帧率的整数倍中最高的刷新率模式（例如 60fps 视频在 144/120/60Hz 机型选 120Hz，在 90/60Hz 机型选 60Hz），
 *   彻底消除 90Hz/144Hz 播放 60fps 时的 3:2 帧步进抖动，同时在 120Hz 机型零切换保持高刷 UI；
 * - 对常规低帧率（< 48fps）或无整倍数模式时自动回退至最高刷新率模式，避免切屏闪烁。
 */
internal fun selectPlaybackDisplayMode(
    currentWidth: Int,
    currentHeight: Int,
    videoFrameRate: Float,
    modes: List<DisplayModeSpec>,
): DisplayModeSpec? {
    val sameResolution = modes.filter {
        it.physicalWidth == currentWidth && it.physicalHeight == currentHeight
    }
    if (sameResolution.isEmpty()) return null
    if (!videoFrameRate.isFinite() || videoFrameRate < HIGH_FPS_THRESHOLD) {
        return sameResolution.maxByOrNull { it.refreshRate }
    }
    val integerMultiples = sameResolution.filter { mode ->
        isNearRefreshRateMultiple(mode.refreshRate, videoFrameRate)
    }
    return (integerMultiples.ifEmpty { sameResolution }).maxByOrNull { it.refreshRate }
}

internal fun isNearRefreshRateMultiple(
    displayRefreshRate: Float,
    videoFrameRate: Float,
): Boolean {
    if (!displayRefreshRate.isFinite() || !videoFrameRate.isFinite() ||
        displayRefreshRate <= 0f || videoFrameRate <= 0f
    ) {
        return false
    }
    val ratio = displayRefreshRate / videoFrameRate
    val nearest = ratio.roundToInt()
    if (nearest < 1) return false
    val expected = nearest * videoFrameRate
    return abs(displayRefreshRate - expected) <= REFRESH_RATE_MULTIPLE_TOLERANCE_HZ * nearest
}

/**
 * 向 Android 窗口系统声明当前屏幕同分辨率最高刷新率模式，由系统 Choreographer / SurfaceFlinger
 * 统一调度 60 / 90 / 120 / 144Hz 帧率输出。
 */
fun Activity.applyPreferredHighRefreshRate() {
    applyDisplayMode { currentWidth, currentHeight, specs ->
        selectPreferredDisplayMode(currentWidth, currentHeight, specs)
    }
}

/**
 * 视频播放期间按视频帧率选择同分辨率最优整数倍刷新率，保证 60fps/高帧率片源稳定输出。
 */
fun Activity.applyPlaybackRefreshRate(videoFrameRate: Float) {
    applyDisplayMode { currentWidth, currentHeight, specs ->
        selectPlaybackDisplayMode(currentWidth, currentHeight, videoFrameRate, specs)
    }
}

private inline fun Activity.applyDisplayMode(
    selector: (currentWidth: Int, currentHeight: Int, modes: List<DisplayModeSpec>) -> DisplayModeSpec?,
) {
    val activeDisplay = resolveActivityDisplay() ?: return
    val currentMode = activeDisplay.mode
    val specs = activeDisplay.supportedModes.map { mode ->
        DisplayModeSpec(
            modeId = mode.modeId,
            physicalWidth = mode.physicalWidth,
            physicalHeight = mode.physicalHeight,
            refreshRate = mode.refreshRate,
        )
    }
    val preferred = selector(currentMode.physicalWidth, currentMode.physicalHeight, specs) ?: return

    val params = window.attributes
    if (params.preferredDisplayModeId != preferred.modeId ||
        params.preferredRefreshRate != preferred.refreshRate
    ) {
        params.preferredDisplayModeId = preferred.modeId
        params.preferredRefreshRate = preferred.refreshRate
        window.attributes = params
    }
}

private fun Activity.resolveActivityDisplay(): Display? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        display
    } else {
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay
    }

private const val HIGH_FPS_THRESHOLD = 48f
private const val REFRESH_RATE_MULTIPLE_TOLERANCE_HZ = 0.65f
