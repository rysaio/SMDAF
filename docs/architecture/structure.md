# 项目结构

当前保留单一 `:app` Gradle 模块，源码按职责分包、页面按用户任务组织。
代码索引与模块入口速查见 [CODEBASE_MAP.md](../../CODEBASE_MAP.md)，
仓库目录和包依赖以本文件为准；运行时数据流见 [架构总览](overview.md)，
模块策略见 [ADR-0005](../adr/0005-single-gradle-module-with-package-boundaries.md)。

## 仓库布局

```text
SMDAF/
├── app/
│   ├── schemas/                   Room 导出 Schema（随版本归档）
│   ├── src/main/                  Kotlin 源码、Manifest、资源
│   ├── src/test/                  JVM 测试与脱敏 fixture
│   └── build/                     Gradle 输出，本地忽略
├── integrations/agent-bridge/     休眠的外部 stdio 适配器
│   ├── src/
│   ├── tests/
│   ├── config.example.json
│   └── README.md
├── scripts/
│   ├── test/scope.ps1             按 Scope 定向单测与可选构建/出包
│   ├── test/check.ps1             完整工程验证
│   ├── test/emulator.ps1          Android 16 模拟器安装与验收
│   └── release/archive.ps1        按版本归档 APK
├── docs/
│   ├── product/                  产品范围、规格与场景
│   ├── design/                   交互与视觉
│   ├── architecture/             当前实现与依赖边界
│   ├── delivery/                 状态、验收标准与发布流程
│   │   ├── stages/               各阶段的验证记录
│   │   │   ├── alpha1/           初始交付与设备验证
│   │   │   └── project-structure/ 本次结构整理
│   │   └── releases/             版本说明
│   ├── agent/                    休眠协议设计
│   ├── research/                 调研依据
│   └── adr/                      架构决策
├── gradle/                       Wrapper 与版本目录
├── artifacts/<version>/          APK 等交付产物，本地忽略
├── tools/                        本机 SDK、Gradle 与下载缓存，本地忽略
└── .tmp/<purpose>/               一次性检出和中间文件，本地忽略
```

根目录 Gradle 配置和 Wrapper 是构建入口。`build/`、`.gradle/`、`.kotlin/` 由工具管理。
本机 `tools/android-sdk` 与 `tools/gradle-8.13` 保持安装位置，SDK 位置由 `local.properties` 指定。
工程脚本的命令、参数和输出见 [脚本说明](../../scripts/README.md)。

## 应用包

路径：`app/src/main/java/com/smdaf/app/`。

| 包或入口 | 职责 | 依赖 |
| --- | --- | --- |
| `MainActivity`、`SmdafApplication`、`SmdafApp` | Android 入口、生命周期、壳层导航分发 | `di`、`feature/*Entry`、`navigation`、`ui` |
| `di` | `AppContainer` 与 ViewModel 工厂 | 主应用实现 |
| `core/settings` | DataStore 设置 | `domain`、平台库 |
| `core/security` | Keystore 密钥存储 | Android API |
| `domain` | 跨功能业务模型（`Models.kt`、`AuthorModels.kt`） | Kotlin 标准库 |
| `data/bilibili` | HTTP、Cookie、WBI 签名、DTO、播放流解析、`TtlLruCache` | `domain`、OkHttp、平台 API |
| `data/local` | Room 数据库（`SmdafDatabase`）、片库/断点续播/页面快照表与 DAO、旧 DataStore 一次性迁移 | `domain`、Room、DataStore |
| `data/library` | 本地片库（历史、收藏、点赞、分类、搜索记录）与纯接口数据源 | `domain`、`data/local` |
| `data/feed` | 关注流仓库与分页 | `domain`、`data/bilibili` |
| `data/author` | UP 主资料、投稿分页与动态仓库（有界 `TtlLruCache`） | `domain`、`data/bilibili` |
| `data/playlist` | 播放队列状态仓库 | `domain` |
| `data/recommend` | 端侧画像、偏好持久化与推荐仓库（有界 `TtlLruCache`） | `domain`、`data/*`、DataStore |
| `data/comments` | 讨论读取与本地质量筛选 | `domain`、`data/bilibili`、`data/ai` |
| `data/ai` | OpenAI 兼容客户端 | `domain`、`core`、OkHttp |
| `feature/home` | `HomeEntry`、按作者分栏折叠关注页与状态 | `data`、`domain`、`ui`、`di` |
| `feature/author` | `AuthorEntry`、UP 主作者页（视频/合集/动态）与状态 | 同上 |
| `feature/search` | `SearchEntry`、主动搜索与推荐实验室 | 同上 |
| `feature/library` | `LibraryEntry`、我的片库（历史/收藏/点赞） | 同上 |
| `feature/video` | `VideoEntry`、详情、合集播放与显式讨论；`player` 承载 Media3 | 同上、Media3 |
| `feature/settings`、`feature/login` | `SettingsEntry`、`LoginEntry`、账号、AI 配置与 WebView 登录 | 同上、`core`、WebView |
| `navigation` | 路由与返回栈 | Kotlin、coroutines |
| `ui`、`ui/designsystem` | 统一设计令牌、图标、毛玻璃、通用组件、主题与格式化 | `domain`、Compose、Haze、Shimmer、Lucide、Coil |
| `agent/gateway`、`agent/tools` | 休眠协议骨架与 Provider 契约 | 仅 Agent 自身、JDK、kotlinx |

