package com.smdaf.app.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun relativePublishedTime(epochSeconds: Long): String {
    if (epochSeconds <= 0) return "时间未知"
    val seconds = (Instant.now().epochSecond - epochSeconds).coerceAtLeast(0)
    return when {
        seconds < 60 -> "刚刚"
        seconds < 3_600 -> "${seconds / 60} 分钟前"
        seconds < 86_400 -> "${seconds / 3_600} 小时前"
        seconds < 604_800 -> "${seconds / 86_400} 天前"
        else -> Instant.ofEpochSecond(epochSeconds)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("M月d日", Locale.SIMPLIFIED_CHINESE))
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

