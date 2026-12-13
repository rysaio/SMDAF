package com.smdaf.app.feature.video.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.media3.common.Player
import com.google.common.util.concurrent.SettableFuture
import com.smdaf.app.data.bilibili.PlaybackPart
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.feature.video.player.engine.EngineCallbacks
import com.smdaf.app.feature.video.player.engine.EngineMediaMetadata
import com.smdaf.app.feature.video.player.engine.EnginePlaybackState
import com.smdaf.app.feature.video.player.engine.EngineTransitionReason
import com.smdaf.app.feature.video.player.engine.PlaybackEngine
import com.smdaf.app.feature.video.player.host.PlaybackPositions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivePlaybackHostTest {
    private val stored = SmdafSettings(playerVolume = 0.23f)
    private val engines = mutableListOf<FakeEngine>()
    private val engine get() = engines.last()
    private var requests = 0
    private fun source(name: String) = PlaybackSource.Progressive(
        listOf(PlaybackPart(listOf("https://example.test/$name.mp4"), 60_000)), "720P",
    )
    private fun detail(id: String) = VideoDetail(id, 7, 8, id, "", "", 1, "", 0, 60, "")

    private fun createHost(scope: CoroutineScope) = ActivePlaybackHost(
        positions = PlaybackPositions(scope, read = { null }, write = {}),
        engineFactory = { type -> FakeEngine(type).also(engines::add) },
        connectService = { SettableFuture.create() },
        scope = scope,
        loadMiniMedia = { id, _ -> detail(id) to source("$id-${++requests}") },
        onVideoEnded = {},
    )

    private fun ActivePlaybackHost.start(id: String = "A") {
        updateMetadata(id)
        ensureSourceLoaded(id, 8, 12_345, source(id), 1, true)
    }

    @Test
    fun `stored volume precedes first open and transition mute restores the most recent value`() = runTest {
        val host = createHost(this)
        assertNull(host.appliedSettings.value)
        host.applySettings(stored)
        host.start()
        assertEquals(listOf(0.23f), engine.openVolumes)
        assertFalse(1f in engine.volumes)
        host.muteForTransition()
        host.applySettings(stored.copy(playerVolume = 0.4f, volumeEqualizerEnabled = false,
            playerPlaybackSpeed = 1.5f, playerAspectMode = PlayerAspectMode.FILL,
            playerListLoop = true, videoCodecPreference = VideoCodecPreference.HEVC))
        assertEquals(0f, engine.volumes.last())
        host.restoreTransitionMute()
        assertEquals(0.4f, engine.volumes.last())
        assertEquals(1.5f, engine.state.value.playbackSpeed)
        assertEquals(PlayerAspectMode.FILL, host.aspectModeFor("A"))
        assertEquals(false to true, engine.loops)
        assertEquals(VideoCodecPreference.HEVC, engine.codec)
        assertFalse(engine.equalized)
        assertEquals(1, engine.openVolumes.size)
    }

    @Test
    fun `button follows rapid clicks suppression session controls and engine replacement`() = runTest {
        val host = createHost(this)
        host.applySettings(stored)
        host.start()
        for (type in listOf(PlayerEngineType.MEDIA3, PlayerEngineType.LIBMPV, PlayerEngineType.MEDIA3)) {
            val previous = engine
            host.applySettings(stored.copy(playerEngine = type))
            assertEquals(type, engine.engineType)
            assertEquals(12_345L, engine.state.value.positionMs)
            assertTrue(host.snapshot.value.showPause)
            if (previous !== engine) previous.pause()
            val stale = engine.state.value
            repeat(20) { index ->
                host.togglePlayPause()
                engine.callbacks.onStateChanged?.invoke(stale)
                assertEquals(index % 2 != 0, host.snapshot.value.showPause)
            }
            engine.emit(stale.copy(isPlaying = false, playbackSuppressed = true))
            assertFalse(host.snapshot.value.showPause)
            host.togglePlayPause()
            assertTrue(host.snapshot.value.showPause)
            engine.pause()
            assertFalse(host.snapshot.value.showPause)
            assertTrue(host.snapshot.value.canShowMini)
            engine.play()
        }
        host.togglePlayPause()
        host.applySettings(stored.copy(playerEngine = PlayerEngineType.LIBMPV))
        host.start()
        assertFalse(host.snapshot.value.showPause)
        assertTrue(host.snapshot.value.canShowMini)
    }

    @Test
    fun `routing reload keeps latest seek and pause and rejects old queue resolutions`() = runTest {
        val host = createHost(this)
        host.applySettings(stored)
        host.start()
        host.syncPlaybackQueue(listOf("A", "B").map { PlaylistItem(it, it, "", 0, "") })
        val oldResolution = checkNotNull(engine.deferred)
        oldResolution("B", detail("B"), source("stale"))
        val cdn = stored.copy(preferOfficialUposCdn = true)
        host.applySettings(cdn)
        testScheduler.runCurrent()
        assertEquals(source("A-1"), engine.currentSource)
        assertTrue(host.snapshot.value.showPause)
        assertEquals(12_345L, engine.state.value.positionMs)
        host.applySettings(cdn.copy(enableWebPlayinfoFallback = true))
        host.togglePlayPause()
        engine.seekTo(0)
        testScheduler.runCurrent()
        assertEquals(source("A-2"), engine.currentSource)
        assertEquals(0L, engine.state.value.positionMs)
        assertFalse(host.snapshot.value.showPause)
        assertEquals(2, engine.invalidations)
        oldResolution("B", detail("B"), source("stale"))
        engine.callbacks.onMediaItemTransitioned?.invoke("B", EngineTransitionReason.SEEK)
        host.togglePlayPause()
        testScheduler.runCurrent()
        assertEquals(source("B-3"), engine.currentSource)
        assertFalse(host.snapshot.value.showPause)
        host.stopAndClear()
        oldResolution("B", detail("B"), source("stale"))
        assertFalse(host.snapshot.value.active)
        assertNull(engine.currentSource)
        assertEquals(3, engine.invalidations)
    }

    @Test
    fun `changing engine while a deferred episode loads uses the new episode and its pause intent`() = runTest {
        val host = createHost(this)
        host.applySettings(stored)
        host.start()
        host.syncPlaybackQueue(listOf("A", "B").map { PlaylistItem(it, it, "", 0, "") })
        val previous = engine
        previous.currentMediaId = "B"
        previous.currentSource = null
        previous.emit(previous.state.value.copy(positionMs = 0, isBuffering = true, isPlaying = false))
        previous.callbacks.onMediaItemTransitioned?.invoke("B", EngineTransitionReason.AUTO)
        host.applySettings(stored.copy(playerEngine = PlayerEngineType.LIBMPV))
        host.togglePlayPause()
        previous.deferred?.invoke("B", detail("B"), source("old"))
        testScheduler.runCurrent()
        assertEquals(source("B-1"), engine.currentSource)
        assertEquals("B", engine.currentMediaId)
        assertTrue(host.hasPendingRouteSyncFor("B"))
        assertFalse(host.snapshot.value.showPause)
        host.updateMetadata("A")
        assertEquals("B", host.snapshot.value.bvid)
        host.updateMetadata("B")
        assertFalse(host.hasPendingRouteSyncFor("B"))
        assertFalse(host.snapshot.value.showPause)
    }

    @Test
    fun `background policy survives engine changes and paused playback stays paused`() = runTest {
        val host = createHost(this)
        val background = stored.copy(backgroundPlayback = true, backgroundKeepVideoStream = true)
        host.applySettings(background)
        host.start()
        host.background()
        host.applySettings(background.copy(playerEngine = PlayerEngineType.LIBMPV))
        assertTrue(engine.backgrounded && engine.backgroundKeepVideoStream && engine.allowBackgroundPlayback)
        assertTrue(host.snapshot.value.showPause)
        host.foreground()
        host.togglePlayPause()
        host.background()
        host.foreground()
        assertFalse(host.snapshot.value.showPause)
    }
}

