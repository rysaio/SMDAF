package com.smdaf.app.feature.video

import com.smdaf.app.data.playlist.PlaybackQueueStore
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.SmdafSettings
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
        nav.selectRoot(AppRoute.Search)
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
        assertEquals(VideoCloseTarget(toMiniPlayer = true, aboveBottomBar = true), exitA.target)
        assertEquals("A", pinnedMini)
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun `disabling keepMiniOnVideoParent stops child video on back to parent video while keeping outermost mini`() {
        nav.selectRoot(AppRoute.Search)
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
        assertEquals(VideoCloseTarget(toMiniPlayer = true, aboveBottomBar = true), exitA.target)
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
    fun `detail advances only its own video respects non-native autoplay and skips settings subpages`() {
        nav.selectRoot(AppRoute.Search)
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

        // 停留在二级设置页时不触发自动续播，也不允许视频向设置页收缩为小窗
        continuePlaybackQueue(
            "B",
            settings.copy(playerListLoop = true),
            sessionQueue,
            AppRoute.SettingsPage(SettingsCategory.PLAYBACK),
            onDetail,
            unexpectedMini,
        )
        assertEquals("B", sessionQueue.activePlaylist.value?.currentItem()?.bvid)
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
    fun `resolveNextEpisodeTarget prioritizes active queue then falls back to native collection`() {
        val queuePlaylist = PlaybackPlaylist(
            id = "queue",
            title = "队列",
            sourceType = PlaylistSourceType.SESSION_TRAIL,
            items = items,
            currentIndex = 0,
            reverseOrder = false,
        )
        val collection = PlaybackPlaylist(
            id = "season-1",
            title = "合集",
            sourceType = PlaylistSourceType.AUTHOR_COLLECTION,
            items = items,
            currentIndex = 0,
            reverseOrder = false,
        )

        // 活跃播放队列有下一项时优先返回队列下一项
        val fromQueue = resolveNextEpisodeTarget("A", queuePlaylist, collection, wrapAround = false)
        assertEquals(NextEpisodeTarget.QueueItem(items[1]), fromQueue)

        // 活跃队列仅含当前单条时，回退到所属原生合集的下一集
        val singleQueue = queuePlaylist.copy(items = listOf(items[0]))
        val fromCollection = resolveNextEpisodeTarget("A", singleQueue, collection, wrapAround = false)
        assertTrue(fromCollection is NextEpisodeTarget.CollectionItem)
        assertEquals(1, (fromCollection as NextEpisodeTarget.CollectionItem).nextIndex)

        // 末集未开启列表循环时返回 null；开启列表循环时回绕首集
        assertNull(resolveNextEpisodeTarget("C", queuePlaylist.jumpTo("C"), collection, wrapAround = false))
        assertEquals(
            NextEpisodeTarget.QueueItem(items[0]),
            resolveNextEpisodeTarget("C", queuePlaylist.jumpTo("C"), collection, wrapAround = true),
        )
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
}
