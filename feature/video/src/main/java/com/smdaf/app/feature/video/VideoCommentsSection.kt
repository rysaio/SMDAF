package com.smdaf.app.feature.video

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.smdaf.app.domain.CommentPicture
import com.smdaf.app.domain.CommentReplyTarget
import com.smdaf.app.domain.CommentSortMode
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.ui.biliFitThumbnailUrl
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.designsystem.withStrokeWidth
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight
import com.smdaf.app.ui.theme.clampedControlSp
import kotlin.math.abs

private val EMOTE_PATTERN = Regex("\\[[^\\]]{1,32}]")
private val REPLY_PREFIX_PATTERN = Regex("^(回复\\s+)?(@[\\p{L}\\p{N}_\\-\\u4E00-\\u9FFF]{1,32})(\\s*[:：])?")
private val INLINE_MENTION_PATTERN = Regex("@[\\p{L}\\p{N}_\\-\\u4E00-\\u9FFF]{1,32}")
private const val COMMENT_COLLAPSE_MAX_LINES = 6
internal const val MAX_THREAD_VISUAL_DEPTH = 3
private val THREAD_ROOT_SPINE_X = 23.dp
private val THREAD_DEPTH0_AVATAR_START = 39.dp
private val THREAD_DEPTH0_AVATAR_SIZE = 26.dp
private val THREAD_SUB_AVATAR_SIZE = 24.dp
private val THREAD_INDENT_STEP = 26.dp
private val THREAD_ELBOW_RADIUS = 8.dp
private val THREAD_AVATAR_CONNECT_GAP = 3.dp
private val THREAD_TRUNK_TOP_GAP = 3.dp
private val THREAD_LINE_WIDTH = 1.15.dp
private val THREAD_TOP_PADDING = 10.dp
private val THREAD_BOTTOM_PADDING = 6.dp

internal data class ThreadedCommentNode(
    val comment: DiscussionComment,
    val depth: Int,
    val visualDepth: Int,
    val parentTrunkLevel: Int,
    val parentTrunkContinuesBelow: Boolean,
    val startsChildTrunkBelow: Boolean,
    val passThroughTrunkLevels: List<Int>,
)

/**
 * 将平铺的楼中楼回复列表重构为按回复关系聚合的树形顺序：
 * - 优先挂在 `parentId` 对应的父评论下；若中间父评缺失但 `dialogId` 仍在当前列表中，则回退挂在 `dialogId` 下保持会话连续；
 * - 其余无匹配父节点的孤立回复直接挂在楼主（`rootId`）下兜底展示；
 * - 仅同一父评论下的直接子回复按时间升序排列（同秒时本地新建占位评论靠后）。
 */
internal fun buildThreadedCommentNodes(
    rootId: Long,
    replies: List<DiscussionComment>,
): List<ThreadedCommentNode> {
    if (replies.isEmpty()) return emptyList()
    val chronologicalOrder = compareBy<DiscussionComment>(
        { it.createdAtEpochSeconds },
        { if (it.id < 0L) 1 else 0 },
        { if (it.id < 0L) -it.id else it.id },
    )
    val uniqueReplies = replies.distinctBy { it.id }.let { list ->
        if (rootId > 0L) list.filterNot { it.id == rootId } else list
    }
    if (uniqueReplies.isEmpty()) return emptyList()

    val byId = uniqueReplies.associateBy { it.id }
    val childrenByParent = LinkedHashMap<Long, MutableList<DiscussionComment>>()
    fun addChild(parentKey: Long, child: DiscussionComment) {
        childrenByParent.getOrPut(parentKey) { mutableListOf() }.add(child)
    }

    for (reply in uniqueReplies) {
        val targetParent = when {
            reply.parentId <= 0L || reply.parentId == rootId -> rootId
            reply.parentId != reply.id && reply.parentId in byId -> reply.parentId
            reply.dialogId > 0L && reply.dialogId != rootId && reply.dialogId != reply.id && reply.dialogId in byId -> reply.dialogId
            else -> rootId
        }
        addChild(targetParent, reply)
    }
    childrenByParent.values.forEach { it.sortWith(chronologicalOrder) }

    val ordered = ArrayList<Pair<DiscussionComment, Int>>(uniqueReplies.size)
    val visited = HashSet<Long>(uniqueReplies.size)
    fun visit(node: DiscussionComment, depth: Int) {
        if (!visited.add(node.id)) return
        ordered.add(node to depth)
        childrenByParent[node.id]?.forEach { child -> visit(child, depth + 1) }
    }

    childrenByParent[rootId]?.forEach { child -> visit(child, 0) }
    if (visited.size < uniqueReplies.size) {
        uniqueReplies.filter { it.id !in visited }.sortedWith(chronologicalOrder).forEach { orphan ->
            visit(orphan, 0)
        }
    }

    val openTrunks = HashSet<Int>()
    val result = arrayOfNulls<ThreadedCommentNode>(ordered.size)
    for (i in ordered.lastIndex downTo 0) {
        val (comment, depth) = ordered[i]
        val visualDepth = depth.coerceAtMost(MAX_THREAD_VISUAL_DEPTH)
        val parentTrunkLevel = (visualDepth - 1).coerceAtLeast(-1)
        val parentContinues = parentTrunkLevel in openTrunks
        val startsChildTrunk = visualDepth < MAX_THREAD_VISUAL_DEPTH && visualDepth in openTrunks
        val passThrough = openTrunks.filter { it < parentTrunkLevel }.sorted()
        result[i] = ThreadedCommentNode(
            comment = comment,
            depth = depth,
            visualDepth = visualDepth,
            parentTrunkLevel = parentTrunkLevel,
            parentTrunkContinuesBelow = parentContinues,
            startsChildTrunkBelow = startsChildTrunk,
            passThroughTrunkLevels = passThrough,
        )
        openTrunks.remove(visualDepth)
        openTrunks.add(parentTrunkLevel)
    }
    return result.filterNotNull()
}

