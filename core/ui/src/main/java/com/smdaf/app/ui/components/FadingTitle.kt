package com.smdaf.app.ui.components

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

@Composable
fun FadingTitle(
    text: String,
    maxLines: Int,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    lineHeight: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    minLines: Int = 1,
    fadeWidth: Dp = 24.dp,
) {
    FadingTitle(
        text = remember(text) { AnnotatedString(text) },
        maxLines = maxLines,
        modifier = modifier,
        style = style.merge(TextStyle(fontSize = fontSize, lineHeight = lineHeight, fontWeight = fontWeight)),
        color = color,
        minLines = minLines,
        fadeWidth = fadeWidth,
    )
}

@Composable
internal fun FadingTitle(
    text: AnnotatedString,
    maxLines: Int,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    minLines: Int = 1,
    fadeWidth: Dp = 24.dp,
) {
    var overflow by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = text,
        style = style,
        color = color,
        maxLines = maxLines,
        minLines = minLines,
        // 单行模式下关闭软换行，避免末尾整个字/词被折到第 2 行而在渐隐前留下大片空洞。
        softWrap = maxLines > 1,
        onTextLayout = { overflow = it.takeIf { result -> result.hasVisualOverflow } },
        modifier = modifier
            .graphicsLayer {
                compositingStrategy = if (overflow == null) CompositingStrategy.Auto else CompositingStrategy.Offscreen
            }
            .drawWithCache {
                val layout = overflow ?: return@drawWithCache onDrawWithContent { drawContent() }
                val line = layout.lineCount - 1
                val left = layout.getLineLeft(line).coerceIn(0f, size.width)
                val right = layout.getLineRight(line).coerceIn(left, size.width)
                val width = minOf(fadeWidth.toPx(), right - left)
                if (width <= 0f) return@drawWithCache onDrawWithContent { drawContent() }
                val rtl = layout.getParagraphDirection(layout.getLineStart(line)) == ResolvedTextDirection.Rtl
                val start = if (rtl) left else right - width
                val colors = if (rtl) listOf(Color.Transparent, Color.Black) else listOf(Color.Black, Color.Transparent)
                val mask = Brush.horizontalGradient(colors, startX = start, endX = start + width)
                val top = layout.getLineTop(line)
                val fadeSize = Size(width, layout.getLineBottom(line) - top)
                onDrawWithContent {
                    drawContent()
                    drawRect(mask, Offset(start, top), fadeSize, blendMode = BlendMode.DstIn)
                }
            },
    )
}
