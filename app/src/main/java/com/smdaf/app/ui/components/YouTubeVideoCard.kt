package com.smdaf.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.data.library.LibraryStore
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.feature.video.FavoriteCategorySheet
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** 顶层注入的本地片库存储，供全站 `YouTubeVideoCard` 的 `•••` 菜单直接复用收藏与收藏分类能力。 */
val LocalLibraryStore = staticCompositionLocalOf<LibraryStore?> { null }

private val YouTubeCardShape = RoundedCornerShape(
    topStart = 0.dp,
    topEnd = 0.dp,
    bottomStart = 14.dp,
    bottomEnd = 14.dp,
)

/**
 * 统一全宽 YouTube 风格视频卡片：
 * - 上部：全宽无圆角 16:9 横幅封面（支持 `SharedVideoCover` 共享边界与右下角时长徽标）；
 * - 下部：左下 36dp UP 头像 + 右缩两行标题/紧凑元信息 + 右侧 `•••` 选项按钮；
 * - 容器：底部左右双圆角（14dp）贴合列表画布底色，配合 10dp 列表项间距自然形成层次。
 */
@Composable
fun YouTubeVideoCard(
    bvid: String,
    title: String,
    creatorName: String,
    creatorId: Long,
    creatorAvatar: String,
    coverUrl: String,
    durationText: String,
    publishedAtEpochSeconds: Long,
    viewCount: Long,
    transitionScene: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onCreatorClick: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val screenWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
        .coerceAtLeast(320.dp)
    val coverHeight = screenWidth * 9f / 16f
    val cardTransitionKey = videoCardTransitionKey(transitionScene, bvid)
    val coverTransitionKey = videoCoverTransitionKey(transitionScene, bvid)
    val handleCardClick = rememberVideoCardClick(
        bvid = bvid,
        transitionScene = transitionScene,
        title = title,
        creatorName = creatorName,
        creatorId = creatorId,
        creatorAvatar = creatorAvatar,
        coverUrl = coverUrl,
        publishedAtEpochSeconds = publishedAtEpochSeconds,
        viewCount = viewCount,
        widthDp = screenWidth,
        heightDp = coverHeight,
        onClick = onClick,
    )
    var optionsSheetVisible by remember(bvid) { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = YouTubeCardShape,
        modifier = modifier
            .fillMaxWidth()
            .sharedVideoCardBounds(
                transitionKey = cardTransitionKey,
                clipShape = YouTubeCardShape,
            )
            .clip(YouTubeCardShape)
            .clickable(onClick = handleCardClick),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            SharedVideoCover(
                coverUrl = coverUrl,
                widthDp = screenWidth,
                heightDp = coverHeight,
                shape = RectangleShape,
                transitionKey = coverTransitionKey,
                durationText = durationText,
                compactBadge = false,
                badgePadding = 8.dp,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                val avatarModifier = if (onCreatorClick != null && creatorId > 0L) {
                    Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onCreatorClick)
                } else {
                    Modifier
                }
                AuthorAvatar(
                    avatarUrl = creatorAvatar,
                    size = 36.dp,
                    modifier = avatarModifier,
                )

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val metaText = formatYouTubeVideoMeta(
                        creatorName = creatorName,
                        viewCount = viewCount,
                        publishedAtEpochSeconds = publishedAtEpochSeconds,
                    )
                    if (metaText.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = metaText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                IconButton(
                    onClick = { optionsSheetVisible = true },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = SmdafIcons.MoreHorizontal,
                        contentDescription = "更多选项",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }

    if (optionsSheetVisible) {
        VideoCardOptionsSheet(
            bvid = bvid,
            title = title,
            creatorName = creatorName,
            creatorId = creatorId,
            coverUrl = coverUrl,
            durationText = durationText,
            onCreatorClick = onCreatorClick,
            onDismiss = { optionsSheetVisible = false },
        )
    }
}

/** 与 [YouTubeVideoCard] 同比例的全宽加载骨架卡片。 */
@Composable
fun YouTubeVideoCardSkeleton(modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = YouTubeCardShape,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            SmdafShimmerBox(
                shape = RectangleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                SmdafShimmerBox(
                    shape = CircleShape,
                    modifier = Modifier.size(36.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .height(15.dp),
                    )
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .fillMaxWidth(0.68f)
                            .height(15.dp),
                    )
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .fillMaxWidth(0.46f)
                            .height(12.dp),
                    )
                }
            }
        }
    }
}

