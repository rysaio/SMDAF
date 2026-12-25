package com.smdaf.app.memc

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import com.smdaf.app.domain.FrameInterpolationBackend
import com.smdaf.app.domain.FrameInterpolationMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 独立 GPU 零拷贝 MEMC 60fps 渲染管线（Media3 / 任意解码器 Surface 通用）：
 * - 独立高优先级 GL 线程（`THREAD_PRIORITY_URGENT_DISPLAY`）承载 EGL 1.4 / OpenGL ES 3.1+ 上下文与 `Choreographer`；
 * - 解码端输出至内部 `SurfaceTexture`（`GL_TEXTURE_EXTERNAL_OES`），零 CPU 拷贝 Blit 至双全分辨率 `GL_RGBA8` 纹理槽；
 * - 支持运行中无缝热切换 [FrameInterpolationBackend]（经 [FrameInterpolationBackendRegistry] 创建对应估算器），无需重建 EGL 上下文；
 * - 提供 [detachOutputSurfaceSync] 同步销毁窗口 `EGLSurface`，严格遵守 Android `ANativeWindow` 单生产者约束。
 */
class MemcEglRenderer(
    initialBackend: FrameInterpolationBackend = FrameInterpolationBackend.OPTICAL_FLOW_GPU,
    private val onTelemetry: ((FrameInterpolationTelemetry) -> Unit)? = null,
    private val onFatalFallback: (reason: String) -> Unit = {},
) {
    private val thread = HandlerThread("smdaf-memc-gl", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
    private val glHandler = Handler(thread.looper)

    private val mutableTelemetry = MutableStateFlow(FrameInterpolationTelemetry(backend = initialBackend))
    val telemetry: StateFlow<FrameInterpolationTelemetry> = mutableTelemetry.asStateFlow()

    @Volatile
    private var released = false

    @Volatile
    private var initializedOk = false

    @Volatile
    private var decoderInputSurface: Surface? = null

    val inputSurface: Surface?
        get() = decoderInputSurface

    val isInitialized: Boolean
        get() = initializedOk && !released && decoderInputSurface?.isValid == true

    // 以下字段仅在 GL 线程读写
    private var activeBackend: FrameInterpolationBackend = initialBackend
    private var estimator: MotionFlowEstimator = FrameInterpolationBackendRegistry.create(initialBackend)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglConfig: EGLConfig? = null
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var pbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var windowSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var attachedOutputSurface: Surface? = null
    private var outputWidth = 0
    private var outputHeight = 0

    private var oesTexId = 0
    private var surfaceTexture: SurfaceTexture? = null
    private val stMatrix = FloatArray(16)

    private var frameWidth = 0
    private var frameHeight = 0
    private val frameTexIds = IntArray(2)
    private val frameFbos = IntArray(2)
    private var currSlot = 0
    private var prevSlot = 1
    private var hasAnyFrame = false

    private var progOesBlit = 0
    private var locOesTexMatrix = -1
    private var locOesTex = -1

    private var progWarp = 0
    private var locWarpPrev = -1
    private var locWarpCurr = -1
    private var locWarpFlow = -1
    private var locWarpOcc = -1
    private var locWarpScene = -1
    private var locWarpAlpha = -1
    private var locWarpPassthrough = -1
    private var locWarpInvFlowSize = -1

    private var quadVao = 0
    private var quadVbo = 0

    private val pacer = MemcFramePacer(MEMC_TARGET_OUTPUT_FPS)
    private val temporalSync = MemcTemporalSyncController(pacer)
    private var mode: FrameInterpolationMode = FrameInterpolationMode.BALANCED
    private var hudEnabled = false
    private var playbackSpeed = 1f
    private var isPlaying = false
    private var isBuffering = false
    private var hintSourceFps = 0f
    private var lastFlowDispatchMs = 0f
    private var lastPresentMs = 0f
    private var renderedFramesInWindow = 0
    private var lastTelemetryPublishNs = 0L
    private var measuredOutputFps = 0f

    private var choreographer: Choreographer? = null
    private var vsyncScheduled = false
    private val vsyncCallback = Choreographer.FrameCallback { frameTimeNanos ->
        vsyncScheduled = false
        onVsync(frameTimeNanos)
    }

    fun initializeSync(timeoutMs: Long = 1_500L): Boolean {
        if (released) return false
        if (initializedOk) return true
        val latch = CountDownLatch(1)
        glHandler.post {
            try {
                initializedOk = initGlOnThread()
            } catch (t: Throwable) {
                Log.w(TAG, "MEMC GL init exception", t)
                initializedOk = false
                cleanupGlOnThread()
                onFatalFallback("GLES初始化失败")
            } finally {
                latch.countDown()
            }
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return initializedOk
    }

    fun attachOutputSurface(surface: Surface, width: Int, height: Int) {
        if (released || !surface.isValid || width <= 0 || height <= 0) return
        glHandler.post {
            if (released || !initializedOk || !surface.isValid) return@post
            if (attachedOutputSurface === surface && windowSurface != EGL14.EGL_NO_SURFACE) {
                outputWidth = width
                outputHeight = height
                renderImmediateIfReady()
                return@post
            }
            destroyWindowSurfaceOnThread()
            val config = eglConfig ?: return@post
            val attrs = intArrayOf(EGL14.EGL_NONE)
            val created = EGL14.eglCreateWindowSurface(eglDisplay, config, surface, attrs, 0)
            if (created == null || created == EGL14.EGL_NO_SURFACE) {
                val err = EGL14.eglGetError()
                Log.w(TAG, "eglCreateWindowSurface failed: 0x${err.toString(16)}")
                onFatalFallback("EGL表面创建失败")
                return@post
            }
            windowSurface = created
            attachedOutputSurface = surface
            outputWidth = width
            outputHeight = height
            applySurfaceFrameRate(surface, MEMC_TARGET_OUTPUT_FPS)
            renderImmediateIfReady()
            scheduleVsyncIfNeeded()
        }
    }

    fun resizeOutputSurface(width: Int, height: Int) {
        if (released || width <= 0 || height <= 0) return
        glHandler.post {
            if (released || !initializedOk) return@post
            outputWidth = width
            outputHeight = height
            renderImmediateIfReady()
        }
    }

    fun detachOutputSurfaceSync(timeoutMs: Long = 250L) {
        if (released) return
        val latch = CountDownLatch(1)
        val posted = glHandler.post {
            try {
                cancelVsyncOnThread()
                destroyWindowSurfaceOnThread()
            } finally {
                latch.countDown()
            }
        }
        if (posted) {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        }
    }

    fun updatePlaybackParams(
        mode: FrameInterpolationMode,
        backend: FrameInterpolationBackend,
        hudEnabled: Boolean,
        playbackSpeed: Float,
        isPlaying: Boolean,
        isBuffering: Boolean,
        sourceFps: Float,
    ) {
        if (released) return
        glHandler.post {
            if (released || !initializedOk) return@post
            val backendChanged = activeBackend != backend
            val modeChanged = this.mode != mode
            this.mode = mode
            this.hudEnabled = hudEnabled
            this.playbackSpeed = playbackSpeed
            this.isPlaying = isPlaying
            this.isBuffering = isBuffering
            if (sourceFps.isFinite() && sourceFps > 0f) {
                this.hintSourceFps = sourceFps
            }
            if (backendChanged) {
                makeContextCurrentOnThread()
                estimator.release()
                activeBackend = backend
                estimator = FrameInterpolationBackendRegistry.create(backend)
                temporalSync.invalidateAll()
                if (frameWidth > 0 && frameHeight > 0 && mode != FrameInterpolationMode.OFF) {
                    if (!estimator.ensureConfigured(frameWidth, frameHeight, mode)) {
                        onFatalFallback("补帧方案切换失败")
                        return@post
                    }
                }
            } else if (modeChanged && frameWidth > 0 && frameHeight > 0 && mode != FrameInterpolationMode.OFF) {
                makeContextCurrentOnThread()
                estimator.ensureConfigured(frameWidth, frameHeight, mode)
                estimator.resetHistory()
                temporalSync.invalidateAll()
            }
            if (temporalSync.onRuntimeConfigChanged(
                    modeChanged = modeChanged,
                    backendChanged = backendChanged,
                    playbackSpeed = playbackSpeed,
                    isPlaying = isPlaying,
                    isBuffering = isBuffering,
                )
            ) {
                estimator.resetHistory()
            }
            if (isPlaying && !isBuffering) {
                scheduleVsyncIfNeeded()
            } else {
                renderImmediateIfReady()
            }
            if (!hudEnabled) {
                val cleared = FrameInterpolationTelemetry(backend = activeBackend)
                mutableTelemetry.value = cleared
                onTelemetry?.invoke(cleared)
            }
        }
    }

    fun updateVideoSize(width: Int, height: Int) {
        if (released || width <= 0 || height <= 0) return
        glHandler.post {
            if (released || !initializedOk) return@post
            makeContextCurrentOnThread()
            ensureFrameBuffersOnThread(width, height)
        }
    }

    fun resetHistory() {
        if (released) return
        glHandler.post {
            if (released || !initializedOk) return@post
            temporalSync.invalidateAll()
            estimator.resetHistory()
            hasAnyFrame = false
        }
    }

    fun release() {
        if (released) return
        released = true
        val latch = CountDownLatch(1)
        val posted = glHandler.post {
            try {
                cancelVsyncOnThread()
                cleanupGlOnThread()
            } finally {
                latch.countDown()
            }
        }
        if (posted) {
            latch.await(400L, TimeUnit.MILLISECONDS)
        }
        thread.quitSafely()
    }

    private fun initGlOnThread(): Boolean {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
            onFatalFallback("无可用EGL显示")
            return false
        }
        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            onFatalFallback("EGL初始化失败")
            return false
        }
        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
            numConfigs[0] <= 0 || configs[0] == null
        ) {
            onFatalFallback("不支持GLES3配置")
            return false
        }
        val chosenConfig = configs[0]!!
        eglConfig = chosenConfig

        val ctxAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 3,
            EGL14.EGL_NONE,
        )
        eglContext = EGL14.eglCreateContext(eglDisplay, chosenConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) {
            onFatalFallback("EGL上下文创建失败")
            return false
        }

        val pbufferAttribs = intArrayOf(
            EGL14.EGL_WIDTH, 1,
            EGL14.EGL_HEIGHT, 1,
            EGL14.EGL_NONE,
        )
        pbufferSurface = EGL14.eglCreatePbufferSurface(eglDisplay, chosenConfig, pbufferAttribs, 0)
        if (pbufferSurface == EGL14.EGL_NO_SURFACE ||
            !EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)
        ) {
            onFatalFallback("EGL离屏表面绑定失败")
            return false
        }

        val glesVersion = GLES30.glGetString(GLES30.GL_VERSION).orEmpty()
        if (!supportsGles31(glesVersion)) {
            Log.w(TAG, "Device GLES version too low for MEMC compute shaders: $glesVersion")
            onFatalFallback("GLES不支持")
            return false
        }

        progOesBlit = GlslMemcShaders.linkGraphicsProgram(
            GlslMemcShaders.OES_BLIT_VERTEX,
            GlslMemcShaders.OES_BLIT_FRAGMENT,
            "oes_blit",
        )
        progWarp = GlslMemcShaders.linkGraphicsProgram(
            GlslMemcShaders.FULLSCREEN_VERTEX,
            GlslMemcShaders.WARP_PRESENT_FRAGMENT,
            "warp_present",
        )
        if (progOesBlit == 0 || progWarp == 0) {
            onFatalFallback("着色器编译失败")
            return false
        }

        locOesTexMatrix = GLES30.glGetUniformLocation(progOesBlit, "uTexMatrix")
        locOesTex = GLES30.glGetUniformLocation(progOesBlit, "uOesTex")

        locWarpPrev = GLES30.glGetUniformLocation(progWarp, "uPrevFrame")
        locWarpCurr = GLES30.glGetUniformLocation(progWarp, "uCurrFrame")
        locWarpFlow = GLES30.glGetUniformLocation(progWarp, "uFlowTex")
        locWarpOcc = GLES30.glGetUniformLocation(progWarp, "uOcclusionTex")
        locWarpScene = GLES30.glGetUniformLocation(progWarp, "uSceneMeta")
        locWarpAlpha = GLES30.glGetUniformLocation(progWarp, "uAlpha")
        locWarpPassthrough = GLES30.glGetUniformLocation(progWarp, "uPassthrough")
        locWarpInvFlowSize = GLES30.glGetUniformLocation(progWarp, "uInvFlowSize")

        initQuadVaoOnThread()
        initOesInputOnThread()
        choreographer = Choreographer.getInstance()
        return true
    }

    private fun initQuadVaoOnThread() {
        val vertices = floatArrayOf(
            -1f, -1f, 0f, 0f,
            1f, -1f, 1f, 0f,
            -1f, 1f, 0f, 1f,
            1f, 1f, 1f, 1f,
        )
        val buf: FloatBuffer = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(vertices)
        buf.position(0)

        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        quadVao = vaos[0]
        quadVbo = vbos[0]

        GLES30.glBindVertexArray(quadVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertices.size * 4, buf, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, 8)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindVertexArray(0)
    }

    private fun initOesInputOnThread() {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        oesTexId = ids[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

        val st = SurfaceTexture(oesTexId)
        st.setOnFrameAvailableListener({ onDecoderFrameAvailable() }, glHandler)
        surfaceTexture = st
        decoderInputSurface = Surface(st)
    }

    private fun ensureFrameBuffersOnThread(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        if (frameWidth == width && frameHeight == height && frameTexIds[0] != 0) return
        releaseFrameBuffersOnThread()
        frameWidth = width
        frameHeight = height
        GLES30.glGenTextures(2, frameTexIds, 0)
        GLES30.glGenFramebuffers(2, frameFbos, 0)
        for (i in 0 until 2) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, frameTexIds[i])
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, width, height)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frameFbos[i])
            GLES30.glFramebufferTexture2D(
                GLES30.GL_FRAMEBUFFER,
                GLES30.GL_COLOR_ATTACHMENT0,
                GLES30.GL_TEXTURE_2D,
                frameTexIds[i],
                0,
            )
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        temporalSync.invalidateAll()
        estimator.resetHistory()
        hasAnyFrame = false
        if (mode != FrameInterpolationMode.OFF) {
            if (!estimator.ensureConfigured(width, height, mode)) {
                onFatalFallback("光流管线初始化失败")
            }
        }
    }

    private fun onDecoderFrameAvailable() {
        if (released || !initializedOk) return
        val st = surfaceTexture ?: return
        makeContextCurrentOnThread()
        try {
            st.updateTexImage()
            st.getTransformMatrix(stMatrix)
        } catch (t: Throwable) {
            Log.w(TAG, "updateTexImage failed", t)
            return
        }

        val targetW = frameWidth.takeIf { it > 0 } ?: outputWidth.takeIf { it > 0 } ?: 1280
        val targetH = frameHeight.takeIf { it > 0 } ?: outputHeight.takeIf { it > 0 } ?: 720
        ensureFrameBuffersOnThread(targetW, targetH)
        if (frameTexIds[0] == 0) return

        val ptsNs = st.timestamp
        val arrivalNs = System.nanoTime()

        val oldCurr = currSlot
        currSlot = prevSlot
        prevSlot = oldCurr

        blitOesToFrameSlot(currSlot)
        hasAnyFrame = true

        val action = temporalSync.onNewSourceFrame(
            ptsNs = ptsNs,
            arrivalNs = arrivalNs,
            hintSourceFps = hintSourceFps,
            playbackSpeed = playbackSpeed,
            isPlaying = isPlaying,
            isBuffering = isBuffering,
        )
        when (action) {
            MemcFrameAction.PASSTHROUGH_ONLY -> {
                estimator.resetHistory()
                renderToWindowSurface(alpha = 1f, passthrough = true, presentTimeNs = arrivalNs)
            }
            MemcFrameAction.WARM_FIRST_FRAME -> {
                if (mode != FrameInterpolationMode.OFF && estimator.ensureConfigured(frameWidth, frameHeight, mode)) {
                    estimator.onFramePair(
                        prevFrameTexId = frameTexIds[prevSlot],
                        currFrameTexId = frameTexIds[currSlot],
                        isFirstFrame = true,
                    )
                }
                renderToWindowSurface(alpha = 1f, passthrough = true, presentTimeNs = arrivalNs)
            }
            MemcFrameAction.ESTIMATE_AND_INTERPOLATE -> {
                if (mode != FrameInterpolationMode.OFF && estimator.ensureConfigured(frameWidth, frameHeight, mode)) {
                    val metrics = estimator.onFramePair(
                        prevFrameTexId = frameTexIds[prevSlot],
                        currFrameTexId = frameTexIds[currSlot],
                        isFirstFrame = false,
                    )
                    lastFlowDispatchMs = metrics.flowDispatchMs
                    temporalSync.markFlowReady()
                } else {
                    temporalSync.invalidateAll()
                    estimator.resetHistory()
                    renderToWindowSurface(alpha = 1f, passthrough = true, presentTimeNs = arrivalNs)
                }
            }
        }
        scheduleVsyncIfNeeded()
    }

    private fun onVsync(frameTimeNanos: Long) {
        if (released || !initializedOk || windowSurface == EGL14.EGL_NO_SURFACE || !hasAnyFrame) return

        val canInterpolate = temporalSync.canInterpolateNow(
            playbackSpeed = playbackSpeed,
            isPlaying = isPlaying,
            isBuffering = isBuffering,
        )
        val passthrough = !canInterpolate

        if (pacer.shouldEmitOnVsync(frameTimeNanos)) {
            val alpha = if (passthrough) 1f else pacer.computeAlpha(frameTimeNanos)
            val presentTimeNs = frameTimeNanos + pacer.currentVsyncPeriodNs
            renderToWindowSurface(alpha = alpha, passthrough = passthrough, presentTimeNs = presentTimeNs)
            maybePublishTelemetry(frameTimeNanos, passthrough)
        }

        if (isPlaying && !pacer.isStalled) {
            scheduleVsyncIfNeeded()
        }
    }

    private fun renderImmediateIfReady() {
        if (!hasAnyFrame || windowSurface == EGL14.EGL_NO_SURFACE) return
        val canInterpolate = temporalSync.canInterpolateNow(
            playbackSpeed = playbackSpeed,
            isPlaying = isPlaying,
            isBuffering = isBuffering,
        )
        val passthrough = !canInterpolate
        val nowNs = System.nanoTime()
        val alpha = if (passthrough) 1f else pacer.computeAlpha(nowNs)
        renderToWindowSurface(alpha = alpha, passthrough = passthrough, presentTimeNs = nowNs)
    }

    private fun blitOesToFrameSlot(slotIndex: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frameFbos[slotIndex])
        GLES30.glViewport(0, 0, frameWidth, frameHeight)
        GLES30.glUseProgram(progOesBlit)
        GLES30.glUniformMatrix4fv(locOesTexMatrix, 1, false, stMatrix, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES30.glUniform1i(locOesTex, 0)
        GLES30.glBindVertexArray(quadVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun renderToWindowSurface(
        alpha: Float,
        passthrough: Boolean,
        presentTimeNs: Long,
    ) {
        if (windowSurface == EGL14.EGL_NO_SURFACE || outputWidth <= 0 || outputHeight <= 0) return
        if (!EGL14.eglMakeCurrent(eglDisplay, windowSurface, windowSurface, eglContext)) return
        val startNs = System.nanoTime()

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, outputWidth, outputHeight)
        GLES30.glUseProgram(progWarp)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, frameTexIds[prevSlot])
        GLES30.glUniform1i(locWarpPrev, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, frameTexIds[currSlot])
        GLES30.glUniform1i(locWarpCurr, 1)

        val flowReady = !passthrough &&
            estimator.flowTextureId != 0 &&
            estimator.occlusionTextureId != 0 &&
            estimator.sceneMetaTextureId != 0 &&
            estimator.flowWidth > 0 &&
            estimator.flowHeight > 0

        if (flowReady) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, estimator.flowTextureId)
            GLES30.glUniform1i(locWarpFlow, 2)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, estimator.occlusionTextureId)
            GLES30.glUniform1i(locWarpOcc, 3)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE4)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, estimator.sceneMetaTextureId)
            GLES30.glUniform1i(locWarpScene, 4)

            GLES30.glUniform2f(
                locWarpInvFlowSize,
                1f / estimator.flowWidth.toFloat(),
                1f / estimator.flowHeight.toFloat(),
            )
            GLES30.glUniform1f(locWarpPassthrough, 0f)
        } else {
            GLES30.glUniform2f(locWarpInvFlowSize, 1f, 1f)
            GLES30.glUniform1f(locWarpPassthrough, 1f)
        }

        GLES30.glUniform1f(locWarpAlpha, alpha.coerceIn(0f, 1f))
        GLES30.glBindVertexArray(quadVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)

        EGLExt.eglPresentationTimeANDROID(eglDisplay, windowSurface, presentTimeNs)
        EGL14.eglSwapBuffers(eglDisplay, windowSurface)
        lastPresentMs = (System.nanoTime() - startNs) / 1_000_000f
        renderedFramesInWindow += 1
    }

    private fun maybePublishTelemetry(nowNs: Long, passthrough: Boolean) {
        if (!hudEnabled) return
        if (lastTelemetryPublishNs == 0L) {
            lastTelemetryPublishNs = nowNs
            renderedFramesInWindow = 0
            return
        }
        val elapsedNs = nowNs - lastTelemetryPublishNs
        if (elapsedNs < TELEMETRY_INTERVAL_NS) return
        measuredOutputFps = (renderedFramesInWindow * 1_000_000_000.0 / elapsedNs.toDouble()).toFloat()
        renderedFramesInWindow = 0
        lastTelemetryPublishNs = nowNs

        val srcFps = pacer.estimatedSourceFps.takeIf { it > 0f } ?: hintSourceFps
        val bypassReason = if (passthrough) {
            resolveMemcBypassReason(
                mode = mode,
                useTextureView = false,
                isSdr = true,
                sourceFps = srcFps,
                playbackSpeed = playbackSpeed,
                isPlaying = isPlaying,
                isBuffering = isBuffering,
            )
        } else {
            ""
        }
        val snapshot = FrameInterpolationTelemetry(
            active = !passthrough,
            backend = activeBackend,
            bypassReason = bypassReason,
            sourceFps = srcFps,
            outputFps = measuredOutputFps,
            flowDispatchMs = lastFlowDispatchMs,
            presentMs = lastPresentMs,
            flowWidth = estimator.flowWidth,
            flowHeight = estimator.flowHeight,
        )
        mutableTelemetry.value = snapshot
        onTelemetry?.invoke(snapshot)
    }

    private fun scheduleVsyncIfNeeded() {
        if (released || vsyncScheduled || windowSurface == EGL14.EGL_NO_SURFACE) return
        val ch = choreographer ?: return
        vsyncScheduled = true
        ch.postFrameCallback(vsyncCallback)
    }

    private fun cancelVsyncOnThread() {
        if (!vsyncScheduled) return
        vsyncScheduled = false
        choreographer?.removeFrameCallback(vsyncCallback)
    }

    private fun makeContextCurrentOnThread() {
        val surf = if (windowSurface != EGL14.EGL_NO_SURFACE) windowSurface else pbufferSurface
        if (surf != EGL14.EGL_NO_SURFACE && eglContext != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglMakeCurrent(eglDisplay, surf, surf, eglContext)
        }
    }

    private fun destroyWindowSurfaceOnThread() {
        if (windowSurface == EGL14.EGL_NO_SURFACE) {
            attachedOutputSurface = null
            return
        }
        if (pbufferSurface != EGL14.EGL_NO_SURFACE && eglContext != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)
        } else if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        }
        EGL14.eglDestroySurface(eglDisplay, windowSurface)
        windowSurface = EGL14.EGL_NO_SURFACE
        attachedOutputSurface = null
    }

    private fun releaseFrameBuffersOnThread() {
        if (frameFbos[0] != 0 || frameFbos[1] != 0) {
            GLES30.glDeleteFramebuffers(2, frameFbos, 0)
            frameFbos[0] = 0
            frameFbos[1] = 0
        }
        if (frameTexIds[0] != 0 || frameTexIds[1] != 0) {
            GLES30.glDeleteTextures(2, frameTexIds, 0)
            frameTexIds[0] = 0
            frameTexIds[1] = 0
        }
        frameWidth = 0
        frameHeight = 0
    }

    private fun cleanupGlOnThread() {
        destroyWindowSurfaceOnThread()
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && pbufferSurface != EGL14.EGL_NO_SURFACE && eglContext != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)
        }
        decoderInputSurface?.release()
        decoderInputSurface = null
        surfaceTexture?.setOnFrameAvailableListener(null)
        surfaceTexture?.release()
        surfaceTexture = null

        estimator.release()
        releaseFrameBuffersOnThread()
        if (oesTexId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(oesTexId), 0)
            oesTexId = 0
        }
        if (quadVbo != 0) {
            GLES30.glDeleteBuffers(1, intArrayOf(quadVbo), 0)
            quadVbo = 0
        }
        if (quadVao != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(quadVao), 0)
            quadVao = 0
        }
        if (progOesBlit != 0) {
            GLES30.glDeleteProgram(progOesBlit)
            progOesBlit = 0
        }
        if (progWarp != 0) {
            GLES30.glDeleteProgram(progWarp)
            progWarp = 0
        }
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (pbufferSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, pbufferSurface)
                pbufferSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            EGL14.eglTerminate(eglDisplay)
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
        eglConfig = null
        initializedOk = false
    }

    private fun applySurfaceFrameRate(surface: Surface, fps: Float) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                surface.setFrameRate(
                    fps,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                    Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS,
                )
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                surface.setFrameRate(fps, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            }
        }
    }

    private fun supportsGles31(versionString: String): Boolean {
        val match = GLES_VERSION_REGEX.find(versionString) ?: return false
        val major = match.groupValues[1].toIntOrNull() ?: return false
        val minor = match.groupValues[2].toIntOrNull() ?: return false
        return major > 3 || (major == 3 && minor >= 1)
    }

    companion object {
        private const val TAG = "MemcEglRenderer"
        private const val TELEMETRY_INTERVAL_NS = 400_000_000L
        private val GLES_VERSION_REGEX = Regex("""OpenGL ES\s+(\d+)\.(\d+)""")
    }
}