private fun threadAvatarSize(visualDepth: Int): Dp =
    if (visualDepth == 0) THREAD_DEPTH0_AVATAR_SIZE else THREAD_SUB_AVATAR_SIZE

private fun threadAvatarStart(visualDepth: Int): Dp = when (visualDepth) {
    0 -> THREAD_DEPTH0_AVATAR_START
    else -> THREAD_DEPTH0_AVATAR_START + 27.dp + THREAD_INDENT_STEP * (visualDepth - 1)
}

private fun threadSpineX(level: Int): Dp =
    if (level < 0) THREAD_ROOT_SPINE_X
    else threadAvatarStart(level) + threadAvatarSize(level) / 2

@Composable
internal fun VideoDetailTabBar(
    pagerState: PagerState,
    commentCount: Int,
    showScrollToTop: Boolean,
    onSelectTab: (Int) -> Unit,
    onScrollToTop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val primaryText = videoDetailPrimaryContentColor()
    val secondaryText = videoDetailSecondaryContentColor()
    val dividerColor = videoDetailDividerColor()
    val accentColor = MaterialTheme.colorScheme.primary
    val chipColor = videoDetailChipColor()
    val titles = remember(commentCount) {
        listOf("相关推荐", if (commentCount > 0) "评论 ${formatViewCount(commentCount.toLong())}" else "评论")
    }
    val tabCenters = remember { mutableStateMapOf<Int, Float>() }
    val density = LocalDensity.current
    val indicatorWidthPx = with(density) { 26.dp.toPx() }
    val startPaddingPx = with(density) { 12.dp.toPx() }
    val activeIndex by remember(pagerState) { derivedStateOf { pagerState.targetPage.coerceIn(0, 1) } }

    Surface(color = bgColor, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
            Box(Modifier.fillMaxWidth().height(42.dp)) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                        titles.forEachIndexed { index, title ->
                            val selected = index == activeIndex
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .onGloballyPositioned { tabCenters[index] = it.positionInParent().x + it.size.width / 2f }
                                    .clickable(remember { MutableInteractionSource() }, null) { onSelectTab(index) }
                                    .padding(horizontal = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = title,
                                    fontSize = clampedControlSp(14f),
                                    lineHeight = clampedControlSp(18f),
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) primaryText else secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = showScrollToTop,
                        enter = fadeIn(tween(160)) + scaleIn(tween(160), initialScale = 0.92f),
                        exit = fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.92f),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(chipColor)
                                .clickable(onClick = onScrollToTop),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(SmdafIcons.ScrollToTop.withStrokeWidth(VIDEO_DETAIL_ICON_STROKE), "回到顶部", Modifier.size(14.dp), primaryText)
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .graphicsLayer {
                            val cur = pagerState.currentPage.coerceIn(0, 1)
                            val frac = pagerState.currentPageOffsetFraction
                            val next = (cur + if (frac > 0f) 1 else if (frac < 0f) -1 else 0).coerceIn(0, 1)
                            val c0 = tabCenters[cur]
                            val c1 = tabCenters[next]
                            val center = if (c0 != null && c1 != null) c0 + (c1 - c0) * abs(frac).coerceIn(0f, 1f) else tabCenters[activeIndex]
                            alpha = if (center != null) 1f else 0f
                            if (center != null) translationX = startPaddingPx + center - indicatorWidthPx / 2f
                        }
                        .padding(bottom = 2.dp)
                        .width(26.dp)
                        .height(2.5.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(accentColor),
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
        }
    }
}

