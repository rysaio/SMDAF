package com.smdaf.app.feature.video

import com.smdaf.app.data.playlist.PlaybackQueueStore
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.feature.video.player.playOnSourceLoad
import com.smdaf.app.navigation.AppNavigator
import com.smdaf.app.navigation.AppRoute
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
    fun `consecutive back actions return to the direct parent during a fold`() {
        nav.selectRoot(AppRoute.Search)
        nav.openVideo("A")
        nav.openVideo("B")
        val before = nav.routes.value
        val second = checkNotNull(popWithVideoFrame(nav, true, { true }) { it })
        assertEquals("A", nav.currentVideoBvid())
        assertEquals(before, second.displayStack(nav.routes.value))
        assertEquals(VideoCloseTarget(false, false), second.target)
        val first = checkNotNull(popWithVideoFrame(nav, true, { false }) { it })
        assertEquals("A", first.route.bvid)
        assertEquals(nav.routes.value, second.displayStack(nav.routes.value))
        assertEquals(AppRoute.Search, nav.current)
    }

    @Test
    fun `opening or refreshing the same paused media preserves pause despite autoplay preference`() {
        assertFalse(playOnSourceLoad(sameVideo = true, playWhenReady = false, autoPlay = true))
        assertTrue(playOnSourceLoad(sameVideo = true, playWhenReady = true, autoPlay = false))
        assertTrue(playOnSourceLoad(sameVideo = false, playWhenReady = false, autoPlay = true))
        assertFalse(playOnSourceLoad(sameVideo = false, playWhenReady = true, autoPlay = false))
    }

    @Test
    fun `mini advances in place across episodes and observes the autoplay setting`() {
        nav.push(AppRoute.AllSubscriptions)
        nav.selectRoot(AppRoute.Library)
        val before = nav.routes.value
        val calls = mutableListOf<Pair<String, Boolean>>()
        val onMini: (PlaylistItem, Boolean) -> Unit = { item, play -> calls += item.bvid to play }
        continuePlaybackQueue("A", settings.copy(autoPlayPlaylistSwitch = false), queue, nav, onMini)
        continuePlaybackQueue("A", settings, queue, nav, onMini)
        continuePlaybackQueue("B", settings, queue, nav, onMini)
        continuePlaybackQueue("C", settings, queue, nav, onMini)
        assertEquals(listOf("B" to false, "C" to true), calls)
        assertEquals("C", queue.activePlaylist.value?.currentItem()?.bvid)
        assertEquals(before, nav.routes.value)
    }

    @Test
    fun `detail advances only its own video and keeps its parent`() {
        nav.selectRoot(AppRoute.Search)
        nav.openVideo("other")
        continuePlaybackQueue("A", settings, queue, nav) { _, _ -> fail() }
        assertEquals("A", queue.activePlaylist.value?.currentItem()?.bvid)
        nav.replaceTopVideo("A")
        continuePlaybackQueue("A", settings.copy(autoPlayPlaylistSwitch = false), queue, nav) { _, _ -> fail() }
        val next = nav.current as AppRoute.Video
        assertEquals("B", next.bvid)
        assertEquals(false, next.autoPlay)
        assertTrue(nav.back())
        assertEquals(AppRoute.Search, nav.current)
    }
}
