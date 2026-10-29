# SMDAF

## 产品概览

一个以“关注更新”为首页的 Android 哔哩哔哩客户端实验。

SMDAF 不展示算法推荐、热搜、排行榜、直播、分区或相关推荐。视频使用原生 Media3 播放，不加载弹幕；评论默认隐藏，只在用户明确操作后抓取，并在展示或交给 AI 前经过本地质量筛选。

> SMDAF 是非官方项目。它使用哔哩哔哩网页端当前可观测的接口行为，接口稳定性、账号权限和内容许可均不由本项目控制。

## 当前能力

- 登录后首页只请求关注动态中的视频更新。
- 搜索页最初为空，提交关键词后才请求视频搜索结果。
- 搜索结果与关注流在映射层丢弃相关推荐字段和联盟推广结果。
- 原生 DASH/渐进流播放，不加载弹幕、广告 UI 或相关推荐列表。
- 评论默认不请求；手动展开后显示经本地规则筛选的评论。
- 可选 OpenAI 兼容 AI 服务，对筛选后的评论生成结构化提炼。
- B 站 Cookie 由系统 WebView 管理；AI 密钥由 Android Keystore 加密。
- Agent 功能暂停并脱离生产装配，不显示设置入口、不启动监听端口，也不能调用其他应用模块。

## 环境与构建

支持 Windows 11、PowerShell 7、完整 JDK 17/21、Android Platform 36、Build Tools
36.0.0 和 Python 3。

JDK 由用户级 `%USERPROFILE%\.gradle\gradle.properties` 指定给 Gradle daemon：

```properties
org.gradle.java.home=<完整 JDK 目录，使用正斜杠>
```

当前 PowerShell 的 `JAVA_HOME` 也必须指向同一套 JDK 17/21；Wrapper 启动器不会
只依据 `org.gradle.java.home` 切换自身 JVM。临时设置示例：

```powershell
$env:JAVA_HOME = '<完整 JDK 目录>'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
java -version
```

Android SDK 由项目 `local.properties` 指定：

```properties
sdk.dir=<Android SDK 目录>
```

确认 `JAVA_HOME` 指向完整 JDK 后，执行：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --offline --console=plain
```

依赖缓存不完整或新增依赖时去掉 `--offline`。Debug APK 输出到
`app/build/outputs/apk/debug/app-debug.apk`。

## Agent 功能状态

Agent 代码仅作为隔离的休眠实现保留，不属于当前生产功能：

- 不进入 `AppContainer`，没有可启动入口或设置界面。
- 不启动 HTTP/MCP 端口，不生成或读取 Agent Token。
- Agent 包不得依赖数据、导航、功能页、依赖注入或应用容器。
- 其他生产代码不得引用 Agent 包；边界由 JVM 架构测试持续检查。
- `docs/agent` 与 `integrations/agent-bridge` 仅保留设计记录，不代表当前可用能力。

## 文档

文档入口与规格、任务、测试、工程标准见 [docs/README.md](docs/README.md)。

当前内部验证版本：`0.1.0-alpha.1`。版本记录见 [CHANGELOG.md](CHANGELOG.md)，
归档步骤见 [版本流程](docs/delivery/version-workflow.md)，设备测试见
[模拟器到实机验证流程](docs/delivery/device-validation.md)。

## 重要限制

- 关注动态端点需要有效登录态；当前自动化环境未使用真实账号验证关注流响应。
- 哔哩哔哩接口没有面向本客户端的稳定公开合同，升级、风控或版权策略变化可能导致功能失效。
- 应用不注入、拦截或移除视频画面中的创作者商业植入；它只保证不渲染平台广告组件。
- 评论规则筛选能移除明显垃圾、攻击和重复内容，无法可靠识别反讽、规避写法和所有低质量讨论。
- Agent Gateway 当前暂停，不会在应用中提供任何监听端口或跨模块操作能力。

本项目用于个人学习与个人客户端实验。使用前应自行核对哔哩哔哩最新用户协议、开发者规则和内容版权要求。

