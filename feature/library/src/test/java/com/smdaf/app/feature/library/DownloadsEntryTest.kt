package com.smdaf.app.feature.library

import com.smdaf.app.domain.DownloadedVideo
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.PlaylistSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadsEntryTest {
    @Test
    fun `buildLocalDownloadsPlaylist preserves order downloadKeys and multi-part labels`() {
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

        val playlist = buildLocalDownloadsPlaylist(downloads)
        assertEquals("local-downloads", playlist.id)
        assertEquals("本地下载", playlist.title)
        assertEquals(PlaylistSourceType.LOCAL_DOWNLOADS, playlist.sourceType)
        assertFalse(playlist.reverseOrder)
        assertTrue(playlist.canWrapAround)
        assertEquals(
            listOf("BV1SINGLE:10:1920x1080", "BV1MULTI:40:1280x720", "BV1MULTI:10:1280x720"),
            playlist.items.map { it.downloadKey },
        )
        assertEquals(
            listOf("BV1SINGLE:10:1920x1080", "BV1MULTI:40:1280x720", "BV1MULTI:10:1280x720"),
            playlist.items.map { it.itemKey },
        )
        assertEquals(
            listOf("单P视频", "系列合集 · P4", "系列合集 · P1"),
            playlist.items.map { it.title },
        )
    }
}
