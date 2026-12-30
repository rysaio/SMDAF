# 工程脚本与构建说明

## 环境与依赖

- JDK 17（`JAVA_HOME` 与 Android Studio Gradle JDK 统一指向 JDK 17）
- 播放模块单测另需 JDK 21，Gradle 自动选用它加载 libmpv 的 Java 绑定。
- Android SDK Platform 36 与 Build Tools 36.0.0（通过 `ANDROID_HOME` 或根目录 `local.properties` 中的 `sdk.dir` 指定，见 [SDK 配置模板](../local.properties.example)）
- Gradle Wrapper 8.14.8，外部依赖集中在 [版本目录](../gradle/libs.versions.toml)

## 两阶段构建与发版

### 1. 日常开发测试

日常验收以改动域单测为主，按需补充编译和 Lint。安装包构建与签名校验由发布流程完成，本地装机或排查打包问题时显式加 `-Apk`。

```powershell
.\scripts\test\scope.ps1 -Changed                  # 根据 git 改动自动识别域并跑局部单测
.\scripts\test\scope.ps1 -Changed -Compile -Lint    # 自动识别改动域并跑编译、单测与 Lint
.\scripts\test\scope.ps1 -Changed -Apk              # 可选：产出正式签名测试包
.\scripts\test\scope.ps1 -Changed -Apk -Clean       # 同前，但清空 build 并绕过增量与构建缓存（与 CI 干净构建对齐）
# .\scripts\test\scope.ps1 -List 查看脚本命令参数用法
```

- 默认仅作用于命中模块（`-Compile` / `-Lint` 不拉起 `:app` 全量构建）；完整 Gradle 日志静默落盘 `.tmp/test-logs/`，终端通过 `com.adarshr.test-logger` + `rg` + AGP Lint 报告（本机有 `sarif-tools` 时自动调 `sarif summary`）输出精简结果与 warn/error 摘要，需要实时全量日志加 `-Raw`。
- `-Apk` 执行 `:app:assembleRelease -PrequireReleaseSigning=true`（启用 R8 压缩混淆、资源压缩与正式签名），自动同步至 `artifacts/dev/smdaf-dev.apk` 并打印体积、SHA-256、版本号与构建模式（本地崩溃还原映射见 `app/build/outputs/mapping/release/mapping.txt`）；默认增量构建，`-Clean` 会清空各模块 `build` 目录并追加 `--no-build-cache --rerun-tasks`，用于排除旧中间产物与缓存导致的产物偏差；**严禁用 `assembleDebug` 替代 `artifacts/dev/smdaf-dev.apk`**。

### 2. 本地全量校验（可选）

```powershell
.\scripts\test\check.ps1          # 全模块单测和 Lint
.\scripts\test\check.ps1 -Apk     # 额外构建 Release APK 并校验签名
```

默认执行 `testDebugUnitTest`、`:core:model:test`、`:app:lintDebug`。`-Apk` 追加 `:app:assembleRelease -PrequireReleaseSigning=true`，使用本地 SDK 的 `apksigner verify` 校验签名。

### 3. 确认版本并发布（一站式自动改版本号 + GitHub Release，无本地构建）

`main` 推送涉及补帧准备脚本、工作流或依赖版本表时，`vfi-cache.yml` 分别检查上游依赖和 QNN 模型，只补齐缺失的缓存。单独更新应用版本号时跳过预热。发布按标签独立检查并复用主分支缓存；同时推送时两者可并行运行。

项目版本（SemVer，如 `0.1.0-alpha.8`、`0.1.0`）统一声明在根目录 [gradle.properties](../gradle.properties) 的 `version=`（内部 `versionCode` 由 [app/build.gradle.kts](../app/build.gradle.kts) 自动推导）。仓库不维护 `CHANGELOG.md`，发版不在本地构建 APK 或保存 release 副本：

```powershell
# 首次克隆启用推送钩子：推送 v* 标签前校验版本与分支归属
git config --local core.hooksPath .githooks

# 1. 确保业务代码已提交（工作区干净），直接传入新版本号运行 release.ps1：
#    脚本会自动更新 gradle.properties、提交 "🔖 Release Version <version>"、创建附注 tag，并推送 main 与 tag
.\scripts\release\release.ps1 x.x.x
```

