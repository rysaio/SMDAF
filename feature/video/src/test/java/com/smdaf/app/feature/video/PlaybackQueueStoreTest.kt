package com.smdaf.app.feature.video

import com.smdaf.app.data.playlist.EnqueueNextResult
import com.smdaf.app.data.playlist.PlaybackQueueStore
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackQueueStoreTest {
    private val store = PlaybackQueueStore()
    private val first = PlaylistItem("A1", "第一集", "UP", 1L, "")
    private val second = first.copy(bvid = "A2", title = "第二集")
    private val last = first.copy(bvid = "A3", title = "第三集")
    private val other = first.copy(bvid = "B", title = "")
    private val extra = first.copy(bvid = "X")
    private val another = first.copy(bvid = "Y")
    private val collection = PlaybackPlaylist(
        "season", "合集", sourceType = PlaylistSourceType.AUTHOR_COLLECTION,
        items = listOf(first, second, last), reverseOrder = false,
    )

    @Test
    fun `ordinary playback and return replace the base without consuming play next`() {
        store.updateItemMetadata(other.copy(title = "视频B完整标题", durationText = "03:20"))
        assertNull(store.activePlaylist.value)
        store.beginPlayback(first)
        store.enqueueNext(extra)
        store.beginPlayback(other)
        store.recordVideoPlayed(other)
        val afterOpen = checkNotNull(store.activePlaylist.value)
        assertEquals(PlaylistSourceType.SESSION_TRAIL, afterOpen.sourceType)
        assertEquals(listOf("B", "X"), afterOpen.orderedItems().map { it.bvid })
        assertEquals("视频B完整标题", afterOpen.currentItem()?.title)
        assertEquals("03:20", afterOpen.currentItem()?.durationText)
        assertTrue(store.nextIsPlayNext)
        store.beginPlayback(first)
        store.recordVideoPlayed(other)
        assertEquals(listOf(first, extra), store.activePlaylist.value?.orderedItems())
        assertEquals(extra, store.advanceNext())
    }

    @Test
    fun `matching projections carry only manual insertions to a new base`() {
        store.startPlaylist(collection)
        store.enqueueNext(extra)
        val explicit = PlaybackQueueStore()
        explicit.startPlaylist(collection.copy(items = listOf(first, extra, second, last)))
        assertEquals(explicit.activePlaylist.value, store.activePlaylist.value)
        assertFalse(explicit.nextIsPlayNext)
        assertTrue(store.nextIsPlayNext)
        explicit.beginPlayback(other)
        store.beginPlayback(other)
        assertNull(explicit.advanceNext())
        assertEquals(extra, store.advanceNext())
    }

    @Test
    fun `preselection survives retry and confirmed extra leaves the collection once`() {
        store.beginPlayback(second, collection)
        assertEquals(1, store.activePlaylist.value?.currentIndex)
        assertEquals(EnqueueNextResult.ALREADY_CURRENT, store.enqueueNext(second))
        assertEquals(EnqueueNextResult.ADDED, store.enqueueNext(extra))
        assertEquals(listOf(first, second, extra, last), store.activePlaylist.value?.orderedItems())
        assertEquals(extra, store.advanceNext())
        assertEquals(second, store.jumpTo(second.bvid))
        assertTrue(store.nextIsPlayNext)
        assertEquals(extra, store.advanceNext())
        store.beginPlayback(extra, collection.copy(id = "other", items = listOf(extra, first)))
        store.recordVideoPlayed(extra)
        store.recordVideoPlayed(extra)
        assertTrue(store.hasPlayNext)
        assertEquals("season", store.activeNativeCollection.value?.id)
        assertEquals(extra, store.activePlaylist.value?.currentItem())
        assertEquals(second, store.basePlaylist?.currentItem())
        assertEquals(last, store.advanceNext())
        assertFalse(store.hasPlayNext)
        assertEquals(collection.items, store.activePlaylist.value?.orderedItems())
        assertEquals(first, store.advanceNext(wrapAround = true))
        assertEquals(second, store.advanceNext())
        assertEquals(last, store.advanceNext())
    }

    @Test
    fun `prequeued items keep FILO order and repeated play next promotes one copy`() {
        store.enqueueNext(extra)
        store.enqueueNext(another)
        assertNull(store.basePlaylist)
        assertEquals(listOf(another, extra), store.activePlaylist.value?.orderedItems())
        store.beginPlayback(first, collection)
        assertEquals(listOf(first, another, extra, second, last), store.activePlaylist.value?.orderedItems())
        store.enqueueNext(last)
        store.enqueueNext(another)
        store.enqueueNext(last)
        assertEquals(listOf(first, last, another, extra, second), store.activePlaylist.value?.orderedItems())
        assertEquals(collection.items, store.activeNativeCollection.value?.orderedItems())
        assertEquals(last, store.advanceNext())
        store.recordVideoPlayed(last)
        assertEquals(another, store.advanceNext())
        store.recordVideoPlayed(another)
        assertEquals(extra, store.advanceNext())
        store.recordVideoPlayed(extra)
        assertEquals(second, store.advanceNext())
        assertNull(store.advanceNext())
        assertFalse(store.hasPlayNext)
    }

    @Test
    fun `entering a prequeued video plays it immediately and keeps remaining play next in FILO order`() {
        store.enqueueNext(extra)
        store.enqueueNext(another)
        store.enqueueNext(other)
        assertNull(store.basePlaylist)
        assertEquals(listOf(other, another, extra), store.activePlaylist.value?.orderedItems())

        store.beginPlayback(another)
        assertEquals(listOf(another, other, extra), store.activePlaylist.value?.orderedItems())
        assertEquals(another, store.activePlaylist.value?.currentItem())
        store.recordVideoPlayed(another)
        assertEquals(another, store.basePlaylist?.currentItem())
        assertTrue(store.nextIsPlayNext)

        assertEquals(other, store.advanceNext())
        store.recordVideoPlayed(other)
        assertEquals(extra, store.advanceNext())
        assertEquals(listOf(another, extra), store.activePlaylist.value?.orderedItems())
        store.recordVideoPlayed(extra)
        assertNull(store.advanceNext())
    }

    @Test
    fun `re-enqueueing while idle promotes one copy to front in FILO order`() {
        store.enqueueNext(extra)
        store.enqueueNext(another)
        store.enqueueNext(other)
        store.enqueueNext(extra)
        assertEquals(listOf(extra, other, another), store.activePlaylist.value?.orderedItems())

        store.beginPlayback(first)
        assertEquals(listOf(first, extra, other, another), store.activePlaylist.value?.orderedItems())
        assertEquals(extra, store.advanceNext())
        store.recordVideoPlayed(extra)
        assertEquals(other, store.advanceNext())
        assertEquals(listOf(first, other, another), store.activePlaylist.value?.orderedItems())
        store.recordVideoPlayed(other)
        assertEquals(another, store.advanceNext())
        assertEquals(listOf(first, another), store.activePlaylist.value?.orderedItems())
        store.recordVideoPlayed(another)
        assertNull(store.advanceNext())
    }

    @Test
    fun `explicit selection wins and return uses the saved base without reviving a consumed extra`() {
        val selected = collection.copy(id = "selected", sourceType = PlaylistSourceType.AUTHOR_UPLOADS, items = listOf(first, last))
        store.beginPlayback(other)
        store.enqueueNext(extra)
        assertEquals(first, store.startPlaylist(selected))
        store.recordVideoPlayed(first)
        store.beginPlayback(first, collection)
        assertNull(store.activeNativeCollection.value)
        assertEquals(listOf(first, extra, last), store.activePlaylist.value?.orderedItems())
        val saved = checkNotNull(store.basePlaylist)
        assertEquals(selected, saved)
        store.beginPlayback(other)
        assertEquals(extra, store.advanceNext())
        store.recordVideoPlayed(extra)
        store.beginPlayback(first, saved)
        assertEquals(selected, store.activePlaylist.value)
        assertEquals(last, store.advanceNext())
        assertEquals(last, store.basePlaylist?.currentItem())
    }

    @Test
    fun `promoting the actual successor changes its role even when the projection stays equal`() {
        store.startPlaylist(collection, startIndex = 1)
        val original = store.activePlaylist.value
        assertFalse(store.hasPlayNext)
        store.enqueueNext(last)
        assertEquals(original, store.activePlaylist.value)
        assertTrue(store.nextIsPlayNext)
        assertTrue(store.hasPlayNext)
        assertEquals(last, store.advanceNext())
        assertTrue(store.hasPlayNext)
        store.recordVideoPlayed(last)
        assertFalse(store.hasPlayNext)
        assertEquals(last, store.basePlaylist?.currentItem())
        assertEquals(0, store.activePlaylist.value?.nextIndex(wrapAround = true))
        assertNull(store.advanceNext())
        assertEquals(first, store.advanceNext(wrapAround = true))
        assertEquals(second, store.advanceNext())
    }

    @Test
    fun `standalone playback never loops back to the base or its consumed extra`() {
        store.beginPlayback(other, collection)
        assertNull(store.activeNativeCollection.value)
        store.enqueueNext(extra)
        assertEquals(extra, store.advanceNext(wrapAround = true))
        store.recordVideoPlayed(extra)
        assertTrue(store.hasPlayNext)
        assertFalse(store.nextIsPlayNext)
        assertNull(store.activePlaylist.value?.nextIndex(wrapAround = true))
        assertNull(store.advanceNext(wrapAround = true))
        store.beginPlayback(first)
        assertFalse(store.hasPlayNext)
        assertEquals(listOf(first), store.activePlaylist.value?.items)
    }

    @Test
    fun `ending playback drops the base and consumed extra but preserves unconfirmed play next`() {
        store.beginPlayback(first, collection)
        store.enqueueNext(another)
        store.enqueueNext(extra)
        assertEquals(extra, store.advanceNext())
        store.endPlayback()
        assertNull(store.basePlaylist)
        assertNull(store.activeNativeCollection.value)
        assertEquals(listOf(extra, another), store.activePlaylist.value?.orderedItems())
        store.beginPlayback(other)
        assertEquals(extra, store.advanceNext())
        store.recordVideoPlayed(extra)
        assertEquals(other, store.basePlaylist?.currentItem())
        store.endPlayback()
        assertNull(store.basePlaylist)
        assertEquals(listOf(another), store.activePlaylist.value?.orderedItems())
        store.beginPlayback(first)
        assertEquals(another, store.advanceNext())
        store.recordVideoPlayed(another)
        store.endPlayback()
        assertFalse(store.hasPlayNext)
        assertNull(store.activePlaylist.value)
    }

    @Test
    fun `deleting the anchor while an extra plays keeps the next surviving episode`() {
        store.startPlaylist(collection)
        store.enqueueNext(extra)
        assertEquals(extra, store.jumpTo(extra.bvid))
        store.recordVideoPlayed(extra)
        assertEquals(first, store.removeItemAt(0)?.removedItem)
        assertEquals(extra, store.activePlaylist.value?.currentItem())
        assertEquals(second, store.advanceNext())
        assertEquals(listOf(second, last), store.activePlaylist.value?.orderedItems())
        assertFalse(store.hasPlayNext)
        assertEquals(collection, store.activeNativeCollection.value)
    }

    @Test
    fun `moving an insertion changes its successor slot but not its one shot role`() {
        store.startPlaylist(collection)
        store.enqueueNext(extra)
        store.moveItem(1, 2)
        assertFalse(store.nextIsPlayNext)
        assertEquals(second, store.advanceNext())
        assertTrue(store.nextIsPlayNext)
        assertEquals(second, store.basePlaylist?.currentItem())
        store.beginPlayback(other)
        assertEquals(listOf(other, extra), store.activePlaylist.value?.orderedItems())
        store.removeItemAt(1)
        assertFalse(store.hasPlayNext)
        assertNull(store.jumpTo(extra.bvid))
        assertNull(store.advanceNext())
    }

    @Test
    fun `local downloads playlist supports same bvid multi-part coexistence and itemKey operations`() {
        val part1 = PlaylistItem(
            bvid = "BV1MULTI",
            title = "多P视频 · P1",
            creatorName = "UP",
            creatorId = 1L,
            coverUrl = "",
            downloadKey = "BV1MULTI:10:1280x720",
        )
        val part4 = PlaylistItem(
            bvid = "BV1MULTI",
            title = "多P视频 · P4",
            creatorName = "UP",
            creatorId = 1L,
            coverUrl = "",
            downloadKey = "BV1MULTI:40:1280x720",
        )
        val otherLocal = PlaylistItem(
            bvid = "BV1OTHER",
            title = "其他视频",
            creatorName = "UP2",
            creatorId = 2L,
            coverUrl = "",
            downloadKey = "BV1OTHER:99:1920x1080",
        )
        val localPlaylist = PlaybackPlaylist(
            id = "local-downloads",
            title = "本地下载",
            sourceType = PlaylistSourceType.LOCAL_DOWNLOADS,
            items = listOf(part1, part4, otherLocal),
            reverseOrder = false,
            canWrapAround = true,
        )

        val started = store.startPlaylist(localPlaylist, startIndex = 1)
        assertEquals(part4, started)
        store.beginPlayback(part4.copy(title = "多P视频"))
        assertEquals("多P视频 · P4", store.activePlaylist.value?.currentItem()?.title)
        assertEquals(listOf(part1.itemKey, part4.itemKey, otherLocal.itemKey), store.activePlaylist.value?.orderedItems()?.map { it.itemKey })
        assertEquals(listOf(part1.itemKey, part4.itemKey, otherLocal.itemKey), uniqueQueueKeys(store.activePlaylist.value!!.orderedItems()))

        // 队列前进/后退/精准按 downloadKey 跳转不混淆同 BV 不同分 P
        assertEquals(otherLocal, store.advanceNext())
        assertEquals(part1, store.advanceNext(wrapAround = true))
        assertEquals(part4, store.jumpTo(part4.itemKey))
        assertEquals(part1, store.movePrevious())

        // 倒序对齐与拖拽/删除均按 itemKey 保持精确锚定
        store.toggleReverseOrder()
        assertEquals(part1, store.activePlaylist.value?.currentItem())
        store.toggleReverseOrder()
        assertEquals(part1, store.activePlaylist.value?.currentItem())

        store.moveItem(1, 2)
        assertEquals(listOf(part1.itemKey, otherLocal.itemKey, part4.itemKey), store.activePlaylist.value?.orderedItems()?.map { it.itemKey })
        val removed = store.removeItemAt(2)
        assertEquals(part4, removed?.removedItem)
        assertEquals(listOf(part1.itemKey, otherLocal.itemKey), store.activePlaylist.value?.orderedItems()?.map { it.itemKey })
    }
}
