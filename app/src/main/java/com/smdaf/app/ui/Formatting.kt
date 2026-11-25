package com.smdaf.app.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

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
            val pattern = if (targetDate.year == currentYear) "M月d日" else "yyyy年M月d日"
            targetDate.format(DateTimeFormatter.ofPattern(pattern, Locale.SIMPLIFIED_CHINESE))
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

/** 将 B 站图床原图转为与显示尺寸匹配的 WebP 缩略图，降低内存解码和网络耗时。 */
fun biliThumbnailUrl(url: String, widthPx: Int, heightPx: Int): String {
    if (url.isBlank() || widthPx <= 0 || heightPx <= 0) return url
    if (".hdslb.com/" !in url || '@' in url || '?' in url) return url
    return "$url@${widthPx}w_${heightPx}h_1c.webp"
}
