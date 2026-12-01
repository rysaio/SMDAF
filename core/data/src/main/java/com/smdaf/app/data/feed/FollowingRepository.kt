package com.smdaf.app.data.feed

import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.data.bilibili.BilibiliApiException
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.domain.SubscriptionVideo
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant

data class FollowingState(
    val videos: List<SubscriptionVideo> = emptyList(),
    val followedCreators: List<FollowedCreator> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val hasMore: Boolean = false,
    val dynamicHasMore: Boolean = false,
    val loadingMoreDynamic: Boolean = false,
    val nextOffset: String = "",
    val lastRefreshedEpochMillis: Long? = null,
    val loadingMore: Boolean = false,
)

class FollowingRepository(private val api: BilibiliApi) {
    private val mutableState = MutableStateFlow(FollowingState())
    val state: StateFlow<FollowingState> = mutableState.asStateFlow()
    private var dynamicNextPage = 2
    private var dynamicHasMore = false
    private var dynamicFeedHasMore = false
    private var dynamicNextOffset = ""
    private var followingsNextPage = 1
    private var followingsHasMore = false
    private var followingsAuthoritative = false
    private val pendingCreators = ArrayDeque<FollowedCreator>()

    suspend fun refresh(
        page: Int = 1,
        currentUserMid: Long = 0L,
        userMidProvider: (suspend () -> Long)? = null,
    ) {
        mutableState.value = mutableState.value.copy(
            loading = true,
            loadingMore = false,
            error = null,
        )
        runCatching {
            coroutineScope {
                val feedDeferred = async { api.followingFeed(page = page) }
                val midDeferred = async {
                    if (currentUserMid > 0L) currentUserMid
                    else userMidProvider?.invoke() ?: 0L
                }
                val followingsDeferred = async {
                    val resolvedMid = midDeferred.await()
                    if (resolvedMid > 0L) {
                        resolvedMid to runCatching {
                            api.followings(
                                vmid = resolvedMid,
                                page = 1,
                                pageSize = FOLLOWINGS_PAGE_SIZE,
                            )
                        }
                    } else {
                        0L to null
                    }
                }
                val whispersDeferred = async {
                    val resolvedMid = midDeferred.await()
                    if (resolvedMid > 0L) {
                        runCatching {
                            api.whispers(page = 1, pageSize = FOLLOWINGS_PAGE_SIZE)
                        }.getOrDefault(emptyList())
                    } else {
                        emptyList()
                    }
                }

                val feedResult = feedDeferred.await()
                val refreshTimestamp = Instant.now().toEpochMilli()
                // 若动态流先于关注总表返回，先立即推送首屏活跃视频，避免首次进入干等全部接口
                if (!followingsDeferred.isCompleted) {
                    mutableState.value = mutableState.value.copy(
                        videos = feedResult.videos,
                        loading = false,
                        hasMore = false,
                        dynamicHasMore = false,
                        nextOffset = feedResult.nextOffset,
                        lastRefreshedEpochMillis = refreshTimestamp,
                        loadingMore = false,
                        error = null,
                    )
                }

                val (resolvedMid, followingsOutcome) = followingsDeferred.await()
                val whisperCreators = whispersDeferred.await()
                Triple(
                    feedResult,
                    resolvedMid to followingsOutcome,
                    whisperCreators to refreshTimestamp,
                )
            }
        }
            .onSuccess { (result, midAndFollowings, whispersAndTime) ->
                val (resolvedMid, followingsOutcome) = midAndFollowings
                val (whisperCreators, refreshTimestamp) = whispersAndTime
                pendingCreators.clear()
                dynamicNextPage = page + 1
                dynamicNextOffset = result.nextOffset

                val followingsPage = followingsOutcome?.getOrNull()
                val privacyBlocked = (followingsOutcome?.exceptionOrNull() as? BilibiliApiException)
                    ?.code == PRIVACY_BLOCKED_CODE

                val feedCanContinue = result.hasMore && result.nextOffset.isNotBlank()
                dynamicFeedHasMore = feedCanContinue

                if (followingsPage != null) {
                    followingsAuthoritative = true
                    dynamicHasMore = false
                    followingsNextPage = 2
                    followingsHasMore = followingsPage.hasMore

                    val activeMids = result.videos
                        .mapNotNull { it.creatorId.takeIf { id -> id > 0L && id != resolvedMid } }
                        .toHashSet()
                    val dormantAll = (followingsPage.creators + whisperCreators)
                        .filter { it.mid > 0L && it.mid != resolvedMid && it.mid !in activeMids }
                        .distinctBy { it.mid }
                    pendingCreators.addAll(dormantAll)

                    val initialTake = (AUTHOR_BATCH_SIZE - activeMids.size).coerceAtLeast(MIN_INITIAL_BACKFILL)
                    val initialCreators = popPendingCreators(initialTake)

                    mutableState.value = FollowingState(
                        videos = result.videos,
                        followedCreators = initialCreators,
                        loading = false,
                        hasMore = pendingCreators.isNotEmpty() || followingsHasMore,
                        dynamicHasMore = dynamicFeedHasMore,
                        loadingMoreDynamic = false,
                        nextOffset = dynamicNextOffset,
                        lastRefreshedEpochMillis = refreshTimestamp,
                        loadingMore = false,
                    )
                } else {
                    followingsAuthoritative = false
                    dynamicHasMore = feedCanContinue
                    followingsNextPage = 1
                    followingsHasMore = resolvedMid > 0L && !privacyBlocked
                    val initialCreators = whisperCreators
                        .filter { it.mid > 0L && it.mid != resolvedMid }
                        .distinctBy { it.mid }

                    mutableState.value = FollowingState(
                        videos = result.videos,
                        followedCreators = initialCreators,
                        loading = false,
                        hasMore = dynamicHasMore || followingsHasMore,
                        dynamicHasMore = dynamicFeedHasMore,
                        loadingMoreDynamic = false,
                        nextOffset = dynamicNextOffset,
                        lastRefreshedEpochMillis = refreshTimestamp,
                        loadingMore = false,
                    )
                }
            }
            .onFailure { error ->
                mutableState.value = mutableState.value.copy(
                    loading = false,
                    error = error.message ?: "关注更新加载失败",
                )
            }
    }

