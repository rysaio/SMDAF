package com.smdaf.app.ui

import android.app.Activity
import android.os.Build
import android.view.Display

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
 * 向 Android 窗口系统声明当前屏幕同分辨率最高刷新率模式，由系统 Choreographer / SurfaceFlinger
 * 统一调度 60 / 90 / 120 / 144Hz 帧率输出。
 */
fun Activity.applyPreferredHighRefreshRate() {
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
    val preferred = selectPreferredDisplayMode(
        currentWidth = currentMode.physicalWidth,
        currentHeight = currentMode.physicalHeight,
        modes = specs,
    ) ?: return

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
