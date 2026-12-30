package com.smdaf.app.feature.video.player.engine.mpv

import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.feature.video.player.stream.VideoDeviceCapabilities
import com.smdaf.app.feature.video.player.stream.MPV_GAIN
import com.smdaf.app.feature.video.player.stream.resampledCeiling
import kotlin.math.cbrt

internal data class MpvHeaderProperties(
    val userAgent: String? = null,
    val referrer: String? = null,
    val extraHeaderLines: List<String> = emptyList(),
) {
    val extraHeaderFields: String
        get() = extraHeaderLines.joinToString(",")
}

internal data class MpvAspectProperties(
    val keepAspect: String,
    val panscan: Double,
    val videoAspectOverride: String,
)

/**
 * libmpv (mpv-android) 高画质专项配置生成器（纯 Kotlin，可完整 JVM 单测）：
 * - 默认启用 `gpu-next`（libplacebo 渲染管线）并支持异常时自动降级为 `gpu`；
 * - 按 `VideoDeviceCapabilities` 动态生成 `--hwdec-codecs`，仅对设备实际支持硬解的编码启用 MediaCodec，
 *   无硬解编码直接走内置 `libdav1d` / FFmpeg 软解，避免解码器初始化空转；
 * - 配置 `spline36` / `mitchell` 缩放、轻度 `deband` 去色带与 `bt.2446a` HDR→SDR 感知色调映射。
 */
internal object MpvConfig {
    const val PRIMARY_VO = "gpu-next"
    const val FALLBACK_VO = "gpu"

    fun buildInitOptions(capabilities: VideoDeviceCapabilities, volume: Float = 1f): LinkedHashMap<String, String> =
        linkedMapOf(
            "volume" to volumeForGain(volume).toString(),
            "volume-max" to "100",
            "replaygain" to "no",
            "af" to audioFilters(MPV_GAIN.toFloat(), false),
            // 初始无表面时先挂 null，待 SurfaceView/TextureView 就绪后再切换至 gpu-next
            "vo" to "null",
            "force-window" to "no",
            "gpu-context" to "android",
            "opengl-es" to "yes",
            // 优先零拷贝 mediacodec，遇到不兼容流自动回退 mediacodec-copy 与软解
            "hwdec" to "mediacodec,mediacodec-copy",
            "hwdec-codecs" to capabilities.mpvHardwareCodecAllowlist(),
            // 高画质缩放与轻度去色带（兼顾移动端 GPU 负载）
            "scale" to "spline36",
            "cscale" to "bilinear",
            "dscale" to "mitchell",
            "correct-downscaling" to "yes",
            "deband" to "yes",
            "deband-iterations" to "1",
            "deband-threshold" to "32",
            "deband-range" to "16",
            // HDR -> SDR 色调映射与色彩精度
            "tone-mapping" to "bt.2446a",
            "gamut-mapping-mode" to "perceptual",
            "dither-depth" to "auto",
            // 优先使用 Android AudioTrack，规避部分机型 AAudio seek 卡顿。
            "ao" to "audiotrack,aaudio",
            "aid" to "auto",
            "audio-file-auto" to "no",
            "audio-normalize-downmix" to "yes",
            "mute" to "no",
            "audio-pitch-correction" to "yes",
            "video-sync" to "audio",
            // 流媒体缓冲与 B 站 HTTPS CDN 适配
            "cache" to "yes",
            "demuxer-max-bytes" to "64MiB",
            "demuxer-max-back-bytes" to "24MiB",
            "demuxer-readahead-secs" to "20",
            "network-timeout" to "15",
            "stream-lavf-o" to "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5,reconnect_on_network_error=1",
            "tls-verify" to "no",
            "force-seekable" to "yes",
            "hr-seek" to "yes",
            "keep-open" to "yes",
            "idle" to "yes",
            "osc" to "no",
            "osd-level" to "0",
            "sub-auto" to "no",
            "msg-level" to "all=warn",
        )

    /**
     * 将请求头拆分为 libmpv 专用属性：
     * - `User-Agent` 走 `user-agent`、`Referer` 走 `referrer`，避免 UA 内含逗号破坏 `http-header-fields` 解析；
     * - 其余头（如 `Origin`）以逗号拼接写入 `http-header-fields`。
     */
    fun buildHeaderProperties(headers: Map<String, String>): MpvHeaderProperties {
        var ua: String? = null
        var referer: String? = null
        val extras = ArrayList<String>()
        headers.forEach { (rawKey, rawValue) ->
            val key = rawKey.trim()
            val value = rawValue.trim()
            if (key.isEmpty() || value.isEmpty()) return@forEach
            when {
                key.equals("User-Agent", ignoreCase = true) -> ua = value
                key.equals("Referer", ignoreCase = true) -> referer = value
                else -> extras.add("$key: $value")
            }
        }
        return MpvHeaderProperties(
            userAgent = ua,
            referrer = referer,
            extraHeaderLines = extras,
        )
    }