private class FakeEngine(override val engineType: PlayerEngineType) : PlaybackEngine {
    override val state = MutableStateFlow(EnginePlaybackState(engineType = engineType))
    override val callbacks = EngineCallbacks()
    override var currentMediaId = ""
    override var currentSource: PlaybackSource? = null
    override var allowBackgroundPlayback = false
    override var backgroundKeepVideoStream = false
    val volumes = mutableListOf<Float>()
    val openVolumes = mutableListOf<Float>()
    var equalized = false
    var loops = false to false
    var codec = VideoCodecPreference.AUTO
    var backgrounded = false
    var invalidations = 0
    var deferred: ((String, VideoDetail, PlaybackSource) -> Unit)? = null

    fun emit(next: EnginePlaybackState) {
        state.value = next
        callbacks.onStateChanged?.invoke(next)
    }

    override fun open(source: PlaybackSource, startPositionMs: Long, autoPlay: Boolean, metadata: EngineMediaMetadata,
                      resetForNewVideo: Boolean, mediaId: String) {
        openVolumes += volumes.last()
        currentSource = source
        currentMediaId = mediaId
        emit(state.value.copy(positionMs = startPositionMs, playWhenReady = autoPlay, isPlaying = autoPlay,
            hasStartedPlayback = autoPlay || (!resetForNewVideo && state.value.hasStartedPlayback)))
    }

