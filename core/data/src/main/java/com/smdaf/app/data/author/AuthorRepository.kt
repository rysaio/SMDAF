package com.smdaf.app.data.author

import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.data.bilibili.TtlLruCache
import com.smdaf.app.domain.AuthorCollectionsPage
import com.smdaf.app.domain.AuthorDynamicsPage
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.AuthorVideosPage
import com.smdaf.app.domain.PlaylistItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** UP 主资料、投稿列表、合集系列、动态及关注关系的内存仓库。 */
class AuthorRepository(
    private val api: BilibiliApi,
    nowMs: () -> Long = System::currentTimeMillis,
    profileCacheMaxEntries: Int = DEFAULT_PROFILE_CACHE_MAX_ENTRIES,
    firstPageCacheMaxEntries: Int = DEFAULT_FIRST_PAGE_CACHE_MAX_ENTRIES,
    collectionsCacheMaxEntries: Int = DEFAULT_COLLECTIONS_CACHE_MAX_ENTRIES,
    collectionVideosCacheMaxEntries: Int = DEFAULT_COLLECTION_VIDEOS_CACHE_MAX_ENTRIES,
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
) {
    private val profileCache = TtlLruCache<Long, AuthorProfile>(
        maxEntries = profileCacheMaxEntries,
        nowMs = nowMs,
    )
    private val firstPageCache = TtlLruCache<Long, AuthorVideosPage>(
        maxEntries = firstPageCacheMaxEntries,
        nowMs = nowMs,
    )
    private val collectionsCache = TtlLruCache<Long, AuthorCollectionsPage>(
        maxEntries = collectionsCacheMaxEntries,
        nowMs = nowMs,
    )
    private val collectionVideosCache = TtlLruCache<String, List<PlaylistItem>>(
        maxEntries = collectionVideosCacheMaxEntries,
        nowMs = nowMs,
    )
    private val mutableFollowStates = MutableStateFlow<Map<Long, Boolean>>(emptyMap())
    val followStates: StateFlow<Map<Long, Boolean>> = mutableFollowStates.asStateFlow()
    @Volatile
    private var session = 0L

    private inline fun publish(started: Long, update: () -> Unit) = synchronized(this) {
        if (session != started) throw CancellationException("账号已切换")
        update()
    }

    private fun rememberFollow(mid: Long, followed: Boolean) {
        val states = mutableFollowStates.value
        if (states[mid] == followed) return
        val next = LinkedHashMap(states)
        if (mid !in next && next.size >= MAX_FOLLOW_STATES) next.remove(next.keys.first())
        next[mid] = followed
        mutableFollowStates.value = next
    }

    suspend fun profile(mid: Long, forceRefresh: Boolean = false): AuthorProfile {
        val started = session
        if (!forceRefresh) {
            profileCache.get(mid)?.let { cached ->
                val followed = mutableFollowStates.value[mid] ?: cached.isFollowed
                return cached.copy(isFollowed = followed)
            }
        }
        val (loaded, followed) = coroutineScope {
            val profileDeferred = async { api.authorProfile(mid) }
            val followDeferred = async { runCatching { api.relationFollowed(mid) }.getOrNull() }
            val profile = profileDeferred.await()
            profile to (followDeferred.await() ?: profile.isFollowed)
        }
        val resolved = loaded.copy(isFollowed = followed)
        publish(started) {
            profileCache.put(mid, resolved, cacheTtlMs)
            rememberFollow(mid, followed)
        }
        return resolved
    }

    suspend fun loadFollowState(mid: Long): Boolean {
        val started = session
        if (mid <= 0L) return false
        val hinted = api.cachedFollowHint(mid)
        val followed = hinted ?: runCatching { api.relationFollowed(mid) }.getOrElse {
            return mutableFollowStates.value[mid] ?: profileCache.get(mid)?.isFollowed ?: false
        }
        publish(started) {
            rememberFollow(mid, followed)
            profileCache.get(mid)?.let { current ->
                profileCache.put(mid, current.copy(isFollowed = followed), cacheTtlMs)
            }
        }
        return followed
    }

    @Synchronized
    fun seedFollowHint(mid: Long, followed: Boolean) {
        if (mid > 0L && mid !in mutableFollowStates.value) rememberFollow(mid, followed)
    }

    suspend fun setFollowing(mid: Long, follow: Boolean): Boolean {
        val started = session
        api.modifyRelation(mid = mid, follow = follow)
        publish(started) { updateFollowing(mid, follow) }
        return follow
    }

    private fun updateFollowing(mid: Long, follow: Boolean) {
        rememberFollow(mid, follow)
        profileCache.get(mid)?.let { current ->
            val delta = when {
                !current.isFollowed && follow -> 1L
                current.isFollowed && !follow -> -1L
                else -> 0L
            }
            val updatedFollowers = current.followerCount?.let { (it + delta).coerceAtLeast(0L) }
            profileCache.put(
                mid,
                current.copy(
                    isFollowed = follow,
                    followerCount = updatedFollowers,
                ),
                cacheTtlMs,
            )
        }
    }

    suspend fun videosPage(
        mid: Long,
        page: Int = 1,
        pageSize: Int = 20,
        fallbackProfile: AuthorProfile? = null,
        forceRefresh: Boolean = false,
    ): AuthorVideosPage {
        val started = session
        if (page == 1 && !forceRefresh) {
            firstPageCache.get(mid)?.let { return it }
        }
        val knownProfile = profileCache.get(mid) ?: fallbackProfile
        val loaded = api.authorVideos(
            mid = mid,
            page = page,
            pageSize = pageSize,
            cachedProfile = knownProfile,
        )
        publish(started) {
            if (page == 1) firstPageCache.put(mid, loaded, cacheTtlMs)
            val cachedProfile = profileCache.get(mid)
            if (cachedProfile == null && loaded.profile.name.isNotBlank()) {
                profileCache.put(mid, loaded.profile, cacheTtlMs)
            } else if (cachedProfile != null && loaded.totalCount > 0 && cachedProfile.videoCount == null) {
                profileCache.put(mid, cachedProfile.copy(videoCount = loaded.totalCount), cacheTtlMs)
            }
        }
        return loaded
    }

    fun cachedFirstVideosPage(mid: Long): AuthorVideosPage? = firstPageCache.get(mid)

    suspend fun dynamicsPage(mid: Long, offset: String = ""): AuthorDynamicsPage =
        api.authorDynamics(mid = mid, offset = offset)

    suspend fun collections(
        mid: Long,
        creatorName: String = "",
        forceRefresh: Boolean = false,
    ): AuthorCollectionsPage {
        val started = session
        if (!forceRefresh) {
            collectionsCache.get(mid)?.let { return it }
        }
        val loaded = api.authorCollections(mid = mid, page = 1, pageSize = 20, creatorName = creatorName)
        publish(started) { collectionsCache.put(mid, loaded, cacheTtlMs) }
        return loaded
    }

    suspend fun collectionVideos(
        mid: Long,
        collectionId: Long,
        isSeries: Boolean,
        page: Int = 1,
        creatorName: String = "",
        forceRefresh: Boolean = false,
    ): List<PlaylistItem> {
        val started = session
        val key = "${if (isSeries) "series" else "season"}:$mid:$collectionId:$page"
        if (!forceRefresh) {
            collectionVideosCache.get(key)?.let { return it }
        }
        val loaded = if (isSeries) {
            api.seriesVideos(mid = mid, seriesId = collectionId, page = page, creatorName = creatorName)
        } else {
            api.seasonVideos(mid = mid, seasonId = collectionId, page = page, creatorName = creatorName)
        }
        publish(started) { collectionVideosCache.put(key, loaded, cacheTtlMs) }
        return loaded
    }

    @Synchronized
    fun clear() {
        session++
        profileCache.clear()
        firstPageCache.clear()
        collectionsCache.clear()
        collectionVideosCache.clear()
        mutableFollowStates.value = emptyMap()
    }

    private companion object {
        const val MAX_FOLLOW_STATES = 512
        const val DEFAULT_PROFILE_CACHE_MAX_ENTRIES = 128
        const val DEFAULT_FIRST_PAGE_CACHE_MAX_ENTRIES = 64
        const val DEFAULT_COLLECTIONS_CACHE_MAX_ENTRIES = 64
        const val DEFAULT_COLLECTION_VIDEOS_CACHE_MAX_ENTRIES = 128
        const val DEFAULT_CACHE_TTL_MS = 10L * 60L * 1000L
    }
}
