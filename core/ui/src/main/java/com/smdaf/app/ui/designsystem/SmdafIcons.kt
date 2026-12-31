package com.smdaf.app.ui.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.ArrowUpDown
import com.composables.icons.lucide.ArrowUpToLine
import com.composables.icons.lucide.Bell
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.ChevronUp
import com.composables.icons.lucide.ChevronsRight
import com.composables.icons.lucide.CircleArrowUp
import com.composables.icons.lucide.Download
import com.composables.icons.lucide.Compass
import com.composables.icons.lucide.Copy
import com.composables.icons.lucide.Ellipsis
import com.composables.icons.lucide.EllipsisVertical
import com.composables.icons.lucide.Gauge
import com.composables.icons.lucide.Globe
import com.composables.icons.lucide.Headphones
import com.composables.icons.lucide.History
import com.composables.icons.lucide.House
import com.composables.icons.lucide.Layers
import com.composables.icons.lucide.ListPlus
import com.composables.icons.lucide.ListVideo
import com.composables.icons.lucide.Lock
import com.composables.icons.lucide.LockOpen
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Maximize2
import com.composables.icons.lucide.Menu
import com.composables.icons.lucide.MessageSquare
import com.composables.icons.lucide.Palette
import com.composables.icons.lucide.Pause
import com.composables.icons.lucide.Play
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.RefreshCw
import com.composables.icons.lucide.Repeat
import com.composables.icons.lucide.Repeat1
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.SendHorizontal
import com.composables.icons.lucide.Settings
import com.composables.icons.lucide.Share2
import com.composables.icons.lucide.ShieldCheck
import com.composables.icons.lucide.SkipBack
import com.composables.icons.lucide.SkipForward
import com.composables.icons.lucide.SlidersHorizontal
import com.composables.icons.lucide.Sparkles
import com.composables.icons.lucide.Star
import com.composables.icons.lucide.Sun
import com.composables.icons.lucide.ThumbsDown
import com.composables.icons.lucide.ThumbsUp
import com.composables.icons.lucide.Timer
import com.composables.icons.lucide.Trash
import com.composables.icons.lucide.User
import com.composables.icons.lucide.Volume2
import com.composables.icons.lucide.X

/**
 * SMDAF 统一语义图标集合：基于 Lucide 细线条矢量图标，保持全应用一致的轻盈扁平观感。
 */