@Composable
internal fun VideoCommentsPane(
    bvid: String,
    state: VideoUiState,
    viewModel: VideoViewModel,
    videoCreatorId: Long,
    blockedAuthorMid: Long?,
    mainListState: LazyListState,
    threadListState: LazyListState,
    onInputFocusRequested: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    var draftText by remember(bvid) { mutableStateOf("") }
    var previewImageUrl by remember { mutableStateOf<String?>(null) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(state.replyTarget) {
        if (state.replyTarget != null) {
            onInputFocusRequested()
            runCatching { focusRequester.requestFocus() }
        }
    }

    Column(modifier = modifier.fillMaxSize().background(bgColor).imePadding()) {
        state.commentActionError?.let { err ->
            MessagePanel(
                title = "评论操作未完成",
                detail = err,
                actionLabel = if (state.commentRequiresLogin) "去登录" else "关闭",
                onAction = {
                    val needLogin = state.commentRequiresLogin
                    viewModel.clearCommentActionError()
                    if (needLogin) onLogin()
                },
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(
                targetState = state.activeThreadRoot,
                contentKey = { it?.id ?: 0L },
                transitionSpec = {
                    when {
                        targetState != null && initialState == null ->
                            (slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 4 } + fadeIn(tween(180)))
                                .togetherWith(fadeOut(tween(140)))
                        targetState == null && initialState != null ->
                            fadeIn(tween(160)).togetherWith(
                                slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { it / 4 } + fadeOut(tween(150)),
                            )
                        else -> fadeIn(tween(150)).togetherWith(fadeOut(tween(120)))
                    }
                },
                label = "comment-thread-switch",
            ) { threadRoot ->
                if (threadRoot == null) {
                    MainCommentsList(
                        state = state,
                        viewModel = viewModel,
                        videoCreatorId = videoCreatorId,
                        blockedAuthorMid = blockedAuthorMid,
                        listState = mainListState,
                        onOpenAuthor = onOpenAuthor,
                        onLogin = onLogin,
                        onPreviewImage = { previewImageUrl = it },
                    )
                } else {
                    CommentThreadView(
                        root = threadRoot,
                        state = state,
                        viewModel = viewModel,
                        videoCreatorId = videoCreatorId,
                        blockedAuthorMid = blockedAuthorMid,
                        listState = threadListState,
                        onOpenAuthor = onOpenAuthor,
                        onPreviewImage = { previewImageUrl = it },
                    )
                }
            }
        }

        CommentInputBar(
            value = draftText,
            onValueChange = { draftText = it },
            replyTarget = state.replyTarget,
            activeThreadRoot = state.activeThreadRoot,
            submitting = state.commentSubmitting,
            detailReady = state.detail != null,
            focusRequester = focusRequester,
            onFocusGained = onInputFocusRequested,
            onClearReplyTarget = viewModel::clearReplyTarget,
            onSubmit = {
                val content = draftText.trim()
                if (content.isNotEmpty()) viewModel.submitComment(content) { draftText = "" }
            },
        )
    }

    previewImageUrl?.let { CommentImageViewerDialog(it) { previewImageUrl = null } }
}

@Composable
private fun MainCommentsList(
    state: VideoUiState,
    viewModel: VideoViewModel,
    videoCreatorId: Long,
    blockedAuthorMid: Long?,
    listState: LazyListState,
    onOpenAuthor: (Long, String, String) -> Unit,
    onLogin: () -> Unit,
    onPreviewImage: (String) -> Unit,
) {
    val secondaryText = videoDetailSecondaryContentColor()
    val dividerColor = videoDetailDividerColor()

    SmdafVerticalFeedList(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
        loadMoreEnabled = state.comments.isNotEmpty() && state.commentsHasMore && !state.commentsLoading && !state.commentsLoadingMore,
        loadMoreBuffer = 4,
        loadMoreMinVisibleIndex = 1,
        onLoadMore = viewModel::loadMoreComments,
        blockHorizontalDragClick = false,
    ) {
        item(key = "comments-sort-bar", contentType = "comments-sort") {
            CommentSortBar(state.commentSortMode, viewModel::switchCommentSort)
        }
        when {
            state.commentsLoading && state.comments.isEmpty() ->
                items(5, key = { "comment-skeleton-$it" }) { CommentRowSkeleton() }
            state.commentsError != null && state.comments.isEmpty() ->
                item("comments-error") {
                    MessagePanel(
                        title = "评论加载失败",
                        detail = state.commentsError,
                        actionLabel = if (state.commentsErrorRequiresLogin) "去登录" else "重试",
                        onAction = if (state.commentsErrorRequiresLogin) onLogin else viewModel::retryComments,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 18.dp),
                    )
                }
            state.commentsLoaded && state.comments.isEmpty() ->
                item("comments-empty") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "暂无评论，来发一条吧",
                            fontSize = 13.5.sp,
                            color = secondaryText,
                        )
                        if (state.commentsHasMore) {
                            TextButton(onClick = viewModel::loadMoreComments) { Text("加载下一页评论", fontSize = 13.sp) }
                        }
                    }
                }
            else -> {
                items(state.comments, key = { "comment-${it.id}" }, contentType = { "comment-item" }) { comment ->
                    CommentCard(
                        comment = comment,
                        videoCreatorId = videoCreatorId,
                        blockedAuthorMid = blockedAuthorMid,
                        showRepliesEntry = true,
                        onToggleLike = { viewModel.toggleCommentLike(comment) },
                        onToggleHate = { viewModel.toggleCommentHate(comment) },
                        onReply = { viewModel.startReplyTo(comment) },
                        onOpenThread = { viewModel.openCommentThread(comment) },
                        onOpenAuthor = onOpenAuthor,
                        onPreviewImage = onPreviewImage,
                    )
                    HorizontalDivider(Modifier.padding(start = 56.dp, end = 12.dp), 0.5.dp, dividerColor.copy(alpha = 0.65f))
                }
                commentListFooter("comments", state.commentsLoadingMore, state.commentsHasMore, "已经到底了", secondaryText)
            }
        }
    }
}

