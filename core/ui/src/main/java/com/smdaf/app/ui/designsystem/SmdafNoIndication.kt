package com.smdaf.app.ui.designsystem

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.DelegatableNode

/**
 * SMDAF 全局静默点击指示器：
 * - 配合 `LocalRippleConfiguration provides null` 彻底关闭 Material 3 与 Compose Foundation 默认水波纹、灰框与点击圆圈；
 * - 不附加任何自定义默认按压遮罩或透明度压暗，零绘制与离屏层开销，仅保留组件显式声明的图标/状态动效。
 */
object SmdafNoIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        SmdafNoIndicationNode()

    override fun equals(other: Any?): Boolean = other === this

    override fun hashCode(): Int = System.identityHashCode(this)
}

private class SmdafNoIndicationNode : Modifier.Node()
