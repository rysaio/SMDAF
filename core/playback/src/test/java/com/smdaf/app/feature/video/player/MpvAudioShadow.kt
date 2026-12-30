package com.smdaf.app.feature.video.player

import android.content.Context
import android.os.Looper
import dev.jdtech.mpv.MPVLib
import kotlin.math.pow
import kotlin.math.roundToLong
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** 只替代 libmpv 的原生接口，保留播放器自身的选轨、事件分发和音量控制。 */
@Implements(MPVLib::class, isInAndroidSdk = false)
class MpvAudioShadow {
    companion object {
        lateinit var current: MpvAudioShadow
    }

    private lateinit var lib: MPVLib
    private val props = mutableMapOf<String, Any>()
    var loads = 0
    var selected = false
    var outputReady = false
    val audioFile get() = props["audio-files"]
    val paused get() = props["pause"] == true
    val startMs get() = (props["start"].toString().toDouble() * 1000).roundToLong()

    // mpv 0.41 player/audio.c 的 audio_get_gain 使用三次方音量曲线。
    val gain: Double get() {
        val volume = props.getValue("volume") as Double
        val filter = props.getValue("af").toString()
        val input = filter.substringAfter("alimiter=level_in=").substringBefore(':').toDouble()
        return if (props["mute"] == true) 0.0 else (volume / 100).pow(3) * input
    }

    @Implementation
    fun nativeCreate(instance: MPVLib, context: Context): Long {
        lib = instance
        current = this
        return 1L
    }

    @Implementation
    fun command(args: Array<String>) {
        when (args[0]) {
            "change-list" -> props[args[1]] = args[3]
            "loadfile" -> {
                loads++
                props["path"] = args[1]
                lib.event(MPVLib.MpvEvent.MPV_EVENT_START_FILE)
            }
        }
    }

    @Implementation
    fun setPropertyString(key: String, value: String) { props[key] = value }

    @Implementation
    fun setPropertyDouble(key: String, value: Double) { props[key] = value }

    @Implementation
    fun setPropertyBoolean(key: String, value: Boolean) {
        props[key] = value
        if (key == "pause") lib.eventProperty(key, value)
    }

    @Implementation
    fun getPropertyBoolean(key: String): Boolean? = props[key] as? Boolean

    @Implementation
    fun setPropertyInt(key: String, value: Int) {
        if (key == "aid") selected = value == 3
    }

    @Implementation
    fun getPropertyInt(key: String): Int? = when (key) {
        "track-list/count" -> 2
        "track-list/1/id" -> 3
        else -> null
    }

    @Implementation
    fun getPropertyString(key: String): String? = when (key) {
        "track-list/0/type" -> "video"
        "track-list/1/type" -> "audio"
        "track-list/1/external-filename" -> audioFile as? String
        "current-tracks/audio/external-filename" -> (audioFile as? String).takeIf { selected }
        "current-ao" -> "audiotrack".takeIf { outputReady && selected }
        else -> props[key] as? String
    }

    fun emit(id: Int) {
        lib.event(id)
        shadowOf(Looper.getMainLooper()).idle()
    }
}