/** 卡片右下角 `•••` 弹出的 Material 3 默认选项抽屉：收藏/分类、前往 UP 主页、复制 BV 号。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoCardOptionsSheet(
    bvid: String,
    title: String,
    creatorName: String,
    creatorId: Long,
    coverUrl: String,
    durationText: String,
    onCreatorClick: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val libraryStore = LocalLibraryStore.current
    val scope = rememberCoroutineScope()
    val isFavorite by remember(libraryStore, bvid) {
        libraryStore?.isFavorite(bvid) ?: flowOf(false)
    }.collectAsStateWithLifecycle(initialValue = false)
    val currentCategory by remember(libraryStore, bvid) {
        libraryStore?.favoriteCategoryOf(bvid) ?: flowOf(null)
    }.collectAsStateWithLifecycle(initialValue = null)
    val categories by remember(libraryStore) {
        libraryStore?.favoriteCategories ?: flowOf(emptyList())
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    var categorySheetVisible by remember { mutableStateOf(false) }

    val buildLibraryVideo = { category: String ->
        LibraryVideo(
            bvid = bvid,
            title = title,
            creatorName = creatorName,
            creatorId = creatorId,
            coverUrl = coverUrl,
            durationText = durationText,
            viewedAtEpochMillis = System.currentTimeMillis(),
            category = category,
        )
    }

    if (categorySheetVisible && libraryStore != null) {
        FavoriteCategorySheet(
            currentCategory = currentCategory.orEmpty(),
            categories = categories,
            onSelectCategory = { cat ->
                scope.launch {
                    if (isFavorite) {
                        libraryStore.assignFavoriteCategory(bvid, cat)
                    } else {
                        libraryStore.setFavorite(buildLibraryVideo(cat), enabled = true, category = cat)
                    }
                }
            },
            onCreateCategory = { name ->
                scope.launch {
                    libraryStore.createCategory(name)
                    libraryStore.setFavorite(buildLibraryVideo(name), enabled = true, category = name)
                }
            },
            onRemoveFavorite = {
                scope.launch {
                    libraryStore.removeFavorite(bvid)
                }
            },
            onDismiss = {
                categorySheetVisible = false
                onDismiss()
            },
        )
        return
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
            )
            Spacer(Modifier.height(6.dp))

            if (libraryStore != null) {
                OptionSheetRow(
                    icon = SmdafIcons.Star,
                    label = when {
                        !isFavorite -> "收藏视频 / 选择收藏分类"
                        !currentCategory.isNullOrBlank() -> "已收藏（${currentCategory.orEmpty()}）· 更改分类"
                        else -> "已收藏 · 选择收藏分类或取消"
                    },
                    highlighted = isFavorite,
                    onClick = { categorySheetVisible = true },
                )
            }

            if (creatorId > 0L && onCreatorClick != null) {
                OptionSheetRow(
                    icon = SmdafIcons.Profile,
                    label = if (creatorName.isNotBlank()) "前往 $creatorName 的主页" else "前往 UP 主主页",
                    onClick = {
                        onDismiss()
                        onCreatorClick()
                    },
                )
            }

            OptionSheetRow(
                icon = SmdafIcons.Copy,
                label = "复制 BV 号（$bvid）",
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("BV号", bvid))
                    Toast.makeText(context, "已复制 $bvid", Toast.LENGTH_SHORT).show()
                    onDismiss()
                },
            )
        }
    }
}

@Composable
private fun OptionSheetRow(
    icon: ImageVector,
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (highlighted) FontWeight.Medium else FontWeight.Normal,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 格式化全宽卡片紧凑元信息：`UP名 · ▷播放量 · 相对时间`，缺失字段自动省略。 */
internal fun formatYouTubeVideoMeta(
    creatorName: String,
    viewCount: Long,
    publishedAtEpochSeconds: Long,
): String {
    val parts = buildList {
        val cleanName = creatorName.trim()
        if (cleanName.isNotEmpty()) add(cleanName)
        if (viewCount > 0L) add("▷${formatViewCount(viewCount)}")
        if (publishedAtEpochSeconds > 0L) add(relativePublishedTime(publishedAtEpochSeconds))
    }
    return parts.joinToString(" · ")
}