private fun LazyListScope.commentListFooter(
    keyPrefix: String,
    loadingMore: Boolean,
    hasMore: Boolean,
    endLabel: String,
    secondaryText: Color,
) {
    if (loadingMore) {
        item("$keyPrefix-loading-more") {
            Box(Modifier.fillMaxWidth().padding(vertical = 15.dp), Alignment.Center) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = secondaryText)
            }
        }
    } else if (!hasMore) {
        item("$keyPrefix-end") {
            Box(Modifier.fillMaxWidth().padding(vertical = 15.dp), Alignment.Center) {
                Text(endLabel, fontSize = 12.sp, color = secondaryText.copy(alpha = 0.78f))
            }
        }
    }
}

@Composable
private fun CommentSortBar(selectedSort: CommentSortMode, onSelectSort: (CommentSortMode) -> Unit) {
    val primaryText = videoDetailPrimaryContentColor()
    val secondaryText = videoDetailSecondaryContentColor()
    val chipColor = videoDetailChipColor()
    val selectedTextColor = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) VideoDetailBackgroundDark else VideoDetailBackgroundLight

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CommentSortMode.entries.forEach { mode ->
                val selected = mode == selectedSort
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (selected) primaryText else chipColor)
                        .clickable { onSelectSort(mode) }
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(mode.label, fontSize = clampedControlSp(12.5f), lineHeight = clampedControlSp(16f), fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = if (selected) selectedTextColor else secondaryText, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun CommentCard(
    comment: DiscussionComment,
    videoCreatorId: Long,
    blockedAuthorMid: Long?,
    showRepliesEntry: Boolean,
    onToggleLike: () -> Unit,
    onToggleHate: () -> Unit,
    onReply: () -> Unit,
    onOpenThread: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onPreviewImage: (String) -> Unit,
    modifier: Modifier = Modifier,
    avatarSize: Dp = 34.dp,
    horizontalPadding: Dp = 12.dp,
    verticalPadding: Dp = 10.dp,
    avatarSpacing: Dp = 10.dp,
    topPadding: Dp = verticalPadding,
    bottomPadding: Dp = verticalPadding,
    actionSpacing: Dp = 12.dp,
) {
    val primaryText = videoDetailPrimaryContentColor()
    val secondaryText = videoDetailSecondaryContentColor()
    val linkBlue = videoDetailLinkBlueColor()
    val accentColor = MaterialTheme.colorScheme.primary
    val chipColor = videoDetailChipColor()
    val canOpenAuthor = comment.authorMid > 0L && comment.authorMid != blockedAuthorMid
    val authorClick = if (canOpenAuthor) Modifier.clickable { onOpenAuthor(comment.authorMid, comment.author, comment.authorAvatar) } else Modifier
    val actionsEnabled = comment.id > 0L

    Row(
        modifier.fillMaxWidth().padding(start = horizontalPadding, end = horizontalPadding, top = topPadding, bottom = bottomPadding),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.clip(CircleShape).then(authorClick)) { AuthorAvatar(comment.authorAvatar, avatarSize) }
        Spacer(Modifier.width(avatarSpacing))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = comment.author.ifBlank { "匿名用户" },
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Medium,
                    color = primaryText.copy(alpha = 0.90f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).then(authorClick),
                )
                if (comment.authorMid > 0L && comment.authorMid == videoCreatorId) {
                    CommentMiniBadge("UP主", accentColor.copy(alpha = 0.14f), accentColor)
                }
                if (comment.isTop) CommentMiniBadge("置顶", chipColor, secondaryText)
            }

            val timeLine = remember(comment.createdAtEpochSeconds) {
                relativePublishedTime(comment.createdAtEpochSeconds)
            }
            Text(timeLine, fontSize = 11.5.sp, lineHeight = 15.sp, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))

            if (comment.text.isNotBlank()) {
                Spacer(Modifier.height(5.dp))
                ExpandableCommentText(comment.text, comment.emoteUrls, primaryText, linkBlue, secondaryText)
            }
            if (comment.pictures.isNotEmpty()) {
                Spacer(Modifier.height(7.dp))
                CommentPicturesGrid(comment.pictures, onPreviewImage)
            }

            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                if (comment.upLiked) {
                    CommentMiniBadge("UP觉得很赞", chipColor, secondaryText)
                    Spacer(Modifier.weight(1f))
                }
                CommentActionIconButton(SmdafIcons.ThumbUp, if (comment.likeCount > 0L) formatViewCount(comment.likeCount) else "", comment.isLiked, actionsEnabled, accentColor, secondaryText, if (comment.isLiked) "取消点赞" else "点赞", onToggleLike)
                Spacer(Modifier.width(actionSpacing))
                CommentActionIconButton(SmdafIcons.ThumbDown, if (comment.hateCount > 0L) formatViewCount(comment.hateCount) else "", comment.isHated, actionsEnabled, accentColor, secondaryText, if (comment.isHated) "取消踩" else "踩", onToggleHate)
                Spacer(Modifier.width(actionSpacing))
                CommentActionIconButton(SmdafIcons.Comment, "", false, actionsEnabled, accentColor, secondaryText, "回复评论", onReply)
            }

            if (showRepliesEntry && comment.replyCount > 0 && actionsEnabled) {
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onOpenThread).padding(vertical = 3.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text("${comment.replyCount} 条回复", fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium, color = linkBlue)
                    ObtuseChevronDown(linkBlue, Modifier.size(12.dp, 7.dp))
                }
            }
        }
    }
}