    override fun syncQueue(items: List<PlaylistItem>, resolveMedia: suspend (String) -> Pair<VideoDetail, PlaybackSource>,
                           onDeferredResolved: (String, VideoDetail, PlaybackSource) -> Unit) { deferred = onDeferredResolved }
    override fun invalidateSourceCache() { invalidations++; deferred = null }
    override fun play() = emit(state.value.copy(isPlaying = true, playWhenReady = true, hasStartedPlayback = true, playbackSuppressed = false))
    override fun pause() = emit(state.value.copy(isPlaying = false, playWhenReady = false))
    override fun seekTo(positionMs: Long) = emit(state.value.copy(positionMs = positionMs))
    override fun refreshPositionSnapshot() = state.value
    override fun setPlayerVolume(volume: Float) { volumes += volume }
    override fun setVolumeEqualizerEnabled(enabled: Boolean) { equalized = enabled }
    override fun setLoopMode(singleLoop: Boolean, listLoop: Boolean) { loops = singleLoop to listLoop }
    override fun setVideoCodecPreference(preference: VideoCodecPreference) { codec = preference }
    override fun setDefaultPlaybackSpeed(speed: Float, applyImmediately: Boolean) = selectPlaybackSpeed(speed)
    override fun selectPlaybackSpeed(speed: Float) = emit(state.value.copy(playbackSpeed = speed))
    override fun canReuseDeferredItem(mediaId: String) = currentMediaId == mediaId && currentSource == null
    override fun attachResolvedSource(mediaId: String, source: PlaybackSource) { currentSource = source }
    override fun background() { backgrounded = true; if (!allowBackgroundPlayback) pause() }
    override fun foreground() { backgrounded = false }
    override fun stopAndReset() { currentMediaId = ""; currentSource = null }
    override fun pauseForCover() = pause()
    override fun pauseAwaitingManualStart() = pause()
    override fun updateMediaMetadata(metadata: EngineMediaMetadata, mediaId: String) = Unit
    override fun selectQuality(label: String?) = Unit
    override fun setLongPressBoost(active: Boolean) = Unit
    override fun release() = Unit
    override fun captureCurrentFrame() = null
    override fun mediaSessionPlayer(): Player = error("No system session")
    @Composable
    override fun RenderSurface(modifier: Modifier, aspectMode: PlayerAspectMode, useTextureView: Boolean) = Unit
}
