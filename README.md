# SMDAF

## 产品概览

一个 Android 哔哩哔哩客户端实验。

SMDAF 不展示热搜、排行榜、直播、分区或。视频使用原生 Media3 播放，不加载弹幕；SMDAF 是非官方项目。它使用哔哩哔哩网页端当前可观测的接口行为，接口稳定性、账号权限和内容许可均不由本项目控制。

## 当前能力

- 登录后首页只请求关注动态中的视频更新。
- 搜索页最初为空，提交关键词后才请求视频搜索结果。
- 搜索结果与关注流在映射层丢弃相关推荐字段和联盟推广结果。
- 原生 DASH 自适应与渐进流播放，支持画质、倍速、全屏及双击快进快退。
- 评论默认不请求；手动展开后显示经本地规则筛选的评论。
- B 站 Cookie 由系统 WebView 管理；AI 密钥由 Android Keystore 加密。
- Agent 功能暂停并脱离生产装配，不显示设置入口、不启动监听端口，也不能调用其他应用模块。

## 环境与构建

支持 Windows 11、PowerShell 7、完整 JDK 17/21、Android Platform 36、Build Tools
36.0.0 和 Python 3。

构建 JDK 由项目根 `gradle.properties` 指定给 Gradle daemon：

```properties
org.gradle.java.home=<完整 JDK 目录，使用正斜杠>
```

Windows 用户级 `JAVA_HOME` 默认指向同一套 JDK 21，Gradle Wrapper 启动器直接使用该值。
`org.gradle.java.home` 负责 Gradle daemon，`JAVA_HOME` 负责启动器。
修改用户环境变量后，重新打开终端或 Codex，让新进程继承配置；随后直接执行项目命令。

Android SDK 由项目 `local.properties` 指定：

```properties
sdk.dir=<Android SDK 目录>
```

### 依赖与按需构建

依赖版本集中声明在 `gradle/libs.versions.toml`（单模块 `:app`，Room + KSP Schema 导出至 `app/schemas/`）。本地存储与缓存位置：

- 结构化片库与预留持久化表：`app/src/main/java/com/smdaf/app/data/local/`（Room 数据库 `SmdafDatabase`，业务层经接口解耦以支持 JVM 单测）
- 标量偏好：`core/settings/SettingsStore.kt` 与 `data/recommend/PreferenceProfileStore.kt`（Preferences DataStore，配置损坏恢复）
- 敏感密钥：`core/security/SecretVault.kt`（Android Keystore AES-GCM）
- 内存与磁盘缓存：`data/bilibili/TtlLruCache.kt`（有界 TTL/LRU）、`SmdafApplication.kt`（Coil 图片缓存）、`feature/video/player/MediaCache.kt`（Media3 音视频缓存）

日常构建默认离线执行（仅新增或变更依赖时加 `-Online` 或省略 `-Offline` 拉取缓存一次）：

```powershell
# 查看单域工作空间（Scope）并跑定向 JVM 单测
.\scripts\test\scope.ps1 -List
.\scripts\test\scope.ps1 <scope>

# 攒批收尾或装机出包（按需加 -Lint / boundary / -SkipTests / -Online）
.\scripts\test\scope.ps1 <s1,s2> -Apk

# 发版与全量回归（JVM 测试、Lint、Debug/Release 构建和 Python 适配器测试）
.\scripts\test\check.ps1 -Offline
```

单独构建也可直接使用根 Gradle Wrapper：

```powershell
.\gradlew.bat :app:assembleDebug --offline --console=plain
```

Debug APK 输出到 `app/build/outputs/apk/debug/app-debug.apk`。
本机 Gradle 路径、设备记录和产物归档参数见 [脚本说明](scripts/README.md)。

## 项目布局

| 目录 | 职责 |
| --- | --- |
| `app/src/main`、`app/src/test` | Android 实现、JVM 测试与脱敏 fixture |
| `integrations` | 外部适配器及其专属测试 |
| `scripts` | 工程验证、设备记录与产物归档 |
| `docs` | 产品、架构、交付、调研与决策 |
| `artifacts/<version>` | 本地交付产物 |
| `tools`、`.tmp` | 本机工具链与按用途组织的临时文件 |

包职责和依赖方向见 [项目结构](docs/architecture/structure.md)。
设备证据归入 `docs/delivery/stages/<stage>/evidence/<run>`，原始记录保持 Git 忽略。

## Agent 功能状态(目前弃置不管)

Agent 代码仅作为隔离的休眠实现保留，不属于当前生产功能：

- 不进入 `AppContainer`，没有可启动入口或设置界面。
- 不启动 HTTP/MCP 端口，不生成或读取 Agent Token。
- Agent 包不得依赖数据、导航、功能页、依赖注入或应用容器。
- 其他生产代码不得引用 Agent 包；边界由 JVM 架构测试持续检查。
- `docs/agent` 与 `integrations/agent-bridge` 仅保留设计记录，不代表当前可用能力。

## 文档

文档入口与规格、任务、测试、工程标准见 [docs/README.md](docs/README.md)。

当前工作区修复版：`0.1.0-alpha.2`，安装包与模拟器记录见
[播放修复验证](docs/delivery/stages/playback-fix/verification.md)。
已归档基线为 `0.1.0-alpha.1`。版本记录见 [CHANGELOG.md](CHANGELOG.md)，
归档步骤见 [版本流程](docs/delivery/version-workflow.md)，设备测试见
[Android 16 模拟器验证](docs/delivery/emulator-validation.md)。（不管）

## 限制

- 哔哩哔哩接口没有面向本客户端的稳定公开合同，升级、风控或版权策略变化可能导致功能失效。
- 应用不注入、拦截或移除视频画面中的创作者商业植入；它只保证不渲染平台广告组件。
- 评论规则筛选能移除明显垃圾、攻击和重复内容，无法可靠识别反讽、规避写法和所有低质量讨论。
- Agent Gateway 当前暂停，不会在应用中提供任何监听端口或跨模块操作能力。

本项目用于个人学习与个人客户端实验。使用前应自行核对哔哩哔哩最新用户协议、开发者规则和内容版权要求。

