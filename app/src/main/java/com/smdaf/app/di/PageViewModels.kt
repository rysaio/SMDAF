package com.smdaf.app.di

import androidx.lifecycle.SavedStateHandle
import com.smdaf.app.domain.BilibiliIdCodec
import com.smdaf.app.feature.author.AuthorViewModel
import com.smdaf.app.feature.home.HomeViewModel
import com.smdaf.app.feature.library.FavoriteFolderViewModel
import com.smdaf.app.feature.library.LibraryViewModel
import com.smdaf.app.feature.search.DiscoverViewModel
import com.smdaf.app.feature.search.RecommendLabViewModel
import com.smdaf.app.feature.search.SearchInputViewModel
import com.smdaf.app.feature.search.SearchResultsViewModel
import com.smdaf.app.feature.settings.SettingsViewModel
import com.smdaf.app.feature.video.VideoViewModel
import com.smdaf.app.navigation.AppRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

internal class PageViewModels(private val container: AppContainer) {
    fun home() = HomeViewModel(
        readCachedAccount = container.bilibiliApi::cachedAccount,
        readAccount = container.bilibiliApi::nav,
        followingState = container.following.state,
        refreshFollowing = {},
        clearFollowing = container.following::clear,
        sessionCleared = container.sessionCleared,
        loadMoreFollowing = { excludedMid -> container.following.loadMore(excludedMid) },
        loadMoreDynamicFeedAction = container.following::loadMoreDynamicFeed,
        loadAuthorVideos = { mid, page, pageSize ->
            container.authors.videosPage(mid = mid, page = page, pageSize = pageSize)
        },
        hasSessionCookie = container.bilibiliApi::hasSessionCookie,
        loadAuthorVideosWithProfile = { mid, page, pageSize, fallback ->
            container.authors.videosPage(
                mid = mid,
                page = page,
                pageSize = pageSize,
                fallbackProfile = fallback,
            )
        },
        creatorAffinitiesFlow = combine(
            container.library.history,
            container.library.favorites,
            container.library.likedVideos,
            container.recommendPrefs.config,
        ) { history, favorites, liked, config ->
            HomeViewModel.computeCreatorAffinities(
                history = history,
                favorites = favorites,
                likedVideos = liked,
                favoriteCreatorMids = config.favoriteCreatorMids,
            )
        }.flowOn(Dispatchers.Default),
        creatorGroupStore = container.creatorGroups,
        setCreatorFollowing = container.authors::setFollowing,
        creatorFollowStatesFlow = container.authors.followStates,
        forceRefreshAuthorFirstPage = { mid, pageSize, fallback ->
            container.authors.videosPage(
                mid = mid,
                page = 1,
                pageSize = pageSize,
                fallbackProfile = fallback,
                forceRefresh = true,
            )
        },
        refreshForUser = { mid -> container.following.refresh(currentUserMid = mid, forceRefresh = true) },
        refreshWithUserProvider = { provider ->
            container.following.refresh(userMidProvider = provider, forceRefresh = true)
        },
        refreshForUserWithMode = { mid, force ->
            container.following.refresh(currentUserMid = mid, forceRefresh = force)
        },
        restoreFollowingSnapshot = container.following::restoreSnapshot,
        clearFollowingPersistedCache = container.following::clearPersistedCache,
    )

    fun author(route: AppRoute.Author) = AuthorViewModel(
        mid = route.mid,
        initialName = route.initialName,
        initialAvatar = route.initialAvatar,
        loadProfile = { id, force -> container.authors.profile(id, forceRefresh = force) },
        loadVideos = { id, page, pageSize, fallback, force ->
            container.authors.videosPage(id, page, pageSize, fallback, forceRefresh = force)
        },
        loadDynamics = container.authors::dynamicsPage,
        followStates = container.authors.followStates,
        setFollowing = container.authors::setFollowing,
        isSelf = route.isSelf,
        loadCollections = { id, name, force ->
            container.authors.collections(id, creatorName = name, forceRefresh = force)
        },
        loadCollectionVideos = { id, collectionId, isSeries, name ->
            container.authors.collectionVideos(
                mid = id,
                collectionId = collectionId,
                isSeries = isSeries,
                page = 1,
                creatorName = name,
            )
        },
    )

