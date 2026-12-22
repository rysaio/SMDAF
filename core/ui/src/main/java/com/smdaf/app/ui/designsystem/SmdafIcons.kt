package com.smdaf.app.ui.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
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
import com.composables.icons.lucide.Compass
import com.composables.icons.lucide.Copy
import com.composables.icons.lucide.Ellipsis
import com.composables.icons.lucide.EllipsisVertical
import com.composables.icons.lucide.Gauge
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
    val ThumbUpFilled: ImageVector get() = thumbUpFilledVector
    val ThumbDownFilled: ImageVector get() = thumbDownFilledVector
    val StarFilled: ImageVector get() = starFilledVector
    val ShareFilled: ImageVector get() = shareFilledVector
    val Update: ImageVector get() = Lucide.CircleArrowUp
}

private val solidBlack = SolidColor(Color.Black)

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
