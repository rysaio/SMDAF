# 工程脚本与构建说明

## 环境与依赖

- JDK 17（`JAVA_HOME` 与 Android Studio Gradle JDK 统一指向 JDK 17）
- Android SDK Platform 36 与 Build Tools 36.0.0（通过 `ANDROID_HOME` 或根目录 `local.properties` 中的 `sdk.dir` 指定，见 [SDK 配置模板](../local.properties.example)）
- Gradle Wrapper 8.14.8，外部依赖集中在 [版本目录](../gradle/libs.versions.toml)

## 两阶段构建与发版

### 1. 小阶段开发测试（本地临时构建，非发版）

不修改版本号、不打 Tag，日常开发测试只需用 `-Changed` 自动识别 git 改动范围并跑编译、单测、Lint 或构建正式签名测试包，无需手动挑选模块：

```powershell
.\scripts\test\scope.ps1 -Changed                  # 根据 git 改动自动识别域并跑局部单测
.\scripts\test\scope.ps1 -Changed -Compile -Lint    # 自动识别改动域并跑编译、单测与 Lint
.\scripts\test\scope.ps1 -Changed -Apk              # 自动识别改动域并产出测试Apk
# .\scripts\test\scope.ps1 -List 查看脚本命令参数用法
```

- 默认仅作用于命中模块（`-Compile` / `-Lint` 不拉起 `:app` 全量构建）；完整 Gradle 日志静默落盘 `.tmp/test-logs/`，终端通过 `com.adarshr.test-logger` + `rg` + AGP Lint 报告（本机有 `sarif-tools` 时自动调 `sarif summary`）输出精简结果与 warn/error 摘要，需要实时全量日志加 `-Raw`。
- `-Apk` 执行 `:app:assembleRelease -PrequireReleaseSigning=true`（启用 R8 压缩混淆、资源压缩与正式签名），自动同步至 `artifacts/dev/smdaf-dev.apk` 并打印体积与 SHA-256（本地崩溃还原映射见 `app/build/outputs/mapping/release/mapping.txt`）；**严禁用 `assembleDebug` 替代 `artifacts/dev/smdaf-dev.apk`**。

### 2. 本地全量门禁校验（可选，仅限本地排查/大改验证，较少用）

```powershell
.\scripts\test\check.ps1
```

依次执行全模块 `testDebugUnitTest`、`:agent:test`、`:core:model:test`、`:app:lintDebug`、`:app:assembleRelease -PrequireReleaseSigning=true`、`apksigner verify` 正式签名校验及 Agent Bridge 测试。

### 3. 确认版本并发布（CI 先行 + GitHub Release，无本地构建）

项目版本（SemVer，如 `0.1.0-alpha.8`、`0.1.0`）统一声明在根目录 [gradle.properties](../gradle.properties) 的 `version=`（内部 `versionCode` 由 [app/build.gradle.kts](../app/build.gradle.kts) 自动推导）。仓库不维护 `CHANGELOG.md`，发版不在本地构建 APK 或保存 release 副本：

```powershell
# 1. 仅更新根目录 gradle.properties 中的 version=<version> 并提交
git add gradle.properties
git commit -m "🔖 Release Version <version>"
#/或 1. 将代码修改和更新版本号合并commit
git add .
git commit -m "..."
# 2. 推送 main -> 等待 ci.yml 变绿 -> 创建并推送附注tag完成release
.\scripts\release\release.ps1
```

- 可手动 `git push origin main` 待 `ci.yml` 通过后执行 `git tag -a v<version> -m "🔖 Release Version <version>" && git push origin refs/tags/v<version>`。
- 仅变更 `gradle.properties` 的 `push` 不触发 `ci.yml`。推送 `v*` 附注 Tag 后，自动校验 Tag 与 `gradle.properties` 一致及目标提交（纯版本提交自动回溯至最近代码提交）已通过 `main` 分支 CI ；随后基于提交历史生成中文 Release Notes，发布 `smdaf-v<version>.apk` 与 `SHA256SUMS.txt` 至 GitHub Release。

## 脚本与产物目录

| 路径 | 职责 |
| --- | --- |
| `scripts/test/scope.ps1` | `-Changed` 自动识别改动域跑局部编译/单测/Lint 与本地正式签名测试包构建 |
| `scripts/test/check.ps1` | 本地可选全模块单测、Lint、Release 构建与签名校验、Agent Bridge 测试 |
| `scripts/test/gradle-summary.ps1` | Gradle 日志落盘（`.tmp/test-logs/`）并借助 `test-logger` / `rg` / `sarif-tools` 提取 warn 与报错摘要 |
| `scripts/release/release.ps1` | 校验 `gradle.properties` 版本、预览 Release Notes、推送 `main` 并等待 `ci.yml` 变绿后推送附注 Tag（无本地构建） |
| `artifacts/dev/smdaf-dev.apk` | 日常小阶段临时测试包（覆盖更新，Git 忽略；不存正式发版副本） |