@Composable
private fun CommentThreadView(
    root: DiscussionComment,
    state: VideoUiState,
    viewModel: VideoViewModel,
    videoCreatorId: Long,
    blockedAuthorMid: Long?,
    listState: LazyListState,
    onOpenAuthor: (Long, String, String) -> Unit,
    onPreviewImage: (String) -> Unit,
) {
    val primaryText = videoDetailPrimaryContentColor()
    val secondaryText = videoDetailSecondaryContentColor()
    val dividerColor = videoDetailDividerColor()
    val bgColor = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val lineColor = remember(secondaryText, bgColor) { secondaryText.copy(alpha = 0.30f).compositeOver(bgColor) }
    val threadedNodes = remember(root.id, state.threadReplies) { buildThreadedCommentNodes(root.id, state.threadReplies) }
    var opExpanded by remember(root.id) { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(CircleShape).clickable(onClick = viewModel::closeCommentThread), Alignment.Center) {
                Icon(SmdafIcons.Back.withStrokeWidth(VIDEO_DETAIL_ICON_STROKE), "返回评论列表", Modifier.size(19.dp), primaryText)
            }
            Spacer(Modifier.width(4.dp))
            Text("回复详情", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
            if (state.threadTotalCount > 0) {
                Spacer(Modifier.width(6.dp))
                Text("共 ${state.threadTotalCount} 条", fontSize = 12.sp, color = secondaryText)
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
        OpPinnedHeader(root, opExpanded, videoCreatorId, blockedAuthorMid, { opExpanded = !opExpanded }, { viewModel.toggleCommentLike(root) }, { viewModel.toggleCommentHate(root) }, { viewModel.startReplyTo(root) }, onOpenAuthor, onPreviewImage)
        HorizontalDivider(thickness = 0.5.dp, color = dividerColor)

        SmdafVerticalFeedList(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(top = 0.dp, bottom = 16.dp),
            loadMoreEnabled = state.threadReplies.isNotEmpty() && state.threadHasMore && !state.threadLoading && !state.threadLoadingMore,
            loadMoreBuffer = 4,
            loadMoreMinVisibleIndex = 1,
            onLoadMore = viewModel::loadMoreThreadReplies,
            blockHorizontalDragClick = false,
        ) {
            when {
                state.threadLoading && state.threadReplies.isEmpty() ->
                    items(4, key = { "thread-skeleton-$it" }) { CommentRowSkeleton() }
                state.threadError != null && state.threadReplies.isEmpty() ->
                    item("thread-error") {
                        MessagePanel(
                            title = "楼中楼加载失败",
                            detail = state.threadError,
                            actionLabel = "重试",
                            onAction = viewModel::retryThreadReplies,
                            modifier = Modifier.padding(14.dp, 18.dp),
                        )
                    }
                state.threadReplies.isEmpty() ->
                    item("thread-empty") {
                        Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), Alignment.Center) {
                            Text("暂无更多回复", fontSize = 13.sp, color = secondaryText)
                        }
                    }
                else -> {
                    items(threadedNodes, key = { "sub-reply-${it.comment.id}" }, contentType = { "sub-reply-item" }) { node ->
                        val reply = node.comment
                        SubReplyThreadItem(
                            node = node,
                            videoCreatorId = videoCreatorId,
                            blockedAuthorMid = blockedAuthorMid,
                            lineColor = lineColor,
                            onToggleLike = { viewModel.toggleCommentLike(reply) },
                            onToggleHate = { viewModel.toggleCommentHate(reply) },
                            onReply = { viewModel.startReplyTo(reply) },
                            onOpenAuthor = onOpenAuthor,
                            onPreviewImage = onPreviewImage,
                        )
                    }
                    commentListFooter("thread", state.threadLoadingMore, state.threadHasMore, "已展示全部回复", secondaryText)
                }
            }
        }
    }
}

