package com.smdaf.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.ui.components.SmdafBottomSheet
import com.smdaf.app.ui.components.SmdafSwitch
import com.smdaf.app.ui.designsystem.SmdafIcons

internal val SettingsSubPageBackgroundDark = Color(0xFF000000)
internal val SettingsSubPageBackgroundLight = Color(0xFFF2F2F7)
internal val SettingsGroupCardDark = Color(0xFF1A1A1D)
internal val SettingsGroupCardLight = Color(0xFFFFFFFF)
internal val SettingsSheetCardDark = Color(0xFF242427)
internal val SettingsSheetCardLight = Color(0xFFFFFFFF)
internal val SettingsSheetCancelDark = Color(0xFF343438)
internal val SettingsSheetCancelLight = Color(0xFFEFEFF4)
internal val SettingsChoiceAccentDark = Color(0xFF30D158)
internal val SettingsChoiceAccentLight = Color(0xFF34C759)

internal data class SettingsChoiceOption<T>(
    val value: T,
    val label: String,
    val description: String? = null,
)

@Composable
internal fun settingsCardColor(): Color {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (isDark) SettingsGroupCardDark else SettingsGroupCardLight
}

@Composable
internal fun settingsCardDividerColor(): Color {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.07f)
}

@Composable
internal fun SettingsIndexGroupLabel(text: String) {
    Text(
        text = text,
        fontSize = 13.5.sp,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp),
    )
}

@Composable
internal fun SettingsIndexRow(
    title: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = 17.5.sp,
            color = colors.onSurface,
            fontWeight = FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = SmdafIcons.ChevronRight,
            contentDescription = null,
            tint = colors.onSurfaceVariant.copy(alpha = 0.75f),
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
internal fun SettingsIndexDivider() {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 8.dp),
        thickness = 0.5.dp,
        color = if (isDark) Color.White.copy(alpha = 0.10f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
    )
}

@Composable
internal fun SettingsGroupCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = if (title != null) 14.dp else 10.dp, bottom = 4.dp),
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp, bottom = 8.dp),
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = settingsCardColor(),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                content = content,
            )
        }
    }
}

@Composable
internal fun SettingsCardDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 0.5.dp,
        color = settingsCardDividerColor(),
    )
}

@Composable
internal fun SettingsCardSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp),
        ) {
            Text(
                text = title,
                fontSize = 16.sp,
                color = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f),
                fontWeight = FontWeight.Normal,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
        SmdafSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Composable
internal fun SettingsCardValueRow(
    title: String,
    value: String? = null,
    subtitle: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        ) {
            Text(
                text = title,
                fontSize = 16.sp,
                color = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f),
                fontWeight = FontWeight.Normal,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
        if (!value.isNullOrBlank()) {
            Text(
                text = value,
                fontSize = 14.5.sp,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(4.dp))
        }
        Icon(
            imageVector = SmdafIcons.ChevronRight,
            contentDescription = null,
            tint = colors.onSurfaceVariant.copy(alpha = 0.72f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
internal fun SettingsKeyValueRow(
    label: String,
    value: String,
    emphasizeValue: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 15.sp,
            color = colors.onSurface,
        )
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = if (emphasizeValue) FontWeight.Medium else FontWeight.Normal,
            color = if (emphasizeValue) colors.onSurface else colors.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}

/**
 * 底部浮层单选弹窗：顶部标题、右侧圆形单选列表与细分割线、底部全宽圆角取消按钮。
 */
@Composable
internal fun <T> SettingsSingleChoiceSheet(
    title: String,
    options: List<SettingsChoiceOption<T>>,
    selected: T?,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val sheetBg = if (isDark) SettingsSheetCardDark else SettingsSheetCardLight
    val cancelBg = if (isDark) SettingsSheetCancelDark else SettingsSheetCancelLight
    val accent = if (isDark) SettingsChoiceAccentDark else SettingsChoiceAccentLight
    val dividerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.07f)

    SmdafBottomSheet(
        onDismissRequest = onDismiss,
        floating = true,
        containerColor = sheetBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 6.dp, bottom = 18.dp),
        ) {
            Text(
                text = title,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            options.forEachIndexed { index, option ->
                val isSelected = selected != null && option.value == selected
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            onSelect(option.value)
                            onDismiss()
                        }
                        .padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 14.dp),
                    ) {
                        Text(
                            text = option.label,
                            fontSize = 16.sp,
                            color = colors.onSurface,
                            fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                        )
                        if (!option.description.isNullOrBlank()) {
                            Text(
                                text = option.description,
                                fontSize = 12.5.sp,
                                lineHeight = 17.5.sp,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    }
                    SettingsRadioDot(
                        selected = isSelected,
                        accent = accent,
                        unselectedBorder = colors.onSurfaceVariant.copy(alpha = 0.5f),
                    )
                }
                if (index < options.lastIndex) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = dividerColor,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Surface(
                onClick = onDismiss,
                shape = RoundedCornerShape(14.dp),
                color = cancelBg,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "取消",
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsRadioDot(
    selected: Boolean,
    accent: Color,
    unselectedBorder: Color,
) {
    if (selected) {
        Box(
            modifier = Modifier
                .size(21.dp)
                .clip(CircleShape)
                .background(accent),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    } else {
        Box(
            modifier = Modifier
                .size(21.dp)
                .border(width = 1.5.dp, color = unselectedBorder, shape = CircleShape),
        )
    }
}
