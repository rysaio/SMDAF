# AGENTS.md

## 项目入口

SMDAF 是一个 Android 视频客户端。开始任务前依次阅读：

1. `README.md`
2. `docs/05-delivery/agent-delivery-roadmap.md`
3. 与任务相关的产品、架构、ADR、协议和验收文档

## 环境与验证

当前环境是 Windows 11 和 PowerShell 7。使用完整 JDK 17 或 21。Gradle 使用的 JDK 通过用户级
`%USERPROFILE%\.gradle\gradle.properties` 持久化，仓库不保存本机绝对路径：

```properties
org.gradle.java.home=<完整 JDK 目录，使用正斜杠>
```

完成用户级配置后，直接运行：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain
```

需要单独核对 Java 环境时，调用该 JDK 的 `bin\java.exe` 和 `bin\jlink.exe`。仅在用户级配置缺失时，才为当次 CLI 设置 `JAVA_HOME`。

Android SDK 路径由 `local.properties` 提供。


## 工程规则

- 未经要求，不检查 HASH；只有复杂 Git 历史或必须校验完整性时使用。
- 保持实现简洁，限制测试和类型检查数量，优先验证高风险行为。
- PowerShell 命令使用 PowerShell 语法。复杂正则优先使用单引号；正则同时含单双引号时拆成多个简单 `rg` 命令。
- 使用 `rg` 搜索时，目录通配符先用 `Get-ChildItem -Filter` 展开为真实路径。
- 代码中避免堆叠否定性说明，直接表达目标行为。
- 不提交 Cookie、AI Key、Agent Token、播放签名 URL、设备日志中的敏感信息或签名密钥。
- 不使用任意网页执行、无边界设备控制或绕过登录、会员、地区与版权限制的能力。
- 代码测试分为jvm测试和业务功能测试，jvm等语法测试尽可能减少，主要针对业务功能作测试。
