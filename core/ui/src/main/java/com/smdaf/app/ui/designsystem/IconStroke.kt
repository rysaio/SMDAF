package com.smdaf.app.ui.designsystem

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import java.util.IdentityHashMap

/**
 * Lucide 线性图标按 24 视口 2px 描边设计，小尺寸（≤20dp）渲染时线条偏细发虚。
 * 该扩展基于原矢量重建一份仅替换描边宽度（视口单位）的副本，按 (图标, 线宽) 缓存，避免重组重复构建。
 */
fun ImageVector.withStrokeWidth(strokeWidth: Float): ImageVector {
    synchronized(strokeCache) {
        strokeCache[this]?.get(strokeWidth)?.let { return it }
    }
    val rebuilt = ImageVector.Builder(
        name = "$name#stroke$strokeWidth",
        defaultWidth = defaultWidth,
        defaultHeight = defaultHeight,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        tintColor = tintColor,
        tintBlendMode = tintBlendMode,
        autoMirror = autoMirror,
    ).apply { copyGroupChildren(root, strokeWidth) }.build()
    synchronized(strokeCache) { strokeCache.getOrPut(this) { HashMap(2) }[strokeWidth] = rebuilt }
    return rebuilt
}

/** 以源矢量实例身份为键（Lucide 图标为惰性单例），规避 ImageVector 深度 equals/hashCode 开销。 */
private val strokeCache = IdentityHashMap<ImageVector, HashMap<Float, ImageVector>>()

private fun ImageVector.Builder.copyGroupChildren(group: VectorGroup, strokeWidth: Float) {
    for (node in group) {
        when (node) {
            is VectorPath -> addPath(
                pathData = node.pathData,
                pathFillType = node.pathFillType,
                name = node.name,
                fill = node.fill,
                fillAlpha = node.fillAlpha,
                stroke = node.stroke,
                strokeAlpha = node.strokeAlpha,
                strokeLineWidth = if (node.stroke != null) strokeWidth else node.strokeLineWidth,
                strokeLineCap = node.strokeLineCap,
                strokeLineJoin = node.strokeLineJoin,
                strokeLineMiter = node.strokeLineMiter,
                trimPathStart = node.trimPathStart,
                trimPathEnd = node.trimPathEnd,
                trimPathOffset = node.trimPathOffset,
            )
            is VectorGroup -> {
                addGroup(
                    name = node.name,
                    rotate = node.rotation,
                    pivotX = node.pivotX,
                    pivotY = node.pivotY,
                    scaleX = node.scaleX,
                    scaleY = node.scaleY,
                    translationX = node.translationX,
                    translationY = node.translationY,
                    clipPathData = node.clipPathData,
                )
                copyGroupChildren(node, strokeWidth)
                clearGroup()
            }
        }
    }
}
