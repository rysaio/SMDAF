# alpha.1 阶段验证记录

归属：初始功能实现、`0.1.0-alpha.1` 归档与首轮设备验证。
版本范围见 [交付记录](../../releases/0.1.0-alpha.1.md)，后续用例见 [设备流程](../../emulator-validation.md)。

以下按实际执行时间保留历史命令和结果，路径对应当时的源码布局。
2026-10-29 结构整理后，工程入口见 [脚本说明](../../../../scripts/README.md)，
原 `evidence/alpha1-emulator/result.md` 归入本阶段的
`evidence/20261029-emulator/result.md`；本地证据目录由 Git 忽略。

## 2026-10-29 alpha.1 版本归档与设备流程

- 版本：`0.1.0-alpha.1` / `versionCode=1`，当前分支 `main`。
- 当前工作区与 `.tmp/version-clean-alpha1` 干净检出均完成测试、Lint、Debug 和未签名 Release 构建。
- 干净检出未复制旧 build 目录；仅复用本机 JDK、SDK 和 Gradle 依赖缓存。
- 两处 JVM 报告均为 12 类、79 项，0 failures、0 errors、0 skipped；Python 适配器两处均 6 项通过。
- 工作区 Lint：0 errors、8 个版本提示；干净检出离线 Lint：0 issues。
- Debug APK：16,605,488 字节，`apksigner verify` 通过。
- Release APK：11,805,369 字节，未签名；签名校验预期失败，尚未安装。
- API 36 / Android 16 / Google APIs x86_64 模拟器已安装并启动 alpha.1。
- 模拟器安装脚本执行通过，生成安装/启动记录与待验收矩阵。
- 应用进程存活期间，设备内 `127.0.0.1:8747` 返回 `Connection refused`。
- 布局可读取匿名首页与设置页；CLI 中文编码异常，截图采集未获批准，视觉验收保持待执行。
- 真实账号、AI 服务、完整网络时序与设备验收仍待执行。

实际构建命令（工作区执行时省略 `-p`）：

```powershell
$env:JAVA_HOME='<当时的 Microsoft OpenJDK 21 目录>'
.\tools\gradle-8.13\bin\gradle.bat -p .tmp/version-clean-alpha1 `
  :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease `
  --offline --no-daemon --console=plain --no-problems-report `
  '-Pkotlin.compiler.execution.strategy=in-process'
python -m unittest discover -s .tmp/version-clean-alpha1/integrations/agent-bridge -p 'test_*.py' -v
.\scripts\test\emulator.ps1 -Serial emulator-5554 -WorkPackage alpha1 -Install
```

复验前的失败已修正：沙箱账号无法访问用户依赖缓存；PowerShell 将未加引号的
`-Pkotlin.compiler.execution.strategy=in-process` 拆成任务名。成功命令以用户环境执行，
属性参数完整加引号。SDK XML 版本和 Platform 路径告警仍存在。

交付清单与下一阶段门禁见 [alpha.1 交付记录](../../releases/0.1.0-alpha.1.md)。

## 2026-10-29 全量复验与边界修复

### 环境与命令

- Windows 11、PowerShell 7、Microsoft OpenJDK 21.0.9。
- 仓库内 Gradle 8.13；Wrapper 8.13 分发下载本轮超时。
- Kotlin daemon 无法写入用户临时目录，编译器回退为进程内编译。

```powershell
.\tools\gradle-8.13\bin\gradle.bat :app:testDebugUnitTest `
  --rerun-tasks --no-daemon --offline --console=plain `
  --no-problems-report

.\tools\gradle-8.13\bin\gradle.bat :app:testDebugUnitTest `
  :app:lintDebug :app:assembleDebug --no-daemon --console=plain `
  --no-problems-report

cd integrations\agent-bridge
python -m unittest -v test_smdaf_mcp_stdio.py
```

### 结果

- JVM 单测：12 个测试类、79 项，0 failures、0 errors、0 skipped。
- Python stdio 适配器：6 项通过。
- Android Lint：0 errors、8 warnings，均为工具或依赖版本更新提示。
- Debug APK：`app/build/outputs/apk/debug/app-debug.apk`，16,709,998 字节；
  Package `com.smdaf.app`，minSdk 26，targetSdk 36。
- 匿名接口：搜索、公开详情、评论和播放流返回 `code=0`；关注流返回 `-101`。

### 修复

- `result` 或 `replies` 为 `null` 时映射为空内容，返回空结果而非解析失败。
- 视频加载期间重复重试只保留一个请求。

### 安全与验证边界

- 未发现 DeepSeek Pro 测试模型或真实 Agent Key 配置；测试只使用
  `test-model`、`test-key-placeholder` 和 `test-token` 等占位值。
- `adb devices` 无设备，SDK 未安装模拟器；安装、启动、WebView 登录、
  关注流和真实播放仍需设备复验。

## 2026-10-29 早先定向复验

### 环境

- JDK：Microsoft OpenJDK 21.0.9。
- Gradle：本地 Gradle 8.13，因当前终端 Wrapper 未复用缓存分发而直接调用。
- Kotlin：进程内编译，规避 Kotlin daemon 临时目录权限问题。
- Android SDK：构建继续报告 Platform 36 目录映射告警。
- ADB：`adb devices` 无连接设备，R5 本轮未执行。

### 执行命令与结果

最终 JVM 定向回归覆盖受影响模块：

```powershell
$env:JAVA_HOME='<当时的 Microsoft OpenJDK 21 目录>'
.\tools\gradle-8.13\bin\gradle.bat :app:testDebugUnitTest `
  --tests com.smdaf.app.feature.home.HomeViewModelTest `
  --tests com.smdaf.app.feature.search.SearchViewModelTest `
  --tests com.smdaf.app.feature.video.VideoViewModelTest `
  --tests com.smdaf.app.feature.settings.SettingsViewModelTest `
  --tests com.smdaf.app.data.comments.CommentQualityFilterTest `
  --tests com.smdaf.app.data.bilibili.BilibiliApiTest `
  --tests com.smdaf.app.data.bilibili.BilibiliMapperTest `
  --tests com.smdaf.app.architecture.AgentBoundaryTest `
  -Pkotlin.compiler.execution.strategy=in-process --no-daemon --console=plain
```

