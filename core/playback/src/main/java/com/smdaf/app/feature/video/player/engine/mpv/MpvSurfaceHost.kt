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
 * libmpv 专用视频输出表面宿主：
 * - 主播与全屏使用 `SurfaceView` 直连 `ANativeWindow`（低延迟 + libplacebo 高画质渲染）；
 * - 悬浮圆角小窗与收起过渡使用 `TextureView`（安全封装并释放 `Surface(surfaceTexture)`）；
 * - 严格按 `surfaceToken` 守卫离场回调，避免 SurfaceView ↔ TextureView 交接时旧视图误解绑新表面。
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

    val hasAttachedSurface: Boolean
        get() = activeToken != null

    private val movableSurface: @Composable (Modifier) -> Unit = movableContentOf { modifier ->
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(
                        object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                attachInternal(
                                    token = this@apply,
                                    surface = holder.surface,
                                    width = width,
                                    height = height,
                                    surfaceView = this@apply,
                                    textureView = null,
                                    ownedTextureSurface = null,
                                )
                            }

                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                if (activeToken === this@apply && width > 0 && height > 0) {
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
                            if (activeToken === this@apply && width > 0 && height > 0) {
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
        onSurfaceAttached(surface, width, height)
    }

    private fun detachInternal(token: Any) {
        if (activeToken !== token) return
        activeToken = null
        activeSurfaceView = null
        activeTextureView = null
        val owned = activeTextureSurface
        activeTextureSurface = null
        onSurfaceDetached()
        owned?.release()
    }
}