    fun searchInput(savedState: SavedStateHandle) = SearchInputViewModel(
        searchHistoryFlow = container.library.searchHistory,
        recordSearchQuery = container.library::recordSearch,
        removeSearchQuery = container.library::removeSearch,
        clearSearchQueries = container.library::clearSearchHistory,
        savedState = savedState,
    )

    fun searchResults(savedState: SavedStateHandle) = SearchResultsViewModel(
        searchAll = container.searchRepository::searchAll,
        searchUsers = container.searchRepository::searchUsers,
        recordSearchQuery = container.library::recordSearch,
        savedState = savedState,
        followStates = container.authors.followStates,
        setCreatorFollowing = container.authors::setFollowing,
    )

    fun discover() = DiscoverViewModel(
        refreshAction = { force -> container.discover.refresh(force) },
        loadMoreAction = { container.discover.loadMore() },
        interestedAction = container.discover::markInterested,
        notInterestedAction = container.discover::markNotInterested,
        blockCreatorAction = container.discover::blockCreator,
        inAppRecommendFlow = container.settings.settings
            .map { it.enableInAppRecommend }
            .distinctUntilChanged(),
        refreshWithModeAction = { force, inApp ->
            val mode = if (inApp) com.smdaf.app.domain.DiscoverFeedMode.LOCAL_ENGINE else com.smdaf.app.domain.DiscoverFeedMode.BILIBILI_WEB
            container.discover.refresh(force, mode)
        },
        loadMoreWithModeAction = { inApp ->
            val mode = if (inApp) com.smdaf.app.domain.DiscoverFeedMode.LOCAL_ENGINE else com.smdaf.app.domain.DiscoverFeedMode.BILIBILI_WEB
            container.discover.loadMore(mode)
        },
        onModeChangedAction = { container.discover.clearSession() },
        sessionCleared = container.sessionCleared,
    )

    fun recommendLab() = RecommendLabViewModel(        configFlow = container.recommendPrefs.config,
        historyFlow = container.library.history,
        favoritesFlow = container.library.favorites,
        addSeedsAction = container.recommendPrefs::addSeedBvids,
        removeSeedAction = container.recommendPrefs::removeSeedBvid,
        clearSeedsAction = container.recommendPrefs::clearSeedBvids,
        toggleFavoriteCreatorAction = container.recommendPrefs::toggleFavoriteCreator,
        updateRatiosAction = container.recommendPrefs::updateRatios,
        setFilterShortsAction = container.recommendPrefs::setFilterShortsAndClips,
        toggleTopicRuleAction = container.recommendPrefs::toggleTopicRule,
        upsertTopicRuleAction = container.recommendPrefs::upsertTopicRule,
        runProfileTestAction = container.recommendations::runProfileTest,
    )

    val downloads = combine(container.playbackRuntime.downloads, container.library.history) { downloads, history ->
        val byId = history.associateBy { it.bvid }
        downloads.map { item ->
            val video = item.video
            val known = byId[video.bvid] ?: return@map item
            item.copy(video = video.copy(
                coverUrl = video.coverUrl.ifBlank { known.coverUrl },
                creatorName = video.creatorName.ifBlank { known.creatorName },
                durationText = video.durationText.ifBlank { known.durationText },
                creatorId = known.creatorId,
            ))
        }
    }.flowOn(Dispatchers.Default)

