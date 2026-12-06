package com.smdaf.app.feature.video.player.engine.mpv

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.movableContentOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.viewinterop.AndroidView
import com.smdaf.app.feature.video.player.host.SurfaceFrameCapture

/**
 * libmpv 专用单表面视频输出宿主：
 * - 统一采用常驻 `TextureView`（配合根舞台 `SharedPlayerSurfaceHost` 贯穿详情页、全屏与悬浮小窗），
 *   避免 SurfaceView ↔ TextureView 互切触发 `vo=null` / EGL 重建及短时 A/V 重同步回跳；
 * - 严格按 `activeToken` 守卫离场回调，并对尺寸回调去重，避免动画期间无意义重设 `android-surface-size`。
 */
internal class MpvSurfaceHost(
    private val onSurfaceAttached: (surface: Surface, width: Int, height: Int) -> Unit,
    private val onSurfaceResized: (width: Int, height: Int) -> Unit,
    private val onSurfaceDetached: () -> Unit,
) {
    private var activeToken: Any? = null
    private var activeTextureView: TextureView? = null
    private var activeTextureSurface: Surface? = null
    private var lastWidth: Int = 0
    private var lastHeight: Int = 0

    val hasAttachedSurface: Boolean
        get() = activeToken != null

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
    fun Render(modifier: Modifier, @Suppress("UNUSED_PARAMETER") useTextureView: Boolean) {
        movableTexture(modifier)
    }

    fun captureCurrentFrame(hasRenderedFirstFrame: Boolean): ImageBitmap? =
        SurfaceFrameCapture.capture(
            hasRenderedFirstFrame = hasRenderedFirstFrame,
            surfaceView = null,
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
        textureView: TextureView,
        ownedTextureSurface: Surface,
    ) {
        if (!surface.isValid) {
            ownedTextureSurface.release()
            return
        }
        val previousToken = activeToken
        if (previousToken != null && previousToken !== token) {
            detachInternal(previousToken)
        }
        activeToken = token
        activeTextureView = textureView
        activeTextureSurface = ownedTextureSurface
        lastWidth = width
        lastHeight = height
        onSurfaceAttached(surface, width, height)
    }

    private fun detachInternal(token: Any) {
        if (activeToken !== token) return
        activeToken = null
        activeTextureView = null
        lastWidth = 0
        lastHeight = 0
        val owned = activeTextureSurface
        activeTextureSurface = null
        onSurfaceDetached()
        owned?.release()
    }
}
