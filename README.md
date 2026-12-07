# SMDAF

## 产品概览

一个 Android 哔哩哔哩客户端实验。

SMDAF 不展示热搜、排行榜、直播、分区或。视频使用原生 Media3 播放，不加载弹幕；SMDAF 是非官方项目。它使用哔哩哔哩网页端当前可观测的接口行为，接口稳定性、账号权限和内容许可均不由本项目控制。

## 当前能力

- 登录后首页只请求关注动态中的视频更新。
- 搜索输入页展示历史记录，提交关键词后按需加载综合和用户结果。两栏各自支持排序、下拉刷新和分页，用户结果可直接关注。BV、AV、UID 和相关链接可直达视频或 UP 主主页。
- 搜索结果与关注流在映射层丢弃相关推荐字段和联盟推广结果。
- 原生 DASH 自适应与渐进流播放，支持画质、倍速、全屏及双击快进快退。
- 评论默认不请求；手动展开后显示经本地规则筛选的评论。
- B 站 Cookie 由系统 WebView 管理；AI 密钥由 Android Keystore 加密。
- Agent 功能暂停并脱离生产装配，不显示设置入口、不启动监听端口，也不能调用其他应用模块。

## 环境与构建

安装 JDK 17、Android SDK Platform 36 和 Build Tools 36.0.0。项目自带正式签名链路，日常拉取代码验证可直接运行单测与 Debug 构建（`.\gradlew.bat testDebugUnitTest :app:assembleDebug`）；维护者本机打包正式签名包时按 [构建说明](scripts/README.md) 与 [keystore.properties.example](keystore.properties.example) 将正式密钥置于被 Git 忽略的 `.signing/smdaf-release.jks` 并配置 `keystore.properties`。

```powershell
# 小阶段单域测试并构建正式签名测试 APK
.\scripts\test\scope.ps1 video,settings -Apk

# 或直接构建正式签名 Release APK
.\gradlew.bat :app:assembleRelease -PrequireReleaseSigning=true
```

日常测试包同步输出至 `artifacts/dev/smdaf-dev.apk`（`app/build/outputs/apk/release/app-release.apk`），确认版本后的正式发布流程见 [版本与发布流程](docs/delivery/version-workflow.md)。

## 项目布局

| 目录 | 职责 |
| --- | --- |
| `app/src/main` | Android 入口、应用装配、Baseline Profile 与打包规则 |
| `core` | 共享模型、数据、导航、界面与播放器模块 |
| `feature` | 首页、作者、搜索、片库、视频、设置与登录模块 |
| `agent` | 独立构建的休眠实现，未接入应用 |
| 各模块 `src/test` | 所属业务的 JVM 测试；应用保留跨模块架构检查 |
| `core/model/src/testFixtures` | 共享协程测试工具 |
| `integrations` | 外部适配器及其专属测试 |
| `scripts` | 单域测试、本地可选全量校验与 CI 先行发版打 Tag 脚本 |
| `.github/workflows` | GitHub Actions 隔离 Debug CI（`ci.yml`）与受保护正式 Release 工作流（`release.yml`） |
| `docs` | 架构、设计、交付流程、调研与决策 |
| `artifacts/dev` | 本机不发布的日常临时测试包（Git 忽略，不存正式发版副本） |
| `tools`、`.tmp` | 本机工具链与按用途组织的临时文件 |

包职责和依赖方向见 [项目结构](docs/architecture/structure.md)。

## Agent 功能状态(目前弃置不管)

Agent 代码仅作为隔离的休眠实现保留，不属于当前生产功能：

- 不进入 `AppContainer`，没有可启动入口或设置界面。
- 不启动 HTTP/MCP 端口，不生成或读取 Agent Token。
- Agent 模块独立编译，应用及功能模块的生产依赖图不包含它。
- `docs/agent` 与 `integrations/agent-bridge` 仅保留设计记录，不代表当前可用能力。

## 文档

文档入口与架构、设计、工程标准见 [docs/README.md](docs/README.md)。
版本发布与 Release 规范见 [版本与发布流程](docs/delivery/version-workflow.md)。

## 限制

- 哔哩哔哩接口没有面向本客户端的稳定公开合同，升级、风控或版权策略变化可能导致功能失效。
- 应用不注入、拦截或移除视频画面中的创作者商业植入；它只保证不渲染平台广告组件。
- 评论规则筛选能移除明显垃圾、攻击和重复内容，无法可靠识别反讽、规避写法和所有低质量讨论。
- Agent Gateway 当前暂停，不会在应用中提供任何监听端口或跨模块操作能力。

本项目用于个人学习与个人客户端实验。使用前应自行核对哔哩哔哩最新用户协议、开发者规则和内容版权要求。