    fun video(bvid: String, visit: Long, downloadKey: String? = null) = VideoViewModel(
        bvid = bvid,
        downloadKey = downloadKey,
        loadDownloadedPlayback = downloadKey?.let { key ->
            { container.playbackRuntime.loadDownload(key)?.let { it.detail to it.source } }
        },
        loadVideoDetail = { id ->
            container.playbackResolver.resolveDetail(id).also { detail ->
                if (downloadKey == null) container.rememberSeason(visit, detail.ugcSeason)
                runCatching { container.videoMetadata.recordDetail(detail) }
            }
        },
        loadPlayback = { detail ->
            container.playbackResolver.resolve(detail.bvid, detail.cid)
        },
        loadFilteredComments = { detail -> container.discussions.loadFiltered(detail) },
        summarizeDiscussion = { detail -> container.discussions.summarize(detail) },
        followStates = container.authors.followStates,
        loadFollowState = container.authors::loadFollowState,
        setFollowing = container.authors::setFollowing,
        recordHistory = container.library::record,
        isFavoriteFlow = container.library.isFavorite(bvid),
        saveFavorite = { video, enabled ->
            container.library.setFavorite(video, enabled)
            if (enabled) runCatching { container.discover.observeExplicitSignal(video.bvid, video.creatorId, video.title, isPositive = true, weight = 1.6f) }
        },
        settingsFlow = container.settings.settings,
        saveSingleLoop = container.settings::setPlayerSingleLoop,
        saveListLoop = container.settings::setPlayerListLoop,
        saveAutoPlayOnOpen = container.settings::setAutoPlayOnOpen,
        saveMiniPlayerOnExit = container.settings::setMiniPlayerOnExit,
        saveKeepMiniPlayerOnNewVideo = container.settings::setKeepMiniPlayerOnNewVideo,
        saveAspectMode = container.settings::setPlayerAspectMode,
        saveBackgroundPlayback = container.settings::setBackgroundPlayback,
        savePlayerVolume = container.settings::setPlayerVolume,
        saveVolumeEqualizerEnabled = container.settings::setVolumeEqualizerEnabled,
        isLikedFlow = container.library.isLiked(bvid),
        saveLiked = { video, enabled ->
            container.library.setLiked(video, enabled)
            if (enabled) runCatching { container.discover.observeExplicitSignal(video.bvid, video.creatorId, video.title, isPositive = true, weight = 1.3f) }
        },
        favoriteCategoryFlow = container.library.favoriteCategoryOf(bvid),
        favoriteCategoriesFlow = container.library.favoriteCategories,
        saveFavoriteWithCategory = { video, enabled, category ->
            container.library.setFavorite(video, enabled, category)
            if (enabled) runCatching { container.discover.observeExplicitSignal(video.bvid, video.creatorId, video.title, isPositive = true, weight = 1.6f) }
        },
        assignFavoriteCategoryAction = container.library::assignFavoriteCategory,
        createCategoryAction = container.library::createCategory,
        refreshPlayback = { detail ->
            container.playbackResolver.resolve(detail.bvid, detail.cid, forceRefresh = true)
        },
        activePlaylistFlow = container.playbackQueue.activePlaylist,
        activeNativeCollectionFlow = container.playbackQueue.activeNativeCollection,
        startPlaylistAction = { playlist, startIndex ->
            container.playbackQueue.startPlaylist(playlist, startIndex = startIndex)
        },
        moveQueueItemAction = container.playbackQueue::moveItem,
        removeQueueItemAction = container.playbackQueue::removeItemAt,
        toggleReverseOrderAction = container.playbackQueue::toggleReverseOrder,
        updatePlaylistMetadata = container.playbackQueue::updateItemMetadata,
        loadRecommendations = { detail, force ->
            container.recommendations.recommendForVideo(
                bvid = detail.bvid,
                fallbackTitle = detail.title,
                fallbackDurationSeconds = detail.durationSeconds,
                fallbackCreatorMid = detail.creatorId,
                forceRefresh = force,
            )
        },
        loadRecommendationsProgressive = { detail, force, onPreliminary ->
            container.recommendations.recommendForVideo(
                bvid = detail.bvid,
                fallbackTitle = detail.title,
                fallbackDurationSeconds = detail.durationSeconds,
                fallbackCreatorMid = detail.creatorId,
                forceRefresh = force,
                onPreliminary = onPreliminary,
            )
        },
        loadPlaybackForCid = { detail, cid, forceRefresh ->
            val local = if (downloadKey != null) {
                container.playbackRuntime.loadDownload(downloadKey)?.takeIf { it.detail.cid == cid }?.source
            } else {
                null
            }
            local ?: container.playbackResolver.resolve(detail.bvid, cid, forceRefresh = forceRefresh)
        },
        initialCid = {
            val mediaKey = downloadKey?.takeIf { it.isNotBlank() } ?: bvid
            container.activePlayback.snapshot.value
                .takeIf { it.bvid == bvid && it.downloadKey == downloadKey && it.cid > 0L }
                ?.cid
                ?: container.activePlayback.currentCid.takeIf { container.activePlayback.ownsSource(mediaKey) }
                ?: 0L
        },
        loadCommentsPage = { d, mode, offset, page -> container.discussions.loadCommentsPage(d, mode, offset, page) },
        loadSubRepliesPage = { d, root, page -> container.discussions.loadSubRepliesPage(d, root, page) },
        likeCommentAction = container.discussions::likeComment,
        hateCommentAction = container.discussions::hateComment,
        postCommentAction = container.discussions::postComment,
        loadVideoRelation = { detail ->
            container.bilibiliApi.videoRelation(detail.bvid, detail.aid)
        },
        likeVideoRemote = { detail, like ->
            container.bilibiliApi.likeVideo(detail.bvid, detail.aid, like)
        },
        dislikeVideoRemote = { detail, dislike ->
            val aid = detail.aid.takeIf { it > 0L } ?: BilibiliIdCodec.bvidToAid(detail.bvid)
            container.bilibiliAppAuth.dislikeVideo(aid, dislike)
        },
        loadFavoriteFoldersRemote = { detail ->
            container.favoriteFolders.loadVideoFolders(detail.bvid, detail.aid)
        },
        dealFavoriteRemote = { detail, addIds, delIds ->
            container.favoriteFolders.dealFavoriteForVideo(
                aid = detail.aid,
                bvid = detail.bvid,
                addFolderIds = addIds,
                delFolderIds = delIds,
            )
        },
        unfavAllRemote = { detail ->
            container.favoriteFolders.unfavAllForVideo(aid = detail.aid, bvid = detail.bvid)
        },
        createFavoriteFolderRemote = { title ->
            container.favoriteFolders.createFavoriteFolder(title)
        },
        loadLocalRecommendFeedback = container.discover::localFeedbackOf,
        setLocalRecommendFeedback = { detail, feedback ->
            container.discover.setLocalFeedback(
                bvid = detail.bvid,
                title = detail.title,
                creatorId = detail.creatorId,
                isVertical = detail.resolvedIsVertical,
                feedback = feedback,
            )
        },
    )

