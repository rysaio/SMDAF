package com.smdaf.app.ui.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.LottieConstants
import com.airbnb.lottie.compose.animateLottieCompositionAsState
import com.airbnb.lottie.compose.rememberLottieComposition

/**
 * 统一矢量微动效组件：基于 Lottie Compose 封装，内置柔和淡入避免首次解析跳显。
 */
@Composable
fun SmdafLottieAnimation(
    spec: LottieCompositionSpec,
    modifier: Modifier = Modifier,
    iterations: Int = LottieConstants.IterateForever,
    speed: Float = 1f,
    isPlaying: Boolean = true,
    contentScale: ContentScale = ContentScale.Fit,
) {
    val composition by rememberLottieComposition(spec)
    val progress by animateLottieCompositionAsState(
        composition = composition,
        iterations = iterations,
        speed = speed,
        isPlaying = isPlaying,
    )
    Box(modifier = modifier) {
        AnimatedVisibility(
            visible = composition != null,
            enter = fadeIn(tween(durationMillis = SmdafMotion.QuickFadeMillis)),
            modifier = Modifier.fillMaxSize(),
        ) {
            LottieAnimation(
                composition = composition,
                progress = { progress },
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
