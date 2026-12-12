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
    val fromCache: Boolean = false,
)

class FollowingRepository(
    private val api: BilibiliApi,
    private val snapshotStore: FollowingSnapshotStore = NoOpFollowingSnapshotStore,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val freshTtlMs: Long = DEFAULT_FRESH_TTL_MS,
    private val snapshotTtlMs: Long = DEFAULT_SNAPSHOT_TTL_MS,
    private val maxVideosInMemory: Int = DEFAULT_MAX_MEMORY_VIDEOS,
) {
    private val mutableState = MutableStateFlow(FollowingState())
    val state: StateFlow<FollowingState> = mutableState.asStateFlow()

    private var activeUserMid = 0L
    private var lastRefreshAtMs = 0L
    private var dynamicNextPage = 2
    private var dynamicHasMore = false
    private var dynamicFeedHasMore = false
    private var dynamicNextOffset = ""
    private var persistedDynamicNextPage = 2
    private var persistedDynamicHasMore = false
    private var persistedDynamicNextOffset = ""
    private var followingsNextPage = 1
    private var followingsHasMore = false
    private var followingsAuthoritative = false
    private val pendingCreators = ArrayDeque<FollowedCreator>()

    /** 仅恢复该账号的本地持久化快照（冷启动无感秒开，不发起网络请求）。 */
    suspend fun restoreSnapshot(userMid: Long): Boolean {
        if (userMid <= 0L) return false
        if (activeUserMid > 0L && activeUserMid != userMid) {
            clearInMemory()
        }
        if (mutableState.value.videos.isNotEmpty() && activeUserMid == userMid) {
            return true
        }
        val now = nowMs()
        val snapshot = snapshotStore.read(userMid, now) ?: return false
        if (snapshot.videos.isEmpty() && snapshot.followedCreators.isEmpty()) return false
        activeUserMid = userMid
        lastRefreshAtMs = snapshot.savedAtEpochMillis
        dynamicNextPage = snapshot.dynamicNextPage.coerceAtLeast(2)
        dynamicNextOffset = snapshot.dynamicNextOffset
        dynamicFeedHasMore = snapshot.dynamicHasMore && snapshot.dynamicNextOffset.isNotBlank()
        dynamicHasMore = dynamicFeedHasMore
        persistedDynamicNextPage = dynamicNextPage
        persistedDynamicNextOffset = dynamicNextOffset
        persistedDynamicHasMore = dynamicFeedHasMore
        followingsAuthoritative = false
        followingsNextPage = 1
        followingsHasMore = true
        pendingCreators.clear()
        mutableState.value = FollowingState(
            videos = snapshot.videos.take(maxVideosInMemory),
            followedCreators = snapshot.followedCreators,
            loading = false,
            hasMore = dynamicHasMore || followingsHasMore,
            dynamicHasMore = dynamicFeedHasMore,
            loadingMoreDynamic = false,
            nextOffset = dynamicNextOffset,
            lastRefreshedEpochMillis = snapshot.savedAtEpochMillis,
            loadingMore = false,
            fromCache = true,
        )
        return true
    }

    suspend fun refresh(
        page: Int = 1,
        currentUserMid: Long = 0L,
        userMidProvider: (suspend () -> Long)? = null,
        forceRefresh: Boolean = true,
    ) {
        val now = nowMs()
        if (page == 1 && currentUserMid > 0L) {
            if (activeUserMid > 0L && activeUserMid != currentUserMid) {
                clearInMemory()
            }
            if (mutableState.value.videos.isEmpty()) {
                restoreSnapshot(currentUserMid)
            }
            val current = mutableState.value
            val isFresh = current.videos.isNotEmpty() &&
                current.error == null &&
                activeUserMid == currentUserMid &&
                (now - lastRefreshAtMs) in 0L until freshTtlMs
            if (!forceRefresh && isFresh) {
                return
            }
        }

        val showLoadingSpinner = forceRefresh || mutableState.value.videos.isEmpty()
        mutableState.value = mutableState.value.copy(
            loading = showLoadingSpinner,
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
                val refreshTimestamp = nowMs()
                // 若动态流先于关注总表返回，先立即推送首屏活跃视频，避免首次进入干等全部接口
                if (!followingsDeferred.isCompleted || !whispersDeferred.isCompleted) {
                    mutableState.value = mutableState.value.copy(
                        videos = feedResult.videos.take(maxVideosInMemory),
                        loading = false,
                        hasMore = false,
                        dynamicHasMore = false,
                        nextOffset = feedResult.nextOffset,
                        lastRefreshedEpochMillis = refreshTimestamp,
                        loadingMore = false,
                        fromCache = false,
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
                if (resolvedMid > 0L) activeUserMid = resolvedMid
                lastRefreshAtMs = refreshTimestamp
                dynamicNextPage = page + 1
                dynamicNextOffset = result.nextOffset

                val followingsPage = followingsOutcome?.getOrNull()
                val privacyBlocked = (followingsOutcome?.exceptionOrNull() as? BilibiliApiException)
                    ?.code == PRIVACY_BLOCKED_CODE

                val boundedVideos = result.videos.take(maxVideosInMemory)
                val feedCanContinue = result.hasMore &&
                    result.nextOffset.isNotBlank() &&
                    boundedVideos.size < maxVideosInMemory
                dynamicFeedHasMore = feedCanContinue
                persistedDynamicNextPage = dynamicNextPage
                persistedDynamicNextOffset = dynamicNextOffset
                persistedDynamicHasMore = dynamicFeedHasMore

                if (followingsPage != null) {
                    followingsAuthoritative = true
                    dynamicHasMore = false
                    followingsNextPage = 2
                    followingsHasMore = followingsPage.hasMore

                    val activeMids = boundedVideos
                        .mapNotNull { it.creatorId.takeIf { id -> id > 0L && id != resolvedMid } }
                        .toHashSet()
                    val dormantAll = (followingsPage.creators + whisperCreators)
                        .filter { it.mid > 0L && it.mid != resolvedMid && it.mid !in activeMids }
                        .distinctBy { it.mid }
                    pendingCreators.addAll(dormantAll)

                    val initialTake = (AUTHOR_BATCH_SIZE - activeMids.size).coerceAtLeast(MIN_INITIAL_BACKFILL)
                    val initialCreators = popPendingCreators(initialTake)

                    mutableState.value = FollowingState(
                        videos = boundedVideos,
                        followedCreators = initialCreators,
                        loading = false,
                        hasMore = pendingCreators.isNotEmpty() || followingsHasMore,
                        dynamicHasMore = dynamicFeedHasMore,
                        loadingMoreDynamic = false,
                        nextOffset = dynamicNextOffset,
                        lastRefreshedEpochMillis = refreshTimestamp,
                        loadingMore = false,
                        fromCache = false,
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
                        videos = boundedVideos,
                        followedCreators = initialCreators,
                        loading = false,
                        hasMore = dynamicHasMore || followingsHasMore,
                        dynamicHasMore = dynamicFeedHasMore,
                        loadingMoreDynamic = false,
                        nextOffset = dynamicNextOffset,
                        lastRefreshedEpochMillis = refreshTimestamp,
                        loadingMore = false,
                        fromCache = false,
                    )
                }
                persistCurrentSnapshot(refreshTimestamp)
            }
            .onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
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
                    val page = fetchFollowingsOrStop(excludedCreatorId) ?: break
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

            while (pagesFetched < MAX_COALESCE_PAGES &&
                dynamicHasMore &&
                dynamicNextOffset.isNotBlank() &&
                accumulatedVideos.size < maxVideosInMemory &&
                !foundNewAuthor
            ) {
                val result = api.followingFeed(page = dynamicNextPage, offset = dynamicNextOffset)
                dynamicNextPage += 1
                pagesFetched += 1

                val beforeCount = accumulatedVideos.size
                accumulatedVideos = (accumulatedVideos + result.videos)
                    .distinctBy { it.bvid }
                    .take(maxVideosInMemory)
                val addedNewVideo = accumulatedVideos.size > beforeCount
                foundNewAuthor = result.videos.any { video ->
                    (excludedCreatorId <= 0L || video.creatorId != excludedCreatorId) &&
                        knownAuthors.add(authorKey(video))
                }
                val offsetAdvanced = result.nextOffset.isNotBlank() && result.nextOffset != dynamicNextOffset
                dynamicNextOffset = result.nextOffset
                val moreDynamic = result.hasMore &&
                    offsetAdvanced &&
                    accumulatedVideos.size < maxVideosInMemory &&
                    (addedNewVideo || result.videos.isNotEmpty())
                dynamicHasMore = moreDynamic
                dynamicFeedHasMore = moreDynamic
            }

            if (!foundNewAuthor && (!followingsHasMore || excludedCreatorId <= 0L)) {
                dynamicHasMore = false
            }

            var followingsPages = 0
            while (!foundNewAuthor &&
                followingsHasMore &&
                excludedCreatorId > 0L &&
                followingsPages < MAX_COALESCE_PAGES
            ) {
                val page = fetchFollowingsOrStop(excludedCreatorId) ?: break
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
            updatePersistedCursorIfWithinWindow(accumulatedVideos.size)
            persistCurrentSnapshot(nowMs())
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

    /**
     * 可持续动态流翻页通道：
     * 向下浏览到达触发阈值后连续拉取，单次最多合并 [MAX_COALESCE_PAGES] 页以稳定补充至少 [minNewVideos] 条新视频，
     * 受内存上限 [maxVideosInMemory] 与游标防重保护，并在快照窗口内同步落盘最新分页进度。
     */
    suspend fun loadMoreDynamicFeed(minNewVideos: Int = DEFAULT_DYNAMIC_BATCH_TARGET) {
        val current = mutableState.value
        if (current.loading || current.loadingMoreDynamic || !dynamicFeedHasMore || dynamicNextOffset.isBlank()) {
            return
        }
        if (current.videos.size >= maxVideosInMemory) {
            dynamicFeedHasMore = false
            mutableState.value = current.copy(dynamicHasMore = false, loadingMoreDynamic = false)
            return
        }
        mutableState.value = current.copy(loadingMoreDynamic = true, error = null)
        var accumulatedVideos = current.videos
        val initialCount = accumulatedVideos.size
        val targetNewCount = minNewVideos.coerceAtLeast(1)
        var pagesFetched = 0
        try {
            while (pagesFetched < MAX_DYNAMIC_COALESCE_PAGES &&
                dynamicFeedHasMore &&
                dynamicNextOffset.isNotBlank() &&
                accumulatedVideos.size < maxVideosInMemory &&
                (accumulatedVideos.size - initialCount) < targetNewCount
            ) {
                val result = api.followingFeed(page = dynamicNextPage, offset = dynamicNextOffset)
                dynamicNextPage += 1
                pagesFetched += 1
                val beforeCount = accumulatedVideos.size
                accumulatedVideos = (accumulatedVideos + result.videos)
                    .distinctBy { it.bvid }
                    .take(maxVideosInMemory)
                val addedNewVideo = accumulatedVideos.size > beforeCount
                val offsetAdvanced = result.nextOffset.isNotBlank() && result.nextOffset != dynamicNextOffset
                dynamicNextOffset = result.nextOffset
                dynamicFeedHasMore = result.hasMore &&
                    offsetAdvanced &&
                    accumulatedVideos.size < maxVideosInMemory &&
                    (addedNewVideo || result.videos.isNotEmpty())
                if (!followingsAuthoritative) {
                    dynamicHasMore = dynamicFeedHasMore
                }
                updatePersistedCursorIfWithinWindow(accumulatedVideos.size)
            }
            mutableState.value = mutableState.value.copy(
                videos = accumulatedVideos,
                dynamicHasMore = dynamicFeedHasMore && dynamicNextOffset.isNotBlank(),
                loadingMoreDynamic = false,
                nextOffset = dynamicNextOffset,
                fromCache = false,
                error = null,
            )
            persistCurrentSnapshot(nowMs())
        } catch (error: Exception) {
            mutableState.value = mutableState.value.copy(
                videos = accumulatedVideos,
                dynamicHasMore = dynamicFeedHasMore && dynamicNextOffset.isNotBlank(),
                loadingMoreDynamic = false,
                nextOffset = dynamicNextOffset,
                error = error.message ?: "更多关注动态加载失败",
            )
        }
    }

    fun clear() {
        clearInMemory()
    }

    suspend fun clearPersistedCache() {
        val mid = activeUserMid
        clearInMemory()
        if (mid > 0L) snapshotStore.clearUser(mid)
        snapshotStore.clearAll()
    }

    private fun clearInMemory() {
        activeUserMid = 0L
        lastRefreshAtMs = 0L
        dynamicNextPage = 2
        dynamicHasMore = false
        dynamicFeedHasMore = false
        dynamicNextOffset = ""
        persistedDynamicNextPage = 2
        persistedDynamicHasMore = false
        persistedDynamicNextOffset = ""
        followingsNextPage = 1
        followingsHasMore = false
        followingsAuthoritative = false
        pendingCreators.clear()
        mutableState.value = FollowingState()
    }

    private suspend fun fetchFollowingsOrStop(excludedCreatorId: Long) = try {
        api.followings(
            vmid = excludedCreatorId,
            page = followingsNextPage,
            pageSize = FOLLOWINGS_PAGE_SIZE,
        ).also { followingsNextPage += 1 }
    } catch (error: BilibiliApiException) {
        if (error.code == PRIVACY_BLOCKED_CODE) {
            followingsHasMore = false
            null
        } else {
            throw error
        }
    }

    private fun updatePersistedCursorIfWithinWindow(videoCount: Int) {
        if (videoCount <= RoomFollowingSnapshotStore.MAX_PERSISTED_VIDEOS) {
            persistedDynamicNextPage = dynamicNextPage
            persistedDynamicNextOffset = dynamicNextOffset
            persistedDynamicHasMore = dynamicFeedHasMore
        }
    }

    private suspend fun persistCurrentSnapshot(savedAtMs: Long) {
        if (activeUserMid <= 0L) return
        val current = mutableState.value
        if (current.videos.isEmpty() && current.followedCreators.isEmpty()) return
        snapshotStore.save(
            snapshot = FollowingFeedSnapshot(
                userMid = activeUserMid,
                videos = current.videos.take(RoomFollowingSnapshotStore.MAX_PERSISTED_VIDEOS),
                followedCreators = current.followedCreators.take(RoomFollowingSnapshotStore.MAX_PERSISTED_CREATORS),
                dynamicHasMore = persistedDynamicHasMore,
                dynamicNextOffset = persistedDynamicNextOffset,
                dynamicNextPage = persistedDynamicNextPage,
                savedAtEpochMillis = savedAtMs,
            ),
            expiresAtMs = savedAtMs + snapshotTtlMs,
        )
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
        private const val MAX_DYNAMIC_COALESCE_PAGES = 4
        private const val FOLLOWINGS_PAGE_SIZE = 50
        private const val AUTHOR_BATCH_SIZE = 20
        private const val MIN_INITIAL_BACKFILL = 8
        private const val PRIVACY_BLOCKED_CODE = 22115
        const val DEFAULT_DYNAMIC_BATCH_TARGET = 30
        const val DEFAULT_FRESH_TTL_MS = 3L * 60L * 1000L
        const val DEFAULT_SNAPSHOT_TTL_MS = 7L * 24L * 60L * 60L * 1000L
        const val DEFAULT_MAX_MEMORY_VIDEOS = 300
    }
}
