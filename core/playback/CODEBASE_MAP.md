# core/playback MAP
src: `core/playback/src/main/java/com/smdaf/app/feature/video/player/`（包名 `feature.video.player`）

STRUCTURE
- 顶层宿主：`ActivePlaybackHost`（单实例状态/队列/小窗/音量/切内核/`resolvedCache`）、`PlaybackRuntime`（OkHttp/CDN/`VideoMediaCache`）、`PlaybackService`（MediaSession 保活）、`NativeVideoPlayer`
- `engine/`：`PlaybackEngine` 契约、`PlaybackProgress` 按播放进度确认起播、`StreamRecoveryPolicy`
- `engine/media3/`：ExoPlayer 实现、`MediaCache`(`SimpleCache`)、`EqualizingAudioSink` 与 `VolumeEqualizerAudioProcessor` 按输出流切换增益、PCM 真峰值限制、`DeferredBilibiliMediaSource`
- `engine/rife/`：两个内核共享 `VideoSources` 原片缓存、`RifeTasks` / `RifeService` 后台队列与 `RifeCheckpoint` 断点。`RifeSession` 选轨和切换版本，`core/vfi/RifePreparation` 独立生成成片
- 补帧播放：`Media3SourceFactory` / `MpvTrackPlanner` 为本地视频加载原 DASH 音轨，切内核时 `ActivePlaybackHost` 传递当前 `PlaybackSelection` 和进度
- `engine/mpv/`：libmpv 实现、`MpvMediaSessionPlayer`、`MpvConfig` 音视频滤镜、`MpvTrackPlanner`；原生库由 `core/mpv` 装配
- `stream/`：硬解检测(`VideoDeviceCapabilities`)、选轨、CDN 路由、双内核共用的 `LoudnessGain`
- `ui/`：根舞台 `SharedPlayerSurfaceHost`、小窗 `MiniPlayerBar`、全屏与播控 UI
- `host/`：播放进度(`PlaybackPositions`)、帧捕获(`SurfaceFrameCapture`)