结果：`BUILD SUCCESSFUL`。

- 8 个测试类共 49 个测试，0 failures，0 errors，0 skipped。
- HomeViewModel：9 个测试。
- SearchViewModel：8 个测试。
- VideoViewModel：8 个测试。
- SettingsViewModel：6 个测试。
- CommentQualityFilter：7 个测试。
- BilibiliApi：4 个测试。
- BilibiliMapper：4 个测试。
- AgentBoundary：3 个测试。
- 当前 Debug 主源码与测试源码编译通过。

边界测试确认：

- 生产代码不引用 Agent。
- Agent 包不引用 data、di、feature、navigation 或 AppContainer。
- AppContainer、设置页和密钥存储没有 Agent 入口、默认端口或 Token。

### 验证边界

本轮按目标只验证受影响模块，没有重新执行全量测试、Lint 或 APK 打包。
全量与 APK 结果保留为下一节的历史基线，不能表述为当前源码全量通过。

## 2026-10-29 全量基线（改动前）

### 执行命令

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --offline --console=plain
```

结果：`BUILD SUCCESSFUL`。

### 结果

- JVM 单测：44 个，0 failures，0 errors，0 skipped。
- 首页状态与退出同步：4 个测试。
- 搜索输入与竞态：5 个测试。
- 视频评论触发、空结果、并发与重试：5 个测试。
- 设置状态、密钥与 Token 操作：8 个测试。
- AI 配置、请求形状与错误边界：6 个测试。
- 播放选择与 URL 安全：8 个测试。
- 登录 URL 策略：2 个测试。
- 评论筛选：4 个测试。
- Agent Gateway：2 个测试。
- Android Lint：0 errors，7 个依赖版本更新提示。
- Debug APK：`app/build/outputs/apk/debug/app-debug.apk`，16,692,523 字节。

验证边界：上述历史构建包含当时未跟踪的 Agent 文件，且应用操作型 ToolRegistry
已在后续隔离中删除。该结果不能用于当前 Agent 边界或干净检出结论。

本次未验证账号登录和视频播放。

## 2026-10-28 上一轮复验

### 执行命令

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --offline --console=plain
```

结果：`BUILD SUCCESSFUL`。

### 环境

- JDK：Microsoft OpenJDK 21.0.9，由用户级 `gradle.properties` 指定。
- Gradle Wrapper：8.13。
- Media3：1.11.1。
- Android SDK 仍报告 Platform 36 路径重复，但当前构建可用。

### 结果

- JVM 单测：16 个，0 failures，0 errors。
- 播放选择：8 个测试，覆盖 DASH、音频、备用 URL、durl、HTTPS 与私有地址拒绝。
- 登录 URL 策略：2 个测试，覆盖 B 站域名、外部域名、HTTP、文件 URL 和异常端口。
- Android Lint：0 errors，7 个依赖版本更新提示。
- Debug APK：`app/build/outputs/apk/debug/app-debug.apk`。

本次未验证账号登录和视频播放。

## 2026-10-27 历史验证

### 环境

| 项目 | 值 |
| --- | --- |
| 操作系统 | Windows 11 |
| 终端 | PowerShell 7 |
| JDK | Zulu 21.0.9 |
| Gradle Wrapper | 8.13 |
| Android Gradle Plugin | 8.13.2 |
| Kotlin | 2.2.21 |
| compileSdk / targetSdk | 36 / 36 |
| minSdk | 26 |
| Build Tools | 36.0.0 |

### 执行命令

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

结果：`BUILD SUCCESSFUL`。

### 测试结果

| 测试 | 内容 | 结果 |
| --- | --- | --- |
| `CommentQualityFilterTest` | 保留具体批评与问题 | passed |
| `CommentQualityFilterTest` | 丢弃低信息、推广、攻击与重复 | passed |
| `CommentQualityFilterTest` | 规范化重复文本 | passed |
| `CommentQualityFilterTest` | 有信息评论排在高赞空话前 | passed |
| `AgentGatewayTest` | MCP initialize 与 tools/call | passed |
| `AgentGatewayTest` | 缺失 Token 与恶意 Origin 拦截 | passed |

Python 适配器执行 `python -m py_compile integrations/agent-bridge/smdaf_mcp_stdio.py`，语法检查通过。

### Lint

`lintDebug` 通过：

- 0 errors。
- 7 warnings，均为 Gradle、Kotlin 或依赖存在更新版本的提示。
- 版本有意锁定在本次实际构建成功的组合，未在功能收尾时跨大版本升级。

报告：`app/build/reports/lint-results-debug.html`。

### APK 元数据

- 路径：`app/build/outputs/apk/debug/app-debug.apk`
- 大小：约 16.8 MB。
- Package：`com.smdaf.app`
- versionName：`0.1.0`
- versionCode：`1`
- compileSdk / targetSdk：36
- minSdk：26

`aapt2 dump badging` 成功读取包信息。

### 未执行

- 模拟器安装与启动。
- WebView 实际登录。
- 真实关注动态响应。
- 真实播放、AI 服务和 OpenClaw/DSH MCP 客户端。

未连接设备是当前环境限制，不代表这些路径已经验证。发布前必须按 `test-and-acceptance.md` 补充设备证据。
