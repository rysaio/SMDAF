package com.smdaf.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.DownloadedVideo
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.theme.clampedControlSp
import com.smdaf.app.ui.theme.smdafColorScheme

@Composable
fun DownloadPartCountBadge(count: Int, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.clip(RoundedCornerShape(4.dp))
            .background(Color.Black.copy(alpha = 0.62f))
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(SmdafIcons.Layers, "已下载分 P 数", Modifier.size(12.dp), Color.White)
        Text(count.toString(), color = Color.White, fontSize = clampedControlSp(11f), lineHeight = clampedControlSp(13f))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadPartsGrid(
    parts: List<DownloadedVideo>,
    currentDownloadKey: String?,
    onSelect: (DownloadedVideo) -> Unit,
    modifier: Modifier = Modifier,
    darkSurface: Boolean = false,
) {
    val colors = if (darkSurface) smdafColorScheme(true) else MaterialTheme.colorScheme
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        maxItemsInEachRow = 2,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        parts.forEach { part ->
            val active = part.key == currentDownloadKey
            val number = if (part.pageNumber > 0) "P${part.pageNumber}" else ""
            Row(
                modifier = Modifier.weight(1f).height(52.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (active) colors.primaryContainer else colors.onSurface.copy(alpha = 0.07f))
                    .semantics { selected = active }
                    .clickable { onSelect(part) }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (active) Icon(SmdafIcons.Play, null, Modifier.size(14.dp), colors.primary)
                Text(
                    text = "$number ${part.pageTitle}".trim().ifBlank { part.quality },
                    color = if (active) colors.onPrimaryContainer else colors.onSurface,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (parts.size % 2 != 0) Spacer(Modifier.weight(1f))
    }
}
