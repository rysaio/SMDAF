package com.smdaf.app.feature.author

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.data.bilibili.LoginRequiredException
import com.smdaf.app.domain.AuthorCollectionSummary
import com.smdaf.app.domain.AuthorCollectionsPage
import com.smdaf.app.domain.AuthorDynamicItem
import com.smdaf.app.domain.AuthorDynamicsPage
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.AuthorVideosPage
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.domain.normalizeChronologicalOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AuthorTab {
    VIDEOS,
    COLLECTIONS,
    DYNAMICS,
}

data class AuthorUiState(
    val mid: Long,
    val profile: AuthorProfile,
    val isSelf: Boolean = false,
    val profileLoading: Boolean = true,
    val profileError: String? = null,
    val isFollowed: Boolean = false,
    val followLoading: Boolean = false,
    val followError: String? = null,
    val followRequiresLogin: Boolean = false,
    val selectedTab: AuthorTab = AuthorTab.VIDEOS,
    val videos: List<SearchVideo> = emptyList(),
    val videosLoading: Boolean = true,
    val videosLoadingMore: Boolean = false,
    val videosHasMore: Boolean = false,
    val videosError: String? = null,
    val collections: List<AuthorCollectionSummary> = emptyList(),
    val collectionsLoaded: Boolean = false,
    val collectionsLoading: Boolean = false,
    val collectionsError: String? = null,
    val expandedCollectionKey: String? = null,
    val activeCollection: AuthorCollectionSummary? = null,
    val collectionVideosByKey: Map<String, List<PlaylistItem>> = emptyMap(),
    val collectionReverseOrderByKey: Map<String, Boolean> = emptyMap(),
    val loadingCollectionKey: String? = null,
    val dynamics: List<AuthorDynamicItem> = emptyList(),
    val dynamicsLoaded: Boolean = false,
    val dynamicsLoading: Boolean = false,
    val dynamicsLoadingMore: Boolean = false,
    val dynamicsHasMore: Boolean = false,
    val dynamicsError: String? = null,
)

