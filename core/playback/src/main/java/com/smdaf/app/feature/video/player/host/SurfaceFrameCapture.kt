package com.smdaf.app.feature.video.player.host

import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 退出收起动画用的冻结帧截取工具（Media3 与 libmpv 表面共用）：
 * - `TextureView` 直接同步取位图；
 * - `SurfaceView` 在独立后台线程执行短超时 `PixelCopy`，不阻塞主线程过久。
 */
internal object SurfaceFrameCapture {
    private const val MAX_FREEZE_FRAME_EDGE_PX = 720
    private const val PIXEL_COPY_TIMEOUT_MS = 60L

    private val pixelCopyHandler: Handler by lazy {
        val thread = HandlerThread("smdaf-pixel-copy").apply { start() }
        Handler(thread.looper)
    }

    fun capture(
        hasRenderedFirstFrame: Boolean,
        surfaceView: SurfaceView?,
        textureView: TextureView?,
    ): ImageBitmap? {
        if (!hasRenderedFirstFrame) return null
        if (textureView != null && textureView.isAvailable && textureView.width > 0 && textureView.height > 0) {
            val scale = minOf(1f, MAX_FREEZE_FRAME_EDGE_PX.toFloat() / maxOf(textureView.width, textureView.height))
            val targetW = (textureView.width * scale).toInt().coerceAtLeast(1)
            val targetH = (textureView.height * scale).toInt().coerceAtLeast(1)
            textureView.getBitmap(targetW, targetH)?.let { return it.asImageBitmap() }
        }
        val sv = surfaceView ?: return null
        val surface = sv.holder?.surface ?: return null
        if (!surface.isValid || sv.width <= 0 || sv.height <= 0) return null
        val scale = minOf(1f, MAX_FREEZE_FRAME_EDGE_PX.toFloat() / maxOf(sv.width, sv.height))
        val targetW = (sv.width * scale).toInt().coerceAtLeast(1)
        val targetH = (sv.height * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val latch = CountDownLatch(1)
        var copyStatus = PixelCopy.ERROR_UNKNOWN
        return try {
            PixelCopy.request(
                sv,
                bitmap,
                { result ->
                    copyStatus = result
                    latch.countDown()
                },
                pixelCopyHandler,
            )
            val completed = latch.await(PIXEL_COPY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (completed && copyStatus == PixelCopy.SUCCESS) {
                bitmap.asImageBitmap()
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }
}