object SmdafIcons {
    val Home: ImageVector get() = Lucide.House
    val Search: ImageVector get() = Lucide.Search
    val Discover: ImageVector get() = Lucide.Compass
    val Profile: ImageVector get() = Lucide.User
    val ChevronRight: ImageVector get() = Lucide.ChevronRight
    val ChevronDown: ImageVector get() = Lucide.ChevronDown
    val ChevronUp: ImageVector get() = Lucide.ChevronUp
    val ChevronsRight: ImageVector get() = Lucide.ChevronsRight
    val DragHandle: ImageVector get() = Lucide.Menu
    val Back: ImageVector get() = Lucide.ArrowLeft
    val Close: ImageVector get() = Lucide.X
    val Settings: ImageVector get() = Lucide.Settings
    val Play: ImageVector get() = Lucide.Play
    val Network: ImageVector get() = Lucide.Globe
    val Pause: ImageVector get() = Lucide.Pause
    val Check: ImageVector get() = Lucide.Check
    val Refresh: ImageVector get() = Lucide.RefreshCw
    val History: ImageVector get() = Lucide.History
    val Layers: ImageVector get() = Lucide.Layers
    val Sparkles: ImageVector get() = Lucide.Sparkles
    val Trash: ImageVector get() = Lucide.Trash
    val ListPlus: ImageVector get() = Lucide.ListPlus
    val ListVideo: ImageVector get() = Lucide.ListVideo
    val SkipNext: ImageVector get() = Lucide.SkipForward
    val SkipPrevious: ImageVector get() = Lucide.SkipBack
    val ArrowUpDown: ImageVector get() = Lucide.ArrowUpDown
    val Plus: ImageVector get() = Lucide.Plus
    val Star: ImageVector get() = Lucide.Star
    val ThumbUp: ImageVector get() = Lucide.ThumbsUp
    val ThumbDown: ImageVector get() = Lucide.ThumbsDown
    val Comment: ImageVector get() = Lucide.MessageSquare
    val Send: ImageVector get() = Lucide.SendHorizontal
    val ScrollToTop: ImageVector get() = Lucide.ArrowUpToLine
    val ShieldCheck: ImageVector get() = Lucide.ShieldCheck
    val MoreHorizontal: ImageVector get() = Lucide.Ellipsis
    val MoreHorizontalDots: ImageVector get() = moreHorizontalDotsVector
    val MoreVertical: ImageVector get() = Lucide.EllipsisVertical
    val Minimize: ImageVector get() = Lucide.ChevronDown
    val Copy: ImageVector get() = Lucide.Copy
    val Repeat: ImageVector get() = Lucide.Repeat
    val Repeat1: ImageVector get() = Lucide.Repeat1
    val Bell: ImageVector get() = Lucide.Bell
    val Palette: ImageVector get() = Lucide.Palette
    val Maximize: ImageVector get() = Lucide.Maximize2
    val Speed: ImageVector get() = Lucide.Gauge
    val Headphones: ImageVector get() = Lucide.Headphones
    val Sliders: ImageVector get() = Lucide.SlidersHorizontal
    val Volume: ImageVector get() = Lucide.Volume2
    val Brightness: ImageVector get() = Lucide.Sun
    val SleepTimer: ImageVector get() = Lucide.Timer
    val Lock: ImageVector get() = Lucide.Lock
    val Unlock: ImageVector get() = Lucide.LockOpen
    val Share: ImageVector get() = Lucide.Share2
    val ThumbUpOutline: ImageVector get() = thumbUpOutlineVector
    val ThumbDownOutline: ImageVector get() = thumbDownOutlineVector
    val StarOutline: ImageVector get() = starOutlineVector
    val ShareOutline: ImageVector get() = shareOutlineVector
    val ThumbUpFilled: ImageVector get() = thumbUpFilledVector
    val ThumbDownFilled: ImageVector get() = thumbDownFilledVector
    val StarFilled: ImageVector get() = starFilledVector
    val ShareFilled: ImageVector get() = shareFilledVector
    val Update: ImageVector get() = Lucide.CircleArrowUp
    val Download: ImageVector get() = Lucide.Download
    val BatchManage: ImageVector get() = batchManageVector
    val DragLines: ImageVector get() = dragLinesVector
}

private val solidBlack = SolidColor(Color.Black)
private const val ACTION_OUTLINE_STROKE = 2.15f

/** YouTube 风格实心三点更多图标（清晰饱满的水平三圆点，匹配 2.15 描边线框互动图标量感）。 */
private val moreHorizontalDotsVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "Smdaf.MoreHorizontalDots",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val r = 1.85f
        for (cx in floatArrayOf(5.0f, 12.0f, 19.0f)) {
            path(fill = solidBlack) {
                moveTo(cx - r, 12.0f)
                curveTo(cx - r, 12.0f - r, cx, 12.0f - r, cx, 12.0f - r)
                curveTo(cx + r, 12.0f - r, cx + r, 12.0f, cx + r, 12.0f)
                curveTo(cx + r, 12.0f + r, cx, 12.0f + r, cx, 12.0f + r)
                curveTo(cx - r, 12.0f + r, cx - r, 12.0f, cx - r, 12.0f)
                close()
            }
        }
    }.build()
}

