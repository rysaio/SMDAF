package com.smdaf.app.feature.video

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.CommentPicture
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.withStrokeWidth
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight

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
internal fun CommentThreadView(
    root: DiscussionComment,
    state: VideoUiState,
    viewModel: VideoViewModel,
    videoCreatorId: Long,
    blockedAuthorMid: Long?,
    listState: LazyListState,
    onOpenAuthor: (Long, String, String) -> Unit,
    onPreviewImage: (List<CommentPicture>, Int) -> Unit,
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
                state.threadReplies.isEmpty() -> Unit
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
                    commentListFooter("thread", state.threadLoadingMore, secondaryText)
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
    onPreviewImage: (List<CommentPicture>, Int) -> Unit,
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
    onPreviewImage: (List<CommentPicture>, Int) -> Unit,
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