class AuthorViewModel(
    private val mid: Long,
    initialName: String = "",
    initialAvatar: String = "",
    private val loadProfile: suspend (Long, Boolean) -> AuthorProfile,
    private val loadVideos: suspend (Long, Int, Int, AuthorProfile?, Boolean) -> AuthorVideosPage,
    private val loadDynamics: suspend (Long, String) -> AuthorDynamicsPage,
    private val followStates: StateFlow<Map<Long, Boolean>> = MutableStateFlow(emptyMap()),
    private val setFollowing: suspend (Long, Boolean) -> Boolean = { _, follow -> follow },
    private val isSelf: Boolean = false,
    private val loadCollections: suspend (Long, String, Boolean) -> AuthorCollectionsPage = { _, _, _ ->
        AuthorCollectionsPage(emptyList(), false)
    },
    private val loadCollectionVideos: suspend (Long, Long, Boolean, String) -> List<PlaylistItem> = { _, _, _, _ ->
        emptyList()
    },
) : ViewModel() {
    private val fallbackProfile = AuthorProfile(
        mid = mid,
        name = initialName.ifBlank { "UP 主" },
        avatarUrl = initialAvatar,
        sign = "",
    )
    private val mutableState = MutableStateFlow(
        AuthorUiState(
            mid = mid,
            profile = fallbackProfile,
            isSelf = isSelf,
            isFollowed = if (isSelf) false else (followStates.value[mid] ?: false),
        ),
    )
    val state: StateFlow<AuthorUiState> = mutableState.asStateFlow()

    private var refreshJob: Job? = null
    private var videosMoreJob: Job? = null
    private var collectionsJob: Job? = null
    private var dynamicsJob: Job? = null
    private var followJob: Job? = null
    private var nextVideosPage = 1
    private var nextDynamicsOffset = ""

    init {
        viewModelScope.launch {
            followStates.collect { states ->
                val followed = states[mid] ?: return@collect
                mutableState.update { current ->
                    current.copy(
                        isFollowed = followed,
                        profile = current.profile.copy(isFollowed = followed),
                    )
                }
            }
        }
        if (isSelf) {
            loadFirstDynamics()
        }
        refresh(force = false)
    }

    fun refresh(force: Boolean = true) {
        if (refreshJob?.isActive == true) return
        videosMoreJob?.cancel()
        if (force) {
            dynamicsJob?.cancel()
        }
        refreshJob = viewModelScope.launch {
            mutableState.update {
                it.copy(
                    profileLoading = true,
                    profileError = null,
                    videosLoading = true,
                    videosLoadingMore = false,
                    videosError = null,
                )
            }
            val profileDeferred = async { runCatching { loadProfile(mid, force) } }
            val videosDeferred = async {
                runCatching { loadVideos(mid, 1, PAGE_SIZE, mutableState.value.profile, force) }
            }

            val profileResult = profileDeferred.await()
            val videosResult = videosDeferred.await()

            profileResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            videosResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }

            val currentProfile = mutableState.value.profile
            val resolvedProfile = profileResult.getOrNull()?.let { loaded ->
                val count = loaded.videoCount ?: videosResult.getOrNull()?.totalCount?.takeIf { it > 0 }
                val followed = if (isSelf) false else (followStates.value[mid] ?: loaded.isFollowed)
                loaded.copy(videoCount = count, isFollowed = followed)
            } ?: currentProfile.let { base ->
                val pageProfile = videosResult.getOrNull()?.profile
                val count = videosResult.getOrNull()?.totalCount?.takeIf { it > 0 } ?: base.videoCount
                if (pageProfile != null && pageProfile.name.isNotBlank()) {
                    base.copy(
                        name = pageProfile.name,
                        avatarUrl = pageProfile.avatarUrl.ifBlank { base.avatarUrl },
                        videoCount = count,
                    )
                } else {
                    base.copy(videoCount = count)
                }
            }

            videosResult.onSuccess { page ->
                nextVideosPage = 2
                val distinctVideos = page.videos.distinctBy { video -> video.bvid }
                val autoTab = if (isSelf && distinctVideos.isEmpty() && (resolvedProfile.videoCount ?: 0) <= 0) {
                    AuthorTab.DYNAMICS
                } else {
                    mutableState.value.selectedTab
                }
                mutableState.update {
                    it.copy(
                        profile = resolvedProfile,
                        isFollowed = if (isSelf) false else (followStates.value[mid] ?: resolvedProfile.isFollowed),
                        profileLoading = false,
                        profileError = profileResult.exceptionOrNull()?.message,
                        selectedTab = autoTab,
                        videos = distinctVideos,
                        videosLoading = false,
                        videosHasMore = page.hasMore && page.videos.isNotEmpty(),
                        videosError = null,
                    )
                }
            }.onFailure { error ->
                mutableState.update {
                    it.copy(
                        profile = resolvedProfile,
                        isFollowed = if (isSelf) false else (followStates.value[mid] ?: resolvedProfile.isFollowed),
                        profileLoading = false,
                        profileError = profileResult.exceptionOrNull()?.message,
                        videosLoading = false,
                        videosError = error.message ?: "投稿视频加载失败",
                    )
                }
            }

            if (force && (isSelf || mutableState.value.selectedTab == AuthorTab.DYNAMICS || mutableState.value.dynamicsLoaded)) {
                loadFirstDynamics()
            }
        }
    }

    fun toggleFollow() {
        val current = mutableState.value
        if (isSelf || current.followLoading || followJob?.isActive == true || mid <= 0L) return
        val targetFollow = !current.isFollowed
        followJob = viewModelScope.launch {
            mutableState.update {
                it.copy(followLoading = true, followError = null, followRequiresLogin = false)
            }
            try {
                val actualFollow = setFollowing(mid, targetFollow)
                mutableState.update { state ->
                    val delta = when {
                        !state.isFollowed && actualFollow -> 1L
                        state.isFollowed && !actualFollow -> -1L
                        else -> 0L
                    }
                    val updatedFollowers = state.profile.followerCount?.let {
                        (it + delta).coerceAtLeast(0L)
                    }
                    state.copy(
                        isFollowed = actualFollow,
                        followLoading = false,
                        followError = null,
                        followRequiresLogin = false,
                        profile = state.profile.copy(
                            isFollowed = actualFollow,
                            followerCount = updatedFollowers,
                        ),
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: LoginRequiredException) {
                mutableState.update {
                    it.copy(
                        followLoading = false,
                        followError = error.message ?: "请先登录 B 站后再关注",
                        followRequiresLogin = true,
                    )
                }
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        followLoading = false,
                        followError = error.message ?: "关注操作失败",
                        followRequiresLogin = false,
                    )
                }
            }
        }
    }

    fun clearFollowError() {
        mutableState.update { it.copy(followError = null, followRequiresLogin = false) }
    }

    fun selectTab(tab: AuthorTab) {
        mutableState.update { it.copy(selectedTab = tab) }
        if (tab == AuthorTab.COLLECTIONS && !mutableState.value.collectionsLoaded && !mutableState.value.collectionsLoading) {
            loadFirstCollections(force = false)
        } else if (tab == AuthorTab.DYNAMICS && !mutableState.value.dynamicsLoaded && !mutableState.value.dynamicsLoading) {
            loadFirstDynamics()
        }
    }

    fun retryCollections() {
        loadFirstCollections(force = true)
    }

    fun openCollection(summary: AuthorCollectionSummary) {
        mutableState.update { it.copy(activeCollection = summary) }
        ensureCollectionVideosLoaded(summary)
    }

    fun closeCollection() {
        mutableState.update { it.copy(activeCollection = null) }
    }

    fun toggleCollection(summary: AuthorCollectionSummary) {
        val key = collectionKey(summary)
        val currentExpanded = mutableState.value.expandedCollectionKey
        if (currentExpanded == key) {
            mutableState.update { it.copy(expandedCollectionKey = null) }
            return
        }
        mutableState.update { it.copy(expandedCollectionKey = key) }
        ensureCollectionVideosLoaded(summary)
    }

    private fun ensureCollectionVideosLoaded(summary: AuthorCollectionSummary) {
        val key = collectionKey(summary)
        val current = mutableState.value
        if (current.loadingCollectionKey == key) return
        val existing = current.collectionVideosByKey[key]
        if (existing != null &&
            (existing.size >= summary.totalCount || (existing.isNotEmpty() && summary.totalCount <= 0))
        ) {
            return
        }
        if (summary.previewVideos.isNotEmpty() && summary.totalCount in 1..summary.previewVideos.size) {
            mutableState.update {
                it.copy(
                    collectionVideosByKey = it.collectionVideosByKey +
                        (key to summary.previewVideos.normalizeChronologicalOrder()),
                )
            }
            return
        }
        mutableState.update { it.copy(loadingCollectionKey = key) }
        viewModelScope.launch {
            try {
                val loaded = runCatching {
                    loadCollectionVideos(mid, summary.id, summary.isSeries, mutableState.value.profile.name)
                }.getOrElse { error ->
                    if (error is CancellationException) throw error
                    summary.previewVideos
                }
                val resolved = loaded.ifEmpty { summary.previewVideos }.normalizeChronologicalOrder()
                mutableState.update {
                    it.copy(
                        loadingCollectionKey = if (it.loadingCollectionKey == key) null else it.loadingCollectionKey,
                        collectionVideosByKey = it.collectionVideosByKey + (key to resolved),
                    )
                }
            } catch (error: CancellationException) {
                mutableState.update {
                    it.copy(
                        loadingCollectionKey = if (it.loadingCollectionKey == key) null else it.loadingCollectionKey,
                    )
                }
                throw error
            }
        }
    }

    fun isCollectionReversed(summary: AuthorCollectionSummary): Boolean =
        mutableState.value.collectionReverseOrderByKey[collectionKey(summary)] ?: true

    fun toggleCollectionReverse(summary: AuthorCollectionSummary) {
        val key = collectionKey(summary)
        mutableState.update { state ->
            val current = state.collectionReverseOrderByKey[key] ?: true
            state.copy(collectionReverseOrderByKey = state.collectionReverseOrderByKey + (key to !current))
        }
    }

    fun buildUploadsPlaylist(startBvid: String? = null): PlaybackPlaylist? {
        val current = mutableState.value
        val items = current.videos.map { video ->
            PlaylistItem(
                bvid = video.bvid,
                title = video.title,
                creatorName = video.creatorName.ifBlank { current.profile.name },
                creatorId = video.creatorId.takeIf { it > 0L } ?: mid,
                coverUrl = video.coverUrl,
                durationText = video.durationText,
                publishedAtEpochSeconds = video.publishedAtEpochSeconds,
            )
        }
        if (items.isEmpty()) return null
        val base = PlaybackPlaylist(
            id = "author-uploads-$mid",
            title = "${current.profile.name} · 全部视频",
            subtitle = current.profile.name,
            sourceType = PlaylistSourceType.AUTHOR_UPLOADS,
            items = items,
            reverseOrder = false,
        )
        return if (startBvid != null) base.jumpTo(startBvid) else base
    }

    fun buildCollectionPlaylist(
        summary: AuthorCollectionSummary,
        startBvid: String? = null,
        reverseOrder: Boolean = isCollectionReversed(summary),
    ): PlaybackPlaylist? {
        val key = collectionKey(summary)
        val rawItems = mutableState.value.collectionVideosByKey[key]
            ?.takeIf { it.isNotEmpty() }
            ?: summary.previewVideos
        val items = rawItems.normalizeChronologicalOrder()
        if (items.isEmpty()) return null
        val base = PlaybackPlaylist(
            id = key,
            title = summary.title,
            subtitle = mutableState.value.profile.name,
            sourceType = if (summary.isSeries) PlaylistSourceType.AUTHOR_SERIES else PlaylistSourceType.AUTHOR_COLLECTION,
            items = items,
            reverseOrder = reverseOrder,
        )
        return if (startBvid != null) base.jumpTo(startBvid) else base
    }

    private fun loadFirstCollections(force: Boolean) {
        if (collectionsJob?.isActive == true) return
        collectionsJob = viewModelScope.launch {
            mutableState.update { it.copy(collectionsLoading = true, collectionsError = null) }
            try {
                val page = loadCollections(mid, mutableState.value.profile.name, force)
                mutableState.update { state ->
                    val preloaded = buildMap {
                        putAll(state.collectionVideosByKey)
                        page.collections.forEach { col ->
                            val key = collectionKey(col)
                            if (col.previewVideos.isNotEmpty() &&
                                col.totalCount in 1..col.previewVideos.size &&
                                key !in this
                            ) {
                                put(key, col.previewVideos.normalizeChronologicalOrder())
                            }
                        }
                    }
                    state.copy(
                        collections = page.collections,
                        collectionsLoaded = true,
                        collectionsLoading = false,
                        collectionsError = null,
                        collectionVideosByKey = preloaded,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        collectionsLoading = false,
                        collectionsError = error.message ?: "合集列表加载失败",
                    )
                }
            }
        }
    }

    companion object {
        const val PAGE_SIZE = 20

        fun collectionKey(summary: AuthorCollectionSummary): String =
            "${if (summary.isSeries) "series" else "season"}:${summary.id}"
    }

    fun retryVideos() {
        if (mutableState.value.videos.isEmpty()) {
            refresh(force = true)
        } else {
            loadMoreVideos()
        }
    }

    fun loadMoreVideos() {
        val current = mutableState.value
        if (refreshJob?.isActive == true ||
            videosMoreJob?.isActive == true ||
            current.videosLoading ||
            current.videosLoadingMore ||
            !current.videosHasMore
        ) {
            return
        }
        val targetPage = nextVideosPage.coerceAtLeast(2)
        videosMoreJob = viewModelScope.launch {
            mutableState.update { it.copy(videosLoadingMore = true, videosError = null) }
            try {
                val page = loadVideos(mid, targetPage, PAGE_SIZE, current.profile, false)
                nextVideosPage = targetPage + 1
                mutableState.update { state ->
                    val merged = (state.videos + page.videos).distinctBy { it.bvid }
                    val newCount = page.totalCount.takeIf { it > 0 } ?: state.profile.videoCount
                    state.copy(
                        profile = state.profile.copy(videoCount = newCount),
                        videos = merged,
                        videosLoadingMore = false,
                        videosHasMore = page.hasMore && page.videos.isNotEmpty(),
                        videosError = null,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        videosLoadingMore = false,
                        videosError = error.message ?: "更多视频加载失败",
                    )
                }
            }
        }
    }

    fun retryDynamics() {
        if (!mutableState.value.dynamicsLoaded || mutableState.value.dynamics.isEmpty()) {
            loadFirstDynamics()
        } else {
            loadMoreDynamics()
        }
    }

    fun loadMoreDynamics() {
        val current = mutableState.value
        if (dynamicsJob?.isActive == true ||
            current.dynamicsLoading ||
            current.dynamicsLoadingMore ||
            !current.dynamicsHasMore ||
            nextDynamicsOffset.isBlank()
        ) {
            return
        }
        dynamicsJob = viewModelScope.launch {
            mutableState.update { it.copy(dynamicsLoadingMore = true, dynamicsError = null) }
            try {
                val page = loadDynamics(mid, nextDynamicsOffset)
                nextDynamicsOffset = page.nextOffset
                mutableState.update { state ->
                    val merged = (state.dynamics + page.items).distinctBy { it.id }
                    state.copy(
                        dynamics = merged,
                        dynamicsLoaded = true,
                        dynamicsLoadingMore = false,
                        dynamicsHasMore = page.hasMore && page.nextOffset.isNotBlank() && page.items.isNotEmpty(),
                        dynamicsError = null,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        dynamicsLoadingMore = false,
                        dynamicsError = error.message ?: "更多动态加载失败",
                    )
                }
            }
        }
    }

    private fun loadFirstDynamics() {
        if (dynamicsJob?.isActive == true) return
        dynamicsJob = viewModelScope.launch {
            mutableState.update {
                it.copy(
                    dynamicsLoading = true,
                    dynamicsLoadingMore = false,
                    dynamicsError = null,
                )
            }
            try {
                val page = loadDynamics(mid, "")
                nextDynamicsOffset = page.nextOffset
                mutableState.update { state ->
                    state.copy(
                        dynamics = page.items.distinctBy { it.id },
                        dynamicsLoaded = true,
                        dynamicsLoading = false,
                        dynamicsHasMore = page.hasMore && page.nextOffset.isNotBlank() && page.items.isNotEmpty(),
                        dynamicsError = null,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        dynamicsLoading = false,
                        dynamicsError = error.message ?: "动态加载失败",
                    )
                }
            }
        }
    }
}
