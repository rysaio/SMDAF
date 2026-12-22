package com.smdaf.app.ui.theme

import androidx.compose.ui.graphics.Color

// 中性柔和字色 + 近纯黑深色体系 + B 站官方主粉红 (#FB7299)
val BiliPink = Color(0xFFFB7299)
val BiliPinkDarkText = Color(0xFFD94A76)
val BiliPinkSoftLight = Color(0xFFFFECF1)
val BiliPinkSoftDark = Color(0xFF47202D)
val BiliPinkDark = Color(0xFFFFD9E3)

val Ink = Color(0xFF181818)
val InkMuted = Color(0xFF636363)
val Paper = Color(0xFFECECEE)
val PaperRaised = Color(0xFFFAFAFA)
val PaperLow = Color(0xFFE5E5E8)
val Hairline = Color(0xFFDCDCE0)

val Night = Color(0xFF080808)
val NightRaised = Color(0xFF151515)
val NightLow = Color(0xFF1E1E1E)
val NightSurfaceContainerLow = Color(0xFF262626)
val NightText = Color(0xFFEEEEEE)
val NightMuted = Color(0xFFA2A2A2)
val NightHairline = Color(0xFF282828)

// 视频卡片标题栏低纯度中性底色（柔和清淡、零色偏）
val VideoCardTitleBarLight = Color(0xFFF8F8F8)
val VideoCardTitleBarDark = Color(0xFF121212)

// 发现页画布与卡片视觉令牌（高对比文字、浅灰柔和半透底与炭灰微透磨砂层次，降低纯色生硬感）
val DiscoverFeedBackgroundLight = Color(0xFFECECF0)
val DiscoverFeedBackgroundDark = Color(0xFF0F0F0F)
val DiscoverCardSurfaceLight = Color(0xFFF7F7FA)
val DiscoverCardSurfaceDark = Color(0xFF1D1F22)
val DiscoverCardTitleLight = Color(0xFF0F0F0F)
val DiscoverCardTitleDark = Color(0xFFE4E4E4)
val DiscoverCardMetaLight = Color(0xFF606060)
val DiscoverCardMetaDark = Color(0xFFAAAAAA)

// 视频详情页与下方平铺相关推荐统一底色：
// 深色采用零色偏纯中性深灰 #111111；浅色纯白 #FFFFFF，文字/表面/分割线均保持零色相中性灰（对齐参考图，去掉偏蓝冷灰）
val VideoDetailBackgroundLight = Color(0xFFFFFFFF)
val VideoDetailBackgroundDark = Color(0xFF111111)
val VideoDetailChipLight = Color(0xFFF2F2F2)
val VideoDetailChipDark = Color(0xFF262626)
val VideoDetailTextPrimaryLight = Color(0xFF0F0F0F)
val VideoDetailTextPrimaryDark = Color(0xFFF1F1F1)

// 深色模式标题专用：详情页主标题微提亮至 #EEEEEE（仍低于正文 #F1F1F1 避免晕光），卡片标题柔收一档（#E4E4E4）
val VideoCardTitleDark = Color(0xFFE4E4E4)
val VideoDetailTitleDark = Color(0xFFEEEEEE)
val VideoDetailTextSecondaryLight = Color(0xFF606060)
val VideoDetailTextSecondaryDark = Color(0xFFAAAAAA)
// 视频详情页超链接蓝字、轻表面卡片与柔和分割线
val VideoDetailLinkBlueLight = Color(0xFF1A6FD1)
val VideoDetailLinkBlueDark = Color(0xFF64AEFF)
// 合集/分P 轻表面卡与参考图评论卡同档 #F2F2F2（浅色）/ 纯中性深灰 #1C1C1C（深色）
val VideoDetailPageCardLight = Color(0xFFF2F2F2)
val VideoDetailPageCardDark = Color(0xFF1C1C1C)
val VideoDetailDividerLight = Color(0xFFE5E5E5)
val VideoDetailDividerDark = Color(0xFF262626)
val FollowPillContainerLight = Color(0xFF0F0F0F)
// 黑底胶囊内白字收一档到 #F6F6F6（对齐参考图），避免纯白字在纯黑底上刺眼晕光
val FollowPillContentLight = Color(0xFFF6F6F6)
val FollowPillContainerDark = Color(0xFFF2F2F2)
val FollowPillContentDark = Color(0xFF0F0F0F)

// 设置页纯净底色（浅色纯白、深色对齐参考图 #0F0F0F，去除此前偏灰表面底色）
val SettingsBackgroundLight = Color(0xFFFFFFFF)
val SettingsBackgroundDark = Color(0xFF0F0F0F)

// 「我的」片库页柔和底色（非纯黑/非纯白：深色带微亮层次 #0F0F0F，浅色保持柔和浅灰 #F4F4F4）
val LibraryBackgroundLight = Paper
val LibraryBackgroundDark = Color(0xFF0F0F0F)

val ErrorLight = Color(0xFFE53935)
val ErrorDark = Color(0xFFFF6B6B)

// 视频详情互动栏（赞 → 踩 → 收藏 → 分享）渐变色彩令牌：
// 以 YouTube 红 (#FF0033) 为左端锚点，经珊瑚陶红过渡到暖琥珀金收藏星，再由柔和青苔薄荷衔接青蓝分享箭头，保持中等饱和度与按键间色彩关联。
val ActionLikeStartLight = Color(0xFFFF0033)
val ActionLikeEndLight = Color(0xFFDA2B36)
val ActionDislikeStartLight = Color(0xFFD0472F)
val ActionDislikeEndLight = Color(0xFFBF622B)
val ActionFavoriteStartLight = Color(0xFFBE7D27)
val ActionFavoriteEndLight = Color(0xFFB48E27)
val ActionShareStartLight = Color(0xFF2E8A74)
val ActionShareEndLight = Color(0xFF2E88A3)

val ActionLikeStartDark = Color(0xFFFF0033)
val ActionLikeEndDark = Color(0xFFE24B55)
val ActionDislikeStartDark = Color(0xFFD8644F)
val ActionDislikeEndDark = Color(0xFFD67943)
val ActionFavoriteStartDark = Color(0xFFD89941)
val ActionFavoriteEndDark = Color(0xFFD6B03D)
val ActionShareStartDark = Color(0xFF41B99D)
val ActionShareEndDark = Color(0xFF48ADCB)

// 收藏夹面板右上角「取消收藏」清晰红字（浅色深红高对比，深色避免偏粉）
val FavoriteRemoveRedLight = Color(0xFFE52236)
val FavoriteRemoveRedDark = Color(0xFFFF334B)
