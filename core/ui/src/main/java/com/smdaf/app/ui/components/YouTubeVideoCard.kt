package com.smdaf.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.data.bilibili.LoginRequiredException
import com.smdaf.app.data.library.LibraryStore
import com.smdaf.app.data.playlist.EnqueueNextResult
import com.smdaf.app.domain.BilibiliFavoriteFolder
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.ui.designsystem.LocalSmdafShimmer
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import com.smdaf.app.ui.theme.VideoCardTitleBarDark
import com.smdaf.app.ui.theme.VideoCardTitleBarLight
import com.smdaf.app.ui.theme.VideoCardTitleDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight
import com.valentinilk.shimmer.ShimmerBounds
import com.valentinilk.shimmer.rememberShimmer
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** 全局视频卡片菜单操作 B 站远端收藏夹的宿主接口（由 SmdafApp 统一注入）。 */
interface RemoteFavoriteHost {
    suspend fun loadFolders(bvid: String): List<BilibiliFavoriteFolder>
    suspend fun toggleFolder(video: LibraryVideo, folder: BilibiliFavoriteFolder, add: Boolean)
    suspend fun createFolderAndAdd(video: LibraryVideo, title: String): BilibiliFavoriteFolder
    suspend fun removeAll(bvid: String)
    fun openLogin()
}

/** 顶层注入的本地片库存储，供全站 `YouTubeVideoCard` 的 `•••` 菜单同步本地状态与兼容回退。 */
val LocalLibraryStore = staticCompositionLocalOf<LibraryStore?> { null }

/** 顶层注入的远端收藏夹能力，供全站视频卡片的 `•••` 菜单直接管理 B 站收藏夹。 */
val LocalRemoteFavoriteHost = staticCompositionLocalOf<RemoteFavoriteHost?> { null }

/** 顶层注入的「下一个播放」入队回调，供全站 `YouTubeVideoCard` 的 `•••` 菜单直接将视频插入当前播放队列下一位。 */
val LocalEnqueuePlayNext = staticCompositionLocalOf<((PlaylistItem) -> EnqueueNextResult)?> { null }

/** 全宽视频卡片封面比例（标准 `16:9`，与播放页非全屏默认画布严格 1:1 等宽等高）。 */
internal const val YOUTUBE_CARD_COVER_ASPECT_RATIO = 16f / 9f
private val YOUTUBE_CARD_AVATAR_SIZE = 36.dp
private val YOUTUBE_CARD_AVATAR_TOP_OFFSET = 1.dp
private val YOUTUBE_CARD_TITLE_TOP_OFFSET = 0.dp

private val YouTubeCardTitleStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Medium,
    fontSize = 15.5.sp,
    lineHeight = 21.sp,
    letterSpacing = (-0.15).sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both,
    ),
)

private val YouTubeCardShape = RoundedCornerShape(
    topStart = 0.dp,
    topEnd = 0.dp,
    bottomStart = 14.dp,
    bottomEnd = 14.dp,
)

/** 视频卡片标题栏统一低纯度中性底色：深色模式紧贴纯黑画布无色偏，浅色模式柔和灰白不刺眼。 */
@Composable
fun youTubeVideoCardContainerColor(): Color {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (isDark) VideoCardTitleBarDark else VideoCardTitleBarLight
}

/** 发现页与搜索结果使用的更浅卡片底色，仍保持深色模式中性无偏色。 */
@Composable
fun lighterVideoCardContainerColor(): Color {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (isDark) Color(0xFF161616) else Color(0xFFFEFEFE)
}

/** 视频卡片标题字色：深色模式比正文近白收一档，避免大字号标题在纯黑画布上过亮。 */
@Composable
fun videoCardTitleColor(): Color {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (isDark) VideoCardTitleDark else MaterialTheme.colorScheme.onSurface
}