@Composable
private fun OpPinnedHeader(
    root: DiscussionComment,
    expanded: Boolean,
    videoCreatorId: Long,
    blockedAuthorMid: Long?,
    onToggleExpand: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleHate: () -> Unit,
    onReply: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onPreviewImage: (String) -> Unit,
) {
    val primaryText = videoDetailPrimaryContentColor()
    val secondaryText = videoDetailSecondaryContentColor()
    val linkBlue = videoDetailLinkBlueColor()
    val chipColor = videoDetailChipColor()

    if (!expanded) {
        Row(
            modifier = Modifier.fillMaxWidth().background(chipColor.copy(alpha = 0.45f)).clickable(onClick = onToggleExpand).padding(12.dp, 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AuthorAvatar(root.authorAvatar, 22.dp)
            val summary = remember(root.author, root.text, root.pictures.size, primaryText, secondaryText) {
                val body = root.text.replace('\n', ' ').trim().ifBlank { if (root.pictures.isNotEmpty()) "[图片]" else "" }
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Medium, color = primaryText)) { append(root.author.ifBlank { "楼主" }) }
                    append("：")
                    withStyle(SpanStyle(color = secondaryText)) { append(body) }
                }
            }
            Text(summary, fontSize = 12.5.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("展开", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = linkBlue, maxLines = 1)
        }
    } else {
        Column(Modifier.fillMaxWidth().background(chipColor.copy(alpha = 0.32f))) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("楼主评论", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = secondaryText)
                Text("收起", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = linkBlue, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onToggleExpand).padding(4.dp, 2.dp))
            }
            CommentCard(root, videoCreatorId, blockedAuthorMid, false, onToggleLike, onToggleHate, onReply, {}, onOpenAuthor, onPreviewImage, verticalPadding = 8.dp)
        }
    }
}

@Composable
private fun SubReplyThreadItem(
    node: ThreadedCommentNode,
    videoCreatorId: Long,
    blockedAuthorMid: Long?,
    lineColor: Color,
    onToggleLike: () -> Unit,
    onToggleHate: () -> Unit,
    onReply: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onPreviewImage: (String) -> Unit,
) {
    val avatarSize = threadAvatarSize(node.visualDepth)
    val avatarStart = threadAvatarStart(node.visualDepth)

    Box(
        modifier = Modifier.fillMaxWidth().drawBehind {
            val strokePx = THREAD_LINE_WIDTH.toPx()
            val parentX = threadSpineX(node.parentTrunkLevel).toPx()
            val avatarCenterY = (THREAD_TOP_PADDING + avatarSize / 2).toPx()
            val endX = (avatarStart - THREAD_AVATAR_CONNECT_GAP).toPx()
            val r = THREAD_ELBOW_RADIUS.toPx().coerceAtMost((endX - parentX).coerceAtLeast(0f))
            val bendY = (avatarCenterY - r).coerceAtLeast(0f)
            val elbowStroke = Stroke(strokePx, cap = StrokeCap.Butt, join = StrokeJoin.Round)

            // 1. 穿过左侧的祖先竖线（层级 < parentTrunkLevel）
            for (level in node.passThroughTrunkLevels) {
                val x = threadSpineX(level).toPx()
                drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), strokePx, StrokeCap.Butt)
            }

            // 2. 父级竖线与圆角折线连向本条头像左侧中心
            if (node.parentTrunkContinuesBelow) {
                drawLine(lineColor, Offset(parentX, 0f), Offset(parentX, size.height), strokePx, StrokeCap.Butt)
                val branch = Path().apply {
                    moveTo(parentX, bendY)
                    quadraticTo(parentX, avatarCenterY, parentX + r, avatarCenterY)
                    lineTo(endX, avatarCenterY)
                }
                drawPath(branch, lineColor, style = elbowStroke)
            } else {
                val elbow = Path().apply {
                    moveTo(parentX, 0f)
                    lineTo(parentX, bendY)
                    quadraticTo(parentX, avatarCenterY, parentX + r, avatarCenterY)
                    lineTo(endX, avatarCenterY)
                }
                drawPath(elbow, lineColor, style = elbowStroke)
            }

            // 3. 若本条存在未超过最大缩进深度的子回复，从本条头像底边正中向下起一条子级竖线
            if (node.startsChildTrunkBelow) {
                val selfX = threadSpineX(node.visualDepth).toPx()
                val startY = (THREAD_TOP_PADDING + avatarSize + THREAD_TRUNK_TOP_GAP).toPx()
                if (startY < size.height) {
                    drawLine(lineColor, Offset(selfX, startY), Offset(selfX, size.height), strokePx, StrokeCap.Round)
                }
            }
        },
    ) {
        CommentCard(
            comment = node.comment,
            videoCreatorId = videoCreatorId,
            blockedAuthorMid = blockedAuthorMid,
            showRepliesEntry = false,
            onToggleLike = onToggleLike,
            onToggleHate = onToggleHate,
            onReply = onReply,
            onOpenThread = {},
            onOpenAuthor = onOpenAuthor,
            onPreviewImage = onPreviewImage,
            modifier = Modifier.fillMaxWidth().padding(start = avatarStart, end = 12.dp),
            avatarSize = avatarSize,
            horizontalPadding = 0.dp,
            topPadding = THREAD_TOP_PADDING,
            bottomPadding = THREAD_BOTTOM_PADDING,
            avatarSpacing = 8.dp,
            actionSpacing = 8.dp,
        )
    }
}

