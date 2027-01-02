package com.smdaf.app.feature.library

import com.smdaf.app.data.playlist.PlaybackQueueStore
import com.smdaf.app.domain.DownloadedVideo
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.PlaylistSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadsEntryTest {
    @Test
    fun `downloads group by video and selecting the last downloaded part advances to the next video`() {
        val downloads = listOf(
            DownloadedVideo(
                key = "BV1SINGLE:10:1920x1080",
                video = LibraryVideo(
                    bvid = "BV1SINGLE",
                    title = "单P视频",
                    creatorName = "UP1",
                    creatorId = 1L,
                    coverUrl = "https://example.invalid/1.jpg",
                    durationText = "03:00",
                    viewedAtEpochMillis = 100L,
                ),
                partId = 10L,
                quality = "1080P",
                frameLabel = null,
                pageNumber = 0,
            ),
            DownloadedVideo(
                key = "BV1MULTI:40:1280x720",
                video = LibraryVideo(
                    bvid = "BV1MULTI",
                    title = "系列合集",
                    creatorName = "UP2",
                    creatorId = 2L,
                    coverUrl = "https://example.invalid/2.jpg",
                    durationText = "05:00",
                    viewedAtEpochMillis = 200L,
                ),
                partId = 40L,
                quality = "720P",
                frameLabel = "60fps",
                pageNumber = 4,
            ),
            DownloadedVideo(
                key = "BV1MULTI:10:1280x720",
                video = LibraryVideo(
                    bvid = "BV1MULTI",
                    title = "系列合集",
                    creatorName = "UP2",
                    creatorId = 2L,
                    coverUrl = "https://example.invalid/2.jpg",
                    durationText = "04:00",
                    viewedAtEpochMillis = 150L,
                ),
                partId = 10L,
                quality = "720P",
                frameLabel = null,
                pageNumber = 1,
            ),
        )

        val last = downloads.first().copy(
            key = "BVEND:8:1280x720", partId = 8L,
            video = downloads.first().video.copy(bvid = "BVEND", title = "下一个视频"),
        )
        val playlist = buildLocalDownloadsPlaylist(listOf(downloads[0], downloads[1], last, downloads[2]))
        assertEquals("local-downloads", playlist.id)
        assertEquals("本地下载", playlist.title)
        assertEquals(PlaylistSourceType.LOCAL_DOWNLOADS, playlist.sourceType)
        assertFalse(playlist.reverseOrder)
        assertTrue(playlist.canWrapAround)
        assertEquals(
            listOf(downloads[0].key, downloads[2].key, last.key),
            playlist.items.map { it.downloadKey },
        )
        assertEquals(listOf("单P视频", "系列合集", "下一个视频"), playlist.items.map { it.title })
        val queue = PlaybackQueueStore()
        val chosen = playlist.jumpTo(downloads[1].key)
        assertEquals(downloads[1].key, queue.startPlaylist(chosen)?.itemKey)
        assertEquals(1, queue.activePlaylist.value?.currentIndex)
        assertEquals(last.key, queue.advanceNext()?.itemKey)
        assertEquals(downloads[1].key, queue.movePrevious()?.itemKey)
        assertEquals(downloads[2].key, queue.movePrevious()?.itemKey)
        assertEquals(downloads[0].key, queue.movePrevious()?.itemKey)
        assertEquals(downloads[2].key, queue.advanceNext()?.itemKey)
        assertEquals(downloads[1].key, queue.advanceNext()?.itemKey)
        assertEquals(1, queue.activePlaylist.value?.currentIndex)
        assertEquals(3, queue.activePlaylist.value?.items?.size)
    }
}
