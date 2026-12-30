package com.smdaf.app.feature.video.player

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.decoder.CryptoInfo
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.test.utils.FakeClock
import androidx.test.core.app.ApplicationProvider
import com.google.common.base.Supplier
import com.smdaf.app.data.bilibili.PlaybackLoudness
import com.smdaf.app.data.bilibili.PlaybackPart
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.SegmentIndex
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.data.local.PlaybackProgressDao
import com.smdaf.app.data.local.PlaybackProgressEntity
import com.smdaf.app.data.playlist.PlaybackQueueStore
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.domain.VideoPage
import com.smdaf.app.feature.video.player.engine.media3.EqualizingAudioSink
import com.smdaf.app.feature.video.player.engine.media3.Media3PlaybackEngine
import com.smdaf.app.feature.video.player.engine.media3.VolumeEqualizerAudioProcessor
import dev.jdtech.mpv.MPVLib.MpvEvent
import java.io.ByteArrayOutputStream
import java.lang.reflect.Field
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowMediaCodecList

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VolumeEqualizerRuntimeProbeTest {

    private lateinit var server: ProbeMediaServer
    private lateinit var scope: CoroutineScope
    private lateinit var runtime: PlaybackRuntime
    private lateinit var queue: PlaybackQueueStore
    private lateinit var host: ActivePlaybackHost
    private val player get() = (host.engineOrNull() as Media3PlaybackEngine).player
    private lateinit var fakeClock: FakeClock
    private lateinit var probe: RuntimeAudioProbe
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Volatile
    private var uncaughtError: Throwable? = null
    private var previousUncaughtHandler: Thread.UncaughtExceptionHandler? = null

    @Before
    fun setUp() {
        uncaughtError = null
        previousUncaughtHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            uncaughtError = RuntimeException("Uncaught on ${thread.name}: ${throwable.message}", throwable)
            println("UNCAUGHT on ${thread.name}: ${throwable.stackTraceToString()}")
        }
        registerShadowCodecs()
        server = ProbeMediaServer()
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        runtime = PlaybackRuntime(context)
        queue = PlaybackQueueStore()
    }

    @After
    fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(previousUncaughtHandler)
        if (::host.isInitialized) {
            runCatching {
                host.stopAndClear()
                host.engineOrNull()?.release()
                drainMainLooper(40)
            }
        }
        scope.cancel()
        server.stop()
        ShadowMediaCodecList.reset()
        MediaCodecUtil.clearDecoderInfoCache()
    }

    private fun registerShadowCodecs() {
        ShadowMediaCodecList.reset()
        MediaCodecUtil.clearDecoderInfoCache()
        fun addAudioDecoder(name: String, mime: String) {
            val fmt = MediaFormat.createAudioFormat(mime, 48_000, 2)
            val caps = MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder()
                .setMediaFormat(fmt)
                .setIsEncoder(false)
                .build()
            val info = MediaCodecInfoBuilder.newBuilder()
                .setName(name)
                .setIsEncoder(false)
                .setIsSoftwareOnly(true)
                .setCapabilities(caps)
                .build()
            ShadowMediaCodecList.addCodec(info)
        }
        fun addVideoDecoder(name: String, mime: String) {
            val fmt = MediaFormat.createVideoFormat(mime, 1280, 720)
            val caps = MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder()
                .setMediaFormat(fmt)
                .setColorFormats(intArrayOf(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface))
                .setIsEncoder(false)
                .build()
            val info = MediaCodecInfoBuilder.newBuilder()
                .setName(name)
                .setIsEncoder(false)
                .setIsSoftwareOnly(true)
                .setCapabilities(caps)
                .build()
            ShadowMediaCodecList.addCodec(info)
        }
        addAudioDecoder("c2.android.aac.decoder", MimeTypes.AUDIO_AAC)
        addAudioDecoder("c2.android.flac.decoder", MimeTypes.AUDIO_FLAC)
        addAudioDecoder("c2.android.opus.decoder", MimeTypes.AUDIO_OPUS)
        addVideoDecoder("c2.android.avc.decoder", MimeTypes.VIDEO_H264)
        MediaCodecUtil.clearDecoderInfoCache()
    }

    private fun createProbeHost(
        mediaSpecs: Map<String, VideoSpec>,
        resolveDelayMs: (String) -> Long = { 0L },
        simulateRouteSyncOnTransition: Boolean = true,
        partialWriteEveryN: Int = 0,
        loadPartOverride: (suspend (String, Long, Boolean) -> Pair<VideoDetail, PlaybackSource>)? = null,
    ): ActivePlaybackHost {
        probe = RuntimeAudioProbe(partialWriteEveryN = partialWriteEveryN)
        fakeClock = FakeClock(/* isAutoAdvancing= */ false)
        probe.clock = fakeClock
        val dao = ProbeProgressDao()
        val created = ActivePlaybackHost(
            context = context,
            runtime = runtime,
            progressDao = dao,
            scope = scope,
            loadMiniMedia = { bvid, _ ->
                val d = resolveDelayMs(bvid)
                if (d > 0L) delay(d)
                buildMedia(mediaSpecs.getValue(bvid))
            },
            onVideoEnded = { bvid -> probe.logEvent("HOST_ENDED($bvid)") },
            onVideoStarted = { snap ->
                probe.logEvent("HOST_STARTED(${snap.bvid})")
                queue.beginPlayback(
                    PlaylistItem(
                        bvid = snap.bvid,
                        title = snap.title,
                        creatorName = snap.creatorName,
                        creatorId = snap.creatorId,
                        coverUrl = snap.coverUrl,
                    ),
                )
            },
            onPlaybackConfirmed = { snap ->
                probe.logEvent("HOST_CONFIRMED(${snap.bvid})")
                queue.recordVideoPlayed(
                    PlaylistItem(
                        bvid = snap.bvid,
                        title = snap.title,
                        creatorName = snap.creatorName,
                        creatorId = snap.creatorId,
                        coverUrl = snap.coverUrl,
                    ),
                )
            },
            onQueueItemTransition = { prev, next, autoPlay ->
                probe.logEvent("HOST_QUEUE_TRANSITION($prev -> $next, autoPlay=$autoPlay)")
                queue.jumpTo(next)
                if (simulateRouteSyncOnTransition) {
                    scope.launch {
                        val spec = mediaSpecs[next] ?: return@launch
                        val (detail, source) = buildMedia(spec)
                        host.updateMetadata(
                            bvid = next,
                            title = detail.title,
                            creatorName = detail.creatorName,
                            creatorId = detail.creatorId,
                            pages = detail.pages,
                        )
                        host.ensureSourceLoaded(
                            bvid = next,
                            cid = detail.cid,
                            resumePositionMs = 0L,
                            source = source,
                            revision = 1,
                            autoPlay = autoPlay,
                        )
                    }
                }
            },
            shouldAutoPlayAutoTransition = { true },
            loadPartMedia = loadPartOverride,
        )
        created.setVolumeEqualizerEnabled(true)
        created.testEngineFactory = {
            Media3PlaybackEngine(context, runtime = null, resolveScope = scope) { builder ->
                builder.setClock(fakeClock)
                builder.setReleaseTimeoutMs(30_000L)
                builder.setDetachSurfaceTimeoutMs(30_000L)
                installProbeOnBuilder(builder, probe)
            }.also { engine ->
                probe.attachEngine(engine)
                engine.player.addListener(object : Player.Listener {
                    override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                        probe.playerItemId = mediaItem?.mediaId.orEmpty()
                        probe.logEvent(
                            "PLAYER_TRANSITION(media=${mediaItem?.mediaId}, reason=$reason, idx=${engine.player.currentMediaItemIndex}/${engine.player.mediaItemCount})",
                        )
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        probe.logEvent("PLAYER_STATE($playbackState, media=${engine.player.currentMediaItem?.mediaId})")
                    }

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        probe.logEvent("PLAYER_ERROR(${error.errorCodeName}: ${error.message})")
                        println("PROBE_PLAYER_ERROR: ${error.stackTraceToString()}")
                    }
                })
            }
        }
        scope.launch {
            queue.activePlaylist.collect { playlist ->
                created.syncPlaybackQueue(playlist?.orderedItems().orEmpty())
            }
        }
        host = created
        return created
    }

    private fun installProbeOnBuilder(builder: ExoPlayer.Builder, probe: RuntimeAudioProbe) {
        val supplierField = ExoPlayer.Builder::class.java.getDeclaredField("renderersFactorySupplier").apply {
            isAccessible = true
        }
        @Suppress("UNCHECKED_CAST")
        val originalSupplier = supplierField.get(builder) as Supplier<RenderersFactory>
        val wrappedFactory = RenderersFactory { eventHandler, videoListener, audioListener, textOutput, metadataOutput ->
            val realFactory = originalSupplier.get()
            val renderers = realFactory.createRenderers(
                eventHandler,
                videoListener,
                audioListener,
                textOutput,
                metadataOutput,
            )
            for (r in renderers) {
                if (r is MediaCodecRenderer) {
                    RuntimeAudioProbe.findField(r.javaClass, "codecAdapterFactory").set(r, probe.codecAdapterFactory)
                }
                if (r is MediaCodecAudioRenderer) probe.instrumentAudioRenderer(r)
            }
            renderers
        }
        supplierField.set(builder, Supplier<RenderersFactory> { wrappedFactory })
    }

    private fun buildMedia(spec: VideoSpec): Pair<VideoDetail, PlaybackSource> {
        val url = server.register(spec)
        val detail = VideoDetail(
            bvid = spec.bvid,
            aid = spec.cid,
            cid = spec.cid,
            title = "Title-${spec.bvid}",
            description = "",
            creatorName = "UP-${spec.bvid}",
            creatorId = 1L,
            creatorAvatar = "",
            publishedAtEpochSeconds = 1_700_000_000L,
            durationSeconds = (spec.durationMs / 1000L).coerceAtLeast(1L),
            coverUrl = "",
            pages = spec.pages,
        )
        val source: PlaybackSource = when (spec.container) {
            ContainerType.ADTS_AAC, ContainerType.RAW_WAV -> PlaybackSource.Progressive(
                parts = listOf(PlaybackPart(urls = listOf(url), durationMs = spec.durationMs)),
                qualityLabel = "720P",
                headers = emptyMap(),
                loudness = spec.loudness,
            )
            ContainerType.DASH_FMP4 -> {
                val dashAssets = server.registerDash(spec)
                val videoTracks = dashAssets.videoTracks.map { vt ->
                    PlaybackTrack(
                        qualityId = vt.id,
                        urls = listOf(vt.url),
                        mimeType = MimeTypes.VIDEO_MP4,
                        codec = "avc1.640028",
                        bandwidth = vt.bandwidth,
                        width = vt.width,
                        height = vt.height,
                        frameRate = 30f,
                        qualityLabel = vt.label,
                        index = SegmentIndex(vt.initRange, vt.sidxRange),
                        dynamicRange = VideoDynamicRange.SDR,
                    )
                }
                val audioTrack = PlaybackTrack(
                    qualityId = 30280,
                    qualityLabel = "AAC",
                    width = 0,
                    height = 0,
                    frameRate = 0f,
                    urls = listOf(dashAssets.audioUrl),
                    mimeType = MimeTypes.AUDIO_MP4,
                    codec = "mp4a.40.2",
                    bandwidth = spec.audioBitrate,
                    sampleRate = spec.sampleRate,
                    channelCount = spec.channelCount,
                    index = SegmentIndex(dashAssets.audioInitRange, dashAssets.audioSidxRange),
                )
                PlaybackSource.Dash(
                    partId = spec.cid,
                    durationMs = spec.manifestDurationMs ?: spec.durationMs,
                    video = videoTracks,
                    audio = listOf(audioTrack),
                    headers = emptyMap(),
                    loudness = spec.loudness,
                )
            }
        }
        return detail to source
    }

    private fun startPlaylist(items: List<PlaylistItem>) {
        queue.startPlaylist(
            PlaybackPlaylist(
                id = "probe",
                title = "Probe",
                sourceType = PlaylistSourceType.AUTHOR_SERIES,
                items = items,
                reverseOrder = false,
                canWrapAround = false,
            ),
        )
    }

    private fun playlistItem(bvid: String) = PlaylistItem(
        bvid = bvid,
        title = "Title-$bvid",
        creatorName = "UP-$bvid",
        creatorId = 1L,
        coverUrl = "",
    )

    private fun drainMainLooper(steps: Int = 20, stepMs: Long = 25L) {
        repeat(steps) {
            fakeClock.advanceTime(stepMs)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(stepMs))
            Thread.sleep(3)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun waitUntil(timeoutMs: Long = 15_000L, stepMs: Long = 20L, desc: String, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            uncaughtError?.let { throw AssertionError("Uncaught while waiting for $desc", it) }
            fakeClock.advanceTime(stepMs)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(stepMs))
            if (predicate()) return
            Thread.sleep(2)
        }
        shadowOf(Looper.getMainLooper()).idle()
        if (!predicate()) {
            probe.dumpReport("TIMEOUT($desc)")
            throw AssertionError("Timed out waiting for: $desc; snap=${host.snapshot.value}; engine=${host.engineOrNull()?.state?.value}")
        }
    }

    private fun openVideo(spec: VideoSpec) {
        val (detail, source) = buildMedia(spec)
        host.updateMetadata(
            bvid = spec.bvid,
            title = detail.title,
            creatorName = detail.creatorName,
            creatorId = detail.creatorId,
            pages = detail.pages,
        )
        host.ensureSourceLoaded(
            bvid = spec.bvid,
            cid = detail.cid,
            resumePositionMs = 0L,
            source = source,
            revision = 1,
            autoPlay = true,
        )
    }

    private fun playDashWithEqualizer() {
        val video = VideoSpec("BV1A", 101L, ContainerType.DASH_FMP4, durationMs = 10_000L, amplitude = 0.3f, loudness = PlaybackLoudness(-20.0))
        createProbeHost(mapOf(video.bvid to video))
        host.setPlayerVolume(0.5f)
        openVideo(video)
        waitUntil(desc = "Media3 输出 AAC") { player.currentPosition >= 300 && probe.outputGain > 0 }
        assertEquals(0.5, probe.outputGain, 0.001)
    }

    @Test
    fun `Media3 applies volume changes and equalizer toggles to decoded DASH samples`() {
        playDashWithEqualizer()
        host.setVolumeEqualizerEnabled(false)
        waitUntil(desc = "关闭均衡") { abs(probe.outputGain - 0.35) < 0.001 }
        host.setPlayerVolume(0.2f)
        waitUntil(desc = "调低音量") { abs(probe.outputGain - 0.14) < 0.001 }
        host.setVolumeEqualizerEnabled(true)
        waitUntil(desc = "按新音量恢复均衡") { abs(probe.outputGain - 0.2) < 0.001 }
    }

    private fun switchPlayingDashToMpv(paused: Boolean = false): MpvAudioShadow {
        playDashWithEqualizer()
        val media3 = host.obtainEngine()
        val audio = (media3.currentSource as PlaybackSource.Dash).audio.single()
        if (paused) host.togglePlayPause()
        host.testEngineFactory = null
        host.setPlayerEngine(PlayerEngineType.LIBMPV)
        assertNull(host.snapshot.value.error)
        val mpv = MpvAudioShadow.current
        assertEquals(audio.urls.single(), mpv.audioFile)
        assertEquals(media3.state.value.positionMs, mpv.startMs)
        return mpv
    }

    @Test
    @Config(shadows = [MpvAudioShadow::class], instrumentedPackages = ["dev.jdtech.mpv"])
    fun `switching from Media3 restores the loaded DASH track and waits for audio output`() {
        val mpv = switchPlayingDashToMpv()
        mpv.emit(MpvEvent.MPV_EVENT_FILE_LOADED)
        assertTrue(mpv.selected)
        mpv.emit(MpvEvent.MPV_EVENT_PLAYBACK_RESTART)
        assertFalse(host.snapshot.value.isPlaying)
        assertNull(host.snapshot.value.error)
        mpv.outputReady = true
        mpv.emit(MpvEvent.MPV_EVENT_AUDIO_RECONFIG)
        assertTrue(host.snapshot.value.isPlaying)
        assertFalse(mpv.paused)
        assertEquals(1, mpv.loads)
    }

    @Test
    @Config(shadows = [MpvAudioShadow::class], instrumentedPackages = ["dev.jdtech.mpv"])
    fun `mpv recovers a deselected track during playback without a video restart`() {
        val mpv = switchPlayingDashToMpv()
        mpv.selected = true
        mpv.outputReady = true
        mpv.emit(MpvEvent.MPV_EVENT_FILE_LOADED)
        mpv.emit(MpvEvent.MPV_EVENT_PLAYBACK_RESTART)
        assertTrue(host.snapshot.value.isPlaying)

        mpv.selected = false
        mpv.outputReady = false
        mpv.emit(MpvEvent.MPV_EVENT_AUDIO_RECONFIG)
        assertTrue(mpv.selected)
        assertFalse(host.snapshot.value.isPlaying)
        mpv.outputReady = true
        mpv.emit(MpvEvent.MPV_EVENT_AUDIO_RECONFIG)
        assertTrue(host.snapshot.value.isPlaying)
        assertEquals(1, mpv.loads)
    }

    @Test
    @Config(shadows = [MpvAudioShadow::class], instrumentedPackages = ["dev.jdtech.mpv"])
    fun `mpv reports an unavailable output without replacing the loaded audio track`() {
        val mpv = switchPlayingDashToMpv()
        mpv.selected = true
        mpv.emit(MpvEvent.MPV_EVENT_FILE_LOADED)
        mpv.emit(MpvEvent.MPV_EVENT_PLAYBACK_RESTART)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        assertTrue(host.snapshot.value.error?.contains("音频输出") == true)
        assertTrue(mpv.paused)
        assertEquals(1, mpv.loads)
    }

    @Test
    @Config(shadows = [MpvAudioShadow::class], instrumentedPackages = ["dev.jdtech.mpv"])
    fun `pausing while mpv is waiting for sound takes precedence over the original play request`() {
        val mpv = switchPlayingDashToMpv()
        mpv.selected = true
        mpv.emit(MpvEvent.MPV_EVENT_FILE_LOADED)
        mpv.emit(MpvEvent.MPV_EVENT_PLAYBACK_RESTART)
        host.togglePlayPause()
        mpv.outputReady = true
        mpv.emit(MpvEvent.MPV_EVENT_AUDIO_RECONFIG)
        assertNull(host.snapshot.value.error)
        assertFalse(host.snapshot.value.playWhenReady)
        assertTrue(mpv.paused)
        host.togglePlayPause()
        assertFalse(mpv.paused)
    }

    @Test
    @Config(shadows = [MpvAudioShadow::class], instrumentedPackages = ["dev.jdtech.mpv"])
    fun `volume and equalizer affect the same audio across a paused engine switch`() {
        val mpv = switchPlayingDashToMpv(paused = true)
        mpv.selected = true
        mpv.emit(MpvEvent.MPV_EVENT_FILE_LOADED)
        mpv.outputReady = true
        mpv.emit(MpvEvent.MPV_EVENT_PLAYBACK_RESTART)
        assertTrue(mpv.paused)
        assertEquals(probe.outputGain, mpv.gain, 0.001)
        host.togglePlayPause()
        assertFalse(mpv.paused)
        host.setPlayerVolume(0.2f)
        assertEquals(probe.outputGain * 0.4, mpv.gain, 0.001)
        host.setVolumeEqualizerEnabled(false)
        assertEquals(0.15, mpv.gain, 0.001)
        host.setPlayerVolume(0f)
        host.setVolumeEqualizerEnabled(true)
        assertEquals(0.0, mpv.gain, 0.0)
        host.setPlayerVolume(0.5f)
        assertEquals(probe.outputGain, mpv.gain, 0.001)
        assertEquals(1, mpv.loads)
    }

    // ==================== SCENARIO 1A: 5-video ADTS AAC Playlist Auto-Advance + Mixed Formats + Replay ====================
    @Test
    fun `scenario 1A playlist auto advance 5 compressed AAC videos mixed formats and metadata plus replay`() {
        val specs = listOf(
            VideoSpec("V1", 101L, ContainerType.ADTS_AAC, sampleRate = 48_000, channelCount = 2, durationMs = 1_600L, amplitude = 0.75f, loudness = PlaybackLoudness(-5.0), codecLatencyFrames = 1),
            VideoSpec("V2", 102L, ContainerType.ADTS_AAC, sampleRate = 44_100, channelCount = 2, durationMs = 1_600L, amplitude = 0.08f, loudness = PlaybackLoudness(-24.0), codecLatencyFrames = 1),
            VideoSpec("V3", 103L, ContainerType.ADTS_AAC, sampleRate = 48_000, channelCount = 2, durationMs = 1_600L, amplitude = 0.75f, loudness = null, codecLatencyFrames = 2),
            VideoSpec("V4", 104L, ContainerType.ADTS_AAC, sampleRate = 48_000, channelCount = 1, durationMs = 1_600L, amplitude = 0.75f, loudness = PlaybackLoudness(-6.0), codecLatencyFrames = 1),
            VideoSpec("V5", 105L, ContainerType.ADTS_AAC, sampleRate = 48_000, channelCount = 2, durationMs = 1_600L, amplitude = 0.75f, loudness = null, codecLatencyFrames = 1),
        ).associateBy { it.bvid }

        createProbeHost(specs)
        val items = listOf("V1", "V2", "V3", "V4", "V5").map(::playlistItem)
        startPlaylist(items)
        openVideo(specs.getValue("V1"))

        waitUntil(desc = "V5 reaches end") { host.isAtEnd("V5") }
        probe.markPhase("BEFORE_INPLACE_REPLAY_V5")
        host.replayCurrent("V5")
        waitUntil(desc = "V5 replay starts") { !host.isAtEnd("V5") && host.engineOrNull()?.state?.value?.isPlaying == true }
        waitUntil(desc = "V5 replay ends") { host.isAtEnd("V5") }

        probe.markPhase("BEFORE_REOPEN_REPLAY_V5")
        val engine = host.engineOrNull() as Media3PlaybackEngine
        val (detailV5, sourceV5) = buildMedia(specs.getValue("V5"))
        engine.stopAndReset()
        drainMainLooper(5)
        engine.open(sourceV5, 0L, true, com.smdaf.app.feature.video.player.engine.EngineMediaMetadata(title = detailV5.title), resetForNewVideo = true, mediaId = "V5")
        waitUntil(desc = "V5 reopen starts") { engine.state.value.isPlaying }
        waitUntil(desc = "V5 reopen ends") { engine.state.value.isEnded }

        probe.dumpReport("SCENARIO_1A_ADTS_AUTO_ADVANCE")
    }

    // ==================== SCENARIO 1B: 5-video REAL DASH fMP4 + duration mismatch + dropped EOS frame + Replay ====================
    @Test
    fun `scenario 1B playlist auto advance 5 real DASH fMP4 videos with CSD changes duration overrun and dropped EOS frame plus replay`() {
        val specs = listOf(
            // V1: 48kHz stereo loud, audio runs 200ms PAST DashManifest.durationMs!
            VideoSpec("D1", 201L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 1_600L, manifestDurationMs = 1_400L, amplitude = 0.75f, loudness = PlaybackLoudness(-5.0), codecLatencyFrames = 1),
            // V2: 48kHz stereo quiet, same sample rate, DIFFERENT bitrate/CSD, drops last frame on EOS!
            VideoSpec("D2", 202L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 1_500L, amplitude = 0.08f, loudness = PlaybackLoudness(-24.0), audioBitrate = 192_000, codecLatencyFrames = 2, dropLastFrameOnEos = true),
            // V3: 44.1kHz stereo loud, NO loudness metadata, forces codec reinit!
            VideoSpec("D3", 203L, ContainerType.DASH_FMP4, sampleRate = 44_100, channelCount = 2, durationMs = 1_600L, amplitude = 0.75f, loudness = null, audioBitrate = 128_000, codecLatencyFrames = 1, dropLastFrameOnEos = true),
            // V4: 48kHz stereo loud, WITH loudness metadata, audio overrun past manifest
            VideoSpec("D4", 204L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 1_700L, manifestDurationMs = 1_400L, amplitude = 0.75f, loudness = PlaybackLoudness(-6.0), audioBitrate = 320_000, codecLatencyFrames = 2),
            // V5: 48kHz stereo loud, NO loudness metadata
            VideoSpec("D5", 205L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 1_600L, amplitude = 0.75f, loudness = null, audioBitrate = 128_000, codecLatencyFrames = 1),
        ).associateBy { it.bvid }

        createProbeHost(specs)
        val items = listOf("D1", "D2", "D3", "D4", "D5").map(::playlistItem)
        startPlaylist(items)
        openVideo(specs.getValue("D1"))

        waitUntil(timeoutMs = 25_000L, desc = "D5 reaches end") { host.isAtEnd("D5") }
        probe.markPhase("BEFORE_INPLACE_REPLAY_D5")
        host.replayCurrent("D5")
        waitUntil(desc = "D5 replay starts") { !host.isAtEnd("D5") && host.engineOrNull()?.state?.value?.isPlaying == true }
        waitUntil(desc = "D5 replay ends") { host.isAtEnd("D5") }

        probe.dumpReport("SCENARIO_1B_DASH_AUTO_ADVANCE")
        probe.checkLoudFrames()
    }

    // ==================== SCENARIO 1C: Raw WAV bypass mode 5-video auto-advance + Replay ====================
    @Test
    fun `scenario 1C raw WAV audio bypass mode 5 videos auto advance plus replay`() {
        val specs = listOf(
            VideoSpec("W1", 301L, ContainerType.RAW_WAV, sampleRate = 48_000, channelCount = 2, durationMs = 1_400L, amplitude = 0.75f, loudness = PlaybackLoudness(-5.0)),
            VideoSpec("W2", 302L, ContainerType.RAW_WAV, sampleRate = 44_100, channelCount = 2, durationMs = 1_400L, amplitude = 0.08f, loudness = PlaybackLoudness(-24.0)),
            VideoSpec("W3", 303L, ContainerType.RAW_WAV, sampleRate = 48_000, channelCount = 2, durationMs = 1_400L, amplitude = 0.75f, loudness = null),
            VideoSpec("W4", 304L, ContainerType.RAW_WAV, sampleRate = 48_000, channelCount = 1, durationMs = 1_400L, amplitude = 0.75f, loudness = PlaybackLoudness(-6.0)),
            VideoSpec("W5", 305L, ContainerType.RAW_WAV, sampleRate = 48_000, channelCount = 2, durationMs = 1_400L, amplitude = 0.75f, loudness = null),
        ).associateBy { it.bvid }

        createProbeHost(specs)
        startPlaylist(listOf("W1", "W2", "W3", "W4", "W5").map(::playlistItem))
        openVideo(specs.getValue("W1"))

        waitUntil(timeoutMs = 20_000L, desc = "W5 reaches end") { host.isAtEnd("W5") }
        probe.markPhase("BEFORE_REPLAY_W5")
        host.replayCurrent("W5")
        waitUntil(desc = "W5 replay ends") { host.isAtEnd("W5") }

        probe.dumpReport("SCENARIO_1C_RAW_WAV_BYPASS")
    }

    // ==================== SCENARIO 2: Fullscreen / Queue Seek across 5 videos + Replay ====================
    @Test
    fun `scenario 2 queue seekToQueueItem across 5 videos forward backward and replay`() {
        val specs = listOf(
            VideoSpec("Q1", 401L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = PlaybackLoudness(-5.0)),
            VideoSpec("Q2", 402L, ContainerType.DASH_FMP4, sampleRate = 44_100, channelCount = 2, durationMs = 2_000L, amplitude = 0.08f, loudness = PlaybackLoudness(-24.0)),
            VideoSpec("Q3", 403L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = null),
            VideoSpec("Q4", 404L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = PlaybackLoudness(-6.0)),
            VideoSpec("Q5", 405L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = null),
        ).associateBy { it.bvid }

        createProbeHost(specs, resolveDelayMs = { 40L })
        val items = listOf("Q1", "Q2", "Q3", "Q4", "Q5").map(::playlistItem)
        startPlaylist(items)
        openVideo(specs.getValue("Q1"))

        fun playSome(bvid: String, ms: Long = 700L) {
            waitUntil(desc = "$bvid playing past ${ms}ms") {
                host.snapshot.value.bvid == bvid &&
                    player.currentPosition >= ms
            }
        }

        playSome("Q1", 600L)
        for (target in listOf("Q2", "Q3", "Q4", "Q5", "Q2", "Q5")) {
            probe.markPhase("SEEK_TO_$target")
            host.switchToQueueItem(playlistItem(target), autoPlay = true)
            playSome(target, 700L)
        }
        probe.markPhase("REPLAY_Q5")
        host.replayCurrent("Q5")
        drainMainLooper(5)
        playSome("Q5", 700L)

        probe.dumpReport("SCENARIO_2_QUEUE_SEEK")
    }

    // ==================== SCENARIO 3: Manual switch via stopAndReset + open (instant AND delayed) + Replay ====================
    @Test
    fun `scenario 3 manual switch via updateMetadata stopAndReset and open instant and delayed plus replay`() {
        val specs = listOf(
            VideoSpec("M1", 501L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = PlaybackLoudness(-5.0)),
            VideoSpec("M2", 502L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.08f, loudness = PlaybackLoudness(-24.0)),
            VideoSpec("M3", 503L, ContainerType.DASH_FMP4, sampleRate = 44_100, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = null),
            VideoSpec("M4", 504L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = PlaybackLoudness(-6.0)),
            VideoSpec("M5", 505L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = null),
        ).associateBy { it.bvid }

        createProbeHost(specs)
        fun switchManually(spec: VideoSpec, delayStepsAfterStop: Int) {
            probe.markPhase("MANUAL_SWITCH_${spec.bvid}_delay=$delayStepsAfterStop")
            val (detail, source) = buildMedia(spec)
            // Exact VideoScreen flow: updateMetadata(newBvid) calls clearLoadedSource() -> engine.stopAndReset()!
            host.updateMetadata(bvid = spec.bvid, title = detail.title, creatorName = detail.creatorName)
            if (delayStepsAfterStop > 0) {
                drainMainLooper(delayStepsAfterStop)
            }
            host.ensureSourceLoaded(
                bvid = spec.bvid,
                cid = detail.cid,
                resumePositionMs = 0L,
                source = source,
                revision = 1,
                autoPlay = true,
            )
            waitUntil(desc = "${spec.bvid} plays >= 700ms") {
                host.ownsSource(spec.bvid) &&
                    player.currentPosition >= 700L
            }
        }

        // Instant (0 delay: open runs synchronously right after stopAndReset before playback thread finishes stop!)
        switchManually(specs.getValue("M1"), delayStepsAfterStop = 0)
        switchManually(specs.getValue("M2"), delayStepsAfterStop = 0)
        // Delayed (playback thread processes stop/onDisabled/onReset before open!)
        switchManually(specs.getValue("M3"), delayStepsAfterStop = 8)
        // Instant again
        switchManually(specs.getValue("M4"), delayStepsAfterStop = 0)
        switchManually(specs.getValue("M5"), delayStepsAfterStop = 0)

        probe.markPhase("INPLACE_REPLAY_M5")
        host.replayCurrent("M5")
        drainMainLooper(5)
        waitUntil(desc = "M5 replay >= 700ms") {
            player.currentPosition >= 700L
        }

        probe.dumpReport("SCENARIO_3_MANUAL_STOP_AND_RESET")
    }

    // ==================== SCENARIO 4: Manual switch via prepareForSourceSwitch WITHOUT stopAndReset (openMiniItem & switchPage) ====================
    @Test
    fun `scenario 4 manual switch via openMiniItem and switchPage without stopAndReset plus replay`() {
        val pageSpecs = listOf(
            VideoSpec("P1", 601L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = PlaybackLoudness(-5.0)),
            VideoSpec("P2", 602L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.08f, loudness = PlaybackLoudness(-24.0)),
            VideoSpec("P3", 603L, ContainerType.DASH_FMP4, sampleRate = 44_100, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = null),
            VideoSpec("P4", 604L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = PlaybackLoudness(-6.0)),
            VideoSpec("P5", 605L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = null),
        )
        val specs = pageSpecs.associateBy { it.bvid }

        val pages = listOf(
            VideoPage(cid = 701L, page = 1, part = "Part1", durationSeconds = 2L),
            VideoPage(cid = 702L, page = 2, part = "Part2", durationSeconds = 2L),
            VideoPage(cid = 703L, page = 3, part = "Part3", durationSeconds = 2L),
        )
        val multiPageByCid = mapOf(
            701L to VideoSpec("MP", 701L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = PlaybackLoudness(-5.0), pages = pages),
            702L to VideoSpec("MP", 702L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.08f, loudness = PlaybackLoudness(-24.0), pages = pages),
            703L to VideoSpec("MP", 703L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = null, pages = pages),
        )

        createProbeHost(
            specs,
            resolveDelayMs = { bvid -> if (bvid in listOf("P2", "P4")) 60L else 0L },
            loadPartOverride = { _, cid, _ ->
                delay(30L)
                buildMedia(multiPageByCid.getValue(cid))
            },
        )

        openVideo(specs.getValue("P1"))
        waitUntil(desc = "P1 plays") { player.currentPosition >= 600L }

        for (id in listOf("P2", "P3", "P4", "P5")) {
            probe.markPhase("OPEN_MINI_$id")
            host.openMiniItem(playlistItem(id), autoPlay = true)
            waitUntil(desc = "$id plays") {
                host.ownsSource(id) && player.currentPosition >= 600L
            }
        }

        // Now test switchPage across 3 pages of same BVID
        probe.markPhase("SWITCH_PAGE_MP_701")
        openVideo(multiPageByCid.getValue(701L))
        waitUntil(desc = "MP 701 plays") { host.ownsSource("MP", 701L) && player.currentPosition >= 600L }
        for (cid in listOf(702L, 703L)) {
            probe.markPhase("SWITCH_PAGE_MP_$cid")
            host.switchPage(cid, autoPlay = true)
            waitUntil(desc = "MP $cid plays") { host.ownsSource("MP", cid) && player.currentPosition >= 600L }
        }
        probe.markPhase("REPLAY_MP_703")
        host.replayCurrent("MP")
        drainMainLooper(5)
        waitUntil(desc = "MP 703 replay") { player.currentPosition >= 600L }

        probe.dumpReport("SCENARIO_4_MINI_AND_SWITCH_PAGE")
    }

    // ==================== SCENARIO 5: Mid-video seek while V2 is ALREADY pre-buffered (readingPeriod on V2) ====================
    @Test
    fun `scenario 5 mid video seek while next video already prebuffered then continue to V2 and V3 plus replay`() {
        val specs = listOf(
            VideoSpec("S1", 801L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_400L, amplitude = 0.08f, loudness = PlaybackLoudness(-24.0), codecLatencyFrames = 1),
            VideoSpec("S2", 802L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = PlaybackLoudness(-5.0), codecLatencyFrames = 1),
            VideoSpec("S3", 803L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_000L, amplitude = 0.75f, loudness = null, codecLatencyFrames = 1),
        ).associateBy { it.bvid }

        createProbeHost(specs)
        startPlaylist(listOf("S1", "S2", "S3").map(::playlistItem))
        openVideo(specs.getValue("S1"))

        // Let S1 play until S2 is pre-buffered & readingPeriod advances onto S2 (onStreamChanged called for S2!)
        waitUntil(desc = "S1 playing past 1200ms with S2 prebuffered") {
            host.snapshot.value.bvid == "S1" &&
                player.currentPosition >= 1_200L
        }
        probe.markPhase("MID_VIDEO_SEEK_S1_TO_400MS")
        host.engineOrNull()!!.seekTo(400L)
        drainMainLooper(10)
        probe.markPhase("MID_VIDEO_SEEK_S1_TO_1500MS")
        host.engineOrNull()!!.seekTo(1_500L)

        waitUntil(timeoutMs = 20_000L, desc = "S3 reaches end") { host.isAtEnd("S3") }
        probe.markPhase("REPLAY_S3")
        host.replayCurrent("S3")
        waitUntil(desc = "S3 replay ends") { host.isAtEnd("S3") }

        probe.dumpReport("SCENARIO_5_PREBUFFERED_SEEK")
    }

    // ==================== SCENARIO 6: Quality change / Codec preference / background & foreground across videos ====================
    @Test
    fun `scenario 6 track reselection quality change and background foreground across videos plus replay`() {
        val specs = listOf(
            VideoSpec("T1", 901L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_400L, amplitude = 0.75f, loudness = PlaybackLoudness(-5.0), multiVideoQualities = true),
            VideoSpec("T2", 902L, ContainerType.DASH_FMP4, sampleRate = 48_000, channelCount = 2, durationMs = 2_400L, amplitude = 0.75f, loudness = null, multiVideoQualities = true),
            VideoSpec("T3", 903L, ContainerType.DASH_FMP4, sampleRate = 44_100, channelCount = 2, durationMs = 2_400L, amplitude = 0.75f, loudness = PlaybackLoudness(-6.0), multiVideoQualities = true),
        ).associateBy { it.bvid }

        createProbeHost(specs)
        host.serviceConnector = { null }
        host.setBackgroundPlayback(true)
        startPlaylist(listOf("T1", "T2", "T3").map(::playlistItem))
        openVideo(specs.getValue("T1"))

        val engine = host.engineOrNull() as Media3PlaybackEngine
        waitUntil(desc = "T1 playing >= 500ms") { engine.player.currentPosition >= 500L }

        probe.markPhase("SELECT_QUALITY_720P")
        engine.selectQuality("720P")
        drainMainLooper(15)

        probe.markPhase("BACKGROUND_AUDIO_ONLY")
        host.background()
        drainMainLooper(20)

        probe.markPhase("FOREGROUND_RESTORE_VIDEO")
        host.foreground()
        drainMainLooper(15)

        probe.markPhase("CODEC_PREF_AVC")
        host.setVideoCodecPreference(VideoCodecPreference.AVC)
        drainMainLooper(15)

        waitUntil(timeoutMs = 25_000L, desc = "T2 playing") {
            host.snapshot.value.bvid == "T2" && engine.player.currentPosition >= 500L
        }
        probe.markPhase("T2_BG_FG")
        host.background()
        drainMainLooper(25)
        host.foreground()

        waitUntil(timeoutMs = 25_000L, desc = "T3 ends") { host.isAtEnd("T3") }
        probe.markPhase("REPLAY_T3")
        host.replayCurrent("T3")
        waitUntil(desc = "T3 replay ends") { host.isAtEnd("T3") }

        probe.dumpReport("SCENARIO_6_TRACK_RESELECT_BG_FG")
    }

    // ==================== SCENARIO 7: Quiet intro -> Loud section + Partial write backpressure + Replay ====================
    @Test
    fun `scenario 7 quiet intro to loud section and sink backpressure plus multi video`() {
        val specs = listOf(
            VideoSpec(
                bvid = "Q2L",
                cid = 1001L,
                container = ContainerType.DASH_FMP4,
                sampleRate = 48_000,
                channelCount = 2,
                durationMs = 4_000L,
                amplitude = 0.75f,
                loudness = null,
                quietIntroMs = 2_000L,
                quietIntroAmplitude = 0.05f,
            ),
            VideoSpec(
                bvid = "LOUD_AFTER",
                cid = 1002L,
                container = ContainerType.DASH_FMP4,
                sampleRate = 48_000,
                channelCount = 2,
                durationMs = 1_600L,
                amplitude = 0.75f,
                loudness = null,
            ),
        ).associateBy { it.bvid }

        createProbeHost(specs, partialWriteEveryN = 3)
        startPlaylist(listOf("Q2L", "LOUD_AFTER").map(::playlistItem))
        openVideo(specs.getValue("Q2L"))

        waitUntil(timeoutMs = 25_000L, desc = "LOUD_AFTER ends") { host.isAtEnd("LOUD_AFTER") }
        probe.markPhase("REPLAY_LOUD_AFTER")
        host.replayCurrent("LOUD_AFTER")
        waitUntil(desc = "LOUD_AFTER replay ends") { host.isAtEnd("LOUD_AFTER") }

        probe.dumpReport("SCENARIO_7_QUIET_TO_LOUD_AND_BACKPRESSURE")
        probe.checkLoudFrames(afterQuietIntro = true)
    }
}

