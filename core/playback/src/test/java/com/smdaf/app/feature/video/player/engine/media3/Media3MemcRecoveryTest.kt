package com.smdaf.app.feature.video.player.engine.media3

import android.content.Context
import android.os.Looper
import android.view.SurfaceView
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.test.utils.robolectric.RobolectricUtil.runMainLooperUntil
import androidx.test.core.app.ApplicationProvider
import com.smdaf.app.feature.video.player.PlaybackRuntime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Media3MemcRecoveryTest {
    @Test
    fun slowPlaybackAllowsRetryButIncompatibleGpuReportsReason() {
        var disabled = false
        val runtime = PlaybackRuntime(ApplicationProvider.getApplicationContext()) { disabled = true }
        runtime.disableFrameInterpolation(null)
        assertEquals(true, disabled)
        assertNull(runtime.frameInterpolationUnsupported.value)
        runtime.disableFrameInterpolation("GPU 不支持补帧着色器")
        assertEquals("GPU 不支持补帧着色器", runtime.frameInterpolationUnsupported.value)
    }

    @Test
    fun videoDecoderFailureRetriesDirectlyOncePreservingQueuePositionAndPause() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = Media3PlaybackEngine(context)
        val player = engine.player
        try {
            engine.setFrameInterpolationEnabled(true)
            player.setMediaItems(listOf(MediaItem.fromUri("file:///a.mp4"), MediaItem.fromUri("file:///b.mp4")), 1, 4321L)
            player.createMessage { _, _ -> }.send().blockUntilDelivered(3000)
            shadowOf(Looper.getMainLooper()).idle()

            // 只模拟 GPU 已接管画面，错误派发和恢复走真实 Media3 播放线程。
            val router = ReflectionHelpers.getField<Media3VideoOutputRouter<*, *, *>>(engine, "videoOutputRouter")
            ReflectionHelpers.setField(engine, "attachedSurfaceView", SurfaceView(context))
            ReflectionHelpers.setField(router, "state", Media3VideoOutputState.MEMC_ACTIVE)
            val error = ExoPlaybackException.createForRenderer(
                IllegalStateException(), "video", 0, Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build(),
                C.FORMAT_HANDLED, null, false, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            )
            player.createMessage { _, _ -> throw error }.send()
            runMainLooperUntil { player.playerError != null }
            runMainLooperUntil { player.playerError == null || engine.state.value.failure != null }
            assertNull(engine.state.value.failure)
            assertEquals(Media3VideoOutputState.SURFACE_DIRECT, router.state)
            assertEquals(2, player.mediaItemCount)
            assertEquals(1, player.currentMediaItemIndex)
            assertEquals(4321L, player.currentPosition)
            assertFalse(player.playWhenReady)

            engine.onPlayerError(error)
            assertNotNull(engine.state.value.failure)
        } finally {
            engine.release()
        }
    }
}
