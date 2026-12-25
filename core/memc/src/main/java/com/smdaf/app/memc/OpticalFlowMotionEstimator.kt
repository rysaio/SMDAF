package com.smdaf.app.memc

import android.opengl.GLES30
import android.opengl.GLES31

/** 五级双向光流，最细两级执行亚像素拟合和 5×5 双边滤波。 */
internal class OpticalFlowMotionEstimator {

    private var progPyrBase = 0
    private var progPyrDown = 0
    private var progSceneCut = 0
    private var progFlowEst = 0
    private var progFlowFilter = 0

    private var locPyrBaseDstSize = -1
    private var locPyrDownDstSize = -1
    private var locSceneCutCoarseSize = -1
    private var locFlowLevelSize = -1
    private var locFlowHasCoarse = -1
    private var locFlowSearchRadius = -1
    private var locFlowSubpixel = -1
    private var locFilterLevelSize = -1
    private var locFilterRadius = -1
    private var locFilterComputeOcclusion = -1

    private var programsReady = false
    private var configuredVideoW = 0
    private var configuredVideoH = 0
    private var dimensions = FlowDimensions(0, 0, 0)
    private var levelWidths = IntArray(0)
    private var levelHeights = IntArray(0)

    private var pyrPrev = IntArray(0)
    private var pyrCurr = IntArray(0)
    private var flowRaw = IntArray(0)
    private var flowSmooth = IntArray(0)
    private var occlusionTex = 0
    private var sceneMetaTex = 0
    private var hasPrevPyramid = false

    val flowWidth: Int get() = dimensions.width
    val flowHeight: Int get() = dimensions.height
    val flowTextureId: Int get() = flowSmooth.firstOrNull() ?: 0
    val occlusionTextureId: Int get() = occlusionTex
    val sceneMetaTextureId: Int get() = sceneMetaTex

    fun ensureConfigured(
        videoWidth: Int,
        videoHeight: Int,
    ): Boolean {
        if (videoWidth <= 0 || videoHeight <= 0) return false
        if (!programsReady && !initPrograms()) return false
        if (configuredVideoW == videoWidth &&
            configuredVideoH == videoHeight &&
            flowSmooth.isNotEmpty()
        ) {
            return true
        }
        releaseTextures()
        val dims = computeFlowResolution(videoWidth, videoHeight)
        dimensions = dims
        configuredVideoW = videoWidth
        configuredVideoH = videoHeight

        val levels = dims.pyramidLevels
        levelWidths = IntArray(levels)
        levelHeights = IntArray(levels)
        pyrPrev = IntArray(levels)
        pyrCurr = IntArray(levels)
        flowRaw = IntArray(levels)
        flowSmooth = IntArray(levels)

        var w = dims.width
        var h = dims.height
        for (i in 0 until levels) {
            levelWidths[i] = w
            levelHeights[i] = h
            pyrPrev[i] = createStorageTextureRgba16f(w, h)
            pyrCurr[i] = createStorageTextureRgba16f(w, h)
            flowRaw[i] = createStorageTextureRgba16f(w, h)
            flowSmooth[i] = createStorageTextureRgba16f(w, h)
            w = (w / 2).coerceAtLeast(4)
            h = (h / 2).coerceAtLeast(4)
        }
        occlusionTex = createStorageTextureRgba16f(dims.width, dims.height)
        sceneMetaTex = createStorageTextureRgba16f(1, 1)
        hasPrevPyramid = false
        return true
    }

    fun onFramePair(
        prevFrameTexId: Int,
        currFrameTexId: Int,
        isFirstFrame: Boolean,
    ): Boolean {
        if (!programsReady || flowSmooth.isEmpty() || currFrameTexId == 0) return false

        val tmp = pyrPrev
        pyrPrev = pyrCurr
        pyrCurr = tmp

        buildPyramidForFrame(currFrameTexId, pyrCurr)

        if (isFirstFrame || !hasPrevPyramid || prevFrameTexId == 0) {
            hasPrevPyramid = true
            return false
        }

        val levels = dimensions.pyramidLevels
        val top = levels - 1

        dispatchSceneCut(pyrPrev[top], pyrCurr[top], levelWidths[top], levelHeights[top])

        for (level in top downTo 0) {
            val lw = levelWidths[level]
            val lh = levelHeights[level]
            val hasCoarse = level < top
            val coarseTex = if (hasCoarse) flowSmooth[level + 1] else flowSmooth[level]
            val searchRadius = when {
                level >= top - 1 -> 4
                level == 1 -> 3
                else -> 2
            }
            val subpixel = if (level <= 1) 1 else 0

            dispatchFlowEstimate(
                prevPyrTex = pyrPrev[level],
                currPyrTex = pyrCurr[level],
                coarseFlowTex = coarseTex,
                dstFlowTex = flowRaw[level],
                width = lw,
                height = lh,
                hasCoarse = hasCoarse,
                searchRadius = searchRadius,
                subpixel = subpixel,
            )

            val isFinest = level == 0
            val filterRadius = if (level <= 1) 2 else 1
            dispatchFlowFilter(
                rawFlowTex = flowRaw[level],
                prevPyrTex = pyrPrev[level],
                currPyrTex = pyrCurr[level],
                dstFlowTex = flowSmooth[level],
                width = lw,
                height = lh,
                filterRadius = filterRadius,
                computeOcclusion = isFinest,
            )
        }
        return true
    }

