package com.smdaf.app.feature.video.player.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.smdaf.app.ui.designsystem.SmdafIcons
/** 播前稳态封面覆盖层：单击除进度条/收起键外的任意区域直接起播。 */
@Composable
internal fun PlayerCoverOverlay(
    showPlayIcon: Boolean,
    fullscreen: Boolean,
    minimizeOnBack: Boolean,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onOpenPlaybackQueue: () -> Unit,
    onOpenPlayerSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onPlay,
        ),
    ) {
        val topActionButtonSize = if (fullscreen) 46.dp else 44.dp
        val topActionIconSize = if (fullscreen) 24.dp else 22.dp
        val topActionGap = if (fullscreen) 8.dp else 6.dp
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Black.copy(alpha = 0.45f),
                            0.65f to Color.Black.copy(alpha = 0.12f),
                            1.0f to Color.Transparent,
                        ),
                    ),
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(start = 4.dp, end = if (fullscreen) 10.dp else 8.dp, top = 0.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerBackButton(
                onBack = onBack,
                minimize = !fullscreen && minimizeOnBack,
                fullscreen = fullscreen,
            )
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = onOpenPlaybackQueue,
                modifier = Modifier.size(topActionButtonSize),
            ) {
                Icon(
                    imageVector = SmdafIcons.ListVideo,
                    contentDescription = "播放队列",
                    tint = Color.White,
                    modifier = Modifier.size(topActionIconSize),
                )
            }
            Spacer(Modifier.width(topActionGap))
            IconButton(
                onClick = onOpenPlayerSettings,
                modifier = Modifier.size(topActionButtonSize),
            ) {
                Icon(
                    imageVector = SmdafIcons.Settings,
                    contentDescription = "播放器设置",
                    tint = Color.White,
                    modifier = Modifier.size(topActionIconSize),
                )
            }
        }

        AnimatedVisibility(
            visible = showPlayIcon,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.56f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = SmdafIcons.Play,
                    contentDescription = "播放视频",
                    tint = Color.White,
                    modifier = Modifier.size(32.dp),
                )
            }
        }

        if (!fullscreen) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(22.dp)
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Transparent,
                                0.40f to Color.Transparent,
                                1.0f to Color.Black.copy(alpha = 0.44f),
                            ),
                        ),
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .padding(horizontal = 16.dp, vertical = 7.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.28f)),
                )
            }
        }
    }
}

@Composable
internal fun PlayerErrorOverlay(
    message: String?,
    onBack: () -> Unit,
    onRetry: (() -> Unit)?,
    fullscreen: Boolean,
    minimizeOnBack: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        PlayerBackButton(
            onBack = onBack,
            minimize = !fullscreen && minimizeOnBack,
            fullscreen = fullscreen,
            modifier = Modifier.align(Alignment.TopStart).padding(4.dp),
        )
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            message?.let { text ->
                Text(text, color = Color.White, style = MaterialTheme.typography.bodySmall)
            }
            onRetry?.let { retry ->
                TextButton(onClick = retry) { Text("重试播放", color = Color.White) }
            }
        }
    }
}
