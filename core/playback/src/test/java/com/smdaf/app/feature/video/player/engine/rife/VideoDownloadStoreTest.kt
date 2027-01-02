package com.smdaf.app.feature.video.player.engine.rife

import android.media.MediaFormat
import java.nio.ByteBuffer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 覆盖 fMP4 封装缺失 `SAMPLE_FLAG_SYNC` 时 AVC/HEVC/AV1 关键帧识别逻辑。 */
class VideoDownloadStoreTest {
    private fun buf(vararg bytes: Int): ByteBuffer =
        ByteBuffer.wrap(bytes.map { it.toByte() }.toByteArray())

    @Test
    fun detectsH264KeyFramesForAnnexBAndLengthPrefixedSamples() {
        val annexBIdr = buf(
            0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, // SPS
            0x00, 0x00, 0x00, 0x01, 0x68, 0xCE,       // PPS
            0x00, 0x00, 0x01, 0x65, 0x88, 0x84,       // IDR slice (type 5)
        )
        assertTrue(isVideoKeyFrameSample(MediaFormat.MIMETYPE_VIDEO_AVC, annexBIdr, annexBIdr.limit()))

        val annexBNonIdr = buf(
            0x00, 0x00, 0x00, 0x01, 0x09, 0x30,       // AUD
            0x00, 0x00, 0x00, 0x01, 0x41, 0x9A,       // non-IDR slice (type 1)
        )
        assertFalse(isVideoKeyFrameSample(MediaFormat.MIMETYPE_VIDEO_AVC, annexBNonIdr, annexBNonIdr.limit()))

        val avccIdr = buf(
            0x00, 0x00, 0x00, 0x03, 0x67, 0x42, 0x00,
            0x00, 0x00, 0x00, 0x03, 0x65, 0x88, 0x84,
        )
        assertTrue(isVideoKeyFrameSample(MediaFormat.MIMETYPE_VIDEO_AVC, avccIdr, avccIdr.limit()))

        val avccNonIdr = buf(
            0x00, 0x00, 0x00, 0x03, 0x41, 0x9A, 0x00,
        )
        assertFalse(isVideoKeyFrameSample(MediaFormat.MIMETYPE_VIDEO_AVC, avccNonIdr, avccNonIdr.limit()))
    }

    @Test
    fun detectsHevcIrapAndCraKeyFramesForAnnexBAndLengthPrefixedSamples() {
        val annexBCra = buf(
            0x00, 0x00, 0x00, 0x01, 0x40, 0x01, 0x0C, // VPS (type 32)
            0x00, 0x00, 0x00, 0x01, 0x2A, 0x01, 0xAF, // CRA_NUT (type 21 -> 21 << 1 = 0x2A)
        )
        assertTrue(isVideoKeyFrameSample(MediaFormat.MIMETYPE_VIDEO_HEVC, annexBCra, annexBCra.limit()))

        val hvccIdr = buf(
            0x00, 0x00, 0x00, 0x03, 0x26, 0x01, 0xAF, // IDR_W_RADL (type 19 -> 19 << 1 = 0x26)
        )
        assertTrue(isVideoKeyFrameSample(MediaFormat.MIMETYPE_VIDEO_HEVC, hvccIdr, hvccIdr.limit()))

        val annexBTrail = buf(
            0x00, 0x00, 0x00, 0x01, 0x02, 0x01, 0xD0, // TRAIL_R (type 1 -> 1 << 1 = 0x02)
        )
        assertFalse(isVideoKeyFrameSample(MediaFormat.MIMETYPE_VIDEO_HEVC, annexBTrail, annexBTrail.limit()))
    }

    @Test
    fun detectsAv1KeyFramesFromObuStream() {
        val keyFrame = buf(
            0x12, 0x00,                         // OBU_TEMPORAL_DELIMITER (type 2, has_size, len 0)
            0x0A, 0x02, 0x00, 0x00,             // OBU_SEQUENCE_HEADER (type 1, has_size, len 2)
            0x32, 0x02, 0x10, 0x00,             // OBU_FRAME (type 6, has_size, len 2, show_existing=0, frame_type=0)
        )
        assertTrue(isVideoKeyFrameSample("video/av01", keyFrame, keyFrame.limit()))

        val interFrame = buf(
            0x12, 0x00,
            0x32, 0x02, 0x30, 0x00,             // OBU_FRAME (show_existing=0, frame_type=1 INTER)
        )
        assertFalse(isVideoKeyFrameSample("video/av01", interFrame, interFrame.limit()))
    }
}
