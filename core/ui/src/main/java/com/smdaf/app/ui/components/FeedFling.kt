package com.smdaf.app.ui.components

import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

private const val FEED_FLING_VELOCITY_SCALE = 0.85f

@Composable
fun rememberFollowingFling(): FlingBehavior {
    val platformFling = ScrollableDefaults.flingBehavior()
    return remember(platformFling) {
        object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float =
                with(platformFling) {
                    performFling(initialVelocity * FEED_FLING_VELOCITY_SCALE)
                }
        }
    }
}