/** YouTube 风格线框点赞拇指（单一封闭外轮廓 + 单线分隔袖口，无重叠描边）。 */
private val thumbUpOutlineVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "Smdaf.ThumbUpOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = solidBlack,
            strokeLineWidth = ACTION_OUTLINE_STROKE,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(7.2f, 10.4f)
            lineTo(4.0f, 10.4f)
            quadTo(2.8f, 10.4f, 2.8f, 11.6f)
            lineTo(2.8f, 18.8f)
            quadTo(2.8f, 20.0f, 4.0f, 20.0f)
            lineTo(16.9f, 20.0f)
            curveTo(18.3f, 20.0f, 19.5f, 19.1f, 19.8f, 17.75f)
            lineTo(21.0f, 12.2f)
            curveTo(21.35f, 10.6f, 20.2f, 9.2f, 18.55f, 9.2f)
            lineTo(13.3f, 9.2f)
            lineTo(14.0f, 6.45f)
            curveTo(14.35f, 5.1f, 14.15f, 4.0f, 13.4f, 3.45f)
            curveTo(12.6f, 2.85f, 11.35f, 3.0f, 10.95f, 3.85f)
            curveTo(10.05f, 6.2f, 8.5f, 8.75f, 7.2f, 10.4f)
            close()
        }
        path(
            stroke = solidBlack,
            strokeLineWidth = ACTION_OUTLINE_STROKE,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(7.2f, 10.4f)
            lineTo(7.2f, 20.0f)
        }
    }.build()
}

/** YouTube 风格线框点踩拇指（ThumbUpOutline 沿 y=12 严格垂直镜像）。 */
private val thumbDownOutlineVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "Smdaf.ThumbDownOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = solidBlack,
            strokeLineWidth = ACTION_OUTLINE_STROKE,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(7.2f, 13.6f)
            lineTo(4.0f, 13.6f)
            quadTo(2.8f, 13.6f, 2.8f, 12.4f)
            lineTo(2.8f, 5.2f)
            quadTo(2.8f, 4.0f, 4.0f, 4.0f)
            lineTo(16.9f, 4.0f)
            curveTo(18.3f, 4.0f, 19.5f, 4.9f, 19.8f, 6.25f)
            lineTo(21.0f, 11.8f)
            curveTo(21.35f, 13.4f, 20.2f, 14.8f, 18.55f, 14.8f)
            lineTo(13.3f, 14.8f)
            lineTo(14.0f, 17.55f)
            curveTo(14.35f, 18.9f, 14.15f, 20.0f, 13.4f, 20.55f)
            curveTo(12.6f, 21.15f, 11.35f, 21.0f, 10.95f, 20.15f)
            curveTo(10.05f, 17.8f, 8.5f, 15.25f, 7.2f, 13.6f)
            close()
        }
        path(
            stroke = solidBlack,
            strokeLineWidth = ACTION_OUTLINE_STROKE,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(7.2f, 13.6f)
            lineTo(7.2f, 4.0f)
        }
    }.build()
}

/** YouTube 风格线框圆润五角星（饱满匀称，与点赞/分享线框统一 1.85 描边）。 */
private val starOutlineVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "Smdaf.StarOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = solidBlack,
            strokeLineWidth = ACTION_OUTLINE_STROKE,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(11.32f, 4.10f)
            quadTo(12.00f, 2.85f, 12.68f, 4.10f)
            lineTo(14.48f, 7.36f)
            quadTo(15.08f, 8.44f, 16.30f, 8.68f)
            lineTo(19.90f, 9.38f)
            quadTo(21.22f, 9.64f, 20.28f, 10.64f)
            lineTo(17.78f, 13.30f)
            quadTo(16.92f, 14.22f, 17.08f, 15.46f)
            lineTo(17.54f, 19.06f)
            quadTo(17.70f, 20.40f, 16.46f, 19.82f)
            lineTo(13.15f, 18.28f)
            quadTo(12.00f, 17.74f, 10.85f, 18.28f)
            lineTo(7.54f, 19.82f)
            quadTo(6.30f, 20.40f, 6.46f, 19.06f)
            lineTo(6.92f, 15.46f)
            quadTo(7.08f, 14.22f, 6.22f, 13.30f)
            lineTo(3.72f, 10.64f)
            quadTo(2.78f, 9.64f, 4.10f, 9.38f)
            lineTo(7.70f, 8.68f)
            quadTo(8.92f, 8.44f, 9.52f, 7.36f)
            close()
        }
    }.build()
}

