package com.smdaf.app.data.author

import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.domain.AuthorCollectionsPage
import com.smdaf.app.domain.AuthorDynamicsPage
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.AuthorVideosPage
import com.smdaf.app.domain.PlaylistItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

/** UP 主资料、投稿列表、合集系列、动态及关注关系的内存仓库。 */
class AuthorRepository(
    private val api: BilibiliApi,
) {
    private val profileCache = ConcurrentHashMap<Long, AuthorProfile>()
    private val firstPageCache = ConcurrentHashMap<Long, AuthorVideosPage>()
    private val collectionsCache = ConcurrentHashMap<Long, AuthorCollectionsPage>()
    private val collectionVideosCache = ConcurrentHashMap<String, List<PlaylistItem>>()
    private val mutableFollowStates = MutableStateFlow<Map<Long, Boolean>>(emptyMap())
    val followStates: StateFlow<Map<Long, Boolean>> = mutableFollowStates.asStateFlow()

    suspend fun profile(mid: Long, forceRefresh: Boolean = false): AuthorProfile {
        if (!forceRefresh) {
            profileCache[mid]?.let { cached ->
                val followed = mutableFollowStates.value[mid] ?: cached.isFollowed
                return cached.copy(isFollowed = followed)
            }
        }
        val loaded = api.authorProfile(mid)
        val followed = runCatching { api.relationFollowed(mid) }.getOrElse { loaded.isFollowed }
        val resolved = loaded.copy(isFollowed = followed)
        profileCache[mid] = resolved
        mutableFollowStates.update { it + (mid to followed) }
        return resolved
    }

    suspend fun loadFollowState(mid: Long): Boolean {
        if (mid <= 0L) return false
        val followed = runCatching { api.relationFollowed(mid) }.getOrElse {
            return mutableFollowStates.value[mid] ?: profileCache[mid]?.isFollowed ?: false
        }
        mutableFollowStates.update { it + (mid to followed) }
        profileCache[mid]?.let { current ->
            profileCache[mid] = current.copy(isFollowed = followed)
        }
        return followed
    }

    suspend fun setFollowing(mid: Long, follow: Boolean): Boolean {
        api.modifyRelation(mid = mid, follow = follow)
        mutableFollowStates.update { it + (mid to follow) }
        profileCache[mid]?.let { current ->
            val delta = when {
                !current.isFollowed && follow -> 1L
                current.isFollowed && !follow -> -1L
                else -> 0L
            }
            val updatedFollowers = current.followerCount?.let { (it + delta).coerceAtLeast(0L) }
            profileCache[mid] = current.copy(
                isFollowed = follow,
                followerCount = updatedFollowers,
            )
        }
        return follow
    }

    suspend fun videosPage(
        mid: Long,
        page: Int = 1,
        pageSize: Int = 20,
        fallbackProfile: AuthorProfile? = null,
        forceRefresh: Boolean = false,
    ): AuthorVideosPage {
        if (page == 1 && !forceRefresh) {
            firstPageCache[mid]?.let { return it }
        }
        val knownProfile = profileCache[mid] ?: fallbackProfile
        val loaded = api.authorVideos(
            mid = mid,
            page = page,
            pageSize = pageSize,
            cachedProfile = knownProfile,
        )
        if (page == 1) {
            firstPageCache[mid] = loaded
        }
        if (profileCache[mid] == null && loaded.profile.name.isNotBlank()) {
            profileCache[mid] = loaded.profile
        } else {
            profileCache[mid]?.let { current ->
                if (loaded.totalCount > 0 && current.videoCount == null) {
                    profileCache[mid] = current.copy(videoCount = loaded.totalCount)
                }
            }
        }
        return loaded
    }

    fun cachedFirstVideosPage(mid: Long): AuthorVideosPage? = firstPageCache[mid]

    suspend fun dynamicsPage(mid: Long, offset: String = ""): AuthorDynamicsPage =
        api.authorDynamics(mid = mid, offset = offset)

    suspend fun collections(
        mid: Long,
        creatorName: String = "",
        forceRefresh: Boolean = false,
    ): AuthorCollectionsPage {
        if (!forceRefresh) {
            collectionsCache[mid]?.let { return it }
        }
        val loaded = api.authorCollections(mid = mid, page = 1, pageSize = 20, creatorName = creatorName)
        collectionsCache[mid] = loaded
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
        val key = "${if (isSeries) "series" else "season"}:$mid:$collectionId:$page"
        if (!forceRefresh) {
            collectionVideosCache[key]?.let { return it }
        }
        val loaded = if (isSeries) {
            api.seriesVideos(mid = mid, seriesId = collectionId, page = page, creatorName = creatorName)
        } else {
            api.seasonVideos(mid = mid, seasonId = collectionId, page = page, creatorName = creatorName)
        }
        collectionVideosCache[key] = loaded
        return loaded
    }

    fun clear() {
        profileCache.clear()
        firstPageCache.clear()
        collectionsCache.clear()
        collectionVideosCache.clear()
        mutableFollowStates.value = emptyMap()
    }
}
