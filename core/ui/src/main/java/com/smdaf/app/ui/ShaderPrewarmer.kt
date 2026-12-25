package com.smdaf.app.ui

import android.content.Context
import android.graphics.BlendMode
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.core.content.edit

/**
 * Android 原生（非 Flutter）一次性离屏 Shader 预热器：
 * 仅在新安装、应用版本更新或系统 GPU 驱动指纹变化后的首次空闲帧执行一次，
 * 通过极小离屏 `HardwareRenderer` + `ImageReader` 提前触发 HWUI/Skia 编译模糊、AGSL 滤镜、
 * 圆角裁切与 `DstIn` 渐变着色器并落盘至系统持久化 `code_cache`，降低首次交互动画掉帧概率。
 */
object ShaderPrewarmer {
    private const val PREFS_NAME = "smdaf_shader_prewarm"
    private const val KEY_STAMP = "warmed_stamp"
    private const val SURFACE_SIZE = 32
    private const val WARMUP_AGSL = """
        uniform shader content;
        uniform float2 resolution;
        half4 main(float2 fragCoord) {
            half4 c = content.eval(fragCoord);
            float t = clamp(fragCoord.y / max(resolution.y, 1.0), 0.0, 1.0);
            return half4(c.rgb, c.a * mix(1.0, 0.65, t));
        }
    """

    @Volatile
    private var scheduledInProcess = false

    fun scheduleOnceOnIdle(context: Context, appVersion: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || scheduledInProcess) return
        val appContext = context.applicationContext
        val stamp = "$appVersion:${Build.FINGERPRINT}"
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_STAMP, null) == stamp) return
        scheduledInProcess = true
        Looper.myQueue().addIdleHandler {
            runCatching {
                warmUpOffscreen()
                prefs.edit { putString(KEY_STAMP, stamp) }
            }
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun warmUpOffscreen() {
        val mainHandler = Handler(Looper.getMainLooper())
        val imageReader = ImageReader.newInstance(
            SURFACE_SIZE,
            SURFACE_SIZE,
            PixelFormat.RGBA_8888,
            2,
        )
        val renderer = HardwareRenderer()
        try {
            // 立即消费并关闭缓冲帧，防止 RenderThread 队列阻塞
            imageReader.setOnImageAvailableListener({ reader ->
                runCatching { reader.acquireLatestImage()?.close() }
            }, mainHandler)
            renderer.setName("SmdafShaderPrewarmer")
            renderer.setSurface(imageReader.surface)

            val root = RenderNode("warmup_root").apply {
                setPosition(0, 0, SURFACE_SIZE, SURFACE_SIZE)
                setClipToBounds(true)
            }
            val contentNode = RenderNode("warmup_content").apply {
                setPosition(0, 0, SURFACE_SIZE, SURFACE_SIZE)
                val canvas = beginRecording(SURFACE_SIZE, SURFACE_SIZE)
                val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.DKGRAY }
                canvas.drawRoundRect(0f, 0f, SURFACE_SIZE.toFloat(), SURFACE_SIZE.toFloat(), 8f, 8f, fillPaint)
                val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        0f,
                        0f,
                        SURFACE_SIZE.toFloat(),
                        0f,
                        Color.BLACK,
                        Color.argb(10, 0, 0, 0),
                        Shader.TileMode.CLAMP,
                    )
                    blendMode = BlendMode.DST_IN
                }
                canvas.drawRect(0f, 0f, SURFACE_SIZE.toFloat(), SURFACE_SIZE.toFloat(), maskPaint)
                endRecording()
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val blurEffect = RenderEffect.createBlurEffect(24f, 24f, Shader.TileMode.CLAMP)
                val finalEffect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val shader = RuntimeShader(WARMUP_AGSL).apply {
                        setFloatUniform("resolution", SURFACE_SIZE.toFloat(), SURFACE_SIZE.toFloat())
                    }
                    RenderEffect.createChainEffect(
                        RenderEffect.createRuntimeShaderEffect(shader, "content"),
                        blurEffect,
                    )
                } else {
                    blurEffect
                }
                contentNode.setRenderEffect(finalEffect)
            }

            val rootCanvas = root.beginRecording(SURFACE_SIZE, SURFACE_SIZE)
            rootCanvas.drawRenderNode(contentNode)
            root.endRecording()

            renderer.setContentRoot(root)
            renderer.createRenderRequest()
                .setWaitForPresent(true)
                .syncAndDraw()
            runCatching { imageReader.acquireLatestImage()?.close() }
        } finally {
            runCatching { renderer.destroy() }
            runCatching { imageReader.close() }
        }
    }
}