/** YouTube 风格线框弧形转发/分享箭头（圆角箭头 + 舒展弯尾，避免尾端锐角糊笔）。 */
private val shareOutlineVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "Smdaf.ShareOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = solidBlack,
            strokeLineWidth = ACTION_OUTLINE_STROKE,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(20.55f, 10.75f)
            quadTo(21.25f, 11.40f, 20.55f, 12.05f)
            lineTo(14.55f, 17.25f)
            quadTo(13.60f, 18.05f, 13.60f, 16.80f)
            lineTo(13.60f, 14.15f)
            curveTo(9.10f, 14.10f, 6.05f, 15.40f, 3.95f, 18.70f)
            quadTo(3.15f, 19.35f, 3.20f, 18.25f)
            curveTo(3.55f, 12.05f, 7.55f, 8.95f, 13.60f, 8.90f)
            lineTo(13.60f, 6.00f)
            quadTo(13.60f, 4.75f, 14.55f, 5.55f)
            close()
        }
    }.build()
}

/** 实心圆润点赞拇指（与 ThumbDownFilled 对称镜像）。 */
private val thumbUpFilledVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "Smdaf.ThumbUpFilled",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = solidBlack) {
            moveTo(3.8f, 10.4f)
            lineTo(4.8f, 10.4f)
            quadTo(6.2f, 10.4f, 6.2f, 11.8f)
            lineTo(6.2f, 19.0f)
            quadTo(6.2f, 20.4f, 4.8f, 20.4f)
            lineTo(3.8f, 20.4f)
            quadTo(2.4f, 20.4f, 2.4f, 19.0f)
            lineTo(2.4f, 11.8f)
            quadTo(2.4f, 10.4f, 3.8f, 10.4f)
            close()
        }
        path(fill = solidBlack) {
            moveTo(8.0f, 10.8f)
            curveTo(8.0f, 10.0f, 8.4f, 9.3f, 9.0f, 8.6f)
            curveTo(10.5f, 6.9f, 11.5f, 4.9f, 12.0f, 3.6f)
            curveTo(12.4f, 2.7f, 13.6f, 2.7f, 14.4f, 3.4f)
            curveTo(15.1f, 4.0f, 15.2f, 5.2f, 14.9f, 6.5f)
            lineTo(14.2f, 9.1f)
            lineTo(18.8f, 9.1f)
            curveTo(20.6f, 9.1f, 21.9f, 10.6f, 21.5f, 12.4f)
            lineTo(20.3f, 18.0f)
            curveTo(20.0f, 19.5f, 18.6f, 20.4f, 17.1f, 20.4f)
            lineTo(9.6f, 20.4f)
            curveTo(8.6f, 20.4f, 8.0f, 19.7f, 8.0f, 18.7f)
            close()
        }
    }.build()
}

/** 实心圆润点踩拇指（ThumbUpFilled 沿 y=12 垂直镜像）。 */
private val thumbDownFilledVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "Smdaf.ThumbDownFilled",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = solidBlack) {
            moveTo(3.8f, 13.6f)
            lineTo(4.8f, 13.6f)
            quadTo(6.2f, 13.6f, 6.2f, 12.2f)
            lineTo(6.2f, 5.0f)
            quadTo(6.2f, 3.6f, 4.8f, 3.6f)
            lineTo(3.8f, 3.6f)
            quadTo(2.4f, 3.6f, 2.4f, 5.0f)
            lineTo(2.4f, 12.2f)
            quadTo(2.4f, 13.6f, 3.8f, 13.6f)
            close()
        }
        path(fill = solidBlack) {
            moveTo(8.0f, 13.2f)
            curveTo(8.0f, 14.0f, 8.4f, 14.7f, 9.0f, 15.4f)
            curveTo(10.5f, 17.1f, 11.5f, 19.1f, 12.0f, 20.4f)
            curveTo(12.4f, 21.3f, 13.6f, 21.3f, 14.4f, 20.6f)
            curveTo(15.1f, 20.0f, 15.2f, 18.8f, 14.9f, 17.5f)
            lineTo(14.2f, 14.9f)
            lineTo(18.8f, 14.9f)
            curveTo(20.6f, 14.9f, 21.9f, 13.4f, 21.5f, 11.6f)
            lineTo(20.3f, 6.0f)
            curveTo(20.0f, 4.5f, 18.6f, 3.6f, 17.1f, 3.6f)
            lineTo(9.6f, 3.6f)
            curveTo(8.6f, 3.6f, 8.0f, 4.3f, 8.0f, 5.3f)
            close()
        }
    }.build()
}