// ==================== PROBE DATA MODELS ====================

private enum class ContainerType { ADTS_AAC, DASH_FMP4, RAW_WAV }

private data class VideoSpec(
    val bvid: String,
    val cid: Long,
    val container: ContainerType,
    val sampleRate: Int = 48_000,
    val channelCount: Int = 2,
    val durationMs: Long = 1_600L,
    val manifestDurationMs: Long? = null,
    val amplitude: Float = 0.75f,
    val loudness: PlaybackLoudness? = null,
    val audioBitrate: Int = 128_000,
    val codecLatencyFrames: Int = 1,
    val dropLastFrameOnEos: Boolean = false,
    val emitPcmFloat: Boolean = false,
    val multiVideoQualities: Boolean = false,
    val quietIntroMs: Long = 0L,
    val quietIntroAmplitude: Float = 0.05f,
    val pages: List<VideoPage> = emptyList(),
)

private data class BufferSampleRecord(
    val phase: String,
    val engineMediaId: String,
    val playerItemId: String,
    val ptsUs: Long,
    val preRms: Double,
    val postRms: Double,
    val eqEnabled: Boolean,
    val appliedGain: Float,
)

// ==================== RUNTIME AUDIO PROBE ====================

@UnstableApi
private class RuntimeAudioProbe(private val partialWriteEveryN: Int = 0) {
    lateinit var clock: FakeClock
    private var engine: Media3PlaybackEngine? = null
    @Volatile
    var playerItemId: String = ""
    private var equalizer: VolumeEqualizerAudioProcessor? = null

