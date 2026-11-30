# 工程脚本

在 PowerShell 7 中运行。脚本从自身位置定位项目，可从其他工作目录调用。

## 环境与依赖

构建使用完整 JDK 17（本机 Zulu 17）、Gradle Wrapper 8.14.8、Android Platform 36
和 Build Tools 36.0.0。Python 3 用于完整验证中的适配器测试。

开发机和 CI 各自设置 `JAVA_HOME` 为 JDK 17 安装目录；Wrapper 启动器与 Gradle
构建进程均使用它。已有用户级 `~/.gradle/gradle.properties` 中的
`org.gradle.java.home` 会覆盖该选择，应移除旧值。修改环境变量后重新打开终端和 IDE。
Android Studio 在 Settings → Build, Execution, Deployment → Build Tools → Gradle
中将 Gradle JDK 选为 `JAVA_HOME`。

Android SDK 通过本机 `ANDROID_HOME` 或被 Git 忽略的 `local.properties` 配置：

```properties
sdk.dir=<Android SDK 目录，使用正斜杠>
```

当前建议继续由 `JAVA_HOME` 选择 JDK。Gradle 8.14.8 支持
[Daemon JVM criteria](https://docs.gradle.org/8.14.8/userguide/gradle_daemon.html#sec:daemon_jvm_criteria)，
其 `gradle/gradle-daemon-jvm.properties` 优先于 `JAVA_HOME` 和 `org.gradle.java.home`。
团队需要由仓库强制选择 JDK 大版本时，再通过 `updateDaemonJvm --jvm-version=17` 生成并提交该文件，
同时统一 JDK 发现或下载来源；该规则不等同于锁定 JDK 安全补丁版本。

依赖集中在 `gradle/libs.versions.toml`，提前加载的 R8 在 `settings.gradle.kts` 指定。
单模块 `:app`，Java/Kotlin 编译目标均为 17，
Room + KSP Schema 导出至 `app/schemas/`。

### 版本选择（2026-11-30）

| 项目 | 版本与依据 |
| --- | --- |
| Gradle | [8.14.8](https://docs.gradle.org/8.14.8/release-notes.html)，2026-11-19 发布，包含本次及此前补丁的安全修复 |
| AGP | 保留 [8.13.2](https://developer.android.com/build/releases/agp-8-13-0-release-notes)，[Google Maven](https://dl.google.com/dl/android/maven2/com/android/tools/build/gradle/maven-metadata.xml) 中最新稳定 8.x 补丁；要求 Gradle ≥ 8.13、JDK 17，支持 API 36.1 |
| AGP 下限 | 更新后的 KSP 要求 ≥ 8.13.0；API 36 与当前 AAR 的下限为 8.9.1。满足下限后选用最新 8.x 补丁 8.13.2 |
| Kotlin / Compose / 序列化编译插件 | 统一为 2.4.21，修复 [CVE-2026-53914](https://github.com/advisories/GHSA-r937-wjx7-w2jp)；[官方支持表](https://kotlinlang.org/docs/gradle-configure-project.html)覆盖 Gradle 8.14.8、AGP 8.13.2 |
| KSP / Room | [KSP 2.3.14](https://github.com/google/ksp/releases/tag/2.3.14) 配合 Kotlin 2.4；Room 保留 2.8.5。[KSP 要求](https://kotlinlang.org/docs/ksp-overview.html#requirements)为 JDK 17、Gradle ≥ 8.13、AGP ≥ 8.13.0 |
| R8 / D8 | 9.1.57，9.1 系列最新稳定补丁；Kotlin 2.4 要求 ≥ 9.1.29，按 [R8 官方接入方式](https://r8.googlesource.com/r8/+/refs/heads/main/README.md#replacing-r8-in-android-gradle-plugin)替换 AGP 内置的 8.13.19 |
| Guava | 对传递依赖约束为 33.7.2-android，修复 [CVE-2026-102554](https://github.com/google/guava/releases/tag/v33.7.2) |
| OkHttp | 更新到 [4.12.1](https://lysine.dev/okhttp/changelogs/changelog_4x/#version-4121)，屏蔽泄露私钥的证书，覆盖未收到平台修复的 JVM / AOSP 设备 |
| Android 依赖 | Compose BOM 2026.05.00、Media3 1.11.1、Navigation3 1.0.1 等保留现有版本，由依赖元数据检查、KSP、编译和 DEX 打包验证兼容性 |

AGP 下限依据：[API 级别要求](https://developer.android.com/build/releases/about-agp#api-level-support)
与 [Kotlin / R8 要求](https://developer.android.com/build/kotlin-support)。
[AGP 9.0](https://developer.android.com/build/releases/agp-9-0-0-release-notes) 起要求 Gradle 9.1.0，
因此本次 Gradle 8.14.8 方案选用 8.13.2。

### 安全检查记录（2026-11-30）

按实际解析版本查询 OSV：Debug 运行依赖 138 项未匹配已知公告；连同构建插件等共检查 287 项。
Kotlin 构建插件与应用侧 Guava 的原有匹配已修复，OkHttp 补丁另依据维护者公告更新。
数据库匹配不等同于项目中的可利用性判定。

AGP 8.13.2 的构建依赖仍有 12 个坐标匹配公告，均未出现在本次应用运行依赖中：

| 构建依赖 | 当前版本 | 公告示例 |
| --- | --- | --- |
| Guava（JRE） | 33.3.1-jre | [反序列化内存分配](https://github.com/advisories/GHSA-xxph-c9ww-hj94) |
| Netty（6 个组件） | 4.1.110.Final | [HTTP 请求走私](https://github.com/advisories/GHSA-38f8-5428-x5cv)等 |
| Commons Compress | 1.21 | [压缩文件拒绝服务](https://github.com/advisories/GHSA-4265-ccf5-phj5) |
| jose4j | 0.9.5 | [压缩 JWE 拒绝服务](https://github.com/advisories/GHSA-3677-xxcr-wjqv) |
| Bouncy Castle（2 个组件） | 1.79 | [证书约束绕过](https://github.com/advisories/GHSA-9pwp-9qqc-pr26)等 |
| JDOM | 2.0.6 | [XML 外部实体](https://github.com/advisories/GHSA-2363-cqg2-863c) |

这些项目暂缓到构建工具链专项更新：当前兼容 Gradle 8.14.8 的 AGP 8.x 已是最新补丁，
内部依赖替换还需验证 AGP 各工具的二进制兼容与漏洞触发条件。后续处理以消除公告匹配、
确认调用条件和完成构建验证为关闭依据。

## 依赖更新流程

| 情况 | 决策 |
| --- | --- |
| 已知安全问题 | 核对公告影响范围和修复版本，优先采用兼容分支的稳定修复版；传递依赖先查引入方，必要时使用 Gradle 原生约束 |
| 工具链兼容缺口 | 将 Gradle、AGP、Kotlin 编译插件、KSP、R8 作为一组核对；更新后仍满足 JDK 17 与 Android SDK 要求 |
| 普通补丁 | 确认修复与项目相关，再按依赖组更新；Compose 使用 BOM，Media3 各组件保持同版 |
| 大版本或预览版 | 单独评估迁移收益、API 改动和设备验证范围，保留当前稳定组合直到验证完成 |

1. 发布前及收到安全公告时，读取版本目录和实际解析结果，查阅上游发布说明、
   [OSV](https://osv.dev/) 与维护者安全公告。扫描结果表示数据库中的已知匹配，还需核对上游公告。
2. 用 Gradle 原生报告确认传递来源和最终版本：

   ```powershell
   .\gradlew.bat :app:dependencies --configuration debugRuntimeClasspath
   .\gradlew.bat :app:dependencyInsight --configuration debugRuntimeClasspath --dependency guava
   .\gradlew.bat buildEnvironment
   ```

3. 按一个工具链或功能依赖组修改固定版本；记录升级原因、来源、兼容要求和暂缓项。
4. 运行受影响 Scope 的测试、Lint 与 Debug 构建；构建会检查 AAR 要求并执行 KSP、编译和 DEX 打包。
   JDK 或 Wrapper 变化时增加独立 Gradle 用户目录验证。
5. 复查解析结果与安全公告，补充结果记录；涉及播放、存储、网络或界面行为时完成对应设备验证后再提交。

## 入口

| 入口 | 职责 | 输出 |
| --- | --- | --- |
| `gradlew.bat`（根目录） | 按 Gradle 任务编译、测试、Lint | `app/build/`、`build/` |
| `test/scope.ps1` | 按单域工作空间（Scope）定向执行单测与构建，未明确不构建时必传 `-Apk` | 定向单测结果与 Debug APK |
| `test/check.ps1` | JVM、Lint、Debug、Release 和 Python 适配器完整验证 | Gradle 报告与终端结果 |
| `release/archive.ps1` | 按构建元数据归档 APK | `artifacts/<版本>/smdaf-<版本>-<变体>.apk` |

## 验证

未明确要求不构建时一律执行目标域单测并构建 Debug APK（默认在线无需运行全仓测试）；仅在明确说明不构建时可省略 `-Apk`：

```powershell
# 0. 查看全部可选工作空间 Scope（新任务模型只需关注自己所属 Scope）
.\scripts\test\scope.ps1 -List

# 1. 默认验证与出包（运行本 Scope JVM 单测 + 构建 Debug APK）
.\scripts\test\scope.ps1 video -Apk
.\scripts\test\scope.ps1 video,settings,boundary -Lint -Apk

# 2. 仅在明确要求不构建时跑轻量单测，或跳过单测仅出包
.\scripts\test\scope.ps1 video
.\scripts\test\scope.ps1 home,ui -Apk -SkipTests

# 3. 发布 / 全量回归验证（全量 JVM + Lint + Debug/Release + Python 桥接测试）
.\scripts\test\check.ps1 

```

两个验证脚本默认使用根目录 Wrapper。首次构建或依赖更新时联网下载，分发和依赖已缓存后可加
`-Offline`。需要使用本地 Gradle 时，显式指定同版本安装目录：

```powershell
.\scripts\test\check.ps1 -Offline -GradlePath .\tools\gradle-8.14.8\bin\gradle.bat
```

只运行受影响的测试或单独构建时，直接使用 Gradle：

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests com.smdaf.app.data.bilibili.PlaybackSelectorTest --offline
.\gradlew.bat :app:assembleDebug --offline
python -m unittest discover -s integrations/agent-bridge/tests -p 'test_*.py' -v
```

### CI 与独立环境验证

CI 安装 JDK 17、SDK Platform 36 和 Build Tools 36.0.0，设置 `JAVA_HOME` 与
`ANDROID_HOME` 后调用 Wrapper；Linux 使用 `./gradlew`，Windows 使用 `./gradlew.bat`。

确认构建只依赖 `JAVA_HOME` 时，使用独立 Gradle 用户目录执行一次 Debug 构建：

```powershell
$env:GRADLE_USER_HOME = Join-Path $PWD '.tmp/g17'
.\gradlew.bat --version
.\gradlew.bat :app:clean :app:assembleDebug --no-daemon --console=plain
```

该目录仅保存本次 Gradle 分发、缓存和日志，用户级属性与初始化脚本均从该目录读取。
检查版本输出中的 Launcher JVM 与 Daemon JVM 均为 JDK 17。

### 本次构建验证（2026-11-30）

- Windows 11 / PowerShell 7 / Zulu 17.0.17；Wrapper 8.14.8，实际加载 R8 9.1.57。
- 使用 `.tmp/g17` 独立用户目录，仅复制依赖下载缓存，未带入用户级属性或初始化脚本；
  Launcher JVM 与 Daemon JVM 均由 `JAVA_HOME` 选择 Zulu 17。
- 清理 `app/build` 后执行下列命令，57 个任务全部执行，结果为 `BUILD SUCCESSFUL`：

  ```powershell
  .\scripts\test\scope.ps1 boundary,bilibili,video -Lint -Apk -GradleArguments @('--no-daemon')
  ```

- AAR 检查、Room/KSP、Java/Kotlin 编译与 DEX 打包通过；抽查两种语言的产物均为 JVM 17 字节码。
- 定向单测 8 类、74 项通过；Lint 为 0 errors、22 warnings（18 项版本提示、4 项代码提示）。
- Debug APK：`app/build/outputs/apk/debug/app-debug.apk`，版本 `0.1.0-alpha.6`。
- 本机 SDK 仍有 XML 版本与 Platform 目录映射告警；本轮验证范围为构建和 JVM 测试，设备行为待验收。

## 产物归档

先构建并验证，再归档。版本读取自 Gradle `output-metadata.json`；已有产物保留。

```powershell
.\scripts\release\archive.ps1 -Variant Debug
.\scripts\release\archive.ps1 -Variant Release
```

未签名 Release 使用 `-release-unsigned.apk` 后缀。`-OutputRoot` 可指定其他归档根目录，
`-WhatIf` 预览目标路径。脚本只复制 APK；签名、提交、标签和发布按 [版本流程](../docs/delivery/version-workflow.md) 执行。
