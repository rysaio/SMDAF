# SMDAF CODEBASE MAP

USAGE
- 路由：先读本文件 `ENTRIES / FLOWS` -> 命中 `[map]` 再读 `<dir>/CODEBASE_MAP.md` -> 仅对目标子目录 `ls` 或定向 `rg` 查符号 -> 再读具体代码行；禁止一上来递归列全仓文件名、通读全仓或扫 `build/`、`.gradle/`。
- 维护：只记目录路由、跨模块锚点链路与隐藏约束，禁罗列 ls 可见文件名。
- 验证：`.\scripts\test\scope.ps1 -Changed [-Compile] [-Lint] [-Apk] [-Raw]`（自动识别改动域，日志落盘 `.tmp/test-logs/`） | 全量：`.\scripts\test\check.ps1`

ENTRIES (dir | scope | summary)
app/ | boundary | 进程入口、仓库与页面装配、路由渲染、Manifest/ProGuard
core/model/ | ui | Kotlin 领域模型、搜索分页与排序契约、协程 testFixtures
core/navigation/ | ui | 路由定义、返回栈、搜索路由替换与播放转场状态
core/data/ | bilibili,home,library,discussion,settings | 移动端与 Web 协议、业务仓库、Room、DataStore、Keystore [map]
core/playback/ | video | 硬解选流、双内核播放、播控 UI、媒体服务 [map]
core/ui/ | ui | Compose 导航容器、标签与列表、卡片与封面转场、主题
feature/ | - | 业务页面层（非直观落点与生命周期见 map） [map]
feature/home/ | home | 关注流、订阅与 UP 分类
feature/author/ | author | UP 主主页、投稿与动态
feature/search/ | search | 搜索输入与历史、综合与用户结果、发现页与推荐实验
feature/library/ | library | 历史、收藏与点赞
feature/video/ | video | 视频详情、队列与评论/AI 总结
feature/settings/ | settings | 全局、播放、账号与 AI 设置
feature/login/ | login | WebView 登录与 URL 策略
feature/update/ | update | 应用更新检查、下载与安装
agent/ | agent | 休眠独立 Agent（严禁接入生产）
integrations/agent-bridge/ | - | 休眠 Python MCP 桥接与单测
scripts/ | - | 单域测试、全量门禁、发布脚本
docs/ | - | 架构、ADR、设计与调研文档

FLOWS (跨模块主链路 + 高中心度锚点符号，rg 直达)
- 路由装配: AppRoute(core/navigation) -> *Entry(feature/*) -> SmdafApp / PageViewModels(app)
- 主动搜索: SearchInputViewModel / SearchResultsViewModel(feature/search) -> PageViewModels(app) -> BilibiliSearchRepository(core/data)；关注状态共用 AuthorRepository
- 设置下发: SmdafSettings(core/model) -> SettingsStore(core/data) -> AppContainer(app) -> ActivePlaybackHost(core/playback) / SettingsViewModel
- 播流链路: BilibiliApi/PlaybackResolver(core/data) -> VideoDeviceCapabilities/StreamSelection -> PlaybackEngine/{media3,mpv}(core/playback) -> VideoViewModel(feature/video)
- 硬解上报: VideoDeviceCapabilities(core/playback) -> DeviceCodecReport(core/model) -> AppContainer(app) -> SettingsViewModel(feature/settings)
- 应用更新: AppUpdateHost(feature/update) -> GitHubAppUpdates -> LibraryEntry(topBarActions 插槽)

RULES
- 依赖单向：app -> feature -> core/{playback,ui,data,navigation,model}；core 禁反向依赖 feature/app。
- 隔离守卫：生产禁引 com.smdaf.app.agent(AgentBoundaryTest)；播放双内核隔离(PlaybackBoundaryTest)。
- 构建产物：临时文件 `.tmp/`；本地构建仅用于非发布的临时测试（`artifacts/dev/smdaf-dev.apk` 须走正式签名 Release `-PrequireReleaseSigning=true`），`artifacts/` 不存正式发版副本；正式发布由 `.github/workflows/release.yml` 构建并校验单 APK（禁 ABI split）。
