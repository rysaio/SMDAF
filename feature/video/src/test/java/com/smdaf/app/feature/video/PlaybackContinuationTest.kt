package com.smdaf.app.feature.video

import com.smdaf.app.data.playlist.PlaybackQueueStore
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.navigation.AppNavigator
import com.smdaf.app.navigation.AppRoute
import org.junit.Assert.assertEquals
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

        // 退出最深层 C 回到 B：创建唯一内层 MiniPlayer = C
        val exitC = checkNotNull(
            popWithVideoFrame(
                navigator = nav,
                miniEnabled = true,
                canShowMini = { it == "C" || it == "B" },
                pinnedMiniBvid = pinnedMini,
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
    fun `mini advances in place across episodes and observes the autoplay setting`() {
        nav.push(AppRoute.AllSubscriptions)
        nav.selectRoot(AppRoute.Library)
        val before = nav.routes.value
        val calls = mutableListOf<Pair<String, Boolean>>()
        val unexpectedDetail: (PlaylistItem, Boolean) -> Unit = { _, _ -> fail() }
        val onMini: (PlaylistItem, Boolean) -> Unit = { item, play -> calls += item.bvid to play }
        continuePlaybackQueue("A", settings.copy(autoPlayPlaylistSwitch = false), queue, nav.current, unexpectedDetail, onMini)
        continuePlaybackQueue("A", settings, queue, nav.current, unexpectedDetail, onMini)
        continuePlaybackQueue("B", settings, queue, nav.current, unexpectedDetail, onMini)
        continuePlaybackQueue("C", settings, queue, nav.current, unexpectedDetail, onMini)
        assertEquals(listOf("B" to false, "C" to true), calls)
        assertEquals("C", queue.activePlaylist.value?.currentItem()?.bvid)
        assertEquals(before, nav.routes.value)
    }

    @Test
    fun `detail advances only its own video and keeps its parent`() {
        nav.selectRoot(AppRoute.Search)
        nav.openVideo("other")
        val onDetail: (PlaylistItem, Boolean) -> Unit = { item, play ->
            nav.replaceTopVideo(item.bvid, item.coverUrl, autoPlay = play)
        }
        val unexpectedMini: (PlaylistItem, Boolean) -> Unit = { _, _ -> fail() }
        continuePlaybackQueue("A", settings, queue, nav.current, onDetail, unexpectedMini)
        assertEquals("A", queue.activePlaylist.value?.currentItem()?.bvid)
        nav.replaceTopVideo("A")
        continuePlaybackQueue(
            "A",
            settings.copy(autoPlayPlaylistSwitch = false),
            queue,
            nav.current,
            onDetail,
            unexpectedMini,
        )
        val next = nav.current as AppRoute.Video
        assertEquals("B", next.bvid)
        assertEquals(false, next.autoPlay)
        assertTrue(nav.back())
        assertEquals(AppRoute.Search, nav.current)
    }
}