    suspend fun loadMore(excludedCreatorId: Long = 0L) {
        val current = mutableState.value
        if (current.loading || current.loadingMore || !current.hasMore) {
            return
        }

        // 快速通道：内存队列已有足量待显示作者或关注列表已到底时，0ms 直接吐出下一批，无感衔接
        if (pendingCreators.size >= AUTHOR_BATCH_SIZE ||
            (pendingCreators.isNotEmpty() && !followingsHasMore && followingsAuthoritative)
        ) {
            val batch = popPendingCreators(AUTHOR_BATCH_SIZE)
            mutableState.value = current.copy(
                followedCreators = (current.followedCreators + batch).distinctBy { it.mid },
                loadingMore = false,
                hasMore = pendingCreators.isNotEmpty() ||
                    followingsHasMore ||
                    (!followingsAuthoritative && dynamicHasMore && dynamicNextOffset.isNotBlank()),
                error = null,
            )
            return
        }

        mutableState.value = current.copy(loadingMore = true, error = null)

        val knownAuthors = HashSet<String>().apply {
            current.videos
                .filterNot { excludedCreatorId > 0L && it.creatorId == excludedCreatorId }
                .forEach { add(authorKey(it)) }
            current.followedCreators
                .filterNot { excludedCreatorId > 0L && it.mid == excludedCreatorId }
                .forEach { add("mid:${it.mid}") }
            pendingCreators.forEach { add("mid:${it.mid}") }
        }

        var accumulatedVideos = current.videos
        var accumulatedCreators = current.followedCreators
        var foundNewAuthor = false
        var pagesFetched = 0

        try {
            if (followingsAuthoritative) {
                var followingsPages = 0
                while (pendingCreators.size < AUTHOR_BATCH_SIZE &&
                    followingsHasMore &&
                    excludedCreatorId > 0L &&
                    followingsPages < MAX_COALESCE_PAGES
                ) {
                    val page = try {
                        api.followings(
                            vmid = excludedCreatorId,
                            page = followingsNextPage,
                            pageSize = FOLLOWINGS_PAGE_SIZE,
                        )
                    } catch (error: BilibiliApiException) {
                        if (error.code == PRIVACY_BLOCKED_CODE) {
                            followingsHasMore = false
                            break
                        }
                        throw error
                    }
                    followingsNextPage += 1
                    followingsPages += 1

                    val freshCreators = page.creators.filter { creator ->
                        creator.mid > 0L &&
                            creator.mid != excludedCreatorId &&
                            knownAuthors.add("mid:${creator.mid}")
                    }
                    pendingCreators.addAll(freshCreators)
                    followingsHasMore = page.hasMore && page.creators.isNotEmpty()
                }
                val batch = popPendingCreators(AUTHOR_BATCH_SIZE)
                accumulatedCreators = (accumulatedCreators + batch).distinctBy { it.mid }

                mutableState.value = mutableState.value.copy(
                    videos = accumulatedVideos,
                    followedCreators = accumulatedCreators,
                    loadingMore = false,
                    hasMore = pendingCreators.isNotEmpty() || followingsHasMore,
                    nextOffset = dynamicNextOffset,
                    error = null,
                )
                return
            }

            // 回退路径（未拿到关注总表或匿名/单测模式）：先合并视频动态直到出现新作者
            while (pagesFetched < MAX_COALESCE_PAGES &&
                dynamicHasMore &&
                dynamicNextOffset.isNotBlank() &&
                !foundNewAuthor
            ) {
                val result = api.followingFeed(page = dynamicNextPage, offset = dynamicNextOffset)
                dynamicNextPage += 1
                pagesFetched += 1

                val beforeCount = accumulatedVideos.size
                accumulatedVideos = (accumulatedVideos + result.videos).distinctBy { it.bvid }
                val addedNewVideo = accumulatedVideos.size > beforeCount
                foundNewAuthor = result.videos.any { video ->
                    (excludedCreatorId <= 0L || video.creatorId != excludedCreatorId) &&
                        knownAuthors.add(authorKey(video))
                }
                val offsetAdvanced = result.nextOffset.isNotBlank() && result.nextOffset != dynamicNextOffset
                dynamicNextOffset = result.nextOffset
                val moreDynamic = result.hasMore && offsetAdvanced && (addedNewVideo || result.videos.isNotEmpty())
                dynamicHasMore = moreDynamic
                dynamicFeedHasMore = moreDynamic
            }

            // 连续 MAX_COALESCE_PAGES 页都无新作者且无法回落关注列表时及时停转
            if (!foundNewAuthor && (!followingsHasMore || excludedCreatorId <= 0L)) {
                dynamicHasMore = false
            }

            var followingsPages = 0
            while (!foundNewAuthor &&
                followingsHasMore &&
                excludedCreatorId > 0L &&
                followingsPages < MAX_COALESCE_PAGES
            ) {
                val page = try {
                    api.followings(
                        vmid = excludedCreatorId,
                        page = followingsNextPage,
                        pageSize = FOLLOWINGS_PAGE_SIZE,
                    )
                } catch (error: BilibiliApiException) {
                    if (error.code == PRIVACY_BLOCKED_CODE) {
                        followingsHasMore = false
                        break
                    }
                    throw error
                }
                followingsNextPage += 1
                followingsPages += 1

                val freshCreators = page.creators.filter { creator ->
                    creator.mid > 0L &&
                        creator.mid != excludedCreatorId &&
                        knownAuthors.add("mid:${creator.mid}")
                }
                if (freshCreators.isNotEmpty()) {
                    pendingCreators.addAll(freshCreators)
                    foundNewAuthor = true
                }
                followingsHasMore = page.hasMore && page.creators.isNotEmpty()
            }

            if (pendingCreators.isNotEmpty()) {
                val batch = popPendingCreators(AUTHOR_BATCH_SIZE)
                accumulatedCreators = (accumulatedCreators + batch).distinctBy { it.mid }
            }

            mutableState.value = mutableState.value.copy(
                videos = accumulatedVideos,
                followedCreators = accumulatedCreators,
                loadingMore = false,
                hasMore = (dynamicHasMore && dynamicNextOffset.isNotBlank()) ||
                    pendingCreators.isNotEmpty() ||
                    (excludedCreatorId > 0L && followingsHasMore),
                dynamicHasMore = dynamicFeedHasMore && dynamicNextOffset.isNotBlank(),
                nextOffset = dynamicNextOffset,
                error = null,
            )
        } catch (error: Exception) {
            mutableState.value = mutableState.value.copy(
                videos = accumulatedVideos,
                followedCreators = accumulatedCreators,
                loadingMore = false,
                hasMore = if (followingsAuthoritative) {
                    pendingCreators.isNotEmpty() || followingsHasMore
                } else {
                    (dynamicHasMore && dynamicNextOffset.isNotBlank()) ||
                        pendingCreators.isNotEmpty() ||
                        (excludedCreatorId > 0L && followingsHasMore)
                },
                dynamicHasMore = dynamicFeedHasMore && dynamicNextOffset.isNotBlank(),
                nextOffset = dynamicNextOffset,
                error = error.message ?: "更多关注更新加载失败",
            )
        }
    }

