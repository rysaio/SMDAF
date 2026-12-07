package com.smdaf.app.domain

/** 综合搜索排序维度（对齐 B 站官方 App 综合页排序栏及 gRPC/REST/Web 三端参数）。 */
enum class SearchVideoSort(
    val label: String,
    val appGrpcOrder: Int,
    val appRestOrder: String,
    val webOrder: String,
) {
    DEFAULT(label = "默认排序", appGrpcOrder = 0, appRestOrder = "default", webOrder = "totalrank"),
    PUBDATE(label = "新发布", appGrpcOrder = 2, appRestOrder = "pubdate", webOrder = "pubdate"),
    VIEW(label = "播放多", appGrpcOrder = 1, appRestOrder = "view", webOrder = "click"),
    DANMAKU(label = "弹幕多", appGrpcOrder = 3, appRestOrder = "danmaku", webOrder = "dm"),
}

/** 用户搜索排序维度（对齐 B 站官方 App 用户页排序栏及 gRPC/REST/Web 三端参数）。 */
enum class SearchUserSort(
    val label: String,
    val appGrpcUserSort: Int,
    val appRestOrder: String,
    val appRestOrderSort: Int,
    val webOrder: String,
    val webOrderSort: Int,
) {
    DEFAULT(
        label = "默认排序",
        appGrpcUserSort = 0,
        appRestOrder = "totalrank",
        appRestOrderSort = 0,
        webOrder = "0",
        webOrderSort = 0,
    ),
    FANS_DESC(
        label = "粉丝数最高",
        appGrpcUserSort = 1,
        appRestOrder = "fans",
        appRestOrderSort = 0,
        webOrder = "fans",
        webOrderSort = 0,
    ),
    FANS_ASC(
        label = "粉丝数最低",
        appGrpcUserSort = 2,
        appRestOrder = "fans",
        appRestOrderSort = 1,
        webOrder = "fans",
        webOrderSort = 1,
    ),
    LEVEL_DESC(
        label = "等级最高",
        appGrpcUserSort = 3,
        appRestOrder = "level",
        appRestOrderSort = 0,
        webOrder = "level",
        webOrderSort = 0,
    ),
}

/** 实际命中的搜索数据通道，用于诊断与多通道回退可观测性。 */
enum class SearchChannel {
    APP_GRPC,
    APP_REST,
    WEB_WBI,
}

/**「综合」Tab 单页聚合搜索结果（默认排序首屏内嵌匹配 UP 主卡片 + 视频流 + 游标/页码双模续载）。 */
data class SearchAllPage(
    val videos: List<SearchVideo>,
    val inlineCreators: List<SearchCreator> = emptyList(),
    val totalUserCount: Int = 0,
    val nextCursor: String = "",
    val nextPage: Int = 2,
    val hasMore: Boolean = false,
    val channel: SearchChannel = SearchChannel.APP_GRPC,
)

/**「用户」Tab 单页搜索结果。 */
data class SearchUsersPage(
    val creators: List<SearchCreator>,
    val totalCount: Int = 0,
    val nextCursor: String = "",
    val nextPage: Int = 2,
    val hasMore: Boolean = false,
    val channel: SearchChannel = SearchChannel.APP_GRPC,
)
