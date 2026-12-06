# 项目结构

工程按应用装配、共享能力与业务功能拆为 14 个 Gradle 模块。
代码索引见 [CODEBASE_MAP.md](../../CODEBASE_MAP.md)，数据流见 [架构总览](overview.md)，
拆分决策见 [ADR-0008](../adr/0008-multi-module-build-and-state-ownership.md)。

## 构建模块

| 模块 | 职责 | 依赖方向 |
| --- | --- | --- |
| `:app` | Android 入口、应用容器、页面工厂与功能联动 | `core`、`feature` |
| `:core:model` | 跨功能业务模型，纯 Kotlin | Kotlin |
| `:core:data` | API、仓库、Room、DataStore 与密钥存储 | `model`、平台与存储库 |
| `:core:navigation` | 路由、返回栈与导航状态 | Navigation 3、kotlinx |
| `:core:ui` | 共享 Compose 组件、主题、设计令牌与页面展示容器 | `model`、`data`、`navigation` |
| `:core:playback` | 音视频流硬解选轨、Media3/libmpv 双内核、播控 UI、小窗与媒体会话服务（详见 `core/playback/CODEBASE_MAP.md`） | `model`、`data`、`navigation`、`ui` |
| `:feature:home` | 关注流、UP 分类与全部订阅 | 共享模块 |
| `:feature:author` | UP 主资料、视频、合集与动态 | 共享模块 |
| `:feature:search` | 主动搜索与推荐实验室 | 共享模块 |
| `:feature:library` | 历史、收藏、点赞与关注列表 | 共享模块 |
| `:feature:video` | 视频详情、播放队列与显式讨论 | 共享模块及 `playback` |
| `:feature:settings` | 账号、播放偏好与 AI 设置 | 共享模块 |
| `:feature:login` | WebView 登录 | 共享界面与平台 WebView |
| `:agent` | 休眠协议与工具契约，纯 Kotlin | 仅 JDK、kotlinx |

功能模块通过入口接收 ViewModel 和事件回调，应用壳负责组装。
共享模块不引用业务功能或应用容器。Agent 没有生产依赖方。
各模块保留 `com.smdaf.app.*` 源码包名，Android 资源使用各自的命名空间。

## 仓库布局

| 目录 | 内容 |
| --- | --- |
| `app/src/main` | 应用入口、装配与宿主资源 |
| `core/model/src/main` | 原 `domain` 模型 |
| `core/data/src/main` | 原 `data`、`core/settings`、`core/security` |
| `core/data/schemas` | Room Schema 与迁移历史 |
| `core/navigation/src/main` | 导航状态 |
| `core/ui/src/main` | 公共界面、共享收藏弹层与布局计算 |
| `core/playback/src/main` | 播放代码及其资源 |
| `feature/<功能>/src/main` | 功能入口、ViewModel 与页面 |
| `agent/src/main` | 休眠 Agent |
| 各模块 `src/test` | 被测模块的 JVM 测试；`app` 保留跨模块架构检查 |
| `core/data/src/test/resources` | B 站脱敏 fixture |
| `core/model/src/testFixtures` | 通过 Gradle 测试夹具复用的协程测试工具 |
| `integrations/agent-bridge` | 休眠外部适配器及其测试 |
| `scripts`、`gradle`、`.github/workflows` | 验证/发版脚本、共享构建约定、版本目录与 GitHub Release 工作流 |
| `docs` | 架构、设计、交付流程、调研与决策 |
| `artifacts/dev` | 本地日常临时测试包（Git 忽略，不存正式发版副本） |
| `tools`、`.tmp/<purpose>` | 本机工具与临时文件 |

根目录 Wrapper 是统一构建入口，日常测试与发布默认走 `:app:assembleRelease -PrequireReleaseSigning=true`。
各模块的 `build/` 目录由 Gradle 管理，本机 SDK 位置与签名配置分别由 `local.properties`、`keystore.properties` 指定（均由 Git 忽略）。

## 状态与资源归属

| 状态或资源 | 所有者与恢复方式 |
| --- | --- |
| 导航返回栈 | 宿主状态，使用系统保存状态恢复 |
| 详情页业务状态 | 对应导航条目的 ViewModel，条目移除时清理 |
| 跨根页面共享状态 | 宿主明确提供的共享 ViewModel |
| 搜索条件、片库筛选等轻量信息 | SavedStateHandle |
| 历史、收藏、点赞、分类与播放进度 | Room；偏好使用 DataStore |
| Room 数据观察 | 仓库 Flow → ViewModel LiveData → 界面生命周期观察 |
| 播放器与媒体会话 | 应用播放宿主、Media3 服务；与详情页 ViewModel 分离 |
| View、Activity 与界面生命周期观察 | 界面层创建和释放 |

界面消费状态并发送用户意图，业务请求由 ViewModel 与仓库管理。
播放流地址保留在内存，敏感凭据由系统 CookieManager 与 Keystore 管理。

## 验证与产物

单测与被测实现同属构建模块；原有跨模块混合用例按职责拆分，内部实现保持模块封装。
应用中的架构测试扫描实际生产源码目录，休眠 Agent 在独立 JVM 模块运行测试。
共享测试工具使用 Gradle 原生测试夹具，仅进入测试依赖。
按功能选择单测并构建 APK 的命令见 [脚本说明](../../scripts/README.md)。

APK 由 Gradle 输出至 `app/build/outputs/apk/release/app-release.apk`；本地仅在不发布的临时测试时同步至 `artifacts/dev/smdaf-dev.apk`（`artifacts/` 不存正式发版副本），正式版本产物（`smdaf-v<version>.apk`、`SHA256SUMS.txt`、`release-notes.md` 与私有留存的 `mapping.txt`）统一由 `.github/workflows/release.yml` 在 GitHub Actions 中构建与托管。

新增功能优先归入现有业务模块；共享能力按实际复用提取。
Agent 恢复仍需按 [ADR-0007](../adr/0007-suspend-and-isolate-agent.md) 评估宿主接口与权限。