    @Volatile
    private var currentPhase: String = "INIT"
    private val events = CopyOnWriteArrayList<String>()
    private val buffers = CopyOnWriteArrayList<BufferSampleRecord>()
    private val hwWrites = CopyOnWriteArrayList<Triple<String, Double, Float>>() // phase/media, rms, volume

    val codecAdapterFactory = MediaCodecAdapter.Factory { config ->
        val mime = config.format.sampleMimeType.orEmpty()
        val csd = config.format.initializationData.joinToString(",") { bytes ->
            bytes.joinToString("") { "%02x".format(it) }
        }
        logEvent("CODEC_CREATE(name=${config.codecInfo.name}, mime=$mime, sr=${config.format.sampleRate}, ch=${config.format.channelCount}, csd=$csd)")
        if (MimeTypes.isVideo(mime)) {
            DummyVideoCodecAdapter(this)
        } else {
            DeterministicAudioCodecAdapter(this, config.format)
        }
    }

    fun attachEngine(e: Media3PlaybackEngine) {
        engine = e
    }

    fun markPhase(phase: String) {
        currentPhase = phase
        logEvent("=== PHASE: $phase === ${snapshotState()}")
    }

    fun logEvent(msg: String) {
        val t = if (::clock.isInitialized) clock.elapsedRealtime() else 0L
        events.add("[t=${t}ms] $msg")
    }

