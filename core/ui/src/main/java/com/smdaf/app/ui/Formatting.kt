package com.smdaf.app.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val SAME_YEAR_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("M月d日", Locale.SIMPLIFIED_CHINESE)
private val FULL_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.SIMPLIFIED_CHINESE)

fun relativePublishedTime(epochSeconds: Long): String {
    if (epochSeconds <= 0) return "时间未知"
    val now = Instant.now()
    val seconds = (now.epochSecond - epochSeconds).coerceAtLeast(0)
    return when {
        seconds < 60 -> "刚刚"
        seconds < 3_600 -> "${seconds / 60} 分钟前"
        seconds < 86_400 -> "${seconds / 3_600} 小时前"
        seconds < 604_800 -> "${seconds / 86_400} 天前"
        else -> {
            val zone = ZoneId.systemDefault()
            val targetDate = Instant.ofEpochSecond(epochSeconds).atZone(zone)
            val currentYear = now.atZone(zone).year
            val formatter = if (targetDate.year == currentYear) {
                SAME_YEAR_DATE_FORMATTER
            } else {
                FULL_DATE_FORMATTER
            }
            targetDate.format(formatter)
        }
    }
}

fun formatViewCount(value: Long): String {
    if (value < 10_000) return "$value"
    if (value < 100_000_000) return "${compactNumber(value / 10_000.0)}万"
    return "${compactNumber(value / 100_000_000.0)}亿"
}

private fun compactNumber(value: Double): String {
    val rounded = String.format(Locale.SIMPLIFIED_CHINESE, "%.1f", value)
    return rounded.removeSuffix(".0")
}

/**
 * 按超采样倍率与最小边长计算高清晰度缩略图请求像素，避免头像与视频封面在高清屏上被 B 站图床过度压缩发糊。
 */
fun computeHighResThumbnailSizePx(
    widthPx: Int,
    heightPx: Int,
    resolutionMultiplier: Float = 1f,
    minEdgePx: Int = 0,
): Pair<Int, Int> {
    val safeMult = resolutionMultiplier.coerceAtLeast(1f)
    val scaledW = (widthPx.coerceAtLeast(1) * safeMult).roundToInt().coerceAtLeast(1)
    val scaledH = (heightPx.coerceAtLeast(1) * safeMult).roundToInt().coerceAtLeast(1)
    if (minEdgePx <= 0) return scaledW to scaledH
    val minSide = minOf(scaledW, scaledH)
    if (minSide >= minEdgePx) return scaledW to scaledH
    val boost = minEdgePx.toFloat() / minSide.toFloat()
    return (scaledW * boost).roundToInt().coerceAtLeast(1) to
        (scaledH * boost).roundToInt().coerceAtLeast(1)
}

/** 将 B 站图床原图转为与显示尺寸匹配的 WebP 缩略图，降低内存解码和网络耗时。 */
fun biliThumbnailUrl(url: String, widthPx: Int, heightPx: Int): String {
    if (url.isBlank() || widthPx <= 0 || heightPx <= 0) return url
    if (".hdslb.com/" !in url || '@' in url || '?' in url) return url
    return "$url@${widthPx}w_${heightPx}h_1c.webp"
}

/** 将 B 站图床原图按宽度等比转为不裁切 WebP 缩略图，保持原图构图与播放器默认 FIT 模式一致。 */
fun biliFitThumbnailUrl(url: String, widthPx: Int): String {
    if (url.isBlank() || widthPx <= 0) return url
    if (".hdslb.com/" !in url || '@' in url || '?' in url) return url
    return "$url@${widthPx}w.webp"
}

/** 格式化倍速展示文案：整数倍速去 `.0`（如 `2×`、`3×`），1× 在菜单中可显示 `正常`。 */
fun formatPlaybackSpeedLabel(
    speed: Float,
    normalLabel: String? = "正常",
): String {
    if (!speed.isFinite() || speed <= 0f) return normalLabel ?: "1×"
    if (normalLabel != null && abs(speed - 1f) < 0.01f) return normalLabel
    val roundedInt = speed.roundToInt()
    if (abs(speed - roundedInt) < 0.01f) return "${roundedInt}×"
    val formatted = String.format(Locale.ROOT, "%.2f", speed).trimEnd('0').trimEnd('.')
    return "${formatted}×"
}