@Composable
private fun CommentInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    replyTarget: CommentReplyTarget?,
    activeThreadRoot: DiscussionComment?,
    submitting: Boolean,
    detailReady: Boolean,
    focusRequester: FocusRequester,
    onFocusGained: () -> Unit,
    onClearReplyTarget: () -> Unit,
    onSubmit: () -> Unit,
) {
    val bgColor = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val chipColor = videoDetailChipColor()
    val primaryText = videoDetailPrimaryContentColor()
    val secondaryText = videoDetailSecondaryContentColor()
    val accentColor = MaterialTheme.colorScheme.primary
    val onAccentColor = MaterialTheme.colorScheme.onPrimary
    val canSend = detailReady && value.trim().isNotEmpty() && !submitting
    val placeholder = when {
        replyTarget != null -> "回复 @${replyTarget.targetAuthor}..."
        activeThreadRoot != null -> "回复楼主 @${activeThreadRoot.author}..."
        else -> "评论..."
    }

    Surface(color = bgColor, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 0.5.dp, color = videoDetailDividerColor())
            AnimatedVisibility(visible = replyTarget != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("正在回复 @${replyTarget?.targetAuthor.orEmpty()}", fontSize = 12.sp, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Box(Modifier.size(24.dp).clip(CircleShape).clickable(onClick = onClearReplyTarget), Alignment.Center) {
                        Icon(SmdafIcons.Close.withStrokeWidth(VIDEO_DETAIL_ICON_STROKE), "取消回复对象", Modifier.size(14.dp), secondaryText)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp, 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 38.dp).clip(RoundedCornerShape(19.dp)).background(chipColor).padding(14.dp, 9.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) {
                        Text(placeholder, fontSize = 13.5.sp, lineHeight = 18.sp, color = secondaryText.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        enabled = !submitting,
                        textStyle = TextStyle(fontSize = 13.5.sp, lineHeight = 18.sp, color = primaryText),
                        cursorBrush = SolidColor(accentColor),
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { if (canSend) onSubmit() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).onFocusChanged { if (it.isFocused) onFocusGained() },
                    )
                }
                Box(
                    modifier = Modifier.height(36.dp).clip(CircleShape).background(if (canSend) accentColor else chipColor).clickable(enabled = canSend, onClick = onSubmit).padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (submitting) {
                        CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp, color = primaryText)
                    } else {
                        Icon(SmdafIcons.Send.withStrokeWidth(VIDEO_DETAIL_ICON_STROKE), "发送评论", Modifier.size(16.dp), if (canSend) onAccentColor else secondaryText.copy(alpha = 0.6f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpandableCommentText(text: String, emoteUrls: Map<String, String>, textColor: Color, mentionColor: Color, secondaryColor: Color) {
    var expanded by remember(text) { mutableStateOf(false) }
    var hasOverflow by remember(text) { mutableStateOf(false) }
    val context = LocalContext.current
    val annotated = remember(text, emoteUrls, mentionColor) { buildCommentAnnotatedString(text, emoteUrls, mentionColor) }
    val inlineContent = remember(emoteUrls) {
        emoteUrls.mapValues { (key, url) ->
            InlineTextContent(Placeholder(18.sp, 18.sp, PlaceholderVerticalAlign.TextCenter)) {
                val req = remember(url, context) { ImageRequest.Builder(context).data(url).crossfade(false).build() }
                AsyncImage(req, key, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Text(
            text = annotated,
            inlineContent = inlineContent,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = textColor,
            maxLines = if (expanded) Int.MAX_VALUE else COMMENT_COLLAPSE_MAX_LINES,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) hasOverflow = it.hasVisualOverflow },
        )
        if (hasOverflow || expanded) {
            Text(
                text = if (expanded) "收起" else "展开",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = secondaryColor,
                modifier = Modifier.padding(top = 2.dp).clip(RoundedCornerShape(4.dp)).clickable { expanded = !expanded }.padding(vertical = 2.dp),
            )
        }
    }
}

internal fun buildCommentAnnotatedString(text: String, emoteUrls: Map<String, String>, mentionColor: Color): AnnotatedString =
    buildAnnotatedString {
        var cursor = 0
        REPLY_PREFIX_PATTERN.find(text)?.let { m ->
            append(m.groups[1]?.value.orEmpty())
            m.groups[2]?.value?.let { withStyle(SpanStyle(color = mentionColor, fontWeight = FontWeight.Medium)) { append(it) } }
            append(m.groups[3]?.value.orEmpty())
            cursor = m.range.last + 1
        }
        val rest = text.substring(cursor)
        val tokens = buildList<Pair<IntRange, Boolean>> {
            if (emoteUrls.isNotEmpty()) {
                EMOTE_PATTERN.findAll(rest).filter { it.value in emoteUrls }.forEach { add(it.range to true) }
            }
            INLINE_MENTION_PATTERN.findAll(rest).forEach { m ->
                if (none { (r, _) -> m.range.first <= r.last && m.range.last >= r.first }) add(m.range to false)
            }
        }.sortedBy { it.first.first }
        var pos = 0
        for ((range, isEmote) in tokens) {
            if (range.first < pos) continue
            if (range.first > pos) append(rest.substring(pos, range.first))
            val tok = rest.substring(range.first, range.last + 1)
            if (isEmote) appendInlineContent(tok, tok) else withStyle(SpanStyle(color = mentionColor)) { append(tok) }
            pos = range.last + 1
        }
        if (pos < rest.length) append(rest.substring(pos))
    }

@Composable
private fun CommentPicturesGrid(pictures: List<CommentPicture>, onClickImage: (String) -> Unit) {
    val context = LocalContext.current
    val chipColor = videoDetailChipColor()
    if (pictures.size == 1) {
        val pic = pictures.first()
        val ratio = if (pic.width > 0 && pic.height > 0) (pic.width.toFloat() / pic.height.toFloat()).coerceIn(0.65f, 1.85f) else 1.33f
        AsyncImage(
            model = ImageRequest.Builder(context).data(biliFitThumbnailUrl(pic.url, 480)).crossfade(true).build(),
            contentDescription = "评论图片",
            contentScale = ContentScale.Crop,
            modifier = Modifier.widthIn(max = 210.dp).heightIn(max = 210.dp).aspectRatio(ratio).clip(RoundedCornerShape(10.dp)).background(chipColor).clickable { onClickImage(pic.url) },
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            pictures.take(9).chunked(3).forEach { rowPics ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    rowPics.forEach { pic ->
                        AsyncImage(
                            model = ImageRequest.Builder(context).data(biliFitThumbnailUrl(pic.url, 320)).crossfade(true).build(),
                            contentDescription = "评论图片",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(86.dp).clip(RoundedCornerShape(8.dp)).background(chipColor).clickable { onClickImage(pic.url) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentActionIconButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean,
    activeTint: Color,
    inactiveTint: Color,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val tint = if (!enabled) inactiveTint.copy(alpha = 0.45f) else if (active) activeTint else inactiveTint
    Row(
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(enabled = enabled, onClick = onClick).padding(4.dp, 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon.withStrokeWidth(VIDEO_DETAIL_ICON_STROKE), contentDescription, Modifier.size(15.dp), tint)
        if (label.isNotEmpty()) {
            Text(label, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = if (active) FontWeight.Medium else FontWeight.Normal, color = tint, maxLines = 1)
        }
    }
}

@Composable
private fun CommentMiniBadge(text: String, containerColor: Color, textColor: Color) {
    Box(Modifier.clip(RoundedCornerShape(4.dp)).background(containerColor).padding(5.dp, 1.dp), Alignment.Center) {
        Text(text, fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium, color = textColor, maxLines = 1)
    }
}

@Composable
private fun ObtuseChevronDown(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val strokePx = 1.6.dp.toPx()
        val path = Path().apply {
            moveTo(strokePx, size.height * 0.24f)
            lineTo(size.width / 2f, size.height * 0.78f)
            lineTo(size.width - strokePx, size.height * 0.24f)
        }
        drawPath(path, color, style = Stroke(strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun CommentRowSkeleton() {
    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        SmdafShimmerBox(Modifier.size(34.dp), CircleShape)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            SmdafShimmerBox(Modifier.width(96.dp).height(12.dp), RoundedCornerShape(4.dp))
            SmdafShimmerBox(Modifier.fillMaxWidth(0.92f).height(13.dp), RoundedCornerShape(4.dp))
            SmdafShimmerBox(Modifier.fillMaxWidth(0.64f).height(13.dp), RoundedCornerShape(4.dp))
        }
    }
}

@Composable
private fun CommentImageViewerDialog(imageUrl: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.92f))
                .clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(imageUrl).crossfade(true).build(),
                contentDescription = "查看原图",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
        }
    }
}