    fun resetHistory() {
        hasPrevPyramid = false
    }

    fun release() {
        releaseTextures()
        deleteProgram(progPyrBase)
        deleteProgram(progPyrDown)
        deleteProgram(progSceneCut)
        deleteProgram(progFlowEst)
        deleteProgram(progFlowFilter)
        progPyrBase = 0
        progPyrDown = 0
        progSceneCut = 0
        progFlowEst = 0
        progFlowFilter = 0
        programsReady = false
        configuredVideoW = 0
        configuredVideoH = 0
        dimensions = FlowDimensions(0, 0, 0)
        hasPrevPyramid = false
    }

    private fun initPrograms(): Boolean {
        progPyrBase = GlslMemcShaders.linkComputeProgram(GlslMemcShaders.PYRAMID_BASE_COMPUTE, "pyr_base")
        progPyrDown = GlslMemcShaders.linkComputeProgram(GlslMemcShaders.PYRAMID_DOWN_COMPUTE, "pyr_down")
        progSceneCut = GlslMemcShaders.linkComputeProgram(GlslMemcShaders.SCENE_CUT_COMPUTE, "scene_cut")
        progFlowEst = GlslMemcShaders.linkComputeProgram(GlslMemcShaders.FLOW_ESTIMATE_COMPUTE, "flow_est")
        progFlowFilter = GlslMemcShaders.linkComputeProgram(GlslMemcShaders.FLOW_FILTER_OCCLUSION_COMPUTE, "flow_filter")
        if (progPyrBase == 0 || progPyrDown == 0 || progSceneCut == 0 || progFlowEst == 0 || progFlowFilter == 0) {
            release()
            return false
        }
        locPyrBaseDstSize = GLES30.glGetUniformLocation(progPyrBase, "uDstSize")
        locPyrDownDstSize = GLES30.glGetUniformLocation(progPyrDown, "uDstSize")
        locSceneCutCoarseSize = GLES30.glGetUniformLocation(progSceneCut, "uCoarseSize")
        locFlowLevelSize = GLES30.glGetUniformLocation(progFlowEst, "uLevelSize")
        locFlowHasCoarse = GLES30.glGetUniformLocation(progFlowEst, "uHasCoarse")
        locFlowSearchRadius = GLES30.glGetUniformLocation(progFlowEst, "uSearchRadius")
        locFlowSubpixel = GLES30.glGetUniformLocation(progFlowEst, "uSubpixel")
        locFilterLevelSize = GLES30.glGetUniformLocation(progFlowFilter, "uLevelSize")
        locFilterRadius = GLES30.glGetUniformLocation(progFlowFilter, "uFilterRadius")
        locFilterComputeOcclusion = GLES30.glGetUniformLocation(progFlowFilter, "uComputeOcclusion")
        programsReady = true
        return true
    }

    private fun buildPyramidForFrame(srcFrameTex: Int, dstPyr: IntArray) {
        val w0 = levelWidths[0]
        val h0 = levelHeights[0]
        GLES30.glUseProgram(progPyrBase)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, srcFrameTex)
        GLES31.glBindImageTexture(0, dstPyr[0], 0, false, 0, GLES31.GL_WRITE_ONLY, GLES30.GL_RGBA16F)
        GLES30.glUniform2i(locPyrBaseDstSize, w0, h0)
        GLES31.glDispatchCompute(divUp(w0, 16), divUp(h0, 16), 1)
        GLES31.glMemoryBarrier(COMPUTE_TO_TEX_BARRIER)

