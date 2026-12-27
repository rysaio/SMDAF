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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.CommentPicture
import com.smdaf.app.domain.CommentReplyTarget
import com.smdaf.app.domain.CommentSortMode
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.ui.biliFitThumbnailUrl
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SmdafImageViewerDialog
import com.smdaf.app.ui.components.SmdafImageViewerItem
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.withStrokeWidth
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight
import com.smdaf.app.ui.theme.clampedControlSp
import kotlin.math.abs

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
    var previewImages by remember { mutableStateOf<Pair<List<SmdafImageViewerItem>, Int>?>(null) }
    val openCommentImages: (List<CommentPicture>, Int) -> Unit = { pics, idx ->
        if (pics.isNotEmpty()) {
            val thumbW = if (pics.size == 1) 480 else 320
            previewImages = pics.map { SmdafImageViewerItem(it.url, biliFitThumbnailUrl(it.url, thumbW), it.width, it.height) } to idx
        }
    }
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
                        onPreviewImage = openCommentImages,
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
                        onPreviewImage = openCommentImages,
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

    previewImages?.let { (items, idx) -> SmdafImageViewerDialog(items, idx) { previewImages = null } }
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
    onPreviewImage: (List<CommentPicture>, Int) -> Unit,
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
            state.commentsLoaded && state.comments.isEmpty() -> {
                if (state.commentsHasMore) {
                    item("comments-empty-next") {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            TextButton(onClick = viewModel::loadMoreComments) { Text("加载下一页评论", fontSize = 13.sp) }
                        }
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
                commentListFooter("comments", state.commentsLoadingMore, secondaryText)
            }
        }
    }
}

internal fun LazyListScope.commentListFooter(
    keyPrefix: String,
    loadingMore: Boolean,
    secondaryText: Color,
) {
    if (loadingMore) {
        item("$keyPrefix-loading-more") {
            Box(Modifier.fillMaxWidth().padding(vertical = 15.dp), Alignment.Center) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = secondaryText)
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
                    Text(
                        mode.label,
                        fontSize = clampedControlSp(12.5f),
                        lineHeight = clampedControlSp(16f),
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) selectedTextColor else secondaryText,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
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
