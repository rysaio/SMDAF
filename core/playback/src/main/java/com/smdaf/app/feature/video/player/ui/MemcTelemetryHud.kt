package com.smdaf.app.feature.video.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.memc.FrameInterpolationTelemetry
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 极简非交互补帧性能浮窗（仅在设置内显式开启时展示）：
 * 展示当前补帧方案简称、源→输出 FPS 与光流/合成单帧耗时，或在旁路时展示直通原因。
 */
@Composable
internal fun MemcTelemetryHud(
    telemetry: FrameInterpolationTelemetry,
    modifier: Modifier = Modifier,
) {
    val label = formatMemcTelemetryText(telemetry)
    if (label.isBlank()) return
    Text(
        text = label,
        color = Color(0xFFF3F6FA),
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        fontFamily = FontFamily.Monospace,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.62f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

internal fun formatMemcTelemetryText(telemetry: FrameInterpolationTelemetry): String {
    val backendLabel = telemetry.backend.shortLabel
    if (!telemetry.active) {
        val reason = telemetry.bypassReason.ifBlank { "待命" }
        return "MEMC[$backendLabel] 直通 · $reason"
    }
    val src = telemetry.sourceFps.takeIf { it > 0f }?.roundToInt() ?: 0
    val out = telemetry.outputFps.takeIf { it > 0f }?.roundToInt() ?: 60
    val dispatchStr = String.format(Locale.US, "%.1f", telemetry.flowDispatchMs)
    val presentStr = String.format(Locale.US, "%.1f", telemetry.presentMs)
    return "MEMC[$backendLabel] ${src}→${out}fps · 提交${dispatchStr}ms · 呈现${presentStr}ms"
}
