# 验证记录

## 2026-10-28 当前复验

### 执行命令

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --console=plain
```

首次结果：失败。当前 shell 使用 Java 8，Gradle 要求至少 Java 11。

随后使用本机 PyCharm 的 JBR 21.0.7 重试：

```powershell
$env:JAVA_HOME = 'C:\Program Files\JetBrains\PyCharm 2025.1.3.1\jbr'
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain
```

第二次结果：失败。JBR 是精简运行时，缺少 `jlink.exe`，无法完成
`JdkImageTransform`。

### 环境观察

- Gradle Wrapper 8.13 已获取。
- Android SDK 报告 `platforms/android-36` 与 `platforms/android-36-2`
  的包路径不一致。
- ADB 可执行，设备列表为空。
- 现有 APK 和测试报告来自 2026-10-27 前后，不能作为本次构建证据。

### 结论

产品代码是否仍通过构建尚未复验。R0 必须先提供完整 JDK 17/21，再执行测试、
Lint 和 Debug 构建。详细步骤见
[Agent 与发布门禁](roadmap-details/agent-and-release.md)。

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