    fun instrumentAudioRenderer(renderer: MediaCodecAudioRenderer) {
        val sinkField = findField(renderer.javaClass, "audioSink")
        val eqSink = sinkField.get(renderer) as EqualizingAudioSink

        val eqField = findField(EqualizingAudioSink::class.java, "equalizer")
        equalizer = eqField.get(eqSink) as VolumeEqualizerAudioProcessor

        val innerSinkField = findField(ForwardingAudioSink::class.java, "sink")
        val realDefaultSink = innerSinkField.get(eqSink) as DefaultAudioSink

        val capturingProvider = CapturingAudioOutputProvider(this, partialWriteEveryN)
        realDefaultSink.setAudioOutputProvider(capturingProvider)

        // Wrap inner sink (POST-EqualizingAudioSink -> DefaultAudioSink)
        val postSpy = PostEqSpySink(realDefaultSink, this)
        innerSinkField.set(eqSink, postSpy)

        // Wrap outer sink (MediaCodecAudioRenderer -> PRE-EqualizingAudioSink)
        val preSpy = PreEqSpySink(eqSink, postSpy, this)
        sinkField.set(renderer, preSpy)

        logEvent("INSTRUMENTED MediaCodecAudioRenderer + EqualizingAudioSink + DefaultAudioSink")
    }

    val outputGain: Double get() {
        val block = buffers.lastOrNull { it.preRms > 0.0 } ?: return 0.0
        return block.postRms / block.preRms * (hwWrites.lastOrNull()?.third ?: 0f)
    }

    fun recordHwWrite(rms: Double, volume: Float) {
        val m = engine?.currentMediaId.orEmpty()
        hwWrites.add(Triple("$currentPhase|$m", rms, volume))
    }

    fun recordBuffer(ptsUs: Long, preRms: Double, postRms: Double) {
        buffers.add(
            BufferSampleRecord(
                phase = currentPhase,
                engineMediaId = engine?.currentMediaId.orEmpty(),
                playerItemId = playerItemId,
                ptsUs = ptsUs,
                preRms = preRms,
                postRms = postRms,
                eqEnabled = equalizer?.enabled == true,
                appliedGain = equalizer?.currentGain ?: Float.NaN,
            ),
        )
    }

