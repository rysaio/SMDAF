package com.smdaf.app.ui.designsystem

import androidx.compose.ui.graphics.vector.ImageVector
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.House
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Play
import com.composables.icons.lucide.RefreshCw
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.Settings
import com.composables.icons.lucide.User

/**
 * SMDAF 统一语义图标集合：基于 Lucide 细线条矢量图标，保持全应用一致的轻盈扁平观感。
 */
object SmdafIcons {
    val Home: ImageVector get() = Lucide.House
    val Search: ImageVector get() = Lucide.Search
    val Profile: ImageVector get() = Lucide.User
    val ChevronRight: ImageVector get() = Lucide.ChevronRight
    val Back: ImageVector get() = Lucide.ArrowLeft
    val Settings: ImageVector get() = Lucide.Settings
    val Play: ImageVector get() = Lucide.Play
    val Check: ImageVector get() = Lucide.Check
    val Refresh: ImageVector get() = Lucide.RefreshCw
}
