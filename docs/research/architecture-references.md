# Android 架构参考与 SMDAF 适配

访问日期：2026-10-28。

本文只记录可核验的一手资料，以及它们对 SMDAF 结构推进的直接启发。当前工程事实以仓库代码和现有架构文档为准；建议项属于后续承载方案。

## 参考项目

### Now in Android

- 架构学习文档：<https://github.com/android/nowinandroid/blob/main/docs/ArchitectureLearningJourney.md>
- `core` 与 `feature` 目录：<https://github.com/android/nowinandroid/tree/main/core>、<https://github.com/android/nowinandroid/tree/main/feature>

官方文档把应用组织为 data、domain、UI 三层，采用单向数据流：事件向下传递，数据向上流动，Kotlin `Flow` 连接仓库、用例和 ViewModel。仓库是数据层对外的访问面，每个仓库拥有自己的模型；UI 层将流转换为稳定的 `StateFlow`。项目的目标同时覆盖多人协作、测试能力和构建时间，因此模块化围绕稳定的功能边界展开。

对 SMDAF 的直接启发：

1. 将 `FollowingRepository`、搜索、播放、讨论与 Agent 工具视为业务能力入口，页面只订阅状态并发送用户意图。
2. 把 B 站 DTO、Cookie、播放源等实现模型留在 `data` 区域，用领域模型作为跨层契约。
3. 先在现有 `:app` 内保持 `core`、`domain`、`data`、`feature` 包边界；当边界拥有独立测试和复用场景，再映射为 Gradle 模块。
4. 将网络同步、缓存与本地存储作为仓库内部策略；v0.1 先使用进程内首屏状态，持久化缓存和离线能力进入独立范围。

### Android Architecture Samples

- 项目说明：<https://github.com/android/architecture-samples/blob/main/README.md>
- Compose 分支源码：<https://github.com/android/architecture-samples/tree/main/app/src/main/java/com/example/android/architecture/blueprints/todoapp>

官方样例以 Compose、单 Activity、Navigation Compose、每个屏幕或功能一个 ViewModel、Flow/coroutines、Repository 与数据源组合出清晰的可测试基线；仓库同时提供单元、集成和端到端测试，并用 product flavor 支持本地与生产数据。

对 SMDAF 的直接启发：

1. 维持 `screen + ViewModel` 的功能纵切片，推动 `Home`、`Search`、`Video`、`Settings` 各自拥有完整状态与验收路径。
2. 为 B 站接口准备 fake data source 或 fixture，让评论筛选、播放源选择和关注流映射在 JVM 中稳定回归。
3. 把 Navigation 作为应用组合入口，页面之间传递稳定 ID 与事件，数据读取仍回到仓库。
4. 在构建变体成为实际需求时引入 `demo`/`prod` 或 `mock`/`prod`，让设备验证与接口变动拥有可重复的本地路径。

## 对照当前工程

当前 `settings.gradle.kts` 只包含 `:app`；`app/src/main/java/com/smdaf/app` 已经按 `core`、`domain`、`data.*`、`feature.*`、`agent`、`navigation`、`ui` 划分。`app/build.gradle.kts` 集中声明 Compose、Media3、OkHttp、DataStore、WebKit 与测试依赖。现有 `docs/architecture/module-map.md` 已定义依赖方向和拆分条件，这与两个参考项目的增量演进方式一致。

结合当前包名迁移，建议的承载关系保持如下形状：

```text
app（组合根、Android 入口）
├── com.smdaf.app    SmdafApplication、SmdafApp、MainActivity
├── di               AppContainer、ViewModelFactory
├── core
│   ├── settings      SettingsStore
│   └── security      SecretVault
├── domain            跨功能领域模型
├── data
│   ├── bilibili      接口、DTO、Cookie、播放解析
│   ├── feed          关注流仓库与进程内状态
│   ├── comments      讨论服务与本地筛选
│   └── ai            OpenAI 兼容客户端
├── feature
│   ├── home          FollowingScreen、HomeViewModel
│   ├── search        SearchScreen、SearchViewModel
│   ├── video         VideoScreen、VideoViewModel、player
│   ├── settings      SettingsScreen、SettingsViewModel
│   └── login         LoginScreen
├── navigation        顶层路由与返回栈
├── agent
│   ├── gateway       Gateway、协议和鉴权
│   └── tools         工具注册和审计
└── ui                共享 Compose 组件、主题、格式化
```

