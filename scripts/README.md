# 工程脚本与构建说明

## 环境与依赖

- JDK 17（`JAVA_HOME` 与 Android Studio Gradle JDK 统一指向 JDK 17）
- Android SDK Platform 36 与 Build Tools 36.0.0（通过 `ANDROID_HOME` 或仓库根 `local.properties` 中的 `sdk.dir` 指定，见 [SDK 配置模板](../local.properties.example)）
- Gradle Wrapper 8.14.8，依赖版本集中在 [版本目录](../gradle/libs.versions.toml)

## 正式签名配置

Release 构建强制使用正式签名，且本机与 GitHub Actions 必须共用同一份正式密钥，确保日常开发包与官方 GitHub Release 可直接互相覆盖安装。仓库不发布密钥生成脚本；密钥目录（`.signing/`、`*.jks`）与 `keystore.properties` 均由 `.gitignore` 忽略，严禁提交到仓库。

- **本机配置**：将正式签名密钥保存在项目内被忽略的 `.signing/smdaf-release.jks`，复制 [keystore.properties.example](../keystore.properties.example) 为 `keystore.properties` 并填写相对路径 `storeFile=.signing/smdaf-release.jks` 与口令。
- **CI / GitHub Actions**：在受保护的 `release` Environment Secrets 中配置 `SMDAF_KEYSTORE_BASE64`、`SMDAF_KEYSTORE_PASSWORD`、`SMDAF_KEY_ALIAS`、`SMDAF_KEY_PASSWORD`（PKCS12 密钥库中 `SMDAF_KEYSTORE_PASSWORD` 与 `SMDAF_KEY_PASSWORD` 相同，后者可省略）；普通 Push/PR 的 Debug CI（`.github/workflows/ci.yml`）不访问任何 Release Secrets。

> 请对 `.signing/smdaf-release.jks` 与 `keystore.properties` 做好离线加密备份；更换密钥将导致已安装版本无法覆盖安装。

## 两阶段构建与发版

### 1. 小阶段开发测试（本地临时构建，非发版）

不修改版本号、不打 Tag，仅在需要本机真机临时测试时执行目标域单测并构建正式签名、压缩混淆后的测试包（详细规范见 [本地开发测试包构建说明](../docs/delivery/dev-build.md)）：

```powershell
.\scripts\test\scope.ps1 -List
.\scripts\test\scope.ps1 -Changed               # 根据 git 改动自动识别域并跑局部单测
.\scripts\test\scope.ps1 video,settings -Apk    # 跑目标域单测并产出临时测试包
```

- 默认仅执行命中模块的局部单测/编译/Lint（`-Compile` / `-Lint` 仅作用于所选模块，不再拉起 `:app` 全量构建）；完整 Gradle 日志静默落盘至 `.tmp/test-logs/`，终端仅通过 `com.adarshr.test-logger` + `rg` + AGP 原生 Lint 报告（若本机已装 Microsoft `sarif-tools` 则自动调 `sarif summary`）输出精简的测试结果与 warn/error 摘要；如需查看实时全量日志可追加 `-Raw`。
- `-Apk` 执行 `:app:assembleRelease -PrequireReleaseSigning=true`（启用 R8 压缩混淆、资源压缩与正式签名），构建完成后自动同步至 `artifacts/dev/smdaf-dev.apk` 并打印体积与 SHA-256，供真机直接覆盖安装；**严禁用 `assembleDebug` 替代 `artifacts/dev/smdaf-dev.apk`**。

### 2. 本地全量门禁校验（可选，仅限本地排查/大改验证）

日常发版验证已交由 GitHub Actions 完成；如大改后希望先在本机一次性跑完所有模块单测、Lint、Release 构建、签名校验及 Agent Bridge 测试，可执行：

```powershell
.\scripts\test\check.ps1
```

### 3. 确认版本并发布（CI 先行 + GitHub Release，无本地构建）

完整规范见 [版本与发布流程](../docs/delivery/version-workflow.md)。发版不在本地构建 APK或保存 release 副本：

```powershell
# 1. 更新根目录 gradle.properties 中的 version=<version> 并提交
git add gradle.properties
git commit -m "🔖 Release Version <version>"

# 2. 可选：预览 Release Notes 与版本/Git 状态（不推送、不打 Tag）
.\scripts\release\release.ps1 -DryRun

# 3. 推送 main -> 等待 ci.yml 变绿 -> 创建附注 Tag 并推送触发 release.yml
.\scripts\release\release.ps1
```

推送 `v*` 标签后，[.github/workflows/release.yml](../.github/workflows/release.yml) 不再重复执行单测与 Lint，仅校验 Tag 与 `gradle.properties` 一致，以及目标提交（若仅变更 `gradle.properties` 版本号则回溯至最近非纯版本变更提交）已通过 `main` 分支的 `ci.yml`；校验通过后构建正式签名 APK、校验单 APK 元数据与签名，并自动发布 GitHub Release（`-alpha` / `-beta` / `-rc` 自动标记为 Pre-release）。仅变更 `gradle.properties` 的 `push` 不会触发 `ci.yml`。

## 脚本与产物目录

| 路径 | 职责 |
| --- | --- |
| `scripts/test/scope.ps1` | 单域/按改动自动识别（`-Changed`）非全量验证与日常不发布的本地正式签名测试包构建 |
| `scripts/test/check.ps1` | 本地可选全模块单测、Lint、Release 构建与签名校验、Agent Bridge 测试 |
| `scripts/test/gradle-summary.ps1` | Gradle 日志落盘（`.tmp/test-logs/`）并借助 `test-logger` / `rg` / `sarif-tools` 提取 warn 与报错摘要 |
| `scripts/release/release.ps1` | 校验 `gradle.properties` 版本、预览 Release Notes、推送 `main` 并等待 `ci.yml` 变绿后创建推送附注 Tag（不执行本地构建，不写本地 `artifacts/`） |
| `artifacts/dev/smdaf-dev.apk` | 日常小阶段临时测试包（覆盖更新，Git 忽略；`artifacts/` 下不再存放正式发版副本） |