    /** 专为「所有」与自定义聚合分类提供的动态流翻页通道，不依赖关注作者总表状态。 */
    suspend fun loadMoreDynamicFeed() {
        val current = mutableState.value
        if (current.loading || current.loadingMoreDynamic || !dynamicFeedHasMore || dynamicNextOffset.isBlank()) {
            return
        }
        mutableState.value = current.copy(loadingMoreDynamic = true, error = null)
        try {
            val result = api.followingFeed(page = dynamicNextPage, offset = dynamicNextOffset)
            dynamicNextPage += 1
            val beforeCount = current.videos.size
            val mergedVideos = (current.videos + result.videos).distinctBy { it.bvid }
            val addedNewVideo = mergedVideos.size > beforeCount
            val offsetAdvanced = result.nextOffset.isNotBlank() && result.nextOffset != dynamicNextOffset
            dynamicNextOffset = result.nextOffset
            dynamicFeedHasMore = result.hasMore && offsetAdvanced && (addedNewVideo || result.videos.isNotEmpty())
            if (!followingsAuthoritative) {
                dynamicHasMore = dynamicFeedHasMore
            }
            mutableState.value = mutableState.value.copy(
                videos = mergedVideos,
                dynamicHasMore = dynamicFeedHasMore && dynamicNextOffset.isNotBlank(),
                loadingMoreDynamic = false,
                nextOffset = dynamicNextOffset,
                error = null,
            )
        } catch (error: Exception) {
            mutableState.value = mutableState.value.copy(
                loadingMoreDynamic = false,
                error = error.message ?: "更多关注动态加载失败",
            )
        }
    }

    fun clear() {
        dynamicNextPage = 2
        dynamicHasMore = false
        dynamicFeedHasMore = false
        dynamicNextOffset = ""
        followingsNextPage = 1
        followingsHasMore = false
        followingsAuthoritative = false
        pendingCreators.clear()
        mutableState.value = FollowingState()
    }

    private fun popPendingCreators(limit: Int): List<FollowedCreator> {
        if (pendingCreators.isEmpty() || limit <= 0) return emptyList()
        val out = ArrayList<FollowedCreator>(minOf(limit, pendingCreators.size))
        while (out.size < limit && pendingCreators.isNotEmpty()) {
            out.add(pendingCreators.removeFirst())
        }
        return out
    }

    private fun authorKey(video: SubscriptionVideo): String =
        if (video.creatorId > 0L) "mid:${video.creatorId}" else "name:${video.creatorName}"

    companion object {
        private const val MAX_COALESCE_PAGES = 3
        private const val FOLLOWINGS_PAGE_SIZE = 50
        private const val AUTHOR_BATCH_SIZE = 20
        private const val MIN_INITIAL_BACKFILL = 8
        private const val PRIVACY_BLOCKED_CODE = 22115
    }
}