/** 实心圆润五角星（饱满柔和的圆角星形）。 */
private val starFilledVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "Smdaf.StarFilled",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = solidBlack) {
            moveTo(11.30f, 3.67f)
            quadTo(12.00f, 2.40f, 12.70f, 3.67f)
            lineTo(14.56f, 7.03f)
            quadTo(15.20f, 8.19f, 16.50f, 8.44f)
            lineTo(20.27f, 9.17f)
            quadTo(21.70f, 9.45f, 20.71f, 10.51f)
            lineTo(18.09f, 13.32f)
            quadTo(17.18f, 14.28f, 17.35f, 15.60f)
            lineTo(17.82f, 19.41f)
            quadTo(18.00f, 20.85f, 16.68f, 20.24f)
            lineTo(13.20f, 18.61f)
            quadTo(12.00f, 18.05f, 10.80f, 18.61f)
            lineTo(7.32f, 20.24f)
            quadTo(6.00f, 20.85f, 6.18f, 19.41f)
            lineTo(6.65f, 15.60f)
            quadTo(6.82f, 14.28f, 5.91f, 13.32f)
            lineTo(3.29f, 10.51f)
            quadTo(2.30f, 9.45f, 3.73f, 9.17f)
            lineTo(7.50f, 8.44f)
            quadTo(8.80f, 8.19f, 9.44f, 7.03f)
            close()
        }
    }.build()
}

/** 批量管理与排序图标（三行圆点/勾选+横条，对应收藏夹顶栏批量管理入口）。 */
private val batchManageVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "Smdaf.BatchManage",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val stroke = 1.9f
        // 上中下三个左侧状态圆点/勾选 + 右侧三条横线
        for (cy in floatArrayOf(6.5f, 12.0f)) {
            path(
                stroke = solidBlack,
                strokeLineWidth = stroke,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(4.0f, cy)
                curveTo(4.0f, cy - 1.15f, 4.9f, cy - 2.0f, 6.0f, cy - 2.0f)
                curveTo(7.1f, cy - 2.0f, 8.0f, cy - 1.15f, 8.0f, cy)
                curveTo(8.0f, cy + 1.15f, 7.1f, cy + 2.0f, 6.0f, cy + 2.0f)
                curveTo(4.9f, cy + 2.0f, 4.0f, cy + 1.15f, 4.0f, cy)
                close()
            }
        }
        path(
            stroke = solidBlack,
            strokeLineWidth = stroke,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(4.1f, 17.5f)
            lineTo(5.6f, 19.0f)
            lineTo(8.3f, 16.0f)
            moveTo(11.2f, 6.5f)
            lineTo(20.2f, 6.5f)
            moveTo(11.2f, 12.0f)
            lineTo(20.2f, 12.0f)
            moveTo(11.2f, 17.5f)
            lineTo(20.2f, 17.5f)
        }
    }.build()
}

/** 轻量双横线拖动手柄图标（=）。 */
private val dragLinesVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "Smdaf.DragLines",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = solidBlack,
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(5.0f, 9.2f)
            lineTo(19.0f, 9.2f)
            moveTo(5.0f, 14.8f)
            lineTo(19.0f, 14.8f)
        }
    }.build()
}

/** 实心向右弯曲分享箭头（类似 B 站转发/分享弧形箭头）。 */
private val shareFilledVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "Smdaf.ShareFilled",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = solidBlack) {
            moveTo(2.7f, 19.3f)
            curveTo(3.0f, 11.4f, 7.6f, 8.2f, 13.3f, 8.1f)
            lineTo(13.3f, 5.5f)
            quadTo(13.3f, 4.1f, 14.5f, 4.9f)
            lineTo(21.0f, 10.1f)
            quadTo(22.1f, 11.0f, 21.0f, 11.9f)
            lineTo(14.5f, 17.1f)
            quadTo(13.3f, 17.9f, 13.3f, 16.5f)
            lineTo(13.3f, 13.7f)
            curveTo(8.7f, 13.6f, 5.6f, 15.3f, 3.6f, 19.6f)
            quadTo(2.8f, 20.3f, 2.7f, 19.3f)
            close()
        }
    }.build()
}
