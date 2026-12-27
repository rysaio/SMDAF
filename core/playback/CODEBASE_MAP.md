# core/playback MAP
src: `core/playback/src/main/java/com/smdaf/app/feature/video/player/`（包名 `feature.video.player`）

STRUCTURE
- 顶层宿主：`ActivePlaybackHost`（单实例状态/队列/小窗/音量/切内核/`resolvedCache`）、`PlaybackRuntime`（OkHttp/CDN/`VideoMediaCache`）、`PlaybackService`（MediaSession 保活）、`NativeVideoPlayer`
- `engine/`：`PlaybackEngine` 契约、`PlaybackProgress` 按播放进度确认起播、`StreamRecoveryPolicy`
- `engine/media3/`：ExoPlayer 实现、`MediaCache`(`SimpleCache`)、`VolumeEqualizerAudioProcessor`、`DeferredBilibiliMediaSource`
- AI 补帧：`engine/RifeCapable` 和 `engine/RifeStorage` 提供播控与存储接口，`engine/media3/RifeSession` 选轨与播放，`RifeTasks` / `RifeService` 管理后台任务与缓存，`core/vfi/RifePreparation` 生成视频，`Media3SourceFactory` 合并原音轨，`ui/RifeComparison` 同步双窗
- `engine/mpv/`：libmpv 实现、`MpvLoudnessProbe`、`MpvMediaSessionPlayer`、`MpvConfig`、`MpvTrackPlanner`
- `stream/`：硬解检测(`VideoDeviceCapabilities`)、选轨、CDN 路由、`LoudnessEstimator`
- `ui/`：根舞台 `SharedPlayerSurfaceHost`、小窗 `MiniPlayerBar`、全屏与播控 UI
- `host/`：播放进度(`PlaybackPositions`)、帧捕获(`SurfaceFrameCapture`)
