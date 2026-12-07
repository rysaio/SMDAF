package com.smdaf.app.data.bilibili

import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.SearchAllPage
import com.smdaf.app.domain.SearchChannel
import com.smdaf.app.domain.SearchUserSort
import com.smdaf.app.domain.SearchUsersPage
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.domain.SearchVideoSort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * B 站三级搜索容灾路由器：
 * 1. **Tier 1 — 原生 App gRPC 聚合搜索**（`grpc.biliapi.net/bilibili.polymer.app.search.v1.Search`）：
 *    单次 RTT 同步返回综合页内嵌 UP 主卡片与视频列表，原生游标翻页，免受 Web WBI 频控拦截；
 * 2. **Tier 2 — 原生 App 签名 REST v2 搜索**（`app.bilibili.com/x/v2/search` 与 `/type`）：
 *    在特定网络环境拦截 gRPC/HTTP2 Trailers 时无缝接管；
 * 3. **Tier 3 — 加固版 Web WBI 搜索**（`api.bilibili.com/x/web-interface/wbi/search/type`）：
 *    具备 `buvid3/buvid4` 自愈、`-412` 刷新重试与 `v_voucher` 软拦截识别的最终兜底通道。
 *
 * 翻页一致性契约：若首屏已降级至页码制通道（`page > 1 && cursor.isBlank()`），后续翻页继续沿页码制通道请求，
 * 绝不回跳无游标 gRPC 导致重复拉取第 1 页。
 */
class BilibiliSearchRepository(
    private val appSearch: BilibiliAppSearchClient,
    private val webApi: BilibiliApi,
    private val onCreatorFollowHint: (mid: Long, isFollowed: Boolean) -> Unit = { _, _ -> },
) {
    suspend fun searchAll(
        query: String,
        page: Int = 1,
        cursor: String = "",
        sort: SearchVideoSort = SearchVideoSort.DEFAULT,
    ): SearchAllPage {
        val keyword = query.trim()
        if (keyword.isEmpty()) return SearchAllPage(videos = emptyList())
        val safePage = page.coerceAtLeast(1)

        // Tier 1: 原生 App gRPC（首屏或持有有效 gRPC 翻页游标时启用）
        if (safePage == 1 || cursor.isNotBlank()) {
            try {
                val result = appSearch.searchAllGrpc(
                    query = keyword,
                    sort = sort,
                    cursor = cursor,
                ).copy(nextPage = safePage + 1)
                publishFollowHints(result.inlineCreators.filter { it.isFollowed }.map { it.mid })
                return result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // 自动降级至 Tier 2
            }
        }

        // Tier 2: 原生 App 签名 REST v2
        try {
            val result = appSearch.searchAllRest(
                query = keyword,
                page = safePage,
                sort = sort,
            )
            publishFollowHints(result.inlineCreators.filter { it.isFollowed }.map { it.mid })
            return result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // 自动降级至 Tier 3
        }

        // Tier 3: 加固版 Web WBI 兜底
        return searchAllViaWeb(keyword = keyword, page = safePage, sort = sort)
    }

    suspend fun searchUsers(
        query: String,
        page: Int = 1,
        cursor: String = "",
        sort: SearchUserSort = SearchUserSort.DEFAULT,
    ): SearchUsersPage {
        val keyword = query.trim()
        if (keyword.isEmpty()) return SearchUsersPage(creators = emptyList())
        val safePage = page.coerceAtLeast(1)

        // Tier 1: 原生 App gRPC SearchByType(type=2)
        if (safePage == 1 || cursor.isNotBlank()) {
            try {
                val result = appSearch.searchUsersGrpc(
                    query = keyword,
                    sort = sort,
                    cursor = cursor,
                ).copy(nextPage = safePage + 1)
                publishFollowHints(result.creators.filter { it.isFollowed }.map { it.mid })
                return result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // 自动降级至 Tier 2
            }
        }

        // Tier 2: 原生 App 签名 REST x/v2/search/type?type=2
        try {
            val result = appSearch.searchUsersRest(
                query = keyword,
                page = safePage,
                sort = sort,
            )
            publishFollowHints(result.creators.filter { it.isFollowed }.map { it.mid })
            return result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // 自动降级至 Tier 3
        }

        // Tier 3: 加固版 Web WBI bili_user 兜底
        val creators = webApi.searchCreators(
            query = keyword,
            page = safePage,
            order = sort.webOrder,
            orderSort = sort.webOrderSort,
        )
        return SearchUsersPage(
            creators = creators,
            totalCount = creators.size,
            nextCursor = "",
            nextPage = safePage + 1,
            hasMore = creators.size >= WEB_USER_PAGE_SIZE_FLOOR,
            channel = SearchChannel.WEB_WBI,
        )
    }

    /** 发现页多路召回优先走移动端搜索通道，Web 仅作最终兜底，彻底释放 Web WBI 频控压力。 */
    suspend fun searchRecommendationCandidates(
        query: String,
        order: String = "totalrank",
        page: Int = 1,
        recallSource: RecallSource = RecallSource.TAG_SEARCH,
    ): List<RecommendationCandidate> {
        return try {
            appSearch.searchRecommendationCandidates(
                query = query,
                order = order,
                page = page,
                recallSource = recallSource,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            webApi.searchRecommendationCandidates(
                query = query,
                order = order,
                page = page,
                recallSource = recallSource,
            )
        }
    }

    private suspend fun searchAllViaWeb(
        keyword: String,
        page: Int,
        sort: SearchVideoSort,
    ): SearchAllPage = coroutineScope {
        val includeCreators = page == 1 && sort == SearchVideoSort.DEFAULT
        val creatorsDeferred = if (includeCreators) {
            async {
                try {
                    webApi.searchCreators(query = keyword, page = 1)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    emptyList()
                }
            }
        } else {
            null
        }
        val videoData = webApi.searchVideos(
            query = keyword,
            page = page,
            order = sort.webOrder,
        )
        val videos = videoData.result.map { dto ->
            SearchVideo(
                bvid = dto.bvid,
                title = dto.title,
                creatorName = dto.author,
                creatorId = dto.mid,
                coverUrl = dto.pic,
                durationText = dto.duration,
                publishedAtEpochSeconds = dto.pubdate,
                viewCount = dto.play,
                creatorAvatar = dto.upic,
                danmakuCount = dto.danmaku,
            )
        }
        val creators = creatorsDeferred?.await().orEmpty()
        SearchAllPage(
            videos = videos,
            inlineCreators = creators.take(3),
            totalUserCount = creators.size,
            nextCursor = "",
            nextPage = page + 1,
            hasMore = videos.isNotEmpty() && page < videoData.numberOfPages,
            channel = SearchChannel.WEB_WBI,
        )
    }

    private fun publishFollowHints(followedMids: List<Long>) {
        followedMids.forEach { mid ->
            if (mid > 0L) onCreatorFollowHint(mid, true)
        }
    }

    private companion object {
        const val WEB_USER_PAGE_SIZE_FLOOR = 15
    }
}