    fun snapshotState(): String = "eqEn=${equalizer?.enabled} gain=${equalizer?.currentGain}"

    fun checkLoudFrames(afterQuietIntro: Boolean = false) {
        val loud = buffers.filter { it.preRms > 0.3 }
        val settled = if (afterQuietIntro) loud.dropWhile { it.ptsUs - loud.first().ptsUs < 220_000 } else loud
        val loudest = settled.maxBy { it.postRms / it.preRms }
        check(loudest.postRms / loudest.preRms <= 0.352) { "Previous gain leaked into loud audio: $loudest" }
        check(loud.last().postRms / loud.last().preRms < 0.2) { "Loud ending stayed at startup gain" }
    }

    fun dumpReport(title: String) {
        println("\n==================== $title ====================")
        println("--- KEY EVENTS (${events.size}) ---")
        events.forEach { println("  $it") }

        println("--- PER-(PHASE, MEDIA) BUFFER SUMMARY (total=${buffers.size}) ---")
        val grouped = buffers.groupBy { "${it.phase} | eng=${it.engineMediaId} | ply=${it.playerItemId}" }
        for ((groupKey, list) in grouped) {
            if (list.isEmpty()) continue
            val first = list.first()
            val tail = list.drop(list.size / 2).ifEmpty { list }
            val avgPre = tail.map { it.preRms }.average()
            val avgPost = tail.map { it.postRms }.average()
            val effGain = if (avgPre > 1e-6) avgPost / avgPre else Double.NaN
            val last = list.last()
            val anomaly = list.count { it.preRms > 0.30 && it.postRms / it.preRms > 0.65 }
            println(
                "  [$groupKey] n=${list.size} preRms=${"%.4f".format(avgPre)} postRms=${"%.4f".format(avgPost)} " +
                    "effGain=${"%.3f".format(effGain)} eqEn=${last.eqEnabled} " +
                    "firstPtsUs=${first.ptsUs} firstRms=${first.preRms}->${first.postRms} " +
                    "firstGain=${"%.3f".format(first.appliedGain)} lastGain=${"%.3f".format(last.appliedGain)} " +
                    "loudUnattenuated=$anomaly",
            )
        }
        println("==================== END $title ====================\n")
    }

    companion object {
        fun findField(clazz: Class<*>, name: String): Field {
            var c: Class<*>? = clazz
            while (c != null) {
                try {
                    return c.getDeclaredField(name).apply { isAccessible = true }
                } catch (_: NoSuchFieldException) {
                    c = c.superclass
                }
            }
            throw NoSuchFieldException("Field $name not found on ${clazz.name}")
        }

        fun computeRms(buffer: ByteBuffer, encoding: Int): Double {
            val start = buffer.position()
            val limit = buffer.limit()
            val bytes = limit - start
            if (bytes <= 0) return 0.0
            var sumSq = 0.0
            var count = 0
            var pos = start
            when (encoding) {
                C.ENCODING_PCM_16BIT -> while (pos + 1 < limit) {
                    val s = buffer.getShort(pos) / 32768.0
                    sumSq += s * s
                    count += 1
                    pos += 2
                }
                C.ENCODING_PCM_FLOAT -> while (pos + 3 < limit) {
                    val s = buffer.getFloat(pos).toDouble()
                    sumSq += s * s
                    count += 1
                    pos += 4
                }
                C.ENCODING_PCM_24BIT -> while (pos + 2 < limit) {
                    val b0 = buffer.get(pos).toInt() and 0xFF
                    val b1 = buffer.get(pos + 1).toInt() and 0xFF
                    val b2 = buffer.get(pos + 2).toInt()
                    val s = ((b2 shl 16) or (b1 shl 8) or b0) / 8_388_608.0
                    sumSq += s * s
                    count += 1
                    pos += 3
                }
                C.ENCODING_PCM_32BIT -> while (pos + 3 < limit) {
                    val s = buffer.getInt(pos) / 2_147_483_648.0
                    sumSq += s * s
                    count += 1
                    pos += 4
                }
            }
            return if (count > 0) sqrt(sumSq / count) else 0.0
        }
    }
}

@UnstableApi
private class PostEqSpySink(
    delegate: AudioSink,
    private val probe: RuntimeAudioProbe,
) : ForwardingAudioSink(delegate) {
    @Volatile
    var lastEncoding: Int = C.ENCODING_PCM_16BIT
    @Volatile
    var lastPostRms: Double = 0.0

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        lastEncoding = audioSinkConfig.format.pcmEncoding
        super.configure(audioSinkConfig)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        lastPostRms = RuntimeAudioProbe.computeRms(buffer, lastEncoding)
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }
}

@UnstableApi
private class PreEqSpySink(
    delegate: AudioSink,
    private val postSpy: PostEqSpySink,
    private val probe: RuntimeAudioProbe,
) : ForwardingAudioSink(delegate) {
    @Volatile
    private var encoding: Int = C.ENCODING_PCM_16BIT

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        encoding = audioSinkConfig.format.pcmEncoding
        super.configure(audioSinkConfig)
        probe.logEvent(
            "SINK_CONFIGURE(mime=${audioSinkConfig.format.sampleMimeType}, sr=${audioSinkConfig.format.sampleRate}, " +
                "ch=${audioSinkConfig.format.channelCount}, enc=${audioSinkConfig.format.pcmEncoding}) -> ${probe.snapshotState()}",
        )
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        val preRms = RuntimeAudioProbe.computeRms(buffer, encoding)
        val consumed = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        if (consumed) {
            probe.recordBuffer(presentationTimeUs, preRms, postSpy.lastPostRms)
        }
        return consumed
    }

    override fun handleDiscontinuity() {
        super.handleDiscontinuity()
        probe.logEvent("SINK_DISCONTINUITY -> ${probe.snapshotState()}")
    }

    override fun playToEndOfStream() {
        super.playToEndOfStream()
        probe.logEvent("SINK_PLAY_TO_EOS -> ${probe.snapshotState()}")
    }

    override fun flush() {
        super.flush()
        probe.logEvent("SINK_FLUSH -> ${probe.snapshotState()}")
    }

    override fun reset() {
        super.reset()
        probe.logEvent("SINK_RESET -> ${probe.snapshotState()}")
    }
}

// ==================== CAPTURING AUDIO OUTPUT PROVIDER (REAL DefaultAudioSink) ====================

@UnstableApi
private class CapturingAudioOutputProvider(
    private val probe: RuntimeAudioProbe,
    private val partialWriteEveryN: Int = 0,
) : AudioOutputProvider {
    private var clock: Clock = Clock.DEFAULT
    private val listeners = CopyOnWriteArrayList<AudioOutputProvider.Listener>()

    override fun getFormatSupport(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.FormatSupport {
        val fmt = formatConfig.format
        return if (fmt.sampleMimeType == MimeTypes.AUDIO_RAW && Util.isEncodingLinearPcm(fmt.pcmEncoding)) {
            AudioOutputProvider.FormatSupport.Builder()
                .setFormatSupportLevel(AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY)
                .build()
        } else {
            AudioOutputProvider.FormatSupport.UNSUPPORTED
        }
    }

    override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.OutputConfig {
        val fmt = formatConfig.format
        val chCount = fmt.channelCount.coerceAtLeast(1)
        val frameBytes = Util.getPcmFrameSize(fmt.pcmEncoding, chCount).coerceAtLeast(2)
        val bufferSize = frameBytes * (fmt.sampleRate.coerceAtLeast(8000) / 10)
        return AudioOutputProvider.OutputConfig.Builder()
            .setEncoding(fmt.pcmEncoding)
            .setSampleRate(fmt.sampleRate.coerceAtLeast(8000))
            .setChannelMask(Util.getAudioTrackChannelConfig(chCount))
            .setBufferSize(bufferSize)
            .setAudioAttributes(formatConfig.audioAttributes)
            .setAudioSessionId(formatConfig.audioSessionId)
            .setUsePlaybackParameters(formatConfig.enablePlaybackParameters)
            .build()
    }

    override fun getAudioOutput(outputConfig: AudioOutputProvider.OutputConfig): AudioOutput =
        CapturingAudioOutput(outputConfig, probe, { clock }, partialWriteEveryN)

    override fun addListener(listener: AudioOutputProvider.Listener) {
        listeners.add(listener)
    }

    override fun removeListener(listener: AudioOutputProvider.Listener) {
        listeners.remove(listener)
    }

    override fun setClock(clock: Clock) {
        this.clock = clock
    }

    override fun release() = Unit
}

@UnstableApi
private class CapturingAudioOutput(
    private val config: AudioOutputProvider.OutputConfig,
    private val probe: RuntimeAudioProbe,
    private val clockProvider: () -> Clock,
    private val partialWriteEveryN: Int,
) : AudioOutput {
    private val channelCount = Integer.bitCount(config.channelMask).coerceAtLeast(1)
    private val bytesPerFrame = Util.getPcmFrameSize(config.encoding, channelCount).coerceAtLeast(2)
    private var playing = false
    private var volume = 1f
    private var playbackParameters = PlaybackParameters.DEFAULT
    private var writtenFrames = 0L
    private var playedFramesAtAnchor = 0L
    private var playAnchorElapsedMs = 0L
    private var writeCalls = 0
    private val listeners = CopyOnWriteArrayList<AudioOutput.Listener>()

    private fun currentPlayedFrames(): Long {
        if (!playing) return playedFramesAtAnchor.coerceAtMost(writtenFrames)
        val elapsedMs = (clockProvider().elapsedRealtime() - playAnchorElapsedMs).coerceAtLeast(0L)
        val advanced = (elapsedMs * config.sampleRate * playbackParameters.speed / 1000.0).toLong()
        return (playedFramesAtAnchor + advanced).coerceAtMost(writtenFrames)
    }

    override fun play() {
        if (!playing) {
            playAnchorElapsedMs = clockProvider().elapsedRealtime()
            playing = true
        }
    }

    override fun pause() {
        if (playing) {
            playedFramesAtAnchor = currentPlayedFrames()
            playing = false
        }
    }

    override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
        val rem = buffer.remaining()
        if (rem == 0) return true
        writeCalls += 1
        // Limit buffered lead ahead of playback head to 250ms (realistic AudioTrack buffer backpressure!)
        val maxQueuedFrames = (config.sampleRate / 4).toLong()
        val queuedFrames = writtenFrames - currentPlayedFrames()
        if (queuedFrames >= maxQueuedFrames) {
            return false
        }
        val toConsume = if (partialWriteEveryN > 0 && writeCalls % partialWriteEveryN == 0 && rem >= bytesPerFrame * 2) {
            ((rem / 2) / bytesPerFrame) * bytesPerFrame
        } else {
            rem
        }
        val slice = buffer.duplicate().order(buffer.order())
        slice.limit(slice.position() + toConsume)
        val rms = RuntimeAudioProbe.computeRms(slice, config.encoding)
        probe.recordHwWrite(rms, volume)
        buffer.position(buffer.position() + toConsume)
        writtenFrames += toConsume / bytesPerFrame
        return !buffer.hasRemaining()
    }

    override fun flush() {
        writtenFrames = 0L
        playedFramesAtAnchor = 0L
        playAnchorElapsedMs = clockProvider().elapsedRealtime()
        playing = false
    }

    override fun stop() {
        playedFramesAtAnchor = writtenFrames
        playing = false
    }

    override fun release() {
        playing = false
    }

    override fun setVolume(volume: Float) {
        this.volume = volume
    }

    override fun isOffloadedPlayback(): Boolean = false
    override fun getAudioSessionId(): Int = config.audioSessionId
    override fun getSampleRate(): Int = config.sampleRate
    override fun getBufferSizeInFrames(): Long = (config.bufferSize / bytesPerFrame).toLong().coerceAtLeast(1L)

    override fun getPositionUs(): Long {
        val frames = currentPlayedFrames()
        return (frames * 1_000_000L + config.sampleRate - 1) / config.sampleRate
    }

    override fun getPlaybackParameters(): PlaybackParameters = playbackParameters
    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        if (playing) {
            playedFramesAtAnchor = currentPlayedFrames()
            playAnchorElapsedMs = clockProvider().elapsedRealtime()
        }
        this.playbackParameters = playbackParameters
    }

    override fun isStalled(): Boolean = false
    override fun addListener(listener: AudioOutput.Listener) { listeners.add(listener) }
    override fun removeListener(listener: AudioOutput.Listener) { listeners.remove(listener) }
    override fun setOffloadDelayPadding(delayInFrames: Int, paddingInFrames: Int) = Unit
    override fun setOffloadEndOfStream() = Unit
    override fun attachAuxEffect(effectId: Int) = Unit
    override fun setAuxEffectSendLevel(level: Float) = Unit
    override fun setPreferredDevice(audioDeviceInfo: android.media.AudioDeviceInfo?) = Unit
}

