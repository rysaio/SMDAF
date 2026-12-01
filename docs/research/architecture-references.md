# Android 架构参考与 SMDAF 适配

访问日期：2026-12-01。

本文只记录可核验的一手资料，以及它们对 SMDAF 结构推进的直接启发。当前工程事实以仓库代码和现有架构文档为准；建议项属于后续承载方案。

## 参考项目

### Now in Android

- 架构学习文档：<https://github.com/android/nowinandroid/blob/main/docs/ArchitectureLearningJourney.md>
- `core` 与 `feature` 目录：<https://github.com/android/nowinandroid/tree/main/core>、<https://github.com/android/nowinandroid/tree/main/feature>

官方文档把应用组织为 data、domain、UI 三层，采用单向数据流：事件向下传递，数据向上流动，Kotlin `Flow` 连接仓库、用例和 ViewModel。仓库是数据层对外的访问面，每个仓库拥有自己的模型；UI 层将流转换为稳定的 `StateFlow`。项目的目标同时覆盖多人协作、测试能力和构建时间，因此模块化围绕稳定的功能边界展开。

对 SMDAF 的直接启发：

1. 将 `FollowingRepository`、搜索、播放和讨论视为业务能力入口，页面只订阅状态并发送用户意图。
2. 把 B 站 DTO、Cookie、播放源等实现模型留在 `data` 区域，用领域模型作为跨层契约。
3. 按稳定职责划分 `core` 与 `feature` 构建模块，应用壳集中装配，共享模块承载跨页面能力。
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

工程已按应用壳、五个共享模块、七个业务功能和休眠 Agent 分为 14 个 Gradle 模块，
具体依赖见 [项目结构](../architecture/structure.md)。
页面依赖由应用壳注入；收藏弹层与公共布局计算从视频功能提取到公共界面。
播放器模块通过宿主契约与应用联动，保留 Media3 媒体服务。

## 页面状态与观察

| 官方依据 | 工程采用方式 |
| --- | --- |
| [ViewModel 概览](https://developer.android.google.cn/topic/libraries/architecture/viewmodel) | ViewModel 管理页面业务，界面对象与生命周期观察留在界面 |
| [ViewModel 作用域](https://developer.android.google.cn/topic/libraries/architecture/viewmodel/viewmodel-apis) | 根页面共享状态限定到宿主，详情状态限定到导航条目 |
| [Navigation 3 保存状态](https://developer.android.google.cn/guide/navigation/navigation-3/save-state) | 组合保存状态装饰器与 ViewModel 条目装饰器，导航栈和轻量条件由系统状态恢复 |
| [LiveData](https://developer.android.google.cn/topic/libraries/architecture/livedata) | Room 查询保留 Flow，在 ViewModel 转为 LiveData，由界面按生命周期观察 |
| [应用模块化](https://developer.android.google.cn/topic/modularization) | 按职责独立构建，应用壳装配功能模块，公共模块保持单向依赖 |

返回栈保存稳定路由信息，排除临时视频过渡坐标；搜索输入、已提交条件与片库筛选使用 SavedStateHandle。
历史、收藏、分类与播放进度继续保存在 Room，页面恢复时从仓库重新读取。

## 本轮验证范围

生产源码、资源与单测按模块归属组织，跨模块架构检查留在应用。
共享测试工具使用 [Gradle 原生测试夹具](https://docs.gradle.org/8.14.8/userguide/java_testing.html#sec:java_test_fixtures)。
按域测试与构建入口见 [构建说明](../../scripts/README.md)。

本次决策见 [ADR-0008](../adr/0008-multi-module-build-and-state-ownership.md)；
Agent 恢复仍遵循 [ADR-0007](../adr/0007-suspend-and-isolate-agent.md)。
