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

日常小修不自动触发构建，待多轮改动累积或需要出包时按需运行（默认离线，无需运行全仓测试）：

```powershell
.\scripts\test\scope.ps1 -List
.\scripts\test\scope.ps1 video
.\scripts\test\scope.ps1 home,ui -Apk -SkipTests
.\scripts\test\scope.ps1 home,ui -Lint -Apk
```

在仓库根执行完整验证：

```powershell
.\scripts\test\check.ps1 -Offline
```

首次准备依赖时省略 `-Offline`。Wrapper 分发尚未缓存时，可显式指定已安装的同版本 Gradle：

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

## Android 16 模拟器记录

`WorkPackage` 对应交付阶段目录，测试目标为 Android 16（API 36）模拟器。
`RunName` 默认包含日期和时间，已有记录保留。

```powershell
.\scripts\test\emulator.ps1 -Serial emulator-5554 `
  -WorkPackage alpha1 -Install
```

可通过 `-AdbPath` 和 `-ApkPath` 指定本机工具与 APK。默认使用
`tools/android-sdk/platform-tools/adb.exe`（缺省时查找 PATH）和 Debug 构建输出。
脚本保留应用数据，仅自动确认安装与启动；人工用例见 [设备流程](../docs/delivery/emulator-validation.md)。
原始记录目录由 Git 忽略，脱敏结论写入所属阶段的 Markdown。

## 产物归档

先构建并验证，再归档。版本读取自 Gradle `output-metadata.json`；已有产物保留。

```powershell
.\scripts\release\archive.ps1 -Variant Debug
.\scripts\release\archive.ps1 -Variant Release
```

未签名 Release 使用 `-release-unsigned.apk` 后缀。`-OutputRoot` 可指定其他归档根目录，
`-WhatIf` 预览目标路径。脚本只复制 APK；签名、提交、标签和发布按 [版本流程](../docs/delivery/version-workflow.md) 执行。