// ==================== DETERMINISTIC COMPRESSED AUDIO CODEC ADAPTER ====================

@UnstableApi
private class DeterministicAudioCodecAdapter(
    private val probe: RuntimeAudioProbe,
    private val inputFormat: Format,
) : MediaCodecAdapter {
    private val sampleRate = inputFormat.sampleRate.takeIf { it > 0 } ?: 48_000
    private val channelCount = inputFormat.channelCount.takeIf { it > 0 } ?: 2
    private var outputEncoding = C.ENCODING_PCM_16BIT

    private val inputBuffers = Array(4) { ByteBuffer.allocateDirect(4096).order(ByteOrder.LITTLE_ENDIAN) }
    private val freeInputIndices = ArrayDeque<Int>().apply { repeat(4) { add(it) } }

    private data class DecodedFrame(val data: ByteBuffer, val ptsUs: Long, val flags: Int, val dropOnEos: Boolean)
    private val pendingDecoded = ArrayDeque<DecodedFrame>()
    private val readyOutputs = ArrayDeque<DecodedFrame>()
    private val activeOutputs = HashMap<Int, DecodedFrame>()
    private val freeOutputIndices = ArrayDeque<Int>().apply { repeat(8) { add(it) } }

    private var formatReported = false
    private var latencyFrames = 1
    private var phaseSampleIndex = 0L
    private var released = false

    override fun dequeueInputBufferIndex(): Int {
        if (released || freeInputIndices.isEmpty()) return MediaCodec.INFO_TRY_AGAIN_LATER
        val idx = freeInputIndices.removeFirst()
        inputBuffers[idx].clear()
        return idx
    }

    override fun getInputBuffer(index: Int): ByteBuffer = inputBuffers[index]

    override fun queueInputBuffer(index: Int, offset: Int, size: Int, presentationTimeUs: Long, flags: Int) {
        val isEos = (flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
        if (isEos) {
            probe.logEvent("CODEC_EOS_IN(pending=${pendingDecoded.size})")
            // Real Android AAC/Opus codecs can drop the final buffered frame or emit empty EOS buffer
            if (pendingDecoded.peekLast()?.dropOnEos == true) {
                val dropped = pendingDecoded.removeLast()
                probe.logEvent("CODEC_DROPPED_LAST_FRAME(pts=${dropped.ptsUs})")
            }
            while (pendingDecoded.isNotEmpty()) {
                readyOutputs.addLast(pendingDecoded.removeFirst())
            }
            readyOutputs.addLast(DecodedFrame(ByteBuffer.allocateDirect(0), 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM, false))
        } else {
            val buf = inputBuffers[index]
            var amplitude = 0.5f
            var frameSamples = 1024
            var dropOnEos = false
            var emitFloat = false
            if (size >= 16 &&
                buf.get(offset) == 'S'.code.toByte() &&
                buf.get(offset + 1) == 'M'.code.toByte() &&
                buf.get(offset + 2) == 'D'.code.toByte() &&
                buf.get(offset + 3) == 'F'.code.toByte()
            ) {
                amplitude = Float.fromBits(buf.getInt(offset + 4))
                frameSamples = buf.getShort(offset + 8).toInt().coerceIn(64, 4096)
                val metaFlags = buf.get(offset + 10).toInt()
                dropOnEos = (metaFlags and 1) != 0
                emitFloat = (metaFlags and 2) != 0
                latencyFrames = buf.get(offset + 11).toInt().coerceIn(0, 4)
                if (emitFloat) outputEncoding = C.ENCODING_PCM_FLOAT
            }
            val pcm = synthesizePcm(frameSamples, amplitude, emitFloat)
            pendingDecoded.addLast(DecodedFrame(pcm, presentationTimeUs, 0, dropOnEos))
            while (pendingDecoded.size > latencyFrames) {
                readyOutputs.addLast(pendingDecoded.removeFirst())
            }
        }
        freeInputIndices.addLast(index)
    }

    private fun synthesizePcm(frameSamples: Int, amplitude: Float, floatPcm: Boolean): ByteBuffer {
        val bytesPerSample = if (floatPcm) 4 else 2
        val out = ByteBuffer.allocateDirect(frameSamples * channelCount * bytesPerSample).order(ByteOrder.nativeOrder())
        val omega = 2.0 * PI * 1000.0 / sampleRate
        for (i in 0 until frameSamples) {
            val v = (sin(omega * (phaseSampleIndex + i)) * amplitude).toFloat()
            for (ch in 0 until channelCount) {
                if (floatPcm) {
                    out.putFloat(v)
                } else {
                    val s = (v * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    out.putShort(s)
                }
            }
        }
        phaseSampleIndex += frameSamples
        out.flip()
        return out
    }

    override fun queueSecureInputBuffer(index: Int, offset: Int, info: CryptoInfo, presentationTimeUs: Long, flags: Int) {
        queueInputBuffer(index, offset, 0, presentationTimeUs, flags)
    }

    override fun dequeueOutputBufferIndex(bufferInfo: MediaCodec.BufferInfo): Int {
        if (released) return MediaCodec.INFO_TRY_AGAIN_LATER
        if (!formatReported && readyOutputs.isNotEmpty()) {
            formatReported = true
            return MediaCodec.INFO_OUTPUT_FORMAT_CHANGED
        }
        if (readyOutputs.isEmpty() || freeOutputIndices.isEmpty()) {
            return MediaCodec.INFO_TRY_AGAIN_LATER
        }
        val frame = readyOutputs.removeFirst()
        val idx = freeOutputIndices.removeFirst()
        activeOutputs[idx] = frame
        bufferInfo.offset = 0
        bufferInfo.size = frame.data.remaining()
        bufferInfo.presentationTimeUs = frame.ptsUs
        bufferInfo.flags = frame.flags
        if ((frame.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
            probe.logEvent("CODEC_EOS_OUT(size=${bufferInfo.size}, pts=${bufferInfo.presentationTimeUs})")
        }
        return idx
    }

    override fun getOutputFormat(): MediaFormat = MediaFormat.createAudioFormat(MimeTypes.AUDIO_RAW, sampleRate, channelCount).apply {
        setInteger(MediaFormat.KEY_PCM_ENCODING, outputEncoding)
    }

    override fun getOutputBuffer(index: Int): ByteBuffer? = activeOutputs[index]?.data

    override fun releaseOutputBuffer(index: Int, render: Boolean) {
        activeOutputs.remove(index)
        freeOutputIndices.addLast(index)
    }

    override fun releaseOutputBuffer(index: Int, renderTimeStampNs: Long) = releaseOutputBuffer(index, true)

    override fun flush() {
        probe.logEvent("CODEC_FLUSH(pending=${pendingDecoded.size}, ready=${readyOutputs.size})")
        pendingDecoded.clear()
        readyOutputs.clear()
        activeOutputs.clear()
        freeInputIndices.clear()
        repeat(4) { freeInputIndices.add(it) }
        freeOutputIndices.clear()
        repeat(8) { freeOutputIndices.add(it) }
        // Real Android MediaCodec does NOT re-emit INFO_OUTPUT_FORMAT_CHANGED on flush!
    }

    override fun release() {
        probe.logEvent("CODEC_RELEASE")
        released = true
        pendingDecoded.clear()
        readyOutputs.clear()
        activeOutputs.clear()
    }

    override fun setOnFrameRenderedListener(listener: MediaCodecAdapter.OnFrameRenderedListener, handler: Handler) = Unit
    override fun setOutputSurface(surface: Surface) = Unit
    override fun detachOutputSurface() = Unit
    override fun setParameters(params: Bundle) = Unit
    override fun setVideoScalingMode(scalingMode: Int) = Unit
    override fun needsReconfiguration(): Boolean = false
    override fun getMetrics(): PersistableBundle = PersistableBundle()
    override fun subscribeToVendorParameters(names: MutableList<String>) = Unit
    override fun unsubscribeFromVendorParameters(names: MutableList<String>) = Unit
}

@UnstableApi
private class DummyVideoCodecAdapter(
    private val probe: RuntimeAudioProbe,
) : MediaCodecAdapter {
    private val inputBuffers = Array(2) { ByteBuffer.allocateDirect(4096) }
    private val freeIn = ArrayDeque<Int>().apply { add(0); add(1) }
    private val outPts = ArrayDeque<Pair<Long, Int>>()
    private var formatReported = false

    override fun dequeueInputBufferIndex(): Int = if (freeIn.isEmpty()) MediaCodec.INFO_TRY_AGAIN_LATER else freeIn.removeFirst().also { inputBuffers[it].clear() }
    override fun getInputBuffer(index: Int): ByteBuffer = inputBuffers[index]
    override fun queueInputBuffer(index: Int, offset: Int, size: Int, presentationTimeUs: Long, flags: Int) {
        outPts.addLast(presentationTimeUs to flags)
        freeIn.addLast(index)
    }
    override fun queueSecureInputBuffer(index: Int, offset: Int, info: CryptoInfo, presentationTimeUs: Long, flags: Int) = queueInputBuffer(index, offset, 0, presentationTimeUs, flags)
    override fun dequeueOutputBufferIndex(bufferInfo: MediaCodec.BufferInfo): Int {
        if (!formatReported && outPts.isNotEmpty()) {
            formatReported = true
            return MediaCodec.INFO_OUTPUT_FORMAT_CHANGED
        }
        if (outPts.isEmpty()) return MediaCodec.INFO_TRY_AGAIN_LATER
        val (pts, flags) = outPts.removeFirst()
        bufferInfo.set(0, if ((flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) 0 else 1, pts, flags)
        return 0
    }
    override fun getOutputFormat(): MediaFormat = MediaFormat.createVideoFormat(MimeTypes.VIDEO_H264, 1280, 720)
    override fun getOutputBuffer(index: Int): ByteBuffer? = null
    override fun releaseOutputBuffer(index: Int, render: Boolean) = Unit
    override fun releaseOutputBuffer(index: Int, renderTimeStampNs: Long) = Unit
    override fun flush() { outPts.clear(); freeIn.clear(); freeIn.add(0); freeIn.add(1) }
    override fun release() { outPts.clear() }
    override fun setOnFrameRenderedListener(listener: MediaCodecAdapter.OnFrameRenderedListener, handler: Handler) = Unit
    override fun setOutputSurface(surface: Surface) = Unit
    override fun detachOutputSurface() = Unit
    override fun setParameters(params: Bundle) = Unit
    override fun setVideoScalingMode(scalingMode: Int) = Unit
    override fun needsReconfiguration(): Boolean = false
    override fun getMetrics(): PersistableBundle = PersistableBundle()
    override fun subscribeToVendorParameters(names: MutableList<String>) = Unit
    override fun unsubscribeFromVendorParameters(names: MutableList<String>) = Unit
}

// ==================== LOCAL MEDIA SERVER (ADTS AAC, RAW WAV, REAL fMP4 DASH) ====================

private data class DashVideoAsset(
    val id: Int,
    val label: String,
    val width: Int,
    val height: Int,
    val bandwidth: Int,
    val url: String,
    val initRange: LongRange,
    val sidxRange: LongRange,
)

private data class DashAssets(
    val audioUrl: String,
    val audioInitRange: LongRange,
    val audioSidxRange: LongRange,
    val videoTracks: List<DashVideoAsset>,
)

private class ProbeMediaServer {
    private val files = ConcurrentHashMap<String, Pair<String, ByteArray>>()
    private val running = AtomicBoolean(false)
    private lateinit var serverSocket: ServerSocket
    private var acceptThread: Thread? = null

    fun start() {
        serverSocket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        running.set(true)
        acceptThread = Thread {
            while (running.get()) {
                val client = runCatching { serverSocket.accept() }.getOrNull() ?: break
                Thread {
                    try {
                        handle(client)
                    } catch (_: java.net.SocketException) {
                        // 播放器换源时会关闭尚未读完的连接。
                    }
                }.apply { isDaemon = true; start() }
            }
        }.apply { isDaemon = true; start() }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket.close() }
        acceptThread?.interrupt()
    }

    fun register(spec: VideoSpec): String {
        val key = "${spec.bvid}_${spec.cid}"
        return when (spec.container) {
            ContainerType.ADTS_AAC -> {
                val path = "/$key.aac"
                files[path] = "audio/aac" to buildAdtsAac(spec)
                url(path)
            }
            ContainerType.RAW_WAV -> {
                val path = "/$key.wav"
                files[path] = "audio/wav" to buildWav(spec)
                url(path)
            }
            ContainerType.DASH_FMP4 -> url("/$key.m4a")
        }
    }

    fun registerDash(spec: VideoSpec): DashAssets {
        val key = "${spec.bvid}_${spec.cid}"
        val (audioBytes, audioInit, audioSidx) = buildFmp4Audio(spec)
        val audioPath = "/${key}_audio.m4s"
        files[audioPath] = "audio/mp4" to audioBytes

        val qualities = if (spec.multiVideoQualities) {
            listOf(
                Triple(80, "1080P", 1920 to 1080),
                Triple(64, "720P", 1280 to 720),
            )
        } else {
            listOf(Triple(64, "720P", 1280 to 720))
        }
        val videoTracks = qualities.mapIndexed { idx, (id, label, dims) ->
            val (vBytes, vInit, vSidx) = buildFmp4Video(spec.durationMs, dims.first, dims.second)
            val vPath = "/${key}_v${id}.m4s"
            files[vPath] = "video/mp4" to vBytes
            DashVideoAsset(
                id = id,
                label = label,
                width = dims.first,
                height = dims.second,
                bandwidth = if (idx == 0) 2_000_000 else 1_000_000,
                url = url(vPath),
                initRange = vInit,
                sidxRange = vSidx,
            )
        }
        return DashAssets(
            audioUrl = url(audioPath),
            audioInitRange = audioInit,
            audioSidxRange = audioSidx,
            videoTracks = videoTracks,
        )
    }

    private fun url(path: String): String = "http://127.0.0.1:${serverSocket.localPort}$path"

    private fun handle(socket: Socket) {
        socket.use { s ->
            val reader = s.getInputStream().bufferedReader()
            val requestLine = reader.readLine() ?: return
            val path = requestLine.split(" ").getOrNull(1)?.substringBefore('?') ?: return
            var rangeHeader: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(':').trim()
                }
            }
            val entry = files[path]
            val out = s.getOutputStream()
            if (entry == null) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                return
            }
            val (mime, data) = entry
            val total = data.size
            var start = 0
            var end = total - 1
            var partial = false
            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                val parts = rangeHeader.removePrefix("bytes=").split("-")
                start = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, total - 1) ?: 0
                end = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(start, total - 1) ?: (total - 1)
                partial = true
            }
            val len = end - start + 1
            val headers = buildString {
                if (partial) {
                    append("HTTP/1.1 206 Partial Content\r\n")
                    append("Content-Range: bytes $start-$end/$total\r\n")
                } else {
                    append("HTTP/1.1 200 OK\r\n")
                }
                append("Accept-Ranges: bytes\r\n")
                append("Content-Type: $mime\r\n")
                append("Content-Length: $len\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(headers.toByteArray())
            if (!requestLine.startsWith("HEAD ")) {
                out.write(data, start, len)
            }
            out.flush()
        }
    }

    private fun makeAudioPacketPayload(spec: VideoSpec, frameIdx: Int, frameSamples: Int): ByteArray {
        val frameMs = (frameIdx.toLong() * frameSamples * 1000L) / spec.sampleRate
        val amp = if (spec.quietIntroMs > 0L && frameMs < spec.quietIntroMs) spec.quietIntroAmplitude else spec.amplitude
        var flags = 0
        if (spec.dropLastFrameOnEos) flags = flags or 1
        if (spec.emitPcmFloat) flags = flags or 2
        val buf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('S'.code.toByte()).put('M'.code.toByte()).put('D'.code.toByte()).put('F'.code.toByte())
        buf.putInt(amp.toBits())
        buf.putShort(frameSamples.toShort())
        buf.put(flags.toByte())
        buf.put(spec.codecLatencyFrames.toByte())
        buf.putInt(frameIdx)
        return buf.array()
    }

    private fun buildAdtsAac(spec: VideoSpec): ByteArray {
        val frameSamples = 1024
        val totalFrames = ((spec.durationMs * spec.sampleRate) / (1000L * frameSamples)).toInt().coerceAtLeast(4)
        val srIndex = when (spec.sampleRate) {
            48_000 -> 3
            44_100 -> 4
            32_000 -> 5
            else -> 3
        }
        val chCfg = spec.channelCount.coerceIn(1, 2)
        val out = ByteArrayOutputStream()
        for (i in 0 until totalFrames) {
            val payload = makeAudioPacketPayload(spec, i, frameSamples)
            val frameLen = 7 + payload.size
            val hdr = ByteArray(7)
            hdr[0] = 0xFF.toByte()
            hdr[1] = 0xF1.toByte() // MPEG-4, Layer 0, no CRC
            hdr[2] = ((1 shl 6) or (srIndex shl 2) or (chCfg shr 2)).toByte() // AAC-LC (profile=1)
            hdr[3] = (((chCfg and 3) shl 6) or ((frameLen shr 11) and 3)).toByte()
            hdr[4] = ((frameLen shr 3) and 0xFF).toByte()
            hdr[5] = (((frameLen and 7) shl 5) or 0x1F).toByte()
            hdr[6] = 0xFC.toByte()
            out.write(hdr)
            out.write(payload)
        }
        return out.toByteArray()
    }

    private fun buildWav(spec: VideoSpec): ByteArray {
        val numFrames = ((spec.sampleRate.toLong() * spec.durationMs) / 1000L).toInt()
        val ch = spec.channelCount.coerceIn(1, 2)
        val dataSize = numFrames * ch * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray())
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray())
        buf.putInt(16)
        buf.putShort(1)
        buf.putShort(ch.toShort())
        buf.putInt(spec.sampleRate)
        buf.putInt(spec.sampleRate * ch * 2)
        buf.putShort((ch * 2).toShort())
        buf.putShort(16)
        buf.put("data".toByteArray())
        buf.putInt(dataSize)
        val omega = 2.0 * PI * 1000.0 / spec.sampleRate
        for (i in 0 until numFrames) {
            val sample = (sin(omega * i) * spec.amplitude * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
            repeat(ch) { buf.putShort(sample) }
        }
        return buf.array()
    }

    // Minimal valid fragmented MP4 builder (ftyp + moov + sidx + moof + mdat) for DashMediaSource
    private fun box(type: String, content: ByteArray): ByteArray {
        val b = ByteBuffer.allocate(8 + content.size).order(ByteOrder.BIG_ENDIAN)
        b.putInt(8 + content.size)
        b.put(type.toByteArray(Charsets.US_ASCII))
        b.put(content)
        return b.array()
    }

    private fun fullBox(type: String, version: Int, flags: Int, payload: ByteArray): ByteArray {
        val b = ByteBuffer.allocate(4 + payload.size).order(ByteOrder.BIG_ENDIAN)
        b.putInt((version shl 24) or (flags and 0xFFFFFF))
        b.put(payload)
        return box(type, b.array())
    }

    private fun concat(vararg arrays: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        arrays.forEach(out::write)
        return out.toByteArray()
    }

    private fun buildFmp4Audio(spec: VideoSpec): Triple<ByteArray, LongRange, LongRange> {
        val sr = spec.sampleRate
        val ch = spec.channelCount.coerceIn(1, 2)
        val frameSamples = 1024
        val sampleCount = ((spec.durationMs * sr) / (1000L * frameSamples)).toInt().coerceAtLeast(4)
        val packets = List(sampleCount) { i -> makeAudioPacketPayload(spec, i, frameSamples) }
        val totalDurationTicks = sampleCount.toLong() * frameSamples

        // AudioSpecificConfig: AAC-LC (2), srIndex, ch
        val srIdx = when (sr) { 48_000 -> 3; 44_100 -> 4; 32_000 -> 5; else -> 3 }
        val asc = byteArrayOf(
            ((2 shl 3) or (srIdx shr 1)).toByte(),
            (((srIdx and 1) shl 7) or (ch shl 3)).toByte(),
        )
        // esds payload (MP4 ES_Descriptor with AudioSpecificConfig + bitrate)
        val esdsPayload = ByteBuffer.allocate(31).order(ByteOrder.BIG_ENDIAN).apply {
            put(0x03) // ES_DescrTag
            put(25)
            putShort(1) // ES_ID
            put(0) // flags
            put(0x04) // DecoderConfigDescrTag
            put(17)
            put(0x40) // objectTypeIndication = MPEG-4 Audio
            put(0x15) // streamType = audio
            put(0); put(0); put(0) // bufferSizeDB
            putInt(spec.audioBitrate)
            putInt(spec.audioBitrate)
            put(0x05) // DecSpecificInfoTag
            put(asc.size.toByte())
            put(asc)
            put(0x06) // SLConfigDescrTag
            put(1)
            put(2)
        }.array()
        val esds = fullBox("esds", 0, 0, esdsPayload)

        val mp4aPayload = ByteBuffer.allocate(28 + esds.size).order(ByteOrder.BIG_ENDIAN).apply {
            put(ByteArray(6)) // reserved
            putShort(1) // data_reference_index
            putInt(0); putInt(0) // reserved
            putShort(ch.toShort())
            putShort(16) // sampleSize
            putShort(0); putShort(0)
            putInt(sr shl 16) // fixed point 16.16
            put(esds)
        }.array()
        val mp4a = box("mp4a", mp4aPayload)
        val stsd = fullBox("stsd", 0, 0, concat(intBytes(1), mp4a))
        val stbl = box("stbl", concat(stsd, emptyFullBox("stts"), emptyFullBox("stsc"), emptyFullBox("stsz", 8), emptyFullBox("stco")))
        val smhd = fullBox("smhd", 0, 0, ByteArray(4))
        val dref = fullBox("dref", 0, 0, concat(intBytes(1), fullBox("url ", 0, 1, ByteArray(0))))
        val dinf = box("dinf", dref)
        val minf = box("minf", concat(smhd, dinf, stbl))
        val mdhd = fullBox("mdhd", 0, 0, ByteBuffer.allocate(20).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0); putInt(0); putInt(sr); putInt(0); putShort(0x55C4.toShort()); putShort(0)
        }.array())
        val hdlr = fullBox("hdlr", 0, 0, concat(ByteArray(4), "soun".toByteArray(), ByteArray(12), "Sound\u0000".toByteArray()))
        val mdia = box("mdia", concat(mdhd, hdlr, minf))
        val tkhd = fullBox("tkhd", 0, 3, ByteBuffer.allocate(80).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0); putInt(0); putInt(1); putInt(0); putInt(0)
            put(ByteArray(8)); putShort(0); putShort(0); putShort(0x0100); putShort(0)
            putInt(0x00010000); putInt(0); putInt(0); putInt(0); putInt(0x00010000); putInt(0); putInt(0); putInt(0); putInt(0x40000000)
            putInt(0); putInt(0)
        }.array())
        val trak = box("trak", concat(tkhd, mdia))
        val mvhd = fullBox("mvhd", 0, 0, ByteBuffer.allocate(96).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0); putInt(0); putInt(sr); putInt(0)
            putInt(0x00010000); putShort(0x0100); put(ByteArray(10))
            putInt(0x00010000); putInt(0); putInt(0); putInt(0); putInt(0x00010000); putInt(0); putInt(0); putInt(0); putInt(0x40000000)
            put(ByteArray(24)); putInt(2)
        }.array())
        val trex = fullBox("trex", 0, 0, ByteBuffer.allocate(20).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(1); putInt(1); putInt(frameSamples); putInt(16); putInt(0)
        }.array())
        val mvex = box("mvex", trex)
        val moov = box("moov", concat(mvhd, trak, mvex))
        val ftyp = box("ftyp", concat("isom".toByteArray(), intBytes(0x200), "isom".toByteArray(), "iso5".toByteArray(), "dash".toByteArray()))
        val initSegment = concat(ftyp, moov)

        // Build moof + mdat
        val mdatPayload = concat(*packets.toTypedArray())
        val mdat = box("mdat", mdatPayload)
        val mfhd = fullBox("mfhd", 0, 0, intBytes(1))
        val tfhd = fullBox("tfhd", 0, 0x020008, concat(intBytes(1), intBytes(frameSamples))) // default-base-is-moof + default-sample-duration
        val tfdt = fullBox("tfdt", 1, 0, longBytes(0L))
        fun buildTrun(dataOffset: Int): ByteArray {
            val b = ByteBuffer.allocate(8 + packets.size * 4).order(ByteOrder.BIG_ENDIAN)
            b.putInt(packets.size)
            b.putInt(dataOffset)
            packets.forEach { b.putInt(it.size) }
            return fullBox("trun", 0, 0x000201, b.array()) // data-offset-present + sample-size-present
        }
        val dummyMoof = box("moof", concat(mfhd, box("traf", concat(tfhd, tfdt, buildTrun(0)))))
        val moof = box("moof", concat(mfhd, box("traf", concat(tfhd, tfdt, buildTrun(dummyMoof.size + 8)))))
        val mediaSeg = concat(moof, mdat)

        // Build sidx referencing mediaSeg
        val sidxPayload = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(1) // reference_ID
            putInt(sr) // timescale
            putInt(0) // earliest_presentation_time
            putInt(0) // first_offset
            putShort(0) // reserved
            putShort(1) // reference_count
            putInt(mediaSeg.size and 0x7FFFFFFF) // referenced_size (type=0)
            putInt(totalDurationTicks.toInt()) // subsegment_duration
            putInt((1 shl 31)) // starts_with_SAP = 1
        }.array()
        val sidx = fullBox("sidx", 0, 0, sidxPayload)

        val fullFile = concat(initSegment, sidx, mediaSeg)
        val initRange = 0L until initSegment.size.toLong()
        val sidxRange = initSegment.size.toLong() until (initSegment.size + sidx.size).toLong()
        return Triple(fullFile, initRange, sidxRange)
    }

    private fun buildFmp4Video(durationMs: Long, width: Int, height: Int): Triple<ByteArray, LongRange, LongRange> {
        val timescale = 30_000
        val frameDur = 1_000 // 30 fps
        val frameCount = ((durationMs * 30L) / 1000L).toInt().coerceAtLeast(4)
        val idrSample = byteArrayOf(0, 0, 0, 2, 0x65, 0x88.toByte())
        val avcC = box("avcC", byteArrayOf(1, 0x64, 0x00, 0x28, 0xFF.toByte(), 0xE1.toByte(), 0, 4, 0x67, 0x64, 0x00, 0x28, 1, 0, 2, 0x68, 0xEE.toByte()))
        val avc1Payload = ByteBuffer.allocate(78 + avcC.size).order(ByteOrder.BIG_ENDIAN).apply {
            put(ByteArray(6)); putShort(1); put(ByteArray(16))
            putShort(width.toShort()); putShort(height.toShort())
            putInt(0x00480000); putInt(0x00480000); putInt(0); putShort(1)
            put(ByteArray(32)); putShort(0x0018); putShort(-1)
            put(avcC)
        }.array()
        val stsd = fullBox("stsd", 0, 0, concat(intBytes(1), box("avc1", avc1Payload)))
        val stbl = box("stbl", concat(stsd, emptyFullBox("stts"), emptyFullBox("stsc"), emptyFullBox("stsz", 8), emptyFullBox("stco")))
        val vmhd = fullBox("vmhd", 0, 1, ByteArray(8))
        val dref = fullBox("dref", 0, 0, concat(intBytes(1), fullBox("url ", 0, 1, ByteArray(0))))
        val minf = box("minf", concat(vmhd, box("dinf", dref), stbl))
        val mdhd = fullBox("mdhd", 0, 0, ByteBuffer.allocate(20).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0); putInt(0); putInt(timescale); putInt(0); putShort(0x55C4.toShort()); putShort(0)
        }.array())
        val hdlr = fullBox("hdlr", 0, 0, concat(ByteArray(4), "vide".toByteArray(), ByteArray(12), "Video\u0000".toByteArray()))
        val tkhd = fullBox("tkhd", 0, 3, ByteBuffer.allocate(80).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0); putInt(0); putInt(1); putInt(0); putInt(0)
            put(ByteArray(8)); putShort(0); putShort(0); putShort(0); putShort(0)
            putInt(0x00010000); putInt(0); putInt(0); putInt(0); putInt(0x00010000); putInt(0); putInt(0); putInt(0); putInt(0x40000000)
            putInt(width shl 16); putInt(height shl 16)
        }.array())
        val mvhd = fullBox("mvhd", 0, 0, ByteBuffer.allocate(96).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0); putInt(0); putInt(timescale); putInt(0)
            putInt(0x00010000); putShort(0x0100); put(ByteArray(10))
            putInt(0x00010000); putInt(0); putInt(0); putInt(0); putInt(0x00010000); putInt(0); putInt(0); putInt(0); putInt(0x40000000)
            put(ByteArray(24)); putInt(2)
        }.array())
        val trex = fullBox("trex", 0, 0, ByteBuffer.allocate(20).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(1); putInt(1); putInt(frameDur); putInt(idrSample.size); putInt(0x02000000)
        }.array())
        val moov = box("moov", concat(mvhd, box("trak", concat(tkhd, box("mdia", concat(mdhd, hdlr, minf)))), box("mvex", trex)))
        val ftyp = box("ftyp", concat("isom".toByteArray(), intBytes(0x200), "isom".toByteArray(), "iso5".toByteArray(), "dash".toByteArray()))
        val initSegment = concat(ftyp, moov)

        val mdatPayload = ByteArrayOutputStream().apply { repeat(frameCount) { write(idrSample) } }.toByteArray()
        val mdat = box("mdat", mdatPayload)
        val mfhd = fullBox("mfhd", 0, 0, intBytes(1))
        val tfhd = fullBox("tfhd", 0, 0x020018, concat(intBytes(1), intBytes(frameDur), intBytes(idrSample.size)))
        val tfdt = fullBox("tfdt", 1, 0, longBytes(0L))
        fun buildTrun(offset: Int): ByteArray = fullBox("trun", 0, 0x000005, concat(intBytes(frameCount), intBytes(offset), intBytes(0x02000000)))
        val dummyMoof = box("moof", concat(mfhd, box("traf", concat(tfhd, tfdt, buildTrun(0)))))
        val moof = box("moof", concat(mfhd, box("traf", concat(tfhd, tfdt, buildTrun(dummyMoof.size + 8)))))
        val mediaSeg = concat(moof, mdat)
        val sidxPayload = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(1); putInt(timescale); putInt(0); putInt(0); putShort(0); putShort(1)
            putInt(mediaSeg.size and 0x7FFFFFFF); putInt(frameCount * frameDur); putInt(1 shl 31)
        }.array()
        val sidx = fullBox("sidx", 0, 0, sidxPayload)
        val fullFile = concat(initSegment, sidx, mediaSeg)
        return Triple(fullFile, 0L until initSegment.size.toLong(), initSegment.size.toLong() until (initSegment.size + sidx.size).toLong())
    }

    private fun intBytes(v: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(v).array()
    private fun longBytes(v: Long): ByteArray = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(v).array()
    private fun emptyFullBox(type: String, size: Int = 4): ByteArray = fullBox(type, 0, 0, ByteArray(size))
}