    fun settings() = SettingsViewModel(
        readCachedAccount = container.bilibiliApi::cachedAccount,
        settings = container.settings,
        secrets = container.secrets,
        readAccount = container.bilibiliApi::nav,
        clearSession = container::clearBilibiliSession,
        deviceCodecReport = container.playbackRuntime.deviceCodecReport,
        frameInterpolationUnsupported = container.playbackRuntime.frameInterpolationUnsupported,
        rifeStorage = container.playbackRuntime.rifeStorage,
        readHasAppSession = container.bilibiliAppAuth::hasAppSession,
        onPreviewPlayerVolume = container.activePlayback::setPlayerVolume,
        onPreviewVolumeEqualizer = container.activePlayback::setVolumeEqualizerEnabled,
        readPlayerDiagnostics = container::readSanitizedPlayerDiagnostics,
        clearPlayerDiagnosticsLog = container.diagnosticsLog::clearDetailedLogs,
        exportDiagnosticsLog = { scope ->
            withContext(Dispatchers.IO) { container.exportDiagnosticsFile(scope) }
        },
        appVersionName = container.appVersionName,
        recommendPrefs = container.recommendPrefs,
    )

    fun library(savedState: SavedStateHandle) = LibraryViewModel(
        store = container.library,
        api = container.bilibiliApi,
        favoriteFolders = container.favoriteFolders,
        sessionCleared = container.sessionCleared,
        savedState = savedState,
    )

    fun favoriteFolder(route: AppRoute.FavoriteFolder) = FavoriteFolderViewModel(
        folderId = route.folderId,
        initialTitle = route.title,
        initialCreatorName = route.creatorName,
        isCollected = route.isCollected,
        isSeason = route.isSeason,
        favoriteFolders = container.favoriteFolders,
    )
}
