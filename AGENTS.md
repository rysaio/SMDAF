# AGENTS.md

## 项目入口

SMDAF 是一个 Android 视频客户端。开始任务前依次阅读：

1. `README.md`
2. `docs/05-delivery/agent-delivery-roadmap.md`
3. 与任务相关的产品、架构、ADR、协议和验收文档

## 环境与验证

当前环境是 Windows 11 和 PowerShell 7。使用完整 JDK 17 或 21，并显式设置 `JAVA_HOME`：

```powershell
$env:JAVA_HOME = '<完整 JDK 目录>'
& "$env:JAVA_HOME\bin\java.exe" -version
& "$env:JAVA_HOME\bin\jlink.exe" --version
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain
```

Android SDK 路径由 `local.properties` 提供。

## 文档规则

- 审查、报告、计划等写Markdown文档
- 临时文件放在项目工作目录内的独立临时文件夹中。
- 需求变化先更新 `docs/01-product`，再同步架构、协议、任务和验收。
- 架构取舍进入 `docs/adr`；日常实现细节留在代码或任务文档。
- 实现完成后执行检查，核对需求、设计、计划任务与实际代码逻辑联系。并对验收通过作记录

## 工程规则

- 未经要求，不检查 HASH；只有复杂 Git 历史或必须校验完整性时使用。
- 保持实现简洁，限制测试和类型检查数量，优先验证高风险行为。
- PowerShell 命令使用 PowerShell 语法。复杂正则优先使用单引号；正则同时含单双引号时拆成多个简单 `rg` 命令。
- 使用 `rg` 搜索时，目录通配符先用 `Get-ChildItem -Filter` 展开为真实路径。
- 代码中避免堆叠否定性说明，直接表达目标行为。
- 不提交 Cookie、AI Key、Agent Token、播放签名 URL、设备日志中的敏感信息或签名密钥。
- 不使用任意网页执行、无边界设备控制或绕过登录、会员、地区与版权限制的能力。
- 代码测试分为jvm测试和业务功能测试，jvm等语法测试尽可能减少，主要针对业务功能作测试。