private class ProbeProgressDao : PlaybackProgressDao {
    private val map = ConcurrentHashMap<Pair<String, Long>, PlaybackProgressEntity>()
    private val flow = MutableStateFlow<Map<Pair<String, Long>, PlaybackProgressEntity>>(emptyMap())

    override suspend fun upsert(progress: PlaybackProgressEntity) {
        map[progress.bvid to progress.cid] = progress
        flow.value = map.toMap()
    }

    override suspend fun get(bvid: String): PlaybackProgressEntity? =
        map.values.filter { it.bvid == bvid }.maxByOrNull { it.updatedAtEpochMillis }

    override suspend fun get(bvid: String, cid: Long): PlaybackProgressEntity? = map[bvid to cid]

    override fun observe(bvid: String): Flow<PlaybackProgressEntity?> =
        flow.map { entries -> entries.values.filter { it.bvid == bvid }.maxByOrNull { it.updatedAtEpochMillis } }

    override suspend fun delete(bvid: String) {
        map.keys.removeIf { it.first == bvid }
        flow.value = map.toMap()
    }

    override suspend fun pruneOlderThan(cutoffEpochMillis: Long) = Unit
    override suspend fun trimToLimit(maxCount: Int) = Unit
    override suspend fun clearAll() {
        map.clear()
        flow.value = emptyMap()
    }
}