`agent` 复用仓库与服务的语义入口；`feature` 复用 `ui` 的呈现组件；`ui` 只依赖 Compose 和领域显示模型；`domain` 保存跨页面稳定的业务语言。这个形状承载当前单模块交付，也为未来的 Gradle 拆分保留清晰切口。取舍见 [ADR-0005](../adr/0005-single-gradle-module-with-package-boundaries.md)。

## 分阶段结构推进

| 阶段 | 结构动作 | 可验证产物 |
| --- | --- | --- |
| S0 基线 | 固定包依赖方向，补齐架构边界图和组件责任表 | 编译、现有单测、模块地图同步 |
| S1 纵切片 | 以 `Home`、`Search`、`Video`、`Settings` 为功能单元整理状态、事件和测试夹具 | 每个功能拥有 UI state、ViewModel 测试入口 |
| S2 数据契约 | 固定 B 站 DTO fixture，冻结首屏、内存状态、退出清理和分页延期语义 | 映射回归集、范围决策 |
| S3 观看与讨论 | 抽出播放源选择契约，沉淀评论筛选语料 | 播放矩阵、筛选回归集 |
| S4 Agent 边界 | 将 Gateway、工具描述、鉴权和审计聚合为独立 `agent` 组件，继续调用既有仓库 | 工具契约测试、协议冒烟记录 |
| S5 模块评估 | 完成包名迁移后，以构建时间、测试隔离和复用需求评估 `:core:model`、`:data:comments` 等提取面 | Gradle 依赖图、迁移评估记录 |
| S6 设备发布 | 连接真机完成登录、播放、后台与 Release 验证；按需引入运行数据源变体 | 设备证据、发布候选、可重复演示 |

每一阶段沿着一个用户任务完成闭环，结构变化由可观测的测试、构建或复用收益驱动。

## 待决 ADR 与 issue

### ADR 候选

| 编号建议 | 决策主题 | 触发时机 |
| --- | --- | --- |
| ADR-0007 | 关注流缓存的 source of truth 与刷新策略 | 持久化缓存或离线能力进入范围时 |
| ADR-0008 | `:core:model` 与纯 Kotlin 数据模块的拆分面 | S5 首次 Gradle 拆分前 |
| ADR-0009 | Agent Gateway 作为 app 内组件或独立库的发布边界 | 出现桌面/多宿主复用需求时 |
| ADR-0010 | mock/prod 数据源与构建变体命名 | S6 引入第二套运行数据源时 |

### Issue 候选

- 为 `HomeViewModel`、`SearchViewModel`、`VideoViewModel`、`SettingsViewModel` 建立状态转移与事件测试夹具。
- 为 B 站 DTO 到领域模型的映射补充固定 JSON fixture，记录字段变更时的兼容决策。
- 为播放解析器建立 DASH、渐进流、备用 URL 的纯 JVM 选择矩阵。
- 为 Agent 工具登记表建立协议级契约测试，覆盖工具描述、鉴权和错误语义。
- 评估关注流分页、缓存失效和退出登录清理所需的本地存储接口。
- 在首次多模块迁移前采集 Gradle 构建时间、测试耗时和依赖图基线。

## 结论

SMDAF 当前的包结构已经承载了参考项目的核心思想：单 Activity/Compose UI、ViewModel 状态、仓库数据入口、共享 UI 和纯领域模型。推进重点放在纵向功能闭环、可重复测试夹具和数据契约；v0.1 继续使用内存首屏，Gradle 模块化沿稳定边界逐段提取，确保每次结构变化都带来明确的构建、复用或验证收益。
