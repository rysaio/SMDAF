# 验证记录

## 2026-10-29 当前复验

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

真机登录和实际播放仍未执行，需要连接 Android 设备与测试账号。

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

真机登录和实际播放仍未执行，需要连接 Android 设备与测试账号。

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

- 真机或模拟器安装与启动。
- WebView 实际登录。
- 真实关注动态响应。
- 真实播放、AI 服务和 OpenClaw/DSH MCP 客户端。

未连接设备是当前环境限制，不代表这些路径已经验证。发布前必须按 `test-and-acceptance.md` 补充设备证据。