- **自动远端流转路径**：
  - **对应代码提交已通过 `ci.yml`**（例如此前已在 Actions 页面或通过 `gh workflow run ci.yml` 手动触发并通过）：`release.ps1` 自动生成纯 `gradle.properties` 版本提交并与附注 Tag 一并推送；`release.yml` 回溯确认最新非纯版本变更提交已通过 `main` 分支 `ci.yml`后，跳过测试，并构建签名 APK 发布 Release.
  - **对应代码提交尚未通过 `ci.yml`**（包含未推送代码提交，或已推送但未手动触发 CI）：`release.ps1` 自动修改版本号并生成版本提交，再与未推送代码及附注 Tag 一并推送；`release.yml` 检测到未有通过记录后，会在工作流内部完成 `ci.yml` 测试，通过后再构建 APK 并发布 Release.

- 可手动 `git push origin main` 后执行 `git tag -a v<version> -m "🔖 Release Version <version>" && git push origin refs/tags/v<version>`；推送标签时 `.githooks/pre-push` 会调用 `verify-release-tag.ps1`，当标签格式或 Android `versionCode` 范围非法、非附注标签、与 `gradle.properties` 不一致、提交未包含在真实远端 `main`（通过 `git ls-remote` 判断，不依赖本地缓存分支）、或版本号低于/等于线上已有版本时直接拒绝，远端不会产生脏标签。GitHub 网页创建的标签不经过本地钩子，由 `release.yml` 兜底。
- 远端 `release.yml` 调用共享 `verify-release-tag.ps1` 完成标签、分支、单调性及 CI 路由判断后，调用 `generate-release-notes.ps1` 生成中文 Release Notes（仅以远端存在的 `v*` 语义化标签作为对比基线），发布 `smdaf-v<version>.apk` 至 GitHub Release。
- 需要更换同版本号对应的提交（或撤销已发布的同版本 Release 重发）：先删除远端 Release（若已生成）与远端/本地 Tag，再重新运行 `release.ps1`：

  ```powershell
  # 若 GitHub Release 已存在则先删除（不存在可跳过）
  gh release delete v<version> --yes
  git push origin :refs/tags/v<version>
  git tag -d v<version>
  # 提交需要包含的修改后，重新执行发布脚本（若 gradle.properties 已是 <version> 不会重复生成版本提交）
  .\scripts\release\release.ps1 <version>
  ```

- 工作流已创建但失败：在 Actions 页面 Re-run（`gh run rerun <run-id>`），无需改动标签。
- 标签指向提交无误、仅需对同一标签重新触发发布：`gh workflow run release.yml -f tag=v<version>`（使用 `main` 上的工作流，检出该标签执行），不要删除重推标签。

## 脚本与产物目录

| 路径 | 职责 |
| --- | --- |
| `scripts/test/scope.ps1` | `-Changed` 自动识别改动域跑局部编译/单测/Lint 与本地正式签名测试包构建 |
| `scripts/debug/debug-playback.ps1` | 播放与队列动态调试脚本：本地 Robolectric Media3 回归测试、真机 Debug 包 `SMDAF_PLAYBACK` 日志流、实时状态转储与尾段跳转复现 |
| `scripts/test/check.ps1` | 全模块单测和 Lint，`-Apk` 可选构建与签名校验 |
| `scripts/test/gradle-summary.ps1` | Gradle 日志落盘（`.tmp/test-logs/`）并借助 `test-logger` / `rg` / `sarif-tools` 提取 warn 与报错摘要 |
| `scripts/release/release-common.ps1` | 发布共享基础库：SemVer 解析/单调性比较、`gradle.properties` 读写、纯版本提交判定、`ls-remote`/GitHub API 状态查询与 Release Notes 格式化 |
| `scripts/release/verify-release-tag.ps1` | 共享发布校验脚本（`.githooks/pre-push`、`release.ps1` 与 `release.yml` 共用）：校验标签格式、`versionCode` 范围、附注标签、`gradle.properties` 一致性、真实远端 `main` 归属、版本单调性及 CI 路由判定 |
| `scripts/release/generate-release-notes.ps1` | 共享 Release Notes 生成脚本（`release.ps1` 预览与 `release.yml` 发布共用）：过滤未推送本地标签后确定远端上一版本基线，生成更新内容与 `compare` 链接 |
| `.githooks/pre-push` | 本地推送 `v*` 标签前调用 `verify-release-tag.ps1`；需 `git config --local core.hooksPath .githooks` 启用 |
| `scripts/release/release.ps1` | 自动更新并提交 `gradle.properties` 版本号、预览 Release Notes、创建附注 Tag 并推送 `main` 与 Tag（无本地构建，也不在本地校验或阻塞等待 CI） |