/**
 * 统一全宽 YouTube 风格视频卡片：
 * - 上部：全宽紧贴两侧的标准 `16:9` 封面（不裁切宽缩略图 + `ContentScale.Fit` + 纯黑底，与播放页默认适应模式 1:1 平移到位）；
 * - 下部：左下 34dp 高清 UP 头像（点击直达作者页）+ 顶部下沉 1/8 对齐的两行标题与无圆点元信息 + 竖向三点菜单；
 * - 容器：底部左右双圆角（14dp）贴合列表画布底色，配合 6dp 列表项间距自然形成层次。
 * - `showCreatorAvatar = false` 时用于发现/搜索结果：去掉 UP 头像，标题与元信息左对齐，三点菜单垂直居中。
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
    containerColor: Color = youTubeVideoCardContainerColor(),
    shape: Shape = YouTubeCardShape,
    showCreatorAvatar: Boolean = true,
    infoTopPadding: Dp = if (showCreatorAvatar) 10.dp else 9.dp,
    infoBottomPadding: Dp = if (showCreatorAvatar) 14.dp else 12.dp,
    titleColor: Color = videoCardTitleColor(),
    metaColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val containerWidthPx = videoCoverContainerWidthPx()
    val screenWidth = videoCardCoverWidth()
    val coverHeight = screenWidth / YOUTUBE_CARD_COVER_ASPECT_RATIO
    val coverSpec = remember(coverUrl, containerWidthPx) {
        resolveVideoCoverSpec(url = coverUrl, containerWidthPx = containerWidthPx)
    }
    val coverBoundsRef = remember(bvid) { VideoLaunchRectHolder() }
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
        resolutionMultiplier = VIDEO_COVER_RESOLUTION_MULTIPLIER,
        minEdgePx = VIDEO_COVER_MIN_EDGE_PX,
        preserveAspectRatio = true,
        coverCacheKeyOverride = coverSpec.url,
        launchRectProvider = coverBoundsRef::launchRect,
        onClick = onClick,
    )
    var optionsSheetVisible by remember(bvid) { mutableStateOf(false) }
    val formattedViews = remember(viewCount) {
        if (viewCount > 0L) formatViewCount(viewCount) else ""
    }
    val formattedTime = remember(publishedAtEpochSeconds) {
        if (publishedAtEpochSeconds > 0L) relativePublishedTime(publishedAtEpochSeconds) else ""
    }

    Surface(
        onClick = handleCardClick,
        color = containerColor,
        shape = shape,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            SharedVideoCover(
                coverUrl = coverUrl,
                widthDp = screenWidth,
                heightDp = coverHeight,
                shape = RectangleShape,
                aspectRatio = YOUTUBE_CARD_COVER_ASPECT_RATIO,
                contentScale = ContentScale.Fit,
                containerColor = Color.Black,
                resolutionMultiplier = VIDEO_COVER_RESOLUTION_MULTIPLIER,
                minEdgePx = VIDEO_COVER_MIN_EDGE_PX,
                durationText = durationText,
                compactBadge = false,
                badgePadding = 8.dp,
                imageSpecOverride = coverSpec,
                modifier = Modifier
                    .fillMaxWidth()
                    .onPlaced { coverBoundsRef.coordinates = it },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 12.dp,
                        end = 6.dp,
                        top = infoTopPadding,
                        bottom = infoBottomPadding,
                    ),
                verticalAlignment = if (showCreatorAvatar) Alignment.Top else Alignment.CenterVertically,
            ) {
                if (showCreatorAvatar) {
                    Box(
                        modifier = Modifier
                            .padding(top = YOUTUBE_CARD_AVATAR_TOP_OFFSET)
                            .clip(CircleShape)
                            .then(
                                if (onCreatorClick != null && creatorId > 0L) {
                                    Modifier.clickable(onClick = onCreatorClick)
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        AuthorAvatar(
                            avatarUrl = creatorAvatar,
                            size = YOUTUBE_CARD_AVATAR_SIZE,
                        )
                    }

                    Spacer(Modifier.width(10.dp))
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(
                            top = if (showCreatorAvatar) YOUTUBE_CARD_TITLE_TOP_OFFSET else 0.dp,
                            end = 4.dp,
                        ),
                ) {
                    FadingTitle(
                        text = title,
                        style = YouTubeCardTitleStyle,
                        color = titleColor,
                        maxLines = 2,
                    )
                    val cleanCreator = creatorName.trim()
                    if (cleanCreator.isNotEmpty() || formattedViews.isNotEmpty() || formattedTime.isNotEmpty()) {
                        Spacer(Modifier.height(5.dp))
                        YouTubeVideoMetaRow(
                            creatorName = cleanCreator,
                            formattedViews = formattedViews,
                            formattedTime = formattedTime,
                            metaColor = metaColor,
                        )
                    }
                }

                IconButton(
                    onClick = { optionsSheetVisible = true },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = SmdafIcons.MoreVertical,
                        contentDescription = "更多选项",
                        tint = titleColor.copy(alpha = 0.78f),
                        modifier = Modifier.size(19.dp),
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
            publishedAtEpochSeconds = publishedAtEpochSeconds,
            onCreatorClick = onCreatorClick,
            onDismiss = { optionsSheetVisible = false },
        )
    }
}

/** 去除连字符圆点的紧凑元信息行，并以柔和圆角实心播放小三角替代粗糙 Unicode 符号。 */
@Composable
private fun YouTubeVideoMetaRow(
    creatorName: String,
    formattedViews: String,
    formattedTime: String,
    metaColor: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (creatorName.isNotEmpty()) {
            Text(
                text = creatorName,
                style = MaterialTheme.typography.bodySmall,
                color = metaColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (formattedViews.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                PlayCountTriangleIcon(
                    color = metaColor.copy(alpha = 0.86f),
                    modifier = Modifier.size(9.dp),
                )
                Text(
                    text = formattedViews,
                    style = MaterialTheme.typography.bodySmall,
                    color = metaColor,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (formattedTime.isNotEmpty()) {
            Text(
                text = formattedTime,
                style = MaterialTheme.typography.bodySmall,
                color = metaColor,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun PlayCountTriangleIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Spacer(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val path = Path().apply {
                moveTo(w * 0.22f, h * 0.14f)
                lineTo(w * 0.86f, h * 0.50f)
                lineTo(w * 0.22f, h * 0.86f)
                close()
            }
            val stroke = Stroke(
                width = (w * 0.13f).coerceAtLeast(1.1f),
                join = StrokeJoin.Round,
                cap = StrokeCap.Round,
            )
            onDrawBehind {
                drawPath(path = path, color = color, style = stroke)
            }
        },
    )
}

/** 计算骨架屏标题区顶部内边距，钳位非负以防 `YOUTUBE_CARD_TITLE_TOP_OFFSET` 调整后触发 Compose 负 padding 崩溃。 */
internal fun resolveYouTubeCardSkeletonTitleTopPadding(
    showCreatorAvatar: Boolean,
    titleTopOffset: Dp = YOUTUBE_CARD_TITLE_TOP_OFFSET,
): Dp = if (showCreatorAvatar) (titleTopOffset - 2.dp).coerceAtLeast(0.dp) else 0.dp

/** 与 [YouTubeVideoCard] 同比例的全宽加载骨架卡片（整卡共享单一 Shimmer 动画实例）。 */
@Composable
fun YouTubeVideoCardSkeleton(
    modifier: Modifier = Modifier,
    containerColor: Color = youTubeVideoCardContainerColor(),
    shape: Shape = YouTubeCardShape,
    showCreatorAvatar: Boolean = true,
    infoTopPadding: Dp = 9.dp,
    infoBottomPadding: Dp = 10.dp,
) {
    val sharedShimmer = LocalSmdafShimmer.current ?: rememberShimmer(shimmerBounds = ShimmerBounds.Window)
    CompositionLocalProvider(LocalSmdafShimmer provides sharedShimmer) {
        Surface(
            color = containerColor,
            shape = shape,
            modifier = modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SmdafShimmerBox(
                    shape = RectangleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(YOUTUBE_CARD_COVER_ASPECT_RATIO),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, top = infoTopPadding, bottom = infoBottomPadding),
                    verticalAlignment = Alignment.Top,
                ) {
                    if (showCreatorAvatar) {
                        SmdafShimmerBox(
                            shape = CircleShape,
                            modifier = Modifier
                                .padding(top = YOUTUBE_CARD_AVATAR_TOP_OFFSET)
                                .size(YOUTUBE_CARD_AVATAR_SIZE),
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(
                                top = resolveYouTubeCardSkeletonTitleTopPadding(showCreatorAvatar),
                                end = 6.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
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
}

/** 卡片右下角 `•••` 弹出的统一单态底部选项面板：下一个播放、收藏/分类、前往 UP 主页、复制 BV 号。 */
@Composable
fun VideoCardOptionsSheet(
    bvid: String,
    title: String,
    creatorName: String,
    creatorId: Long,
    coverUrl: String,
    durationText: String,
    publishedAtEpochSeconds: Long = 0L,
    onCreatorClick: (() -> Unit)?,
    onDismiss: () -> Unit,
    onInterested: (() -> Unit)? = null,
    onNotInterested: (() -> Unit)? = null,
    onBlockCreator: (() -> Unit)? = null,
    dangerActionLabel: String? = null,
    onDangerAction: (() -> Unit)? = null,
    showFavoriteAction: Boolean = dangerActionLabel == null,
) {
    val context = LocalContext.current
    val libraryStore = LocalLibraryStore.current
    val remoteFavoriteHost = LocalRemoteFavoriteHost.current
    val enqueuePlayNext = LocalEnqueuePlayNext.current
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
    var remoteFolders by remember(bvid) { mutableStateOf<List<BilibiliFavoriteFolder>>(emptyList()) }
    var remoteLoading by remember(bvid) { mutableStateOf(false) }
    var remoteError by remember(bvid) { mutableStateOf<String?>(null) }
    var remoteNeedsLogin by remember(bvid) { mutableStateOf(false) }
    var remoteReloadNonce by remember(bvid) { mutableStateOf(0) }
    var remoteMutating by remember(bvid) { mutableStateOf(false) }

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

    if (categorySheetVisible && remoteFavoriteHost != null) {
        androidx.compose.runtime.LaunchedEffect(bvid, remoteReloadNonce) {
            remoteLoading = true
            remoteError = null
            remoteNeedsLogin = false
            try {
                remoteFolders = remoteFavoriteHost.loadFolders(bvid)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: LoginRequiredException) {
                remoteFolders = emptyList()
                remoteNeedsLogin = true
                remoteError = error.message ?: "请先登录 B 站后再操作收藏"
            } catch (error: Exception) {
                remoteFolders = emptyList()
                remoteError = error.message ?: "收藏夹加载失败"
            } finally {
                remoteLoading = false
            }
        }
        val anyFavorited = remoteFolders.any { it.isFavorited }
        FavoriteCategorySheet(
            currentCategory = "",
            categories = emptyList(),
            bilibiliFolders = remoteFolders,
            foldersLoading = remoteLoading,
            remoteOnly = true,
            foldersError = remoteError,
            foldersErrorActionLabel = if (remoteNeedsLogin) "去登录" else "重试",
            onFoldersErrorAction = {
                if (remoteNeedsLogin) {
                    categorySheetVisible = false
                    onDismiss()
                    remoteFavoriteHost.openLogin()
                } else {
                    remoteReloadNonce++
                }
            },
            showRemoveFavorite = anyFavorited,
            onToggleBilibiliFolder = { folder ->
                if (remoteMutating) return@FavoriteCategorySheet
                val add = !folder.isFavorited
                val prev = remoteFolders
                remoteFolders = prev.map {
                    if (it.id == folder.id) {
                        it.copy(
                            isFavorited = add,
                            mediaCount = (it.mediaCount + if (add) 1 else -1).coerceAtLeast(0),
                        )
                    } else {
                        it
                    }
                }
                remoteMutating = true
                scope.launch {
                    try {
                        remoteFavoriteHost.toggleFolder(buildLibraryVideo(folder.title), folder, add)
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        remoteFolders = prev
                        Toast.makeText(context, "操作失败", Toast.LENGTH_SHORT).show()
                    } finally {
                        remoteMutating = false
                    }
                }
            },
            onSelectCategory = {},
            onCreateCategory = { name ->
                scope.launch {
                    try {
                        remoteFavoriteHost.createFolderAndAdd(buildLibraryVideo(name), name)
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        Toast.makeText(context, "创建收藏夹失败", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onRemoveFavorite = {
                scope.launch {
                    try {
                        remoteFavoriteHost.removeAll(bvid)
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        Toast.makeText(context, "取消收藏失败", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onDismiss = {
                categorySheetVisible = false
                onDismiss()
            },
        )
        return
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

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val sheetBg = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    SmdafBottomSheet(onDismissRequest = onDismiss, containerColor = sheetBg) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
        ) {
            FadingTitle(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
            )
            Spacer(Modifier.height(6.dp))

            if (enqueuePlayNext != null) {
                OptionSheetRow(
                    icon = SmdafIcons.ListPlus,
                    label = "下一个播放",
                    onClick = {
                        val result = enqueuePlayNext(
                            PlaylistItem(
                                bvid = bvid,
                                title = title,
                                creatorName = creatorName,
                                creatorId = creatorId,
                                coverUrl = coverUrl,
                                durationText = durationText,
                                publishedAtEpochSeconds = publishedAtEpochSeconds,
                            ),
                        )
                        when (result) {
                            EnqueueNextResult.ADDED ->
                                Toast.makeText(context, "已添加到下一个播放", Toast.LENGTH_SHORT).show()
                            EnqueueNextResult.ALREADY_CURRENT ->
                                Toast.makeText(context, "当前正在播放该视频", Toast.LENGTH_SHORT).show()
                            EnqueueNextResult.IGNORED -> Unit
                        }
                        onDismiss()
                    },
                )
            }

            if (showFavoriteAction && (remoteFavoriteHost != null || libraryStore != null)) {
                OptionSheetRow(
                    icon = if (isFavorite) SmdafIcons.StarFilled else SmdafIcons.StarOutline,
                    label = if (remoteFavoriteHost != null) {
                        if (isFavorite) "已收藏 · 管理收藏夹" else "收藏到收藏夹"
                    } else {
                        when {
                            !isFavorite -> "收藏视频 / 选择收藏分类"
                            !currentCategory.isNullOrBlank() -> "已收藏（${currentCategory.orEmpty()}）· 更改分类"
                            else -> "已收藏 · 选择收藏分类或取消"
                        }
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

            if (onInterested != null) {
                OptionSheetRow(
                    icon = SmdafIcons.ThumbUpOutline,
                    label = "多推荐此类",
                    onClick = {
                        onDismiss()
                        onInterested()
                        Toast.makeText(context, "已记下，后续多推荐此类", Toast.LENGTH_SHORT).show()
                    },
                )
            }

            if (onNotInterested != null) {
                OptionSheetRow(
                    icon = SmdafIcons.ThumbDownOutline,
                    label = "不感兴趣",
                    onClick = {
                        onDismiss()
                        onNotInterested()
                    },
                )
            }

            if (creatorId > 0L && onBlockCreator != null) {
                OptionSheetRow(
                    icon = SmdafIcons.Close,
                    label = if (creatorName.isNotBlank()) "不再推荐 $creatorName" else "不再推荐该 UP 主",
                    onClick = {
                        onDismiss()
                        onBlockCreator()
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

            if (!dangerActionLabel.isNullOrBlank() && onDangerAction != null) {
                val dangerTint = if (isDark) {
                    com.smdaf.app.ui.theme.FavoriteRemoveRedDark
                } else {
                    com.smdaf.app.ui.theme.FavoriteRemoveRedLight
                }
                OptionSheetRow(
                    icon = SmdafIcons.Trash,
                    label = dangerActionLabel,
                    tintOverride = dangerTint,
                    onClick = {
                        onDismiss()
                        onDangerAction()
                    },
                )
            }
        }
    }
}

@Composable
private fun OptionSheetRow(
    icon: ImageVector,
    label: String,
    highlighted: Boolean = false,
    tintOverride: Color? = null,
    onClick: () -> Unit,
) {
    val tint = tintOverride ?: if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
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

/** 格式化全宽卡片紧凑元信息（无连字符圆点）：`UP名 播放量 相对时间`，缺失字段自动省略。 */
internal fun formatYouTubeVideoMeta(
    creatorName: String,
    viewCount: Long,
    publishedAtEpochSeconds: Long,
): String {
    val parts = buildList {
        val cleanName = creatorName.trim()
        if (cleanName.isNotEmpty()) add(cleanName)
        if (viewCount > 0L) add(formatViewCount(viewCount))
        if (publishedAtEpochSeconds > 0L) add(relativePublishedTime(publishedAtEpochSeconds))
    }
    return parts.joinToString("  ")
}
