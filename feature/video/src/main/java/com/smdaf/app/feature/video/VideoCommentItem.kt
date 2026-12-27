package com.smdaf.app.feature.video

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.smdaf.app.domain.CommentPicture
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.ui.biliFitThumbnailUrl
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.designsystem.withStrokeWidth
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime

private val EMOTE_PATTERN = Regex("\\[[^\\]]{1,32}]")
private val REPLY_PREFIX_PATTERN = Regex("^(回复\\s+)?(@[\\p{L}\\p{N}_\\-\\u4E00-\\u9FFF]{1,32})(\\s*[:：])?")
private val INLINE_MENTION_PATTERN = Regex("@[\\p{L}\\p{N}_\\-\\u4E00-\\u9FFF]{1,32}")
private const val COMMENT_COLLAPSE_MAX_LINES = 6

@Composable
internal fun CommentCard(
    comment: DiscussionComment,
    videoCreatorId: Long,
    blockedAuthorMid: Long?,
    showRepliesEntry: Boolean,
    onToggleLike: () -> Unit,
    onToggleHate: () -> Unit,
    onReply: () -> Unit,
    onOpenThread: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onPreviewImage: (List<CommentPicture>, Int) -> Unit,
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
private fun CommentPicturesGrid(pictures: List<CommentPicture>, onClickImage: (List<CommentPicture>, Int) -> Unit) {
    val context = LocalContext.current
    val chipColor = videoDetailChipColor()
    if (pictures.size == 1) {
        val pic = pictures.first()
        val ratio = if (pic.width > 0 && pic.height > 0) (pic.width.toFloat() / pic.height.toFloat()).coerceIn(0.65f, 1.85f) else 1.33f
        AsyncImage(
            model = ImageRequest.Builder(context).data(biliFitThumbnailUrl(pic.url, 480)).crossfade(true).build(),
            contentDescription = "评论图片",
            contentScale = ContentScale.Crop,
            modifier = Modifier.widthIn(max = 210.dp).heightIn(max = 210.dp).aspectRatio(ratio).clip(RoundedCornerShape(10.dp)).background(chipColor).clickable { onClickImage(pictures, 0) },
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            pictures.take(9).chunked(3).forEachIndexed { rowIdx, rowPics ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    rowPics.forEachIndexed { colIdx, pic ->
                        val idx = rowIdx * 3 + colIdx
                        AsyncImage(
                            model = ImageRequest.Builder(context).data(biliFitThumbnailUrl(pic.url, 320)).crossfade(true).build(),
                            contentDescription = "评论图片",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(86.dp).clip(RoundedCornerShape(8.dp)).background(chipColor).clickable { onClickImage(pictures, idx) },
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
internal fun CommentRowSkeleton() {
    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        SmdafShimmerBox(Modifier.size(34.dp), CircleShape)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            SmdafShimmerBox(Modifier.width(96.dp).height(12.dp), RoundedCornerShape(4.dp))
            SmdafShimmerBox(Modifier.fillMaxWidth(0.92f).height(13.dp), RoundedCornerShape(4.dp))
            SmdafShimmerBox(Modifier.fillMaxWidth(0.64f).height(13.dp), RoundedCornerShape(4.dp))
        }
    }
}
