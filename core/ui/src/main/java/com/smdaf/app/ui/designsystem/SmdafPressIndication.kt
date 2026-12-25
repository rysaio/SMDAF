package com.smdaf.app.ui.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 全局无扩散轻按压态目标透明度（对齐 iOS / Airbnb 轻柔压暗反馈，无水波纹白点、无点击灰框）。 */
internal const val SMDAF_PRESS_PRESSED_ALPHA = 0.68f
internal const val SMDAF_PRESS_IN_MILLIS = 60
internal const val SMDAF_PRESS_RELEASE_MILLIS = 170

internal fun computeSmdafPressTargetAlpha(pressed: Boolean): Float =
    if (pressed) SMDAF_PRESS_PRESSED_ALPHA else 1f

/**
 * SMDAF 全局默认点击反馈（替代 Material 3 默认水波纹与灰底框）：
 * - 静止态（alpha == 1f）零离屏层开销，直接绘制原内容；
 * - 按下时内容本身轻柔压暗至 [SMDAF_PRESS_PRESSED_ALPHA]，松手平滑恢复，无白点扩散与灰框遮盖。
 */
object SmdafPressIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        SmdafPressIndicationNode(interactionSource)

    override fun equals(other: Any?): Boolean = other === this

    override fun hashCode(): Int = System.identityHashCode(this)
}

private class SmdafPressIndicationNode(
    private val interactionSource: InteractionSource,
) : Modifier.Node(), DrawModifierNode {
    private val pressAlpha = Animatable(1f)
    private val layerPaint = Paint()
    private var activePressCount = 0
    private var animJob: Job? = null

    override fun onAttach() {
        coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                val wasPressed = activePressCount > 0
                when (interaction) {
                    is PressInteraction.Press -> activePressCount += 1
                    is PressInteraction.Release,
                    is PressInteraction.Cancel,
                    -> activePressCount = (activePressCount - 1).coerceAtLeast(0)
                }
                val isPressed = activePressCount > 0
                if (isPressed != wasPressed) {
                    animJob?.cancel()
                    animJob = coroutineScope.launch {
                        pressAlpha.animateTo(
                            targetValue = computeSmdafPressTargetAlpha(isPressed),
                            animationSpec = tween(
                                durationMillis = if (isPressed) SMDAF_PRESS_IN_MILLIS else SMDAF_PRESS_RELEASE_MILLIS,
                                easing = FastOutSlowInEasing,
                            ),
                        ) {
                            invalidateDraw()
                        }
                        invalidateDraw()
                    }
                }
            }
        }
    }

    override fun onDetach() {
        animJob?.cancel()
        animJob = null
        activePressCount = 0
    }

    override fun ContentDrawScope.draw() {
        val currentAlpha = pressAlpha.value
        if (currentAlpha >= 0.999f) {
            drawContent()
            return
        }
        val bounds = Rect(Offset.Zero, size)
        layerPaint.alpha = currentAlpha.coerceIn(0f, 1f)
        drawContext.canvas.withSaveLayer(bounds, layerPaint) {
            drawContent()
        }
    }
}