        GLES30.glUseProgram(progPyrDown)
        for (i in 1 until dstPyr.size) {
            val wi = levelWidths[i]
            val hi = levelHeights[i]
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, dstPyr[i - 1])
            GLES31.glBindImageTexture(0, dstPyr[i], 0, false, 0, GLES31.GL_WRITE_ONLY, GLES30.GL_RGBA16F)
            GLES30.glUniform2i(locPyrDownDstSize, wi, hi)
            GLES31.glDispatchCompute(divUp(wi, 16), divUp(hi, 16), 1)
            GLES31.glMemoryBarrier(COMPUTE_TO_TEX_BARRIER)
        }
    }

    private fun dispatchSceneCut(prevCoarse: Int, currCoarse: Int, width: Int, height: Int) {
        GLES30.glUseProgram(progSceneCut)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, prevCoarse)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, currCoarse)
        GLES31.glBindImageTexture(0, sceneMetaTex, 0, false, 0, GLES31.GL_WRITE_ONLY, GLES30.GL_RGBA16F)
        GLES30.glUniform2i(locSceneCutCoarseSize, width, height)
        GLES31.glDispatchCompute(1, 1, 1)
        GLES31.glMemoryBarrier(COMPUTE_TO_TEX_BARRIER)
    }

    private fun dispatchFlowEstimate(
        prevPyrTex: Int,
        currPyrTex: Int,
        coarseFlowTex: Int,
        dstFlowTex: Int,
        width: Int,
        height: Int,
        hasCoarse: Boolean,
        searchRadius: Int,
        subpixel: Int,
    ) {
        GLES30.glUseProgram(progFlowEst)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, prevPyrTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, currPyrTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, coarseFlowTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sceneMetaTex)
        GLES31.glBindImageTexture(0, dstFlowTex, 0, false, 0, GLES31.GL_WRITE_ONLY, GLES30.GL_RGBA16F)
        GLES30.glUniform2i(locFlowLevelSize, width, height)
        GLES30.glUniform1i(locFlowHasCoarse, if (hasCoarse) 1 else 0)
        GLES30.glUniform1i(locFlowSearchRadius, searchRadius)
        GLES30.glUniform1i(locFlowSubpixel, subpixel)
        GLES31.glDispatchCompute(divUp(width, 16), divUp(height, 16), 1)
        GLES31.glMemoryBarrier(COMPUTE_TO_TEX_BARRIER)
    }

    private fun dispatchFlowFilter(
        rawFlowTex: Int,
        prevPyrTex: Int,
        currPyrTex: Int,
        dstFlowTex: Int,
        width: Int,
        height: Int,
        filterRadius: Int,
        computeOcclusion: Boolean,
    ) {
        GLES30.glUseProgram(progFlowFilter)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, rawFlowTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, prevPyrTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, currPyrTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sceneMetaTex)
        GLES31.glBindImageTexture(0, dstFlowTex, 0, false, 0, GLES31.GL_WRITE_ONLY, GLES30.GL_RGBA16F)
        if (computeOcclusion) {
            GLES31.glBindImageTexture(1, occlusionTex, 0, false, 0, GLES31.GL_WRITE_ONLY, GLES30.GL_RGBA16F)
        }
        GLES30.glUniform2i(locFilterLevelSize, width, height)
        GLES30.glUniform1i(locFilterRadius, filterRadius)
        GLES30.glUniform1i(locFilterComputeOcclusion, if (computeOcclusion) 1 else 0)
        GLES31.glDispatchCompute(divUp(width, 16), divUp(height, 16), 1)
        GLES31.glMemoryBarrier(COMPUTE_TO_TEX_BARRIER)
    }

    private fun createStorageTextureRgba16f(width: Int, height: Int): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val tex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA16F, width, height)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return tex
    }

    private fun releaseTextures() {
        deleteTextures(pyrPrev)
        deleteTextures(pyrCurr)
        deleteTextures(flowRaw)
        deleteTextures(flowSmooth)
        if (occlusionTex != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(occlusionTex), 0)
            occlusionTex = 0
        }
        if (sceneMetaTex != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(sceneMetaTex), 0)
            sceneMetaTex = 0
        }
        pyrPrev = IntArray(0)
        pyrCurr = IntArray(0)
        flowRaw = IntArray(0)
        flowSmooth = IntArray(0)
        levelWidths = IntArray(0)
        levelHeights = IntArray(0)
        hasPrevPyramid = false
    }

    private fun deleteTextures(ids: IntArray) {
        if (ids.isNotEmpty()) {
            GLES30.glDeleteTextures(ids.size, ids, 0)
        }
    }

    private fun deleteProgram(program: Int) {
        if (program != 0) GLES30.glDeleteProgram(program)
    }

    private fun divUp(value: Int, group: Int): Int = (value + group - 1) / group

    companion object {
        private const val COMPUTE_TO_TEX_BARRIER =
            GLES31.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT or GLES31.GL_TEXTURE_FETCH_BARRIER_BIT
    }
}
