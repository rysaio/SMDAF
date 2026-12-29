package com.smdaf.app.feature.video.player.stream

import com.smdaf.app.data.bilibili.PlaybackLoudness

private const val PRE_GAIN_DB = -12.0
private const val TARGET_LUFS = -16.0
private const val PEAK_LIMIT_DBTP = -1.0

/** 两个内核共用同一条静态增益曲线，缺少整段响度时保留前置衰减。 */
internal fun equalizerGainDb(loudness: PlaybackLoudness?): Double {
    if (loudness == null) return PRE_GAIN_DB
    val correction = (TARGET_LUFS - loudness.measuredLoudnessLufs).coerceIn(-12.0, 9.0)
    val peakLimit = PEAK_LIMIT_DBTP - (loudness.measuredTruePeakDbtp ?: 0.0)
    return minOf(PRE_GAIN_DB + correction, peakLimit)
}
