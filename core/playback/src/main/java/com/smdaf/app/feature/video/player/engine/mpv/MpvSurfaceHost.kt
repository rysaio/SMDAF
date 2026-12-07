package com.smdaf.app.feature.video.player.engine.mpv

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.movableContentOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.viewinterop.AndroidView
import com.smdaf.app.feature.video.player.host.SurfaceFrameCapture

/**
 * libmpv 双表面视频输出宿主：
 * - 稳态详情页与全屏使用 `SurfaceView`（HWC 硬件合成直出，保留原始色彩、10-bit 链路与系统画质增强）；
 * - 过渡动画、悬浮小窗与隐藏防穿帮态切回 `TextureView`；
 * - 严格按 `activeToken` 守卫离场回调，并对尺寸回调去重，避免无效重设 `android-surface-size`。
 */
internal class MpvSurfaceHost(
    private val onSurfaceAttached: (surface: Surface, width: Int, height: Int) -> Unit,
    private val onSurfaceResized: (width: Int, height: Int) -> Unit,
    private val onSurfaceDetached: () -> Unit,
) {
    private var activeToken: Any? = null
    private var activeSurfaceView: SurfaceView? = null
    private var activeTextureView: TextureView? = null
    private var activeTextureSurface: Surface? = null
    private var lastWidth: Int = 0
    private var lastHeight: Int = 0

    val hasAttachedSurface: Boolean
        get() = activeToken != null

    private val movableSurface: @Composable (Modifier) -> Unit = movableContentOf { modifier ->
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(
                        object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                val w = width
                                val h = height
                                if (w > 0 && h > 0) {
                                    attachInternal(
                                        token = this@apply,
                                        surface = holder.surface,
                                        width = w,
                                        height = h,
                                        surfaceView = this@apply,
                                        textureView = null,
                                        ownedTextureSurface = null,
                                    )
                                }
                            }

                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                if (width <= 0 || height <= 0) return
                                if (activeToken !== this@apply) {
                                    attachInternal(
                                        token = this@apply,
                                        surface = holder.surface,
                                        width = width,
                                        height = height,
                                        surfaceView = this@apply,
                                        textureView = null,
                                        ownedTextureSurface = null,
                                    )
                                } else if (width != lastWidth || height != lastHeight) {
                                    lastWidth = width
                                    lastHeight = height
                                    onSurfaceResized(width, height)
                                }
                            }

                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                detachInternal(this@apply)
                            }
                        },
                    )
                }
            },
            onRelease = { view -> detachInternal(view) },
            modifier = modifier,
        )
    }

    private val movableTexture: @Composable (Modifier) -> Unit = movableContentOf { modifier ->
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    isOpaque = true
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                            val surface = Surface(texture)
                            attachInternal(
                                token = this@apply,
                                surface = surface,
                                width = width,
                                height = height,
                                surfaceView = null,
                                textureView = this@apply,
                                ownedTextureSurface = surface,
                            )
                        }

                        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
                            if (activeToken === this@apply &&
                                width > 0 &&
                                height > 0 &&
                                (width != lastWidth || height != lastHeight)
                            ) {
                                lastWidth = width
                                lastHeight = height
                                onSurfaceResized(width, height)
                            }
                        }

                        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                            detachInternal(this@apply)
                            return true
                        }

                        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                    }
                }
            },
            onRelease = { view -> detachInternal(view) },
            modifier = modifier,
        )
    }

    @Composable
    fun Render(modifier: Modifier, useTextureView: Boolean) {
        if (useTextureView) {
            movableTexture(modifier)
        } else {
            movableSurface(modifier)
        }
    }

    fun captureCurrentFrame(hasRenderedFirstFrame: Boolean): ImageBitmap? =
        SurfaceFrameCapture.capture(
            hasRenderedFirstFrame = hasRenderedFirstFrame,
            surfaceView = activeSurfaceView,
            textureView = activeTextureView,
        )

    fun detachAll() {
        val token = activeToken ?: return
        detachInternal(token)
    }

    private fun attachInternal(
        token: Any,
        surface: Surface,
        width: Int,
        height: Int,
        surfaceView: SurfaceView?,
        textureView: TextureView?,
        ownedTextureSurface: Surface?,
    ) {
        if (!surface.isValid) {
            ownedTextureSurface?.release()
            return
        }
        val previousToken = activeToken
        if (previousToken != null && previousToken !== token) {
            detachInternal(previousToken)
        }
        activeToken = token
        activeSurfaceView = surfaceView
        activeTextureView = textureView
        activeTextureSurface = ownedTextureSurface
        lastWidth = width
        lastHeight = height
        onSurfaceAttached(surface, width, height)
    }

    private fun detachInternal(token: Any) {
        if (activeToken !== token) return
        activeToken = null
        activeSurfaceView = null
        activeTextureView = null
        lastWidth = 0
        lastHeight = 0
        val owned = activeTextureSurface
        activeTextureSurface = null
        onSurfaceDetached()
        owned?.release()
    }
}
