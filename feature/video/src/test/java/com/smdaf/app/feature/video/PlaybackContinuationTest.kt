package com.smdaf.app.feature.video

import com.smdaf.app.data.playlist.PlaybackQueueStore
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.domain.VideoSeasonInfo
import com.smdaf.app.navigation.AppNavigator
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.navigation.SettingsCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PlaybackContinuationTest {
    private val nav = AppNavigator()
    private val queue = PlaybackQueueStore()
    private val settings = SmdafSettings(miniPlayerOnExit = true, autoPlayOnOpen = true)
    private val items = listOf("A", "B", "C").map { PlaylistItem(it, it, "", 0L, "") }

    init {
        queue.startPlaylist(
            PlaybackPlaylist("queue", "", sourceType = PlaylistSourceType.AUTHOR_SERIES, items = items, reverseOrder = false),
        )
    }

    @Test
    fun `outgoing frame belongs to the popped visit even on immediate reopen`() {
        nav.openVideo("A")
        val first = nav.current as AppRoute.Video
        val exit = checkNotNull(popWithVideoFrame(nav, false, { true }) {
            assertEquals(first, nav.current)
            "last frame"
        })
        assertEquals(AppRoute.Following, nav.current)
        assertEquals(listOf(AppRoute.Following, first), exit.displayStack(nav.routes.value))
        assertEquals("last frame", exit.frame)
        nav.openVideo("A")
        val second = nav.current as AppRoute.Video
        assertTrue(first.visit != second.visit)
        assertEquals(nav.routes.value, exit.displayStack(nav.routes.value))
        val dock = checkNotNull(popWithVideoFrame<String>(nav, true, { true }) { error("The player remains live") })
        assertNull(dock.frame)
        assertEquals(VideoCloseTarget(true, true), dock.target)
        assertEquals(second, dock.route)
        assertEquals(AppRoute.Following, nav.current)
    }

    @Test
    fun `consecutive back actions keep deepest mini player until dismissed then allow current video mini`() {
        nav.push(AppRoute.Search)
        nav.openVideo("A")
        nav.openVideo("B")
        nav.openVideo("C")
        var pinnedMini: String? = null
        val stopped = mutableListOf<String>()

        // 退出最深层 C 回到 B：开启持久小窗时创建唯一内层 MiniPlayer = C
        val exitC = checkNotNull(
            popWithVideoFrame(
                navigator = nav,
                miniEnabled = true,
                canShowMini = { it == "C" || it == "B" },
                pinnedMiniBvid = pinnedMini,
                keepMiniOnVideoParent = true,
                onPinMini = { pinnedMini = it },
                freezeAndStop = { stopped += it; it },
            ),
        )
        assertEquals("B", nav.currentVideoBvid())
        assertEquals(VideoCloseTarget(toMiniPlayer = true, aboveBottomBar = false), exitC.target)
        assertNull(exitC.frame)
        assertEquals("C", pinnedMini)
        assertTrue(stopped.isEmpty())

        // 保持 C 的 MiniPlayer 不关，继续退出 B 回到 A：不创建第二个 MiniPlayer，也不停掉 C
        val exitBWithC = checkNotNull(
            popWithVideoFrame(
                navigator = nav,
                miniEnabled = true,
                canShowMini = { true },
                pinnedMiniBvid = pinnedMini,
                keepMiniOnVideoParent = true,
                onPinMini = { pinnedMini = it },
                freezeAndStop = { stopped += it; it },
            ),
        )
        assertEquals("A", nav.currentVideoBvid())
        assertEquals(VideoCloseTarget(toMiniPlayer = false, aboveBottomBar = false), exitBWithC.target)
        assertNull(exitBWithC.frame)
        assertEquals("C", pinnedMini)
        assertTrue(stopped.isEmpty())

        // 在 A 层关闭内层 MiniPlayer C 后，再退出正在播放的 A 回到最外层 Search：A 成为新的唯一 MiniPlayer
        pinnedMini = null
        val exitA = checkNotNull(
            popWithVideoFrame(
                navigator = nav,
                miniEnabled = true,
                canShowMini = { it == "A" },
                pinnedMiniBvid = pinnedMini,
                keepMiniOnVideoParent = true,
                onPinMini = { pinnedMini = it },
                freezeAndStop = { stopped += it; it },
            ),
        )
        assertEquals(AppRoute.Search, nav.current)
        assertEquals(VideoCloseTarget(toMiniPlayer = true, aboveBottomBar = false), exitA.target)
        assertEquals("A", pinnedMini)
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun `disabling keepMiniOnVideoParent stops child video on back to parent video while keeping outermost mini`() {
        nav.push(AppRoute.Search)
        nav.openVideo("A")
        nav.openVideo("B")
        var pinnedMini: String? = null
        val stopped = mutableListOf<String>()

        // 子视频 B 返回上级视频 A 且未开启“进入新视频时保持小窗”：不启用 B 的 MiniPlayer，直接定格停止 B
        val exitB = checkNotNull(
            popWithVideoFrame(
                navigator = nav,
                miniEnabled = true,
                canShowMini = { true },
                pinnedMiniBvid = pinnedMini,
                keepMiniOnVideoParent = false,
                onPinMini = { pinnedMini = it },
                freezeAndStop = { stopped += it; "frame-$it" },
            ),
        )
        assertEquals("A", nav.currentVideoBvid())
        assertEquals(VideoCloseTarget(toMiniPlayer = false, aboveBottomBar = false), exitB.target)
        assertEquals("frame-B", exitB.frame)
        assertNull(pinnedMini)
        assertEquals(listOf("B"), stopped)

        // 最外层视频 A 返回到非视频页 Search：依然正常启用 A 的 MiniPlayer
        val exitA = checkNotNull(
            popWithVideoFrame(
                navigator = nav,
                miniEnabled = true,
                canShowMini = { it == "A" },
                pinnedMiniBvid = pinnedMini,
                keepMiniOnVideoParent = false,
                onPinMini = { pinnedMini = it },
                freezeAndStop = { stopped += it; "frame-$it" },
            ),
        )
        assertEquals(AppRoute.Search, nav.current)
        assertEquals(VideoCloseTarget(toMiniPlayer = true, aboveBottomBar = false), exitA.target)
        assertNull(exitA.frame)
        assertEquals("A", pinnedMini)
        assertEquals(listOf("B"), stopped)
    }

    @Test
    fun `mini advances in place across episodes and wraps around when list loop is enabled`() {
        nav.push(AppRoute.AllSubscriptions)
        nav.selectRoot(AppRoute.Library)
        val before = nav.routes.value
        val calls = mutableListOf<Pair<String, Boolean>>()
        val unexpectedDetail: (PlaylistItem, Boolean) -> Unit = { _, _ -> fail() }
        val onMini: (PlaylistItem, Boolean) -> Unit = { item, play -> calls += item.bvid to play }
        // 原生合集/系列播完切集时即使关闭 autoPlayOnOpen 也会直接播放下一集
        continuePlaybackQueue("A", settings.copy(autoPlayOnOpen = false), queue, nav.current, unexpectedDetail, onMini)
        continuePlaybackQueue("A", settings, queue, nav.current, unexpectedDetail, onMini)
        continuePlaybackQueue("B", settings, queue, nav.current, unexpectedDetail, onMini)
        // 未开启列表循环时末集 C 结束不再回绕
        continuePlaybackQueue("C", settings.copy(playerListLoop = false), queue, nav.current, unexpectedDetail, onMini)
        assertEquals(listOf("B" to true, "C" to true), calls)
        assertEquals("C", queue.activePlaylist.value?.currentItem()?.bvid)
        // 开启列表循环后末集 C 结束回绕到首集 A 并直接起播
        continuePlaybackQueue(
            "C",
            settings.copy(autoPlayOnOpen = false, playerListLoop = true),
            queue,
            nav.current,
            unexpectedDetail,
            onMini,
        )
        assertEquals(listOf("B" to true, "C" to true, "A" to true), calls)
        assertEquals("A", queue.activePlaylist.value?.currentItem()?.bvid)
        assertEquals(before, nav.routes.value)
    }

    @Test
    fun `detail advances only its own video respects non-native autoplay and continues across settings pages`() {
        nav.push(AppRoute.Search)
        nav.openVideo("other")
        val onDetail: (PlaylistItem, Boolean) -> Unit = { item, play ->
            nav.replaceTopVideo(item.bvid, item.coverUrl, autoPlay = play)
        }
        val unexpectedMini: (PlaylistItem, Boolean) -> Unit = { _, _ -> fail() }
        continuePlaybackQueue("A", settings, queue, nav.current, onDetail, unexpectedMini)
        assertEquals("A", queue.activePlaylist.value?.currentItem()?.bvid)
        nav.replaceTopVideo("A")

        // 非原生合集的「本次播放列表」在未开启列表循环时遵循 autoPlayOnOpen
        val sessionQueue = PlaybackQueueStore().apply {
            startPlaylist(
                PlaybackPlaylist("trail", "本次播放列表", sourceType = PlaylistSourceType.SESSION_TRAIL, items = items, reverseOrder = false),
            )
        }
        continuePlaybackQueue(
            "A",
            settings.copy(autoPlayOnOpen = false, playerListLoop = false),
            sessionQueue,
            nav.current,
            onDetail,
            unexpectedMini,
        )
        val next = nav.current as AppRoute.Video
        assertEquals("B", next.bvid)
        assertEquals(false, next.autoPlay)

        // 停留在登录页时不触发自动续播
        continuePlaybackQueue(
            "B",
            settings.copy(playerListLoop = true),
            sessionQueue,
            AppRoute.Login,
            onDetail,
            unexpectedMini,
        )
        assertEquals("B", sessionQueue.activePlaylist.value?.currentItem()?.bvid)

        // 停留在设置页时允许后台无缝切集继续播放（即便未开启小窗），但仍不允许视频向设置页收缩为小窗
        val settingsCalls = mutableListOf<Pair<String, Boolean>>()
        continuePlaybackQueue(
            "B",
            settings.copy(miniPlayerOnExit = false, autoPlayOnOpen = false, playerListLoop = false),
            sessionQueue,
            AppRoute.SettingsPage(SettingsCategory.PLAYBACK),
            onDetail,
            { item, play -> settingsCalls += item.bvid to play },
        )
        assertEquals(listOf("C" to true), settingsCalls)
        assertEquals("C", sessionQueue.activePlaylist.value?.currentItem()?.bvid)
        assertFalse(
            videoCloseTarget(
                parent = AppRoute.SettingsPage(SettingsCategory.PLAYBACK),
                hasMini = true,
            ).toMiniPlayer,
        )

        assertTrue(nav.back())
        assertEquals(AppRoute.Search, nav.current)
    }

    @Test
    fun `native collection or series manual switch auto-plays iff previous video was playing else follows autoPlayOnOpen`() {
        // B 站原生合集：上一个正在播放 -> 无论直接播开关如何均即播
        assertTrue(
            shouldAutoPlayOnPlaylistSwitch(
                sourceType = PlaylistSourceType.AUTHOR_COLLECTION,
                wasPreviousPlaying = true,
                autoPlayOnOpen = false,
            ),
        )
        // B 站原生系列：上一个正在播放 -> 无论直接播开关如何均即播
        assertTrue(
            shouldAutoPlayOnPlaylistSwitch(
                sourceType = PlaylistSourceType.AUTHOR_SERIES,
                wasPreviousPlaying = true,
                autoPlayOnOpen = false,
            ),
        )
        // B 站原生合集/系列：上一个未在播放 -> 遵循「进入视频直接播放」设置
        assertFalse(
            shouldAutoPlayOnPlaylistSwitch(
                sourceType = PlaylistSourceType.AUTHOR_COLLECTION,
                wasPreviousPlaying = false,
                autoPlayOnOpen = false,
            ),
        )
        assertTrue(
            shouldAutoPlayOnPlaylistSwitch(
                sourceType = PlaylistSourceType.AUTHOR_SERIES,
                wasPreviousPlaying = false,
                autoPlayOnOpen = true,
            ),
        )
        // 非原生合集/系列（如本次播放列表、UP主顺序播放、推荐合集）：始终遵循「进入视频直接播放」设置
        assertFalse(
            shouldAutoPlayOnPlaylistSwitch(
                sourceType = PlaylistSourceType.SESSION_TRAIL,
                wasPreviousPlaying = true,
                autoPlayOnOpen = false,
            ),
        )
        assertFalse(
            shouldAutoPlayOnPlaylistSwitch(
                sourceType = PlaylistSourceType.AUTHOR_UPLOADS,
                wasPreviousPlaying = true,
                autoPlayOnOpen = false,
            ),
        )
        assertFalse(
            shouldAutoPlayOnPlaylistSwitch(
                sourceType = PlaylistSourceType.RECOMMENDED_MIX,
                wasPreviousPlaying = true,
                autoPlayOnOpen = false,
            ),
        )
        assertTrue(
            shouldAutoPlayOnPlaylistSwitch(
                sourceType = PlaylistSourceType.SESSION_TRAIL,
                wasPreviousPlaying = true,
                autoPlayOnOpen = true,
            ),
        )
    }

    @Test
    fun `ordinary playback follows the displayed season from the selected episode only`() {
        val season = VideoSeasonInfo(1L, 1L, "合集", episodes = items)
        assertNull(season.asPlaybackPlaylist("UP", "missing"))
        val collection = requireNotNull(season.asPlaybackPlaylist("UP", "B"))
        assertEquals("B", collection.currentItem()?.bvid)
        val store = PlaybackQueueStore()
        store.beginPlayback(items[1], collection)
        assertEquals("A", store.advanceNext()?.bvid)
        assertNull(store.advanceNext())
    }

    @Test
    fun `manual next plays when opening autoplay is off and standalone ends after it`() {
        val store = PlaybackQueueStore()
        store.beginPlayback(items[0])
        store.enqueueNext(items[2])
        store.beginPlayback(items[1])
        val opened = mutableListOf<Pair<String, Boolean>>()
        fun finish(id: String) = continuePlaybackQueue(
            id, settings.copy(autoPlayOnOpen = false), store, AppRoute.Video(id),
            { item, play -> opened += item.bvid to play }, { _, _ -> fail() },
        )
        finish("B")
        store.recordVideoPlayed(items[2])
        finish("C")
        assertEquals(listOf("C" to true), opened)
    }

    @Test
    fun `detail meta line omits like count and middot separators`() {
        val meta = buildDetailMetaLine(
            creatorName = "UP主",
            viewCount = 12_000L,
            publishedAtEpochSeconds = 1_700_000_000L,
        )
        assertFalse(meta.contains("·"))
        assertFalse(meta.contains("赞过"))
        assertTrue(meta.startsWith("@UP主  1.2万次观看  "))
        assertEquals("@UP主  500次观看", buildDetailMetaLine("UP主", 500L, 0L))
        assertEquals("@UP主", buildDetailMetaLine("UP主", 0L, 0L))
    }

    @Test
    fun `background playback advances playlist directly via player host and syncs video route across episodes`() {
        val bgNav = AppNavigator()
        bgNav.openVideo("A")
        val bgQueue = PlaybackQueueStore().apply {
            startPlaylist(
                PlaybackPlaylist(
                    id = "trail",
                    title = "本次播放列表",
                    sourceType = PlaylistSourceType.SESSION_TRAIL,
                    items = items,
                    reverseOrder = false,
                ),
            )
        }
        val bgSettings = SmdafSettings(
            backgroundPlayback = true,
            autoPlayOnOpen = false,
            miniPlayerOnExit = false,
            playerListLoop = false,
        )
        val detailCalls = mutableListOf<Pair<String, Boolean>>()
        val miniCalls = mutableListOf<Pair<String, Boolean>>()
        val onDetail: (PlaylistItem, Boolean) -> Unit = { item, play ->
            detailCalls += item.bvid to play
            bgNav.replaceTopVideo(item.bvid, item.coverUrl, autoPlay = play)
        }
        val onMini: (PlaylistItem, Boolean) -> Unit = { item, play ->
            miniCalls += item.bvid to play
        }

        // 关闭后台播放开关时在后台不自动切集
        continuePlaybackQueue(
            endedBvid = "A",
            settings = bgSettings.copy(backgroundPlayback = false),
            queue = bgQueue,
            route = bgNav.current,
            openDetailItem = onDetail,
            openMiniItem = onMini,
            inBackground = true,
        )
        assertTrue(miniCalls.isEmpty())
        assertTrue(detailCalls.isEmpty())

        // 开启后台播放后，即使停留在视频页且关闭了 autoPlayOnOpen，也在后台直接由播放器宿主加载并续播 B -> C，同时同步路由
        continuePlaybackQueue(
            endedBvid = "A",
            settings = bgSettings,
            queue = bgQueue,
            route = bgNav.current,
            openDetailItem = onDetail,
            openMiniItem = onMini,
            inBackground = true,
        )
        continuePlaybackQueue(
            endedBvid = "B",
            settings = bgSettings,
            queue = bgQueue,
            route = bgNav.current,
            openDetailItem = onDetail,
            openMiniItem = onMini,
            inBackground = true,
        )
        assertEquals(listOf("B" to true, "C" to true), miniCalls)
        assertEquals(listOf("B" to true, "C" to true), detailCalls)
        assertEquals("C", bgNav.currentVideoBvid())
        assertEquals("C", bgQueue.activePlaylist.value?.currentItem()?.bvid)

        // 开启列表循环时，后台末集 C 播完自动回绕首集 A 并继续播放
        continuePlaybackQueue(
            endedBvid = "C",
            settings = bgSettings.copy(playerListLoop = true),
            queue = bgQueue,
            route = bgNav.current,
            openDetailItem = onDetail,
            openMiniItem = onMini,
            inBackground = true,
        )
        assertEquals(listOf("B" to true, "C" to true, "A" to true), miniCalls)
        assertEquals("A", bgNav.currentVideoBvid())
    }

    @Test
    fun `list loop on single-item queue loops current video via queue wrap-around in foreground and background`() {
        val singleQueue = PlaybackQueueStore().apply {
            startPlaylist(
                PlaybackPlaylist("single", "单集合集", sourceType = PlaylistSourceType.AUTHOR_COLLECTION, items = items.take(1)),
            )
            recordVideoPlayed(items.first())
        }
        val singleNav = AppNavigator().apply { openVideo("A") }
        var replayCount = 0
        val unexpectedDetail: (PlaylistItem, Boolean) -> Unit = { _, _ -> fail("Single-item queue loop should replay in place") }
        val unexpectedMini: (PlaylistItem, Boolean) -> Unit = { _, _ -> fail("Single-item queue loop should replay in place") }

        // 关闭列表循环时单视频队列结束不重播
        continuePlaybackQueue(
            endedBvid = "A",
            settings = SmdafSettings(playerListLoop = false),
            queue = singleQueue,
            route = singleNav.current,
            openDetailItem = unexpectedDetail,
            openMiniItem = unexpectedMini,
            replayCurrent = { replayCount += 1 },
        )
        assertEquals(0, replayCount)

        // 开启列表循环时：前台视频页单视频队列以队列循环呈现单集循环效果
        continuePlaybackQueue(
            endedBvid = "A",
            settings = SmdafSettings(playerListLoop = true),
            queue = singleQueue,
            route = singleNav.current,
            openDetailItem = unexpectedDetail,
            openMiniItem = unexpectedMini,
            replayCurrent = { replayCount += 1 },
        )
        assertEquals(1, replayCount)
        assertEquals("A", singleQueue.activePlaylist.value?.currentItem()?.bvid)

        // 后台播放开启列表循环时：单视频队列同样原地循环重播
        continuePlaybackQueue(
            endedBvid = "A",
            settings = SmdafSettings(playerListLoop = true, backgroundPlayback = true),
            queue = singleQueue,
            route = singleNav.current,
            openDetailItem = unexpectedDetail,
            openMiniItem = unexpectedMini,
            inBackground = true,
            replayCurrent = { replayCount += 1 },
        )
        assertEquals(2, replayCount)
    }

    @Test
    fun `list loop does not replay a standalone video`() {
        val standalone = PlaybackQueueStore().apply {
            beginPlayback(items.first())
            recordVideoPlayed(items.first())
        }
        assertEquals("A", standalone.activePlaylist.value?.currentItem()?.bvid)
        continuePlaybackQueue(
            endedBvid = "A",
            settings = settings.copy(playerListLoop = true),
            queue = standalone,
            route = AppRoute.Video("A"),
            openDetailItem = { _, _ -> fail() },
            openMiniItem = { _, _ -> fail() },
            replayCurrent = { fail("List loop requires a playback list") },
        )
    }

    @Test
    fun `system play-next queue interface advances queue across foreground detail, mini player, and background`() {
        val q = PlaybackQueueStore().apply {
            startPlaylist(
                PlaybackPlaylist("trail", "播放队列", sourceType = PlaylistSourceType.SESSION_TRAIL, items = items, reverseOrder = false),
            )
        }
        val singleOnly = PlaybackPlaylist("single", "播放队列", sourceType = PlaylistSourceType.SESSION_TRAIL, items = listOf(items.first()), reverseOrder = false)
        assertFalse(canSkipToNextInPlaybackQueue("A", null, wrapAround = false))
        assertFalse(canSkipToNextInPlaybackQueue("A", singleOnly, wrapAround = false))
        assertFalse(canSkipToNextInPlaybackQueue("A", singleOnly, wrapAround = true))
        assertTrue(canSkipToNextInPlaybackQueue("A", q.activePlaylist.value, wrapAround = false))
        assertFalse(canSkipToNextInPlaybackQueue("C", q.activePlaylist.value?.jumpTo("C"), wrapAround = false))
        assertTrue(canSkipToNextInPlaybackQueue("C", q.activePlaylist.value?.jumpTo("C"), wrapAround = true))

        val n = AppNavigator().apply { openVideo("A") }
        val detailCalls = mutableListOf<Pair<String, Boolean>>()
        val miniCalls = mutableListOf<Pair<String, Boolean>>()
        val onDetail: (PlaylistItem, Boolean) -> Unit = { item, play ->
            detailCalls += item.bvid to play
            n.replaceTopVideo(item.bvid, item.coverUrl, autoPlay = play)
        }
        val onMini: (PlaylistItem, Boolean) -> Unit = { item, play ->
            miniCalls += item.bvid to play
        }

        // 前台详情页：触发系统下一首 -> 推进详情页路由到 B 并立即起播
        val firstNext = skipToNextInPlaybackQueue(
            currentBvid = "A",
            settings = SmdafSettings(playerListLoop = false),
            queue = q,
            route = n.current,
            openDetailItem = onDetail,
            openMiniItem = onMini,
            inBackground = false,
        )
        assertEquals("B", firstNext?.bvid)
        assertEquals(listOf("B" to true), detailCalls)
        assertTrue(miniCalls.isEmpty())

        // 后台播放且路由停留在 B：触发系统下一首 -> 同时推进播放宿主与路由到 C
        val secondNext = skipToNextInPlaybackQueue(
            currentBvid = "B",
            settings = SmdafSettings(playerListLoop = false, backgroundPlayback = true),
            queue = q,
            route = n.current,
            openDetailItem = onDetail,
            openMiniItem = onMini,
            inBackground = true,
        )
        assertEquals("C", secondNext?.bvid)
        assertEquals(listOf("C" to true), miniCalls)
        assertEquals(listOf("B" to true, "C" to true), detailCalls)

        // 末集未开启列表循环时不可切下一首
        assertNull(
            skipToNextInPlaybackQueue(
                currentBvid = "C",
                settings = SmdafSettings(playerListLoop = false),
                queue = q,
                route = n.current,
                openDetailItem = onDetail,
                openMiniItem = onMini,
                inBackground = false,
            ),
        )

        // 开启列表循环且切至外部页面（小窗态）：末集 C 触发系统下一首回绕首集 A 并走小窗宿主
        val wrapped = skipToNextInPlaybackQueue(
            currentBvid = "C",
            settings = SmdafSettings(playerListLoop = true),
            queue = q,
            route = AppRoute.Following,
            openDetailItem = onDetail,
            openMiniItem = onMini,
            inBackground = false,
        )
        assertEquals("A", wrapped?.bvid)
        assertEquals(listOf("C" to true, "A" to true), miniCalls)
    }

    @Test
    fun `queue transition route sync replaces active video even on rapid multi-skip while respecting pinned other mini`() {
        val videoA = AppRoute.Video(bvid = "A", visit = 1)
        val videoX = AppRoute.Video(bvid = "X", visit = 2)

        // 前台停留在视频详情页 A：单次切到 B 或快速连切跳过中间集直接到 C 均同步替换详情路由
        assertTrue(shouldReplaceVideoRouteOnQueueTransition(videoA, pinnedMiniBvid = null, nextBvid = "B"))
        assertTrue(shouldReplaceVideoRouteOnQueueTransition(videoA, pinnedMiniBvid = null, nextBvid = "C"))
        assertTrue(shouldReplaceVideoRouteOnQueueTransition(videoA, pinnedMiniBvid = "A", nextBvid = "B"))

        // 同集或非视频页或空白 bvid 不替换
        assertFalse(shouldReplaceVideoRouteOnQueueTransition(videoA, pinnedMiniBvid = null, nextBvid = "A"))
        assertFalse(shouldReplaceVideoRouteOnQueueTransition(videoA, pinnedMiniBvid = null, nextBvid = ""))
        assertFalse(shouldReplaceVideoRouteOnQueueTransition(AppRoute.Following, pinnedMiniBvid = null, nextBvid = "B"))
        assertFalse(shouldReplaceVideoRouteOnQueueTransition(null, pinnedMiniBvid = null, nextBvid = "B"))

        // 开启「进入新视频保持小窗」时，若当前小窗属于 A 而用户停留在未播的新视频页 X，切小窗集不劫持 X
        assertFalse(shouldReplaceVideoRouteOnQueueTransition(videoX, pinnedMiniBvid = "A", nextBvid = "B"))

        // 独立全屏播放层活跃时，切集仅在播放层原地执行，绝不触发详情页路由重建
        assertFalse(shouldReplaceVideoRouteOnQueueTransition(videoA, pinnedMiniBvid = null, nextBvid = "B", inFullscreen = true))

        // 同 BV 不同 downloadKey 分 P 切集必须同步替换详情路由，相同 (bvid, downloadKey) 不重复替换
        val localP1 = AppRoute.Video(bvid = "BV1MULTI", downloadKey = "BV1MULTI:10:720p", visit = 3)
        assertTrue(
            shouldReplaceVideoRouteOnQueueTransition(
                currentRoute = localP1,
                pinnedMiniBvid = null,
                nextBvid = "BV1MULTI",
                nextDownloadKey = "BV1MULTI:40:720p",
            ),
        )
        assertFalse(
            shouldReplaceVideoRouteOnQueueTransition(
                currentRoute = localP1,
                pinnedMiniBvid = null,
                nextBvid = "BV1MULTI",
                nextDownloadKey = "BV1MULTI:10:720p",
            ),
        )
        // B4: 小窗固定为同 BV 本地 P1 时，在同 BV 在线版路由上不得误认为同一条并劫持路由
        val onlineSameBvid = AppRoute.Video(bvid = "BV1MULTI", downloadKey = null, visit = 4)
        assertFalse(
            shouldReplaceVideoRouteOnQueueTransition(
                currentRoute = onlineSameBvid,
                pinnedMiniBvid = "BV1MULTI:10:720p",
                nextBvid = "BV1MULTI",
                nextDownloadKey = "BV1MULTI:40:720p",
            ),
        )
        assertTrue(
            shouldReplaceVideoRouteOnQueueTransition(
                currentRoute = localP1,
                pinnedMiniBvid = "BV1MULTI:10:720p",
                nextBvid = "BV1MULTI",
                nextDownloadKey = "BV1MULTI:40:720p",
            ),
        )
    }

    @Test
    fun `local downloads continue in order independently of collection and open autoplay settings`() {
        val downloads = items.map { it.copy(downloadKey = "${it.bvid}:1:720p") }
        queue.startPlaylist(PlaybackPlaylist("downloads", "", sourceType = PlaylistSourceType.LOCAL_DOWNLOADS,
            items = downloads, reverseOrder = false))
        for (collection in listOf(true, false)) {
            val prefs = settings.copy(autoPlayOnOpen = false, autoPlayCollection = collection, playerListLoop = false)
            assertTrue(queue.shouldPlaySuccessor(prefs))
        }
    }

    @Test
    fun `switching online from last downloaded part keeps the last queue position`() {
        val parts = listOf("1", "4").map { items.first().copy(downloadKey = "A:$it:720p") }
        queue.startPlaylist(PlaybackPlaylist("downloads", "", sourceType = PlaylistSourceType.LOCAL_DOWNLOADS,
            items = parts, reverseOrder = false), startIndex = 1)
        val active = checkNotNull(queue.activePlaylist.value)
        assertFalse(canSkipToNextInPlaybackQueue("A", active, wrapAround = false))
        assertEquals(parts.last(), queue.jumpTo("A"))
    }

    @Test
    fun `B1 B4 m4 local downloads preserve queue on online page switch use mediaKey for mini pin and allow same-bvid next`() {
        val p1 = PlaylistItem("BV1MULTI", "多P · P1", "UP", 1L, "", downloadKey = "BV1MULTI:10:720p")
        val p4 = PlaylistItem("BV1MULTI", "多P · P4", "UP", 1L, "", downloadKey = "BV1MULTI:40:720p")
        val localPlaylist = PlaybackPlaylist(
            id = "local-downloads",
            title = "本地下载",
            sourceType = PlaylistSourceType.LOCAL_DOWNLOADS,
            items = listOf(p1, p4),
            reverseOrder = false,
            canWrapAround = true,
        )

        // B1: 本地队列同 BV 页内切到在线其他分 P（downloadKey == null）必须保留 LOCAL_DOWNLOADS 队列
        assertTrue(shouldPreserveLocalDownloadsQueue(localPlaylist, localPlaylist, bvid = "BV1MULTI", downloadKey = null))
        assertFalse(shouldPreserveLocalDownloadsQueue(localPlaylist, localPlaylist, bvid = "BV1OTHER", downloadKey = null))
        assertFalse(shouldPreserveLocalDownloadsQueue(localPlaylist, localPlaylist, bvid = "BV1MULTI", downloadKey = p1.downloadKey))

        // m4: 同 BV 不同 downloadKey 在本地队列内支持系统「下一首」切集
        assertTrue(canSkipToNextInPlaybackQueue(p1.itemKey, localPlaylist, wrapAround = false))
        assertTrue(canSkipToNextInPlaybackQueue(p4.itemKey, localPlaylist.jumpTo(p4.itemKey), wrapAround = true))

        // B4: popWithVideoFrame 按 mediaKey 固定/冻结/判断独立小窗，同 BV 本地与在线互不串台
        val localNav = AppNavigator()
        localNav.openVideo("BV1MULTI", coverUrl = "", autoPlay = true, downloadKey = p1.downloadKey)
        localNav.openVideo("BV1MULTI", coverUrl = "", autoPlay = false, downloadKey = null)
        var pinnedKey: String? = null
        val stoppedKeys = mutableListOf<String>()
        // 退出同 BV 在线页（父页为本地 P1），且本地 P1 已经是活跃小窗时，不得误判同一视频或停掉本地 P1
        pinnedKey = p1.itemKey
        val popOnline = checkNotNull(
            popWithVideoFrame(
                navigator = localNav,
                miniEnabled = true,
                canShowMini = { it == p1.itemKey },
                pinnedMiniBvid = pinnedKey,
                keepMiniOnVideoParent = true,
                onPinMini = { pinnedKey = it },
                freezeAndStop = { stoppedKeys += it; it },
            ),
        )
        assertFalse(popOnline.target.toMiniPlayer)
        assertTrue(stoppedKeys.isEmpty())
        assertEquals(p1.itemKey, pinnedKey)

        // 回到本地 P1 页再退出到外层时，按 p1.itemKey（而非裸 bvid）固定小窗
        pinnedKey = null
        val popLocal = checkNotNull(
            popWithVideoFrame(
                navigator = localNav,
                miniEnabled = true,
                canShowMini = { it == p1.itemKey },
                pinnedMiniBvid = null,
                keepMiniOnVideoParent = true,
                onPinMini = { pinnedKey = it },
                freezeAndStop = { stoppedKeys += it; it },
            ),
        )
        assertTrue(popLocal.target.toMiniPlayer)
        assertEquals(p1.itemKey, pinnedKey)
    }

    @Test
    fun `fullscreen continuation switches directly in playback layer without rebuilding detail route`() {
        val fsNav = AppNavigator().apply { openVideo("A") }
        val fsQueue = PlaybackQueueStore().apply {
            startPlaylist(
                PlaybackPlaylist("trail", "队列", sourceType = PlaylistSourceType.SESSION_TRAIL, items = items, reverseOrder = false),
            )
        }
        val fullscreenCalls = mutableListOf<Pair<String, Boolean>>()
        val unexpectedDetail: (PlaylistItem, Boolean) -> Unit = { _, _ -> fail("Should not rebuild detail route while fullscreen") }
        val unexpectedMini: (PlaylistItem, Boolean) -> Unit = { _, _ -> fail("Should use fullscreen callback") }
        continuePlaybackQueue(
            endedBvid = "A",
            settings = SmdafSettings(autoPlayOnOpen = false, playerListLoop = false),
            queue = fsQueue,
            route = fsNav.current,
            openDetailItem = unexpectedDetail,
            openMiniItem = unexpectedMini,
            inFullscreen = true,
            openFullscreenItem = { item, play -> fullscreenCalls += item.bvid to play },
        )
        assertEquals(listOf("B" to true), fullscreenCalls)
        assertEquals("A", fsNav.currentVideoBvid())
        assertEquals("B", fsQueue.activePlaylist.value?.currentItem()?.bvid)
    }

    @Test
    fun `persistent mini player dismisses when opening new video from outer page with auto-play enabled`() {
        // 外层页面进入新视频且开启直接播放：即使开启持久小窗也关闭旧小窗并直接起播新视频
        assertTrue(
            shouldDismissMiniPlayerOnVideoOpen(
                fromVideo = false,
                activeMiniBvid = "A",
                targetBvid = "B",
                keepMiniPlayerOnNewVideo = true,
                autoPlayOnOpen = true,
            ),
        )
        // 外层页面进入新视频但关闭直接播放：开启持久小窗时继续保持旧小窗
        assertFalse(
            shouldDismissMiniPlayerOnVideoOpen(
                fromVideo = false,
                activeMiniBvid = "A",
                targetBvid = "B",
                keepMiniPlayerOnNewVideo = true,
                autoPlayOnOpen = false,
            ),
        )
        // 视频页内跳转新视频：开启持久小窗时无论是否开启直接播放都保持既有小窗
        assertFalse(
            shouldDismissMiniPlayerOnVideoOpen(
                fromVideo = true,
                activeMiniBvid = "A",
                targetBvid = "B",
                keepMiniPlayerOnNewVideo = true,
                autoPlayOnOpen = true,
            ),
        )
        assertFalse(
            shouldDismissMiniPlayerOnVideoOpen(
                fromVideo = true,
                activeMiniBvid = "A",
                targetBvid = "B",
                keepMiniPlayerOnNewVideo = true,
                autoPlayOnOpen = false,
            ),
        )
        // 关闭持久小窗时打开任意其他视频均关闭旧小窗；重开同一视频或无小窗时不关闭
        assertTrue(
            shouldDismissMiniPlayerOnVideoOpen(
                fromVideo = true,
                activeMiniBvid = "A",
                targetBvid = "B",
                keepMiniPlayerOnNewVideo = false,
                autoPlayOnOpen = false,
            ),
        )
        assertFalse(
            shouldDismissMiniPlayerOnVideoOpen(
                fromVideo = false,
                activeMiniBvid = "A",
                targetBvid = "A",
                keepMiniPlayerOnNewVideo = false,
                autoPlayOnOpen = true,
            ),
        )
        assertFalse(
            shouldDismissMiniPlayerOnVideoOpen(
                fromVideo = false,
                activeMiniBvid = null,
                targetBvid = "B",
                keepMiniPlayerOnNewVideo = true,
                autoPlayOnOpen = true,
            ),
        )
        // 开启「绝对持久小窗」后恢复旧持久小窗行为：即使从外层页面进入且开启直接播放，仍保持小窗不自动关闭
        assertFalse(
            shouldDismissMiniPlayerOnVideoOpen(
                fromVideo = false,
                activeMiniBvid = "A",
                targetBvid = "B",
                keepMiniPlayerOnNewVideo = true,
                autoPlayOnOpen = true,
                absoluteKeepMiniPlayer = true,
            ),
        )
        assertFalse(
            shouldDismissMiniPlayerOnVideoOpen(
                fromVideo = true,
                activeMiniBvid = "A",
                targetBvid = "B",
                keepMiniPlayerOnNewVideo = true,
                autoPlayOnOpen = true,
                absoluteKeepMiniPlayer = true,
            ),
        )
        // 若总开关「持久小窗」关闭，即使绝对持久小窗为 true 也会按关闭处理
        assertTrue(
            shouldDismissMiniPlayerOnVideoOpen(
                fromVideo = false,
                activeMiniBvid = "A",
                targetBvid = "B",
                keepMiniPlayerOnNewVideo = false,
                autoPlayOnOpen = false,
                absoluteKeepMiniPlayer = true,
            ),
        )
    }

    @Test
    fun `fullscreen playlist switch auto-plays to preserve continuous fullscreen playback`() {
        assertTrue(
            shouldAutoPlayOnPlaylistSwitch(
                sourceType = PlaylistSourceType.SESSION_TRAIL,
                wasPreviousPlaying = false,
                autoPlayOnOpen = false,
                inFullscreen = true,
            ),
        )
        assertTrue(
            shouldAutoPlayOnPlaylistSwitch(
                sourceType = PlaylistSourceType.AUTHOR_UPLOADS,
                wasPreviousPlaying = true,
                autoPlayOnOpen = false,
                inFullscreen = true,
            ),
        )
    }

    @Test
    fun `queue drag auto-scroll uses narrow adaptive edge zone, guards initial grab, and ramps smoothly`() {
        val viewportH = 1000f
        val edgeZone = 120f // 40dp @ 3x
        val minSpeed = 165f // 55dp/s @ 3x
        val maxSpeed = 1260f // 420dp/s @ 3x
        val slop = 18f // 6dp @ 3x

        // 1. 中央大部分区域（120..880）完全静止不滚动
        assertEquals(
            0f,
            computeQueueAutoScrollSpeedPxPerSec(
                pointerY = 500f,
                startPointerY = 500f,
                viewportHeightPx = viewportH,
                edgeZonePx = edgeZone,
                minSpeedPxPerSec = minSpeed,
                maxSpeedPxPerSec = maxSpeed,
                intentSlopPx = slop,
                canScrollBackward = true,
                canScrollForward = true,
            ),
            0.001f,
        )
        assertEquals(
            0f,
            computeQueueAutoScrollSpeedPxPerSec(
                pointerY = 125f,
                startPointerY = 500f,
                viewportHeightPx = viewportH,
                edgeZonePx = edgeZone,
                minSpeedPxPerSec = minSpeed,
                maxSpeedPxPerSec = maxSpeed,
                intentSlopPx = slop,
                canScrollBackward = true,
                canScrollForward = true,
            ),
            0.001f,
        )

        // 2. 抓起已在边缘区的条目时，未朝边界推动或向内拖动绝不误触发滚动
        assertEquals(
            0f,
            computeQueueAutoScrollSpeedPxPerSec(
                pointerY = 40f,
                startPointerY = 40f,
                viewportHeightPx = viewportH,
                edgeZonePx = edgeZone,
                minSpeedPxPerSec = minSpeed,
                maxSpeedPxPerSec = maxSpeed,
                intentSlopPx = slop,
                canScrollBackward = true,
                canScrollForward = true,
            ),
            0.001f,
        )
        assertEquals(
            0f,
            computeQueueAutoScrollSpeedPxPerSec(
                pointerY = 60f,
                startPointerY = 40f,
                viewportHeightPx = viewportH,
                edgeZonePx = edgeZone,
                minSpeedPxPerSec = minSpeed,
                maxSpeedPxPerSec = maxSpeed,
                intentSlopPx = slop,
                canScrollBackward = true,
                canScrollForward = true,
            ),
            0.001f,
        )
        assertTrue(
            computeQueueAutoScrollSpeedPxPerSec(
                pointerY = 15f,
                startPointerY = 40f,
                viewportHeightPx = viewportH,
                edgeZonePx = edgeZone,
                minSpeedPxPerSec = minSpeed,
                maxSpeedPxPerSec = maxSpeed,
                intentSlopPx = slop,
                canScrollBackward = true,
                canScrollForward = true,
            ) < 0f,
        )

        // 3. 刚进入边缘区为温和缓入速度，贴近/越过边界封顶于 maxSpeed
        val shallowDown = computeQueueAutoScrollSpeedPxPerSec(
            pointerY = 910f, // 25% into 120px bottom zone
            startPointerY = 500f,
            viewportHeightPx = viewportH,
            edgeZonePx = edgeZone,
            minSpeedPxPerSec = minSpeed,
            maxSpeedPxPerSec = maxSpeed,
            intentSlopPx = slop,
            canScrollBackward = true,
            canScrollForward = true,
        )
        val deepDown = computeQueueAutoScrollSpeedPxPerSec(
            pointerY = 1040f, // beyond bottom edge
            startPointerY = 500f,
            viewportHeightPx = viewportH,
            edgeZonePx = edgeZone,
            minSpeedPxPerSec = minSpeed,
            maxSpeedPxPerSec = maxSpeed,
            intentSlopPx = slop,
            canScrollBackward = true,
            canScrollForward = true,
        )
        assertTrue("Shallow edge touch should stay slow and controllable", shallowDown in minSpeed..(maxSpeed * 0.25f))
        assertEquals(maxSpeed, deepDown, 0.01f)

        // 4. 较矮横屏侧边栏自动按 16% 视口高度收窄感应区，且遵循不可滚动边界
        val shortViewport = 500f // 16% = 80px < 120px
        assertEquals(
            0f,
            computeQueueAutoScrollSpeedPxPerSec(
                pointerY = 95f,
                startPointerY = 250f,
                viewportHeightPx = shortViewport,
                edgeZonePx = edgeZone,
                minSpeedPxPerSec = minSpeed,
                maxSpeedPxPerSec = maxSpeed,
                intentSlopPx = slop,
                canScrollBackward = true,
                canScrollForward = true,
            ),
            0.001f,
        )
        assertEquals(
            0f,
            computeQueueAutoScrollSpeedPxPerSec(
                pointerY = 10f,
                startPointerY = 250f,
                viewportHeightPx = shortViewport,
                edgeZonePx = edgeZone,
                minSpeedPxPerSec = minSpeed,
                maxSpeedPxPerSec = maxSpeed,
                intentSlopPx = slop,
                canScrollBackward = false,
                canScrollForward = true,
            ),
            0.001f,
        )
    }
}