`AppContainer` 统一组装共享对象；页面状态保留在各功能的 ViewModel。
`domain` 保持纯 Kotlin，`ui` 消费业务模型；外部 JSON 解析留在 `data`。
Agent 骨架仍位于应用源码树，生产装配和它双向隔离，由 `AgentBoundaryTest` 检查。

## 架构与数据约定

- **单入口与单一依赖路径**：各 `feature/*` 经唯一 `*Entry.kt` 对壳层暴露；UI、图标、毛玻璃与动效统一收口到 `ui/designsystem/` 与既定成熟 SDK，禁止平行造轮子、混用重复图标库或残留无调用依赖。
- **原生原语与顶层令牌**：交互、滚动与页面过渡使用 Jetpack Compose 官方原语（`SeekableTransitionState` + `AnimatedContent`、`HorizontalPager`、`LazyColumn/Row`、Material 3 `Surface`、`clickable`），全局参数由 `LocalSmdafDesignTokens` 向下注入。
- **本地数据分层**：结构化片库及预留的断点续播/页面状态快照归口 `data/local/`（Room + KSP，`exportSchema = true` 导出至 `app/schemas/`，业务侧经纯接口解耦以保 JVM 单测）；标量偏好走 DataStore（必配损坏恢复）；敏感密钥走 `SecretVault`；内存缓存统一有界 `TtlLruCache`。

## 测试、证据与产物

- JVM 测试按被测包放在 `app/src/test/java`，共享测试工具放在 `testing`，fixture 放在 `src/test/resources/fixtures`。
- Python 适配器的实现与测试共同归属 `integrations/agent-bridge`。
- 设备仪器测试出现后使用 Gradle 标准目录 `app/src/androidTest`；跨模块验收出现后再建立根 `tests`。
- 阶段目录使用稳定名称，包含本阶段的范围、验证命令与结论；通用验收标准通过链接复用。
- 设备记录、截图等本地证据放在 `docs/delivery/stages/<stage>/evidence/<run>/`，由 Git 忽略。
- 需要审阅的脱敏结论写入阶段 Markdown；Cookie、密钥、Token、签名 URL 与敏感日志留在仓库外。
- APK 使用 `artifacts/<version>/smdaf-<version>-<variant>.apk`；未签名 Release 保留 `-unsigned` 后缀。

## 扩展原则

新增业务优先放入现有功能包；跨功能复用出现后再提取共享模型或服务。
独立宿主、测试隔离或构建时间带来明确收益时，再提取 Gradle 模块。
Agent 恢复需按 [ADR-0007](../adr/0007-suspend-and-isolate-agent.md) 重新评估宿主接口与权限。
