package com.smdaf.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.smdaf.app.ui.theme.clampedControlSp

private val IosGreenLight = Color(0xFF34C759)
private val IosGreenDark = Color(0xFF30D158)
private val IosGrayLight = Color(0xFFD8D8DD)
private val IosGrayDark = Color(0xFF45454A)

/**
 * iOS 风格开关：开启为系统绿，关闭为中性灰，滑块纯白，自动适配明暗背景（或显式指定深色面板模式）。
 */
@Composable
fun SmdafSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    darkSurface: Boolean? = null,
) {
    val isDark = darkSurface ?: (MaterialTheme.colorScheme.background.luminance() < 0.5f)
    val trackColor by animateColorAsState(
        targetValue = when {
            checked -> if (isDark) IosGreenDark else IosGreenLight
            else -> if (isDark) IosGrayDark else IosGrayLight
        },
        animationSpec = tween(durationMillis = 180),
        label = "ios-switch-track",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 0.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "ios-switch-thumb",
    )

    Box(
        modifier = modifier
            .size(width = 50.dp, height = 30.dp)
            .clip(CircleShape)
            .background(trackColor.copy(alpha = if (enabled) 1f else 0.45f))
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onValueChange = onCheckedChange,
            )
            .padding(2.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(x = thumbOffset.roundToPx(), y = 0) }
                .size(26.dp)
                .shadow(elevation = if (isDark) 0.dp else 1.5.dp, shape = CircleShape, clip = false)
                .clip(CircleShape)
                .background(Color.White)
                .border(
                    width = 0.5.dp,
                    color = Color.Black.copy(alpha = if (isDark) 0.14f else 0.06f),
                    shape = CircleShape,
                ),
        )
    }
}

/**
 * 中性黑白/灰可选项胶囊：选中态随背景模式反色（浅底黑块白字 / 深底白块黑字），适配设置页与全屏深色侧边栏。
 */
@Composable
fun SmdafChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    darkSurface: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val isDark = darkSurface || colors.background.luminance() < 0.5f
    val containerColor = when {
        selected && darkSurface -> Color.White
        selected -> colors.onSurface
        darkSurface -> Color.White.copy(alpha = 0.12f)
        isDark -> Color.White.copy(alpha = 0.10f)
        else -> colors.surfaceVariant.copy(alpha = 0.72f)
    }
    val contentColor = when {
        selected && darkSurface -> Color(0xFF141414)
        selected -> colors.surface
        darkSurface -> Color.White.copy(alpha = 0.9f)
        else -> colors.onSurface
    }
    val border = if (selected) {
        null
    } else {
        BorderStroke(
            width = 0.5.dp,
            color = if (isDark) {
                Color.White.copy(alpha = 0.18f)
            } else {
                colors.outline.copy(alpha = 0.85f)
            },
        )
    }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = CircleShape,
        border = border,
        modifier = modifier
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = clampedControlSp(13.5f),
                lineHeight = clampedControlSp(18f),
            ),
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

@Composable
fun smdafNeutralButtonColors(): ButtonColors {
    val colors = MaterialTheme.colorScheme
    return ButtonDefaults.buttonColors(
        containerColor = colors.onSurface,
        contentColor = colors.surface,
    )
}

@Composable
fun smdafNeutralTextButtonColors(): ButtonColors {
    val colors = MaterialTheme.colorScheme
    return ButtonDefaults.textButtonColors(
        contentColor = colors.onSurface,
    )
}

/**
 * 现代细轨道圆滑块（对齐 iOS / Airbnb 克制风格，替代 Material 3 粗条竖杠与端点圆点）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmdafSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val activeTrack = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f)
    val inactiveTrack = (if (isDark) IosGrayDark else IosGrayLight).copy(alpha = if (enabled) 1f else 0.5f)
    val thumbBorder = Color.Black.copy(alpha = if (isDark) 0.16f else 0.10f)

    Slider(
        value = value,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        enabled = enabled,
        valueRange = valueRange,
        modifier = modifier,
        thumb = {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .shadow(elevation = if (isDark) 1.5.dp else 2.5.dp, shape = CircleShape, clip = false)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(0.5.dp, thumbBorder, CircleShape),
            )
        },
        track = { sliderState ->
            val span = (sliderState.valueRange.endInclusive - sliderState.valueRange.start).takeIf { it > 0f } ?: 1f
            val fraction = ((sliderState.value - sliderState.valueRange.start) / span).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(inactiveTrack),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(fraction)
                        .align(Alignment.CenterStart)
                        .clip(CircleShape)
                        .background(activeTrack),
                )
            }
        },
    )
}

@Composable
fun smdafNeutralSliderColors(): SliderColors {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    return SliderDefaults.colors(
        thumbColor = colors.onSurface,
        activeTrackColor = colors.onSurface,
        inactiveTrackColor = if (isDark) IosGrayDark else IosGrayLight,
    )
}

@Composable
fun smdafNeutralOutlinedTextFieldColors(): TextFieldColors {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    return OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colors.onSurface,
        unfocusedBorderColor = if (isDark) Color.White.copy(alpha = 0.22f) else colors.outline,
        focusedLabelColor = colors.onSurface,
        unfocusedLabelColor = colors.onSurfaceVariant,
        cursorColor = colors.onSurface,
    )
}
