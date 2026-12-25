package com.smdaf.app.memc

import android.opengl.GLES30
import android.opengl.GLES31
import android.util.Log

/**
 * OpenGL ES 3.1/3.2 MEMC 补帧着色器集合：
 * - 严格遵守 GLES 3.1 强制 `image2D` 格式规范，所有 Compute 输出均使用 `rgba16f`（避免 `rg16f` 在部分驱动不兼容）；
 * - 单张 `rgba16f` 光流纹理同时打包前向光流 `.rg` 与后向光流 `.ba`，带宽减半；
 * - 切镜标志经由 `1×1 rgba16f` GPU 纹理 `uSceneMeta` 零停顿传递给光流与 Warp 阶段。
 */
object GlslMemcShaders {
    private const val TAG = "MemcShaders"

    const val FULLSCREEN_VERTEX = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
out vec2 vUv;
void main() {
    vUv = aUv;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

    const val OES_BLIT_VERTEX = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
uniform mat4 uTexMatrix;
out vec2 vUv;
void main() {
    vUv = (uTexMatrix * vec4(aUv, 0.0, 1.0)).xy;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

    const val OES_BLIT_FRAGMENT = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform samplerExternalOES uOesTex;
in vec2 vUv;
out vec4 fragColor;
void main() {
    fragColor = vec4(texture(uOesTex, vUv).rgb, 1.0);
}
"""

    const val PYRAMID_BASE_COMPUTE = """#version 310 es
layout(local_size_x = 16, local_size_y = 16, local_size_z = 1) in;
precision highp float;
precision highp sampler2D;
precision highp image2D;

layout(binding = 0) uniform sampler2D uSrcFrame;
layout(rgba16f, binding = 0) writeonly uniform image2D uDstPyr;
uniform ivec2 uDstSize;

float luma(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

void main() {
    ivec2 gid = ivec2(gl_GlobalInvocationID.xy);
    if (gid.x >= uDstSize.x || gid.y >= uDstSize.y) return;

    vec2 invSize = 1.0 / vec2(uDstSize);
    vec2 uv = (vec2(gid) + 0.5) * invSize;

    vec3 cC = texture(uSrcFrame, uv).rgb;
    float yTL = luma(texture(uSrcFrame, uv + vec2(-invSize.x, -invSize.y)).rgb);
    float yTC = luma(texture(uSrcFrame, uv + vec2(0.0, -invSize.y)).rgb);
    float yTR = luma(texture(uSrcFrame, uv + vec2(invSize.x, -invSize.y)).rgb);
    float yML = luma(texture(uSrcFrame, uv + vec2(-invSize.x, 0.0)).rgb);
    float yMR = luma(texture(uSrcFrame, uv + vec2(invSize.x, 0.0)).rgb);
    float yBL = luma(texture(uSrcFrame, uv + vec2(-invSize.x, invSize.y)).rgb);
    float yBC = luma(texture(uSrcFrame, uv + vec2(0.0, invSize.y)).rgb);
    float yBR = luma(texture(uSrcFrame, uv + vec2(invSize.x, invSize.y)).rgb);

    float yC = luma(cC);
    float gx = ((yTR + 2.0 * yMR + yBR) - (yTL + 2.0 * yML + yBL)) * 0.25;
    float gy = ((yBL + 2.0 * yBC + yBR) - (yTL + 2.0 * yTC + yTR)) * 0.25;
    float chroma = (cC.r - cC.b) * 0.5;

    imageStore(uDstPyr, gid, vec4(yC, gx, gy, chroma));
}
"""

    const val PYRAMID_DOWN_COMPUTE = """#version 310 es
layout(local_size_x = 16, local_size_y = 16, local_size_z = 1) in;
precision highp float;
precision highp sampler2D;
precision highp image2D;

layout(binding = 0) uniform sampler2D uSrcPyr;
layout(rgba16f, binding = 0) writeonly uniform image2D uDstPyr;
uniform ivec2 uDstSize;

void main() {
    ivec2 gid = ivec2(gl_GlobalInvocationID.xy);
    if (gid.x >= uDstSize.x || gid.y >= uDstSize.y) return;

    vec2 invDst = 1.0 / vec2(uDstSize);
    vec2 uv = (vec2(gid) + 0.5) * invDst;
    vec2 halfTap = invDst * 0.25;

    vec4 s0 = texture(uSrcPyr, uv + vec2(-halfTap.x, -halfTap.y));
    vec4 s1 = texture(uSrcPyr, uv + vec2( halfTap.x, -halfTap.y));
    vec4 s2 = texture(uSrcPyr, uv + vec2(-halfTap.x,  halfTap.y));
    vec4 s3 = texture(uSrcPyr, uv + vec2( halfTap.x,  halfTap.y));
    vec4 avg = (s0 + s1 + s2 + s3) * 0.25;

    float yL = texture(uSrcPyr, uv + vec2(-invDst.x, 0.0)).r;
    float yR = texture(uSrcPyr, uv + vec2( invDst.x, 0.0)).r;
    float yT = texture(uSrcPyr, uv + vec2(0.0, -invDst.y)).r;
    float yB = texture(uSrcPyr, uv + vec2(0.0,  invDst.y)).r;
    float gx = (yR - yL) * 0.5;
    float gy = (yB - yT) * 0.5;

    imageStore(uDstPyr, gid, vec4(avg.r, gx, gy, avg.a));
}
"""

    const val SCENE_CUT_COMPUTE = """#version 310 es
layout(local_size_x = 16, local_size_y = 16, local_size_z = 1) in;
precision highp float;
precision highp sampler2D;
precision highp image2D;

layout(binding = 0) uniform sampler2D uPrevCoarse;
layout(binding = 1) uniform sampler2D uCurrCoarse;
layout(rgba16f, binding = 0) writeonly uniform image2D uSceneMeta;
uniform ivec2 uCoarseSize;

shared vec2 sAccum[256];

void main() {
    uint lid = gl_LocalInvocationIndex;
    float localLumaDiff = 0.0;
    float localStructDiff = 0.0;

    for (int y = int(gl_LocalInvocationID.y); y < uCoarseSize.y; y += 16) {
        for (int x = int(gl_LocalInvocationID.x); x < uCoarseSize.x; x += 16) {
            vec2 uv = (vec2(x, y) + 0.5) / vec2(uCoarseSize);
            vec4 p = texture(uPrevCoarse, uv);
            vec4 c = texture(uCurrCoarse, uv);
            localLumaDiff += abs(p.r - c.r);
            localStructDiff += abs(p.g - c.g) + abs(p.b - c.b) + abs(p.a - c.a);
        }
    }

    float invTotal = 1.0 / max(float(uCoarseSize.x * uCoarseSize.y), 1.0);
    sAccum[lid] = vec2(localLumaDiff, localStructDiff) * invTotal;
    barrier();

    for (uint stride = 128u; stride > 0u; stride >>= 1u) {
        if (lid < stride) {
            sAccum[lid] += sAccum[lid + stride];
        }
        barrier();
    }

    if (lid == 0u) {
        float lumaMad = sAccum[0].x;
        float structDiff = sAccum[0].y;
        float isCut = (lumaMad > 0.24 || (lumaMad > 0.16 && structDiff > 0.26) || structDiff > 0.42) ? 1.0 : 0.0;
        imageStore(uSceneMeta, ivec2(0, 0), vec4(isCut, lumaMad, structDiff, 1.0));
    }
}
"""

    const val FLOW_ESTIMATE_COMPUTE = """#version 310 es
layout(local_size_x = 16, local_size_y = 16, local_size_z = 1) in;
precision highp float;
precision highp sampler2D;
precision highp image2D;

layout(binding = 0) uniform sampler2D uPrevPyr;
layout(binding = 1) uniform sampler2D uCurrPyr;
layout(binding = 2) uniform sampler2D uCoarseFlow;
layout(binding = 3) uniform sampler2D uSceneMeta;
layout(rgba16f, binding = 0) writeonly uniform image2D uDstFlow;

uniform ivec2 uLevelSize;
uniform int uHasCoarse;
uniform int uSearchRadius;
uniform int uSubpixel;

float patchCost(sampler2D srcA, sampler2D srcB, vec2 uvA, vec2 flowPx, vec2 invSize) {
    vec2 uvB = uvA + flowPx * invSize;
    float cost = 0.0;
    for (int dy = -1; dy <= 1; ++dy) {
        for (int dx = -1; dx <= 1; ++dx) {
            vec2 off = vec2(float(dx), float(dy)) * invSize;
            vec4 a = texture(srcA, uvA + off);
            vec4 b = texture(srcB, clamp(uvB + off, vec2(0.001), vec2(0.999)));
            vec4 d = abs(a - b);
            cost += d.r + 1.35 * (d.g + d.b) + 0.65 * d.a;
        }
    }
    return cost + 0.003 * dot(flowPx, flowPx);
}

vec2 refineDirection(
    sampler2D srcA,
    sampler2D srcB,
    vec2 uv,
    vec2 initFlow,
    vec2 invSize,
    int radius,
    int doSubpixel
) {
    vec2 bestFlow = initFlow;
    float bestCost = patchCost(srcA, srcB, uv, bestFlow, invSize);

    if (radius >= 3) {
        for (int dy = -radius; dy <= radius; dy += 2) {
            for (int dx = -radius; dx <= radius; dx += 2) {
                if (dx == 0 && dy == 0) continue;
                vec2 cand = initFlow + vec2(float(dx), float(dy));
                float c = patchCost(srcA, srcB, uv, cand, invSize);
                if (c < bestCost) {
                    bestCost = c;
                    bestFlow = cand;
                }
            }
        }
    }

    vec2 center = bestFlow;
    int fineR = min(radius, 2);
    for (int dy = -fineR; dy <= fineR; ++dy) {
        for (int dx = -fineR; dx <= fineR; ++dx) {
            if (dx == 0 && dy == 0) continue;
            vec2 cand = center + vec2(float(dx), float(dy));
            float c = patchCost(srcA, srcB, uv, cand, invSize);
            if (c < bestCost) {
                bestCost = c;
                bestFlow = cand;
            }
        }
    }

    if (doSubpixel != 0) {
        float cL = patchCost(srcA, srcB, uv, bestFlow + vec2(-1.0, 0.0), invSize);
        float cR = patchCost(srcA, srcB, uv, bestFlow + vec2( 1.0, 0.0), invSize);
        float denomX = (cL + cR - 2.0 * bestCost);
        float subX = (denomX > 1e-4) ? clamp(0.5 * (cL - cR) / denomX, -0.5, 0.5) : 0.0;

        float cT = patchCost(srcA, srcB, uv, bestFlow + vec2(0.0, -1.0), invSize);
        float cB = patchCost(srcA, srcB, uv, bestFlow + vec2(0.0,  1.0), invSize);
        float denomY = (cT + cB - 2.0 * bestCost);
        float subY = (denomY > 1e-4) ? clamp(0.5 * (cT - cB) / denomY, -0.5, 0.5) : 0.0;

        bestFlow += vec2(subX, subY);
    }

    return bestFlow;
}

void main() {
    ivec2 gid = ivec2(gl_GlobalInvocationID.xy);
    if (gid.x >= uLevelSize.x || gid.y >= uLevelSize.y) return;

    if (texelFetch(uSceneMeta, ivec2(0, 0), 0).r > 0.5) {
        imageStore(uDstFlow, gid, vec4(0.0));
        return;
    }

    vec2 invSize = 1.0 / vec2(uLevelSize);
    vec2 uv = (vec2(gid) + 0.5) * invSize;

    vec2 seedFwd = vec2(0.0);
    vec2 seedBwd = vec2(0.0);

    if (uHasCoarse != 0) {
        vec2 coarseStep = invSize * 2.0;
        vec4 cCenter = texture(uCoarseFlow, uv) * 2.0;
        seedFwd = cCenter.rg;
        seedBwd = cCenter.ba;
        float bestFwdCost = patchCost(uPrevPyr, uCurrPyr, uv, seedFwd, invSize);
        float bestBwdCost = patchCost(uCurrPyr, uPrevPyr, uv, seedBwd, invSize);

        vec2 offsets[4] = vec2[4](
            vec2(-coarseStep.x, 0.0),
            vec2( coarseStep.x, 0.0),
            vec2(0.0, -coarseStep.y),
            vec2(0.0,  coarseStep.y)
        );
        for (int i = 0; i < 4; ++i) {
            vec4 cand = texture(uCoarseFlow, clamp(uv + offsets[i], vec2(0.001), vec2(0.999))) * 2.0;
            float fc = patchCost(uPrevPyr, uCurrPyr, uv, cand.rg, invSize);
            if (fc < bestFwdCost) {
                bestFwdCost = fc;
                seedFwd = cand.rg;
            }
            float bc = patchCost(uCurrPyr, uPrevPyr, uv, cand.ba, invSize);
            if (bc < bestBwdCost) {
                bestBwdCost = bc;
                seedBwd = cand.ba;
            }
        }
        float zeroFwd = patchCost(uPrevPyr, uCurrPyr, uv, vec2(0.0), invSize);
        if (zeroFwd < bestFwdCost * 0.96) {
            seedFwd = vec2(0.0);
        }
        float zeroBwd = patchCost(uCurrPyr, uPrevPyr, uv, vec2(0.0), invSize);
        if (zeroBwd < bestBwdCost * 0.96) {
            seedBwd = vec2(0.0);
        }
    }

    vec2 fwd = refineDirection(uPrevPyr, uCurrPyr, uv, seedFwd, invSize, uSearchRadius, uSubpixel);
    vec2 bwd = refineDirection(uCurrPyr, uPrevPyr, uv, seedBwd, invSize, uSearchRadius, uSubpixel);

    imageStore(uDstFlow, gid, vec4(fwd, bwd));
}
"""

    const val FLOW_FILTER_OCCLUSION_COMPUTE = """#version 310 es
layout(local_size_x = 16, local_size_y = 16, local_size_z = 1) in;
precision highp float;
precision highp sampler2D;
precision highp image2D;

layout(binding = 0) uniform sampler2D uRawFlow;
layout(binding = 1) uniform sampler2D uPrevPyr;
layout(binding = 2) uniform sampler2D uCurrPyr;
layout(binding = 3) uniform sampler2D uSceneMeta;
layout(rgba16f, binding = 0) writeonly uniform image2D uDstFlow;
layout(rgba16f, binding = 1) writeonly uniform image2D uDstOcclusion;

uniform ivec2 uLevelSize;
uniform int uFilterRadius;
uniform int uComputeOcclusion;

void main() {
    ivec2 gid = ivec2(gl_GlobalInvocationID.xy);
    if (gid.x >= uLevelSize.x || gid.y >= uLevelSize.y) return;

    if (texelFetch(uSceneMeta, ivec2(0, 0), 0).r > 0.5) {
        imageStore(uDstFlow, gid, vec4(0.0));
        if (uComputeOcclusion != 0) {
            imageStore(uDstOcclusion, gid, vec4(0.0, 0.0, 0.5, 0.0));
        }
        return;
    }

    vec2 invSize = 1.0 / vec2(uLevelSize);
    vec2 uv = (vec2(gid) + 0.5) * invSize;

    vec4 centerFlow = texture(uRawFlow, uv);
    vec4 centerPrev = texture(uPrevPyr, uv);
    vec4 centerCurr = texture(uCurrPyr, uv);

    vec2 sumFwd = vec2(0.0);
    vec2 sumBwd = vec2(0.0);
    float wSumFwd = 0.0;
    float wSumBwd = 0.0;

    int r = clamp(uFilterRadius, 1, 2);
    for (int dy = -r; dy <= r; ++dy) {
        for (int dx = -r; dx <= r; ++dx) {
            vec2 off = vec2(float(dx), float(dy)) * invSize;
            vec2 nuv = clamp(uv + off, vec2(0.001), vec2(0.999));
            vec4 nf = texture(uRawFlow, nuv);
            vec4 np = texture(uPrevPyr, nuv);
            vec4 nc = texture(uCurrPyr, nuv);

            float spatialW = exp(-float(dx * dx + dy * dy) * 0.28);

            float diffPrev = abs(np.r - centerPrev.r) + 0.5 * abs(np.a - centerPrev.a);
            float flowDiffFwd = length(nf.rg - centerFlow.rg);
            float wFwd = spatialW * exp(-diffPrev * 18.0) * exp(-flowDiffFwd * 0.45);
            sumFwd += nf.rg * wFwd;
            wSumFwd += wFwd;

            float diffCurr = abs(nc.r - centerCurr.r) + 0.5 * abs(nc.a - centerCurr.a);
            float flowDiffBwd = length(nf.ba - centerFlow.ba);
            float wBwd = spatialW * exp(-diffCurr * 18.0) * exp(-flowDiffBwd * 0.45);
            sumBwd += nf.ba * wBwd;
            wSumBwd += wBwd;
        }
    }

    vec2 smoothFwd = sumFwd / max(wSumFwd, 1e-4);
    vec2 smoothBwd = sumBwd / max(wSumBwd, 1e-4);

    float staticDiff = abs(centerPrev.r - centerCurr.r) + abs(centerPrev.a - centerCurr.a);
    float gradMag = length(centerPrev.gb) + length(centerCurr.gb);
    if (staticDiff < 0.015 && gradMag > 0.08 && length(smoothFwd) < 1.2 && length(smoothBwd) < 1.2) {
        smoothFwd = vec2(0.0);
        smoothBwd = vec2(0.0);
    }

    imageStore(uDstFlow, gid, vec4(smoothFwd, smoothBwd));

    if (uComputeOcclusion != 0) {
        vec2 uvFwdTarget = clamp(uv + smoothFwd * invSize, vec2(0.001), vec2(0.999));
        vec2 bwdAtTarget = texture(uRawFlow, uvFwdTarget).ba;
        float fbErr = length(smoothFwd + bwdAtTarget);
        float fwdMag = length(smoothFwd);
        float fwdPhoto = abs(centerPrev.r - texture(uCurrPyr, uvFwdTarget).r);
        float fwdConf = exp(-fbErr / (0.85 + 0.08 * fwdMag)) * exp(-fwdPhoto * 8.0);

        vec2 uvBwdTarget = clamp(uv + smoothBwd * invSize, vec2(0.001), vec2(0.999));
        vec2 fwdAtTarget = texture(uRawFlow, uvBwdTarget).rg;
        float bfErr = length(smoothBwd + fwdAtTarget);
        float bwdMag = length(smoothBwd);
        float bwdPhoto = abs(centerCurr.r - texture(uPrevPyr, uvBwdTarget).r);
        float bwdConf = exp(-bfErr / (0.85 + 0.08 * bwdMag)) * exp(-bwdPhoto * 8.0);

        float bias = clamp(0.5 + (bwdConf - fwdConf) * 0.5, 0.0, 1.0);
        float reliability = clamp(max(fwdConf, bwdConf), 0.0, 1.0);
        imageStore(uDstOcclusion, gid, vec4(fwdConf, bwdConf, bias, reliability));
    }
}
"""

    const val WARP_PRESENT_FRAGMENT = """#version 300 es
precision highp float;

uniform sampler2D uPrevFrame;
uniform sampler2D uCurrFrame;
uniform sampler2D uFlowTex;
uniform sampler2D uOcclusionTex;
uniform sampler2D uSceneMeta;

uniform float uAlpha;
uniform float uPassthrough;
uniform vec2 uInvFlowSize;

in vec2 vUv;
out vec4 fragColor;

void main() {
    if (uPassthrough > 0.5) {
        fragColor = vec4(texture(uCurrFrame, vUv).rgb, 1.0);
        return;
    }

    float sceneCut = texelFetch(uSceneMeta, ivec2(0, 0), 0).r;
    if (sceneCut > 0.5) {
        vec3 cutColor = (uAlpha < 0.5) ? texture(uPrevFrame, vUv).rgb : texture(uCurrFrame, vUv).rgb;
        fragColor = vec4(cutColor, 1.0);
        return;
    }

    if (uAlpha <= 0.03) {
        fragColor = vec4(texture(uPrevFrame, vUv).rgb, 1.0);
        return;
    }
    if (uAlpha >= 0.97) {
        fragColor = vec4(texture(uCurrFrame, vUv).rgb, 1.0);
        return;
    }

    vec4 fCenter = texture(uFlowTex, vUv);
    vec2 vEst = 0.5 * (fCenter.rg - fCenter.ba) * uInvFlowSize;

    vec2 uvMid0 = clamp(vUv - uAlpha * vEst, vec2(0.001), vec2(0.999));
    vec2 uvMid1 = clamp(vUv + (1.0 - uAlpha) * vEst, vec2(0.001), vec2(0.999));

    vec2 fwdAt0 = texture(uFlowTex, uvMid0).rg * uInvFlowSize;
    vec2 bwdAt1 = texture(uFlowTex, uvMid1).ba * uInvFlowSize;
    vec2 vRefined = 0.5 * (fwdAt0 - bwdAt1);

    vec2 uv0 = clamp(vUv - uAlpha * vRefined, vec2(0.0005), vec2(0.9995));
    vec2 uv1 = clamp(vUv + (1.0 - uAlpha) * vRefined, vec2(0.0005), vec2(0.9995));

    vec3 c0 = texture(uPrevFrame, uv0).rgb;
    vec3 c1 = texture(uCurrFrame, uv1).rgb;

    vec4 occ0 = texture(uOcclusionTex, uv0);
    vec4 occ1 = texture(uOcclusionTex, uv1);
    float w0 = (1.0 - uAlpha) * (0.20 + 0.80 * occ0.r);
    float w1 = uAlpha * (0.20 + 0.80 * occ1.g);
    float wSum = max(w0 + w1, 1e-4);
    vec3 warped = (c0 * w0 + c1 * w1) / wSum;

    float photoErr = dot(abs(c0 - c1), vec3(0.299, 0.587, 0.114));
    float reliability = min(occ0.a, occ1.a) * exp(-photoErr * 3.5);
    vec3 fallback = mix(texture(uPrevFrame, vUv).rgb, texture(uCurrFrame, vUv).rgb, uAlpha);
    vec3 finalRgb = mix(fallback, warped, clamp(reliability * 1.35, 0.25, 1.0));

    fragColor = vec4(finalRgb, 1.0);
}
"""

    fun compileShader(type: Int, source: String, label: String): Int {
        val shader = GLES30.glCreateShader(type)
        if (shader == 0) {
            Log.w(TAG, "glCreateShader failed for $label")
            return 0
        }
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val info = GLES30.glGetShaderInfoLog(shader)
            Log.w(TAG, "Shader compile failed ($label): $info")
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    fun linkGraphicsProgram(vertexSource: String, fragmentSource: String, label: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertexSource, "$label.vert")
        if (vs == 0) return 0
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSource, "$label.frag")
        if (fs == 0) {
            GLES30.glDeleteShader(vs)
            return 0
        }
        val program = GLES30.glCreateProgram()
        if (program == 0) {
            GLES30.glDeleteShader(vs)
            GLES30.glDeleteShader(fs)
            return 0
        }
        GLES30.glAttachShader(program, vs)
        GLES30.glAttachShader(program, fs)
        GLES30.glLinkProgram(program)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        val status = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val info = GLES30.glGetProgramInfoLog(program)
            Log.w(TAG, "Program link failed ($label): $info")
            GLES30.glDeleteProgram(program)
            return 0
        }
        return program
    }

    fun linkComputeProgram(computeSource: String, label: String): Int {
        val cs = compileShader(GLES31.GL_COMPUTE_SHADER, computeSource, "$label.comp")
        if (cs == 0) return 0
        val program = GLES31.glCreateProgram()
        if (program == 0) {
            GLES31.glDeleteShader(cs)
            return 0
        }
        GLES31.glAttachShader(program, cs)
        GLES31.glLinkProgram(program)
        GLES31.glDeleteShader(cs)
        val status = IntArray(1)
        GLES31.glGetProgramiv(program, GLES31.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val info = GLES31.glGetProgramInfoLog(program)
            Log.w(TAG, "Compute program link failed ($label): $info")
            GLES31.glDeleteProgram(program)
            return 0
        }
        return program
    }
}
