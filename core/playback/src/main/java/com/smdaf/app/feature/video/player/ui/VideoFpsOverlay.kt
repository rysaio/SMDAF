package com.smdaf.app.feature.video.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.smdaf.app.feature.video.player.engine.VideoFrameRate
import com.smdaf.app.feature.video.player.engine.VideoFrameSampler
import com.smdaf.app.feature.video.player.engine.VideoFrameSource
import com.smdaf.app.feature.video.player.engine.VideoOutputMode
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

val LocalShowVideoFps = compositionLocalOf { false }

@Composable
internal fun VideoFpsOverlay(
    source: VideoFrameSource,
    sourceFps: Float,
    mediaId: String,
    modifier: Modifier = Modifier,
) {
    val owner = LocalLifecycleOwner.current
    var rate by remember(source, mediaId, sourceFps) { mutableStateOf<VideoFrameRate?>(null) }
    LaunchedEffect(owner, source, mediaId, sourceFps) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val sampler = VideoFrameSampler()
            while (isActive) {
                rate = sampler.sample(source.readVideoFrames(), System.nanoTime())
                delay(1_000)
            }
        }
    }
    val current = rate ?: return
    val mode = when (current.mode) {
        VideoOutputMode.DIRECT -> "直出"
        VideoOutputMode.INTERPOLATING -> "补帧"
        VideoOutputMode.FALLBACK -> "已回退"
        VideoOutputMode.ESTIMATED -> "估算"
    }
    val label = buildString {
        if (sourceFps > 0 && sourceFps.isFinite()) {
            append("源 ")
            append(String.format(Locale.ROOT, "%.2f", sourceFps).trimEnd('0').trimEnd('.'))
            append(" → ")
        }
        append(String.format(Locale.ROOT, "%.1f FPS · %s", current.fps, mode))
    }
    Text(
        text = label,
        color = Color.White,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        fontFamily = FontFamily.Monospace,
        maxLines = 1,
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp),
    )
}
