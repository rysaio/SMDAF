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

### 1. 小阶段开发测试（非发版）

不修改版本号、不打 Tag，执行目标域单测并构建正式签名、压缩混淆后的测试包（详细规范见 [本地开发测试包构建说明](../docs/delivery/dev-build.md)）：

```powershell
.\scripts\test\scope.ps1 -List
.\scripts\test\scope.ps1 video,settings -Apk
```

- `-Apk` 执行 `:app:assembleRelease -PrequireReleaseSigning=true`（启用 R8 压缩混淆、资源压缩与正式签名），构建完成后自动同步至 `artifacts/dev/smdaf-dev.apk` 并打印体积与 SHA-256，供真机直接覆盖安装；**严禁用 `assembleDebug` 替代 `artifacts/dev/smdaf-dev.apk`**。

### 2. 全量门禁校验

发版前运行全模块单测、Lint、Release 构建、签名校验及 Agent Bridge 测试：

```powershell
.\scripts\test\check.ps1
```

### 3. 确认版本并发布（GitHub Release）

完整规范见 [版本与发布流程](../docs/delivery/version-workflow.md)：

```powershell
# 1. 更新根目录 gradle.properties 中的 version=<version> 并提交
git add gradle.properties
git commit -m "🔖 Release Version <version>"

# 2. 本地验证并归档至 artifacts/releases/v<version>/（可选）
.\scripts\release\release.ps1

# 3. 打本地附注 Tag 并推送触发 GitHub Actions 自动发布
.\scripts\release\release.ps1 -SkipChecks -Force -CreateTag
git push origin main --follow-tags
```

推送 `v*` 标签后，[.github/workflows/release.yml](../.github/workflows/release.yml) 会自动验证、构建并创建 GitHub Release（`-alpha` / `-beta` / `-rc` 自动标记为 Pre-release）。

## 脚本与产物目录

| 路径 | 职责 |
| --- | --- |
| `scripts/test/scope.ps1` | 单域单测与日常正式签名测试包构建 |
| `scripts/test/check.ps1` | 全模块单测、Lint、Release 构建与签名校验、Agent Bridge 测试 |
| `scripts/release/release.ps1` | 校验 `gradle.properties` 版本、本地归档与预览 Release Notes、创建本地附注 Tag（不直接发版） |
| `artifacts/dev/smdaf-dev.apk` | 日常小阶段测试包（覆盖更新，Git 忽略） |
| `artifacts/releases/v<version>/` | 正式版本归档（APK、`SHA256SUMS.txt`、`release-notes.md`、`mapping.txt`，Git 忽略） |