    /**
     * 构造外部音轨设置指令：
     * - mpv 的 `audio-files` 为 `OPT_PATHLIST`，在 Android/Linux 下直接 `setPropertyString` 会按冒号 `:` 切分，
     *   导致 `https://...` 被拆成 `https` 与 `//...` 两个无效路径而无声；
     * - 必须先 `change-list audio-files clr ""` 清空旧轨，再用 `change-list audio-files append <url>` 整串追加（不做分隔符拆分）。
     */
    fun buildAudioFilesCommands(audioUrl: String?): List<List<String>> = buildList {
        add(listOf("change-list", "audio-files", "clr", ""))
        audioUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { url ->
            add(listOf("change-list", "audio-files", "append", url))
        }
    }

    /** 使用 `change-list` 逐条注入 `http-header-fields`，避免请求头值含逗号时被列表解析截断。 */
    fun buildExtraHeaderCommands(extraHeaderLines: List<String>): List<List<String>> = buildList {
        add(listOf("change-list", "http-header-fields", "clr", ""))
        extraHeaderLines.forEach { raw ->
            val clean = raw.trim()
            if (clean.isNotEmpty()) {
                add(listOf("change-list", "http-header-fields", "append", clean))
            }
        }
    }

    fun aspectProperties(mode: PlayerAspectMode): MpvAspectProperties = when (mode) {
        PlayerAspectMode.FIT -> MpvAspectProperties(keepAspect = "yes", panscan = 0.0, videoAspectOverride = "-1")
        PlayerAspectMode.FILL -> MpvAspectProperties(keepAspect = "yes", panscan = 1.0, videoAspectOverride = "-1")
        PlayerAspectMode.RATIO_16_9 -> MpvAspectProperties(keepAspect = "yes", panscan = 0.0, videoAspectOverride = "16:9")
        PlayerAspectMode.RATIO_4_3 -> MpvAspectProperties(keepAspect = "yes", panscan = 0.0, videoAspectOverride = "4:3")
        PlayerAspectMode.STRETCH -> MpvAspectProperties(keepAspect = "no", panscan = 0.0, videoAspectOverride = "-1")
    }

    /** mpv 的实际增益为 (volume / 100)³，应用音量与 Media3 使用线性增益。 */
    fun volumeForGain(gain: Float): Double = 100.0 * cbrt(gain.toDouble().coerceIn(0.0, 1.0))

    /** 先完成声道混合，增益在四倍采样限幅之前生效。滑杆和焦点只在后级衰减。 */
    fun audioFilters(gain: Float, measure: Boolean): String = buildString {
        append("format=srate=48000:channels=stereo,")
        if (measure) append("@meter:lavfi=[ebur128=metadata=1:framelog=quiet],")
        append("@ceiling:lavfi=[aresample=192000,")
        append("alimiter=level_in=$gain:limit=$resampledCeiling:level=0:latency=1,aresample=48000]")
    }

    /**
     * 判定在 `keep-open=yes` 下触发的 `eof-reached` 是否属于中途断流/403 导致的提前结束，
     * 避免把后台 CDN 断流误判为正常播完并永久暂停或跳过当前视频。
     */
    fun isPrematureEof(positionMs: Long, durationMs: Long, lastHttpErrorCode: Int?): Boolean =
        lastHttpErrorCode != null || (durationMs > 10_000L && positionMs in 0L until (durationMs - 3_000L))

    fun formatFailureMessage(statusCode: Int?, rawLog: String): String = when {
        statusCode == 403 -> "媒体服务器拒绝访问（HTTP 403），请重试或切换网络"
        statusCode == 404 || statusCode == 410 -> "播放地址已失效（HTTP $statusCode），请重试获取新地址"
        statusCode == 429 -> "媒体请求过于频繁（HTTP 429），请稍后重试"
        statusCode != null -> "媒体服务器返回 HTTP $statusCode，请稍后重试"
        rawLog.contains("decoder", ignoreCase = true) || rawLog.contains("codec", ignoreCase = true) ->
            "libmpv 解码此播放流失败，可尝试切换编码或内核"
        else -> "libmpv 播放失败，请重试或在进阶设置中切回 Media3 内核"
    }
}
