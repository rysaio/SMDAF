# SMDAF CODEBASE MAP

ENTRIES (dir | scope | summary)
app/ | - | 入口与装配：`SmdafApplication`(Coil `image_cache`)、`MainActivity`、`SmdafApp`(路由/小窗/播放舞台)、`AppContainer`、`ui/HomeRootScreen`
core/model/ | ui | 领域模型、`SmdafSettings`、搜索分页排序契约、协程 testFixtures
core/navigation/ | ui | `AppRoute`、返回栈、播放转场状态
core/data/ | bilibili,home,library,discussion,settings | Web/App 协议、业务仓库、Room、DataStore、Keystore [map]
core/memc/ | memc,video | 独立 GPU 实时 60fps 补帧（MEMC）、GLES 3.1 双向光流和性能回退 [map]
core/mpv/ | video | mpv-android 播放内核、Kotlin/JNI 接口与补帧共用的 FFmpeg 原生库
core/vfi/ | video | RIFE 预处理，RifePreparation → RifeWorker（独立进程）→ JNI → H.264 软解、ncnn Vulkan 或 QNN 插帧、MediaCodec 编码。实验入口 scripts/research/{h264,rife}.ps1
core/vfi-qnn/ | video | SM8850 的 RIFE 4.25，Hexagon V81 原生 QNN 卷积与 Adreno OpenCL 采样、文字保护、合成。转换入口 scripts/research/rife_blocks.py
core/playback/ | video | 硬解选流、双内核播放、响度均衡、播控/小窗 UI、媒体服务 [map]
core/ui/ | ui | `com.smdaf.app.ui.*` 共享组件、主题、导航容器、高刷、`ShaderPrewarmer`
feature/ | - | 业务页面层 [map]
feature/home/ | home | 关注流、订阅与 UP 分类
feature/author/ | author | UP 主主页、投稿与动态
feature/search/ | search | 搜索输入与历史、综合/用户结果、发现页与推荐实验
feature/library/ | library | 历史、收藏与点赞
feature/video/ | video | 视频详情、队列续播策略、评论/AI 总结
feature/settings/ | settings | 全局、播放、账号与 AI 设置
feature/login/ | login | WebView 登录与 URL 策略
feature/update/ | update | GitHub 更新检查、下载(`cacheDir/app-updates`)与安装
scripts/ | - | 单域测试(`test/scope.ps1`)、全量门禁(`test/check.ps1`)、发版(`release/`)
docs/ | - | 架构与 ADR 文档

FLOWS (跨模块锚点)
- 播放顺序：`AppContainer` 按播放入口选择单视频、所属合集或显式列表；`PlaybackQueueStore` 合并一次性插播，`ActivePlaybackHost` 同步内核时间线，确认播放后消费插播。
- 路由装配: `AppRoute`(core/navigation) -> `*Entry`(feature/*) -> `SmdafApp` / `PageViewModels`(app)
- 主动搜索: `SearchInputViewModel` / `SearchResultsViewModel`(feature/search) -> `BilibiliSearchRepository`(core/data)；关注态见 `AuthorRepository`
- 设置下发: `SmdafSettings`(core/model) -> `SettingsStore`(core/data) -> `AppContainer` + `SmdafApp`(app) -> `ActivePlaybackHost`(core/playback) / `MainActivity` / `SettingsViewModel`
- 播流与宿控: `BilibiliApi` / `PlaybackResolver`(core/data) -> `PlaybackRuntime` / `ActivePlaybackHost` -> `PlaybackEngine/{media3,mpv}`(core/playback) <- `NativeVideoPlayer` / `VideoScreen`(feature/video)
- 硬解上报: `VideoDeviceCapabilities`(core/playback) -> `DeviceCodecReport`(core/model) -> `AppContainer` -> `SettingsViewModel`(feature/settings)
- 缓存与会话清理: `AppContainer.clearBilibiliSession()` / `finishLogin()` -> `BilibiliApi` / `PlaybackResolver` / 各仓缓存；媒体磁盘缓存见 `PlaybackRuntime.mediaCache`，宿主内存缓存见 `ActivePlaybackHost.resolvedCache`
- 应用更新: `AppUpdateHost`(feature/update) -> `GitHubAppUpdates` -> `HomeRootScreen`(`topBarActions`)
