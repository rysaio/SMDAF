package com.smdaf.app.di

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Build
import android.util.Log
import android.webkit.CookieManager
import com.smdaf.app.core.diagnostics.AppDiagnosticsLog
import com.smdaf.app.core.diagnostics.sanitizeDiagnosticsText
import com.smdaf.app.core.security.BilibiliAppSessionStore
import com.smdaf.app.core.security.SecretVault
import com.smdaf.app.core.settings.SettingsStore
import com.smdaf.app.data.ai.AiCommentSummarizer
import com.smdaf.app.data.author.AuthorRepository
import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.data.bilibili.BilibiliAppAuth
import com.smdaf.app.data.bilibili.BilibiliAppSearchClient
import com.smdaf.app.data.bilibili.BilibiliCookieJar
import com.smdaf.app.data.bilibili.BilibiliNetworkDnsTracker
import com.smdaf.app.data.bilibili.BilibiliSearchRepository
import com.smdaf.app.data.bilibili.PlaybackResolver
import com.smdaf.app.data.bilibili.buildBilibiliDns
import com.smdaf.app.data.bilibili.buildNetworkDnsSignature
import com.smdaf.app.data.bilibili.clearBilibiliDnsCache
import com.smdaf.app.data.comments.CommentQualityFilter
import com.smdaf.app.data.comments.DiscussionService
import com.smdaf.app.data.feed.CreatorGroupStore
import com.smdaf.app.data.feed.FollowingRepository
import com.smdaf.app.data.feed.RoomCreatorGroupStore
import com.smdaf.app.data.feed.RoomFollowingSnapshotStore
import com.smdaf.app.data.library.FavoriteFoldersRepository
import com.smdaf.app.data.library.LibraryStore
import com.smdaf.app.data.local.LegacyLibraryMigrator
import com.smdaf.app.data.local.RoomLibraryLocalDataSource
import com.smdaf.app.data.local.SmdafDatabase
import com.smdaf.app.data.local.WatchTelemetryEntity
import com.smdaf.app.data.playlist.PlaybackQueueStore
import com.smdaf.app.data.recommend.DiscoverRepository
import com.smdaf.app.data.recommend.DiscoverSeenStore
import com.smdaf.app.data.recommend.LocalNeuralRanker
import com.smdaf.app.data.recommend.PreferenceProfileStore
import com.smdaf.app.data.recommend.RecommendationRepository
import com.smdaf.app.data.recommend.RoomDiscoverLedgerStore
import com.smdaf.app.data.recommend.RoomVideoMetadataStore
import com.smdaf.app.data.sponsorblock.SponsorBlockClient
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.domain.VideoSeasonInfo
import com.smdaf.app.feature.video.asPlaybackPlaylist
import com.smdaf.app.feature.video.continuePlaybackQueue
import com.smdaf.app.feature.video.shouldPlaySuccessor
import com.smdaf.app.feature.video.shouldPreserveLocalDownloadsQueue
import com.smdaf.app.feature.video.shouldReplaceVideoRouteOnQueueTransition
import com.smdaf.app.feature.video.player.ActivePlaybackHost
import com.smdaf.app.feature.video.player.ActivePlaybackSnapshot
import com.smdaf.app.feature.video.player.PlaybackRuntime
import com.smdaf.app.feature.video.player.ui.playerTime
import com.smdaf.app.feature.video.toLibraryVideo
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.navigation.isSettings
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient

class AppContainer(
    context: Context,
    private val isDebugBuild: Boolean = false,
    val appVersionName: String = "",
) {
    val diagnosticsLog = AppDiagnosticsLog(
        logDir = context.filesDir.resolve("diagnostics"),
        exportDir = context.cacheDir.resolve("shared_logs"),
    )
    val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
        isLenient = true
    }
    val database = SmdafDatabase.create(context)
    val playbackProgressDao = database.playbackProgressDao()
    val pageStateSnapshotDao = database.pageStateSnapshotDao()
    val watchTelemetryDao = database.watchTelemetryDao()
    val settings = SettingsStore(context)
    val library = LibraryStore(
        local = RoomLibraryLocalDataSource(database),
        legacyMigrator = LegacyLibraryMigrator(context, json),
    )
    val secrets = SecretVault(context)
    val appSessionStore = BilibiliAppSessionStore(context, json)
    internal data class PlaybackAdvance(
        val item: PlaylistItem,
        val autoPlay: Boolean,
        val expectedCurrentBvid: String? = null,
    )

    private val playbackAdvance = Channel<PlaybackAdvance>(Channel.UNLIMITED)
    internal val playbackAdvances = playbackAdvance.receiveAsFlow()
    internal var playbackRoute: AppRoute? = null
    private val visitPlaylists = mutableMapOf<Long, PlaybackPlaylist>()
    private val visitSeasons = mutableMapOf<Long, VideoSeasonInfo>()

    internal fun rememberSeason(visit: Long, season: VideoSeasonInfo?) {
        if (season == null) visitSeasons.remove(visit) else visitSeasons[visit] = season
    }

    internal fun rememberPlaylist(visit: AppRoute.Video, playlist: PlaybackPlaylist) {
        visitPlaylists[visit.visit] = playlist
    }

    internal fun updatePlaybackRoutes(routes: List<AppRoute>) {
        val previous = playbackRoute as? AppRoute.Video
        val base = playbackQueue.basePlaylist
        val previousKey = previous?.let { it.downloadKey?.takeIf { k -> k.isNotBlank() } ?: it.bvid }
        val matchesBaseItem = previous != null && base != null && (
            base.currentItem()?.itemKey == previousKey ||
                shouldPreserveLocalDownloadsQueue(base, base, previous.bvid, previous.downloadKey)
            )
        val previousStillInStack = previous != null && routes.any { it is AppRoute.Video && it.visit == previous.visit }
        if (previous != null && base != null && matchesBaseItem &&
            base.id != PlaybackQueueStore.SESSION_TRAIL_ID && previousStillInStack
        ) {
            rememberPlaylist(previous, base)
        }
        val visits = routes.filterIsInstance<AppRoute.Video>().mapTo(mutableSetOf()) { it.visit }
        visitPlaylists.keys.retainAll(visits)
        visitSeasons.keys.retainAll(visits)
        playbackRoute = routes.last()
    }

    @Volatile
    internal var isFullscreenPlayback: Boolean = false
    private val mutableSessionCleared = MutableSharedFlow<Unit>(
        replay = 1,
        extraBufferCapacity = 1,
    )
    val sessionCleared = mutableSessionCleared.asSharedFlow()

    private val cookieManager = CookieManager.getInstance().apply {
        setAcceptCookie(true)
    }
    internal val httpClient = OkHttpClient.Builder()
        .dispatcher(
            Dispatcher().apply {
                maxRequests = 48
                maxRequestsPerHost = 12
            },
        )
        .connectionPool(ConnectionPool(10, 2, TimeUnit.MINUTES))
        .cookieJar(BilibiliCookieJar(cookieManager))
        .dns(buildBilibiliDns())
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    private fun readWebBuvid3(): String =
        cookieManager.getCookie("https://www.bilibili.com")
            .orEmpty()
            .split(';')
            .firstOrNull { it.trim().startsWith("buvid3=") }
            ?.substringAfter("buvid3=")
            ?.trim()
            .orEmpty()

    private val accountPreferences = context.getSharedPreferences("account_display", Context.MODE_PRIVATE)
    val bilibiliApi = BilibiliApi(
        httpClient, json,
        readAccountHint = { accountPreferences.getString("profile", null) },
        writeAccountHint = { accountPreferences.edit().putString("profile", it).apply() },
    )
    val bilibiliAppAuth = BilibiliAppAuth(httpClient, json, appSessionStore)
    val appSearch = BilibiliAppSearchClient(
        client = httpClient,
        json = json,
        sessionStore = appSessionStore,
        buvidProvider = ::readWebBuvid3,
    )
    private val playbackScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val playbackRuntime = PlaybackRuntime(context) {
        playbackScope.launch { settings.setFrameInterpolationEnabled(false) }
    }
    val playbackResolver = PlaybackResolver(
        api = bilibiliApi,
        cdnOptimizer = playbackRuntime.cdnOptimizer,
        onPrepareCache = playbackRuntime.mediaCache::ensureReady,
        backgroundScope = playbackRuntime.backgroundScope,
    )
    val following = FollowingRepository(
        api = bilibiliApi,
        snapshotStore = RoomFollowingSnapshotStore(pageStateSnapshotDao, json),
    )
    val creatorGroups: CreatorGroupStore = RoomCreatorGroupStore(database)
    val authors = AuthorRepository(bilibiliApi)
    val favoriteFolders = FavoriteFoldersRepository(bilibiliApi)
    val searchRepository = BilibiliSearchRepository(
        appSearch = appSearch,
        webApi = bilibiliApi,
        onCreatorFollowHint = authors::seedFollowHint,
    )
    val playbackQueue = PlaybackQueueStore()
    val sponsorBlockClient = SponsorBlockClient(json = json)
    private var latestSettings: SmdafSettings = SmdafSettings()
    val activePlayback = ActivePlaybackHost(
        context, playbackRuntime, playbackProgressDao, playbackScope,
        loadMiniMedia = { bvid, refresh ->
            val detail = playbackResolver.resolveDetail(bvid, forceRefresh = refresh)
            val source = playbackResolver.resolve(detail.bvid, detail.cid, forceRefresh = refresh)
            if (!refresh) playbackScope.launch {
                runCatching { library.record(detail.toLibraryVideo(System.currentTimeMillis())) }
            }
            detail to source
        },
        onVideoEnded = ::onVideoEnded,
        onVideoStarted = ::beginPlayback,
        onPlaybackConfirmed = { snap ->
            playbackQueue.recordVideoPlayed(snap.toPlaylistItem())
            syncLoopMode()
            if (snap.downloadKey == null) {
                playbackScope.launch {
                    runCatching {
                        val detail = playbackResolver.resolveDetail(snap.bvid, forceRefresh = false)
                        library.record(detail.toLibraryVideo(System.currentTimeMillis()))
                        videoMetadata.recordDetail(detail)
                    }
                }
            }
        },
        onQueueItemTransition = ::onQueueItemTransition,
        shouldAutoPlayAutoTransition = ::shouldAutoPlayAutoTransition,
        prefetchMedia = { bvid ->
            val detail = playbackResolver.resolveDetail(bvid, forceRefresh = false)
            val source = playbackResolver.resolve(detail.bvid, detail.cid, forceRefresh = false)
            detail to source
        },
        loadPartMedia = { bvid, cid, refresh ->
            val detail = playbackResolver.resolveDetail(bvid, forceRefresh = refresh)
            val targetCid = cid.takeIf { it > 0L } ?: detail.cid
            val source = playbackResolver.resolve(detail.bvid, targetCid, forceRefresh = refresh)
            detail to source
        },
        loadChapters = bilibiliApi::videoChapters,
        loadSponsorSegments = sponsorBlockClient::fetchSegments,
        onWatchProgress = { bvid, creatorId, title, posMs, durMs, completed ->
            playbackScope.launch(Dispatchers.IO) {
                runCatching {
                    val prev = watchTelemetryDao.get(bvid)
                    watchTelemetryDao.upsert(
                        WatchTelemetryEntity(
                            bvid = bvid,
                            creatorId = creatorId.takeIf { it > 0L } ?: prev?.creatorId ?: 0L,
                            title = title.ifBlank { prev?.title.orEmpty() },
                            maxPositionMs = maxOf(posMs, prev?.maxPositionMs ?: 0L),
                            durationMs = durMs.takeIf { it > 0L } ?: prev?.durationMs ?: 0L,
                            completed = completed || (prev?.completed == true),
                            updatedAtEpochMillis = System.currentTimeMillis(),
                        ),
                    )
                    watchTelemetryDao.trimToLimit(400)
                    discover.observeWatchProgress(bvid, creatorId, title, posMs, durMs, completed)
                }
            }
        },
    )
    val recommendPrefs = PreferenceProfileStore(context, json)
    val discoverSeen = RoomDiscoverLedgerStore(
        dao = database.discoverLedgerDao(),
        legacyStore = DiscoverSeenStore(context, json),
    )
    val videoMetadata = RoomVideoMetadataStore(database.videoMetadataDao())
    private val localNeuralRanker = LocalNeuralRanker()
    private val recommendModelFile = java.io.File(context.filesDir, "smdaf_rec_model_v2.bin")
    val recommendations = RecommendationRepository(
        api = bilibiliApi,
        library = library,
        following = following,
        authors = authors,
        prefs = recommendPrefs,
        seenStore = discoverSeen,
        watchTelemetryDao = watchTelemetryDao,
        metadataStore = videoMetadata,
        neuralRanker = localNeuralRanker,
    )
    val discover = DiscoverRepository(
        api = bilibiliApi,
        authors = authors,
        library = library,
        following = following,
        prefs = recommendPrefs,
        seenStore = discoverSeen,
        searchRepository = searchRepository,
        appSearch = appSearch,
        creatorGroups = creatorGroups,
        watchTelemetryDao = watchTelemetryDao,
        metadataStore = videoMetadata,
        neuralRanker = localNeuralRanker,
        modelFile = recommendModelFile,
        modeProvider = {
            if (latestSettings.enableInAppRecommend) {
                com.smdaf.app.domain.DiscoverFeedMode.LOCAL_ENGINE
            } else {
                com.smdaf.app.domain.DiscoverFeedMode.BILIBILI_WEB
            }
        },
    )
    val commentFilter = CommentQualityFilter()
    val summarizer = AiCommentSummarizer(settings, secrets, httpClient.newBuilder().dns(Dns.SYSTEM).build(), json)
    val discussions = DiscussionService(bilibiliApi, commentFilter, summarizer)

    private val dnsInvalidationTracker = BilibiliNetworkDnsTracker()

    init {
        secrets.retainOnly(setOf(SecretVault.AI_API_KEY))
        registerDnsInvalidation(context)
        playbackScope.launch {
            recommendPrefs.config.drop(1).collect {
                discover.invalidatePreferenceContext()
            }
        }
        playbackScope.launch {
            var initialized = false
            settings.settings.collect { next ->
                val routeConfigChanged = initialized && (
                    latestSettings.preferOfficialUposCdn != next.preferOfficialUposCdn ||
                        latestSettings.enableWebPlayinfoFallback != next.enableWebPlayinfoFallback
                    )
                latestSettings = next
                initialized = true
                diagnosticsLog.configureDetailedLogging(
                    enabled = next.detailedLoggingEnabled,
                    forwardToLogcat = if (isDebugBuild) { tag, msg -> Log.d(tag, msg) } else null,
                )
                playbackRuntime.cdnOptimizer.preferOfficialUposMirrors = next.preferOfficialUposCdn
                playbackResolver.enableWebPlayinfoFallback = next.enableWebPlayinfoFallback
                activePlayback.setBackgroundPlayback(next.backgroundPlayback)
                activePlayback.setBackgroundKeepVideoStream(next.backgroundKeepVideoStream)
                syncLoopMode()
                activePlayback.setPlayerVolume(next.playerVolume)
                activePlayback.setVolumeEqualizerEnabled(next.volumeEqualizerEnabled)
                activePlayback.setDefaultPlaybackSpeed(next.playerPlaybackSpeed)
                activePlayback.setDefaultAspectMode(next.playerAspectMode)
                activePlayback.setVideoCodecPreference(next.videoCodecPreference)
                activePlayback.setPlayerEngine(next.playerEngine)
                activePlayback.setFrameInterpolationEnabled(next.frameInterpolationEnabled)
                playbackRuntime.configureRife(next.rifeEnabled, next.rifeModel)
                activePlayback.setSponsorBlockConfig(next.sponsorBlockEnabled, next.sponsorBlockSkipMode)
                if (routeConfigChanged) {
                    playbackResolver.clearCache()
                    activePlayback.reloadForRouteSettingsChange()
                }
            }
        }
        playbackScope.launch {
            playbackQueue.activePlaylist.collect { playlist ->
                syncLoopMode()
                activePlayback.syncPlaybackQueue(playlist?.orderedItems().orEmpty())
            }
        }
    }

    private fun registerDnsInvalidation(context: Context) {
        fun resetNetwork() {
            clearBilibiliDnsCache()
            playbackRuntime.cdnOptimizer.onNetworkChanged()
        }
        runCatching {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (dnsInvalidationTracker.onAvailable(network.toString())) resetNetwork()
                }

                override fun onLost(network: Network) {
                    if (dnsInvalidationTracker.onLost(network.toString())) resetNetwork()
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    val signature = buildNetworkDnsSignature(
                        linkProperties.dnsServers.mapNotNull { it.hostAddress },
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && linkProperties.isPrivateDnsActive,
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) linkProperties.privateDnsServerName else null,
                    )
                    if (dnsInvalidationTracker.onLinkPropertiesChanged(network.toString(), signature)) {
                        resetNetwork()
                    }
                }
            })
        }
    }

    /**
     * 清理当前 B 站登录会话、网络/推荐内存缓存及账号级关注流持久化快照；
     * 保留本机 Room 片库（历史/收藏/点赞/搜索）、应用设置以及播放进度数据。
     */
    fun clearBilibiliSession() {
        cookieManager.removeAllCookies(null)
        cookieManager.flush()
        bilibiliAppAuth.clearAppSession()
        bilibiliApi.clearSessionHints()
        favoriteFolders.clear()
        playbackResolver.clearCache()
        following.clear()
        playbackScope.launch { following.clearPersistedCache() }
        authors.clear()
        favoriteFolders.clear()
        visitPlaylists.clear()
        visitSeasons.clear()
        playbackQueue.clear()
        activePlayback.stopAndClear()
        recommendations.clearSession()
        discover.clearSession()
        searchRepository.clearCache()
        mutableSessionCleared.tryEmit(Unit)
    }

    fun readSanitizedPlayerDiagnostics(): com.smdaf.app.domain.PlayerDiagnosticsReport {
        val raw = activePlayback.playerDiagnosticsReport()
        return raw.copy(
            lastError = raw.lastError?.let(::sanitizeDiagnosticsText),
            recentEvents = raw.recentEvents.map(::sanitizeDiagnosticsText),
        )
    }

    fun exportDiagnosticsFile(scope: com.smdaf.app.domain.LogExportScope): java.io.File {
        val report = readSanitizedPlayerDiagnostics()
        val settingsSnapshot = latestSettings
        val codecReport = playbackRuntime.deviceCodecReport
        val configSummary = buildString {
            appendLine("播放内核: ${settingsSnapshot.playerEngine.shortLabel}")
            appendLine("优先编码: ${settingsSnapshot.videoCodecPreference.shortLabel}")
            appendLine("设备硬解: AV1=${codecReport.av1.statusBadge}, HEVC=${codecReport.hevc.statusBadge}, AVC=${codecReport.avc.statusBadge}")
            appendLine("官方 CDN: ${settingsSnapshot.preferOfficialUposCdn}, 网页补取: ${settingsSnapshot.enableWebPlayinfoFallback}")
            appendLine("补帧: MEMC=${settingsSnapshot.frameInterpolationEnabled}, RIFE=${settingsSnapshot.rifeEnabled}(${settingsSnapshot.rifeModel.label})")
            appendLine("小窗模式: ${settingsSnapshot.miniPlayerMode.label}, 后台播放: ${settingsSnapshot.backgroundPlayback}(维持视频流=${settingsSnapshot.backgroundKeepVideoStream})")
        }
        val playbackSummary = buildString {
            appendLine("内核: ${report.engineLabel} · 状态: ${report.playbackState}")
            if (report.resolution.isNotBlank()) appendLine("分辨率: ${report.resolution}")
            if (report.positionLabel.isNotBlank()) appendLine("进度: ${report.positionLabel}")
            if (report.surfaceAndMode.isNotBlank()) appendLine("运行模式: ${report.surfaceAndMode}")
            if (report.queueAndCacheSummary.isNotBlank()) appendLine("队列与缓存: ${report.queueAndCacheSummary}")
            if (!report.lastError.isNullOrBlank()) appendLine("最近错误: ${report.lastError}")
        }
        return diagnosticsLog.exportLogFile(
            scope = scope,
            appVersion = appVersionName.ifBlank { "unknown" },
            playbackDiagnostics = playbackSummary,
            extraConfigSummary = configSummary,
        )
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun finishLogin() {
        mutableSessionCleared.resetReplayCache()
        cookieManager.flush()
        bilibiliApi.clearSessionHints()
        favoriteFolders.clear()
        playbackResolver.clearCache()
        activePlayback.clearResolvedCache()
        searchRepository.clearCache()
        discover.clearSession()
    }

    private fun ActivePlaybackSnapshot.toPlaylistItem() = PlaylistItem(
        bvid = bvid,
        title = title,
        creatorName = creatorName,
        creatorId = creatorId,
        coverUrl = coverUrl,
        durationText = if (durationMs > 0L) playerTime(durationMs) else "",
        publishedAtEpochSeconds = publishedAtEpochSeconds,
        downloadKey = downloadKey,
    )

    private fun beginPlayback(snap: ActivePlaybackSnapshot) {
        val activePlaylist = playbackQueue.activePlaylist.value
        val basePlaylist = playbackQueue.basePlaylist
        if (shouldPreserveLocalDownloadsQueue(activePlaylist, basePlaylist, snap.bvid, snap.downloadKey)) {
            return
        }
        val isLocalQueue = activePlaylist?.sourceType == PlaylistSourceType.LOCAL_DOWNLOADS ||
            basePlaylist?.sourceType == PlaylistSourceType.LOCAL_DOWNLOADS
        val item = snap.toPlaylistItem()
        val activeKey = item.itemKey
        val visit = (playbackRoute as? AppRoute.Video)?.takeIf {
            it.bvid == snap.bvid && it.downloadKey == snap.downloadKey
        }
        val saved = visit?.let { visitPlaylists.remove(it.visit) }
        val isLocalDownloadSession = snap.downloadKey != null ||
            visit?.downloadKey != null ||
            isLocalQueue
        val collection = saved ?: if (!isLocalDownloadSession && visit != null && latestSettings.autoPlayCollection &&
            (basePlaylist == null || activePlaylist?.currentItem()?.itemKey != activeKey)
        ) {
            visitSeasons[visit.visit]?.asPlaybackPlaylist(snap.creatorName, snap.bvid)
        } else null
        playbackQueue.beginPlayback(item, collection)
    }

    private fun syncLoopMode() {
        val base = playbackQueue.basePlaylist
        activePlayback.setLoopMode(
            singleLoop = latestSettings.playerSingleLoop,
            listLoop = latestSettings.playerListLoop && !playbackQueue.hasPlayNext && base?.canWrapAround == true,
        )
    }

    private fun shouldAutoPlayAutoTransition(@Suppress("UNUSED_PARAMETER") nextBvid: String): Boolean {
        if (activePlayback.isInBackground) return latestSettings.backgroundPlayback
        if (isFullscreenPlayback) return true
        val route = playbackRoute
        if (route == AppRoute.Login) return false
        if (route?.isSettings == true) return true
        if (route !is AppRoute.Video) {
            return if (route == null) latestSettings.backgroundPlayback else latestSettings.miniPlayerOnExit
        }
        return playbackQueue.shouldPlaySuccessor(latestSettings)
    }

    private fun onQueueItemTransition(
        @Suppress("UNUSED_PARAMETER") previousKey: String,
        nextKey: String,
        autoPlay: Boolean,
    ) {
        val jumped = playbackQueue.jumpTo(nextKey)
        val snap = activePlayback.snapshot.value
        val item = jumped ?: PlaylistItem(
            bvid = snap.bvid.ifBlank { nextKey.substringBefore(':') },
            title = snap.title,
            creatorName = snap.creatorName,
            creatorId = snap.creatorId,
            coverUrl = snap.coverUrl,
            publishedAtEpochSeconds = snap.publishedAtEpochSeconds,
            downloadKey = snap.downloadKey,
        )
        if (shouldReplaceVideoRouteOnQueueTransition(
                currentRoute = playbackRoute,
                pinnedMiniBvid = activePlayback.pinnedMiniBvid.value,
                nextBvid = item.bvid,
                inFullscreen = isFullscreenPlayback,
                nextDownloadKey = item.downloadKey,
            )
        ) {
            playbackAdvance.trySend(PlaybackAdvance(item = item, autoPlay = autoPlay, expectedCurrentBvid = null))
        }
    }

    private fun onVideoEnded(mediaKey: String) {
        playbackScope.launch {
            val preferences = settings.settings.first()
            if (!activePlayback.isAtEnd(mediaKey)) return@launch
            continuePlaybackQueue(
                endedBvid = mediaKey,
                settings = preferences,
                queue = playbackQueue,
                route = playbackRoute,
                openDetailItem = { item, autoPlay ->
                    playbackAdvance.trySend(PlaybackAdvance(item = item, autoPlay = autoPlay, expectedCurrentBvid = mediaKey))
                },
                openMiniItem = if (playbackRoute?.isSettings == true && activePlayback.pinnedMiniBvid.value == null) {
                    activePlayback::switchToQueueItem
                } else {
                    activePlayback::openMiniItem
                },
                inBackground = activePlayback.isInBackground,
                replayCurrent = { activePlayback.replayCurrent(mediaKey) },
                inFullscreen = isFullscreenPlayback,
                openFullscreenItem = { item, autoPlay ->
                    activePlayback.switchToQueueItem(item, autoPlay = autoPlay)
                },
            )
        }
    }
}

