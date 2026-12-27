package com.smdaf.app.feature.video.player.engine.media3

import androidx.media3.exoplayer.source.MediaSource

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal data class RifeComparisonSources(
    val original: MediaSource,
    val interpolated: MediaSource,
    val positionMs: Long,
)
