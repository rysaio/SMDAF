package com.smdaf.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 多视频叠层封面原语（供我的页收藏夹、全部收藏夹与 UP 主页合集共用）：
 * 当存在多个视频时，顶部居中探出真实下层视频封面的顶缘切片并轻微压暗，形成清晰的前后层级视觉。
 */
@Composable
fun StackedCollectionCover(
    primaryCoverUrl: String,
    secondaryCoverUrl: String,
    itemCount: Int,
    widthDp: Dp,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 8.dp,
    badgeText: String? = null,
    badgeIcon: ImageVector? = null,
) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val showStack = itemCount >= 2 || secondaryCoverUrl.isNotBlank()
    val stackFallbackColor = if (isDark) Color(0xFF42434A) else Color(0xFFC8C9D0)
    val stackScrimColor = if (isDark) Color.Black.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.14f)
    val stackBorderColor = if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.08f)
    val coverBorderColor = colors.outline.copy(alpha = 0.24f)
    val heightDp = widthDp * 9f / 16f
    val stackShape = RoundedCornerShape(topStart = 5.5.dp, topEnd = 5.5.dp)
    val coverShape = RoundedCornerShape(cornerRadius)

    Column(
        modifier = modifier.width(widthDp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (showStack) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.88f)
                    .height(6.dp)
                    .clip(stackShape)
                    .background(stackFallbackColor)
                    .border(0.5.dp, stackBorderColor, stackShape),
            ) {
                if (secondaryCoverUrl.isNotBlank()) {
                    SizedAsyncImage(
                        url = secondaryCoverUrl,
                        widthDp = widthDp * 0.88f,
                        heightDp = heightDp * 0.88f,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        resolutionMultiplier = 1.15f,
                        minEdgePx = 280,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(stackScrimColor),
                    )
                }
            }
            Spacer(Modifier.height(1.5.dp))
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(coverShape)
                .background(colors.surfaceVariant)
                .border(0.5.dp, coverBorderColor, coverShape),
        ) {
            if (primaryCoverUrl.isNotBlank()) {
                SizedAsyncImage(
                    url = primaryCoverUrl,
                    widthDp = widthDp,
                    heightDp = heightDp,
                    resolutionMultiplier = 1.3f,
                    minEdgePx = 360,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (!badgeText.isNullOrBlank() || badgeIcon != null) {
                Surface(
                    color = Color.Black.copy(alpha = 0.62f),
                    shape = RoundedCornerShape(5.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(
                            horizontal = if (badgeText.isNullOrBlank()) 5.dp else 6.dp,
                            vertical = if (badgeText.isNullOrBlank()) 4.dp else 2.5.dp,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.5.dp),
                    ) {
                        if (badgeIcon != null) {
                            Icon(
                                imageVector = badgeIcon,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        if (!badgeText.isNullOrBlank()) {
                            Text(
                                text = badgeText,
                                color = Color.White,
                                fontSize = 10.5.sp,
                                lineHeight = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}
