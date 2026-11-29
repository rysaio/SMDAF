# 工程脚本

在 PowerShell 7 中运行。脚本从自身位置定位项目，可从其他工作目录调用。
JDK、SDK 和依赖准备见根 [README](../README.md)。

| 入口 | 职责 | 输出 |
| --- | --- | --- |
| `gradlew.bat`（根目录） | 按 Gradle 任务编译、测试、Lint | `app/build/`、`build/` |
| `test/scope.ps1` | 按单域工作空间（Scope）定向执行单测，可选 `-Compile`/`-Lint`/`-Apk`/`-SkipTests` | 定向单测结果与可选产物 |
| `test/check.ps1` | JVM、Lint、Debug、Release 和 Python 适配器完整验证 | Gradle 报告与终端结果 |
| `test/emulator.ps1` | Android 16 模拟器安装、启动与验收记录 | `docs/delivery/stages/<工作包>/evidence/<运行>/result.md` |
| `release/archive.ps1` | 按构建元数据归档 APK | `artifacts/<版本>/smdaf-<版本>-<变体>.apk` |

## 验证

日常小修运行单测，构建apk包按需运行（默认在线无需运行全仓测试）：

```powershell
# 0. 查看全部可选工作空间 Scope（新任务模型只需关注自己所属 Scope）
.\scripts\test\scope.ps1 -List

# 1. 按需轻量单测（默认离线，仅运行本 Scope JVM 单测，不跑 Lint / APK）
.\scripts\test\scope.ps1 video

# 2. 攒批收尾或装机出包（按需组合 -Apk / -Lint / -SkipTests）
.\scripts\test\scope.ps1 home,ui -Apk -SkipTests
.\scripts\test\scope.ps1 video,settings,boundary -Lint -Apk

# 3. 发布 / 全量回归验证（全量 JVM + Lint + Debug/Release + Python 桥接测试）
.\scripts\test\check.ps1 

```

在仓库根执行完整验证：

```powershell
.\scripts\test\check.ps1 
```

无依赖更新时加 `-Offline`。Wrapper 分发尚未缓存时，可显式指定已安装的同版本 Gradle：

```powershell
.\scripts\test\check.ps1 -Offline -GradlePath .\tools\gradle-8.13\bin\gradle.bat `
  -GradleArguments @('--no-daemon', '-Pkotlin.compiler.execution.strategy=in-process')
```

只运行受影响的测试或单独构建时，直接使用 Gradle：

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests com.smdaf.app.data.bilibili.PlaybackSelectorTest --offline
.\gradlew.bat :app:assembleDebug --offline
python -m unittest discover -s integrations/agent-bridge/tests -p 'test_*.py' -v
```

## 产物归档

先构建并验证，再归档。版本读取自 Gradle `output-metadata.json`；已有产物保留。

```powershell
.\scripts\release\archive.ps1 -Variant Debug
.\scripts\release\archive.ps1 -Variant Release
```

未签名 Release 使用 `-release-unsigned.apk` 后缀。`-OutputRoot` 可指定其他归档根目录，
`-WhatIf` 预览目标路径。脚本只复制 APK；签名、提交、标签和发布按 [版本流程](../docs/delivery/version-workflow.md) 执行。
