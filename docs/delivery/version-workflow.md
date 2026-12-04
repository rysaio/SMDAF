# 版本与发布流程

项目将日常开发验证与正式版本发布分为两个阶段：

1. **小阶段验证**：执行目标域单测并构建正式签名测试包（`artifacts/dev/smdaf-dev.apk`），不修改版本号、不建 Tag、不发 GitHub Release；面向用户的改动记入 [CHANGELOG.md](../../CHANGELOG.md) 顶部的 `## [Unreleased]`。
2. **正式发布**：攒批验证通过后，按 [Keep a Changelog 1.1.0](https://keepachangelog.com/zh-CN/1.1.0/) 与 [SemVer 2.0.0](https://semver.org/lang/zh-CN/) 确认版本号，归档签名安装包、校验和与 Release Notes，并发布 GitHub Release。

## 版本号与 Tag 约定

- `versionCode` 每次发版严格递增。
- `versionName` 遵循 SemVer：`0.1.0-alpha.N`（内测）、`0.1.0-rc.N`（候选）、`0.1.0`（正式版）。
- Git Tag 统一带 `v` 前缀（如 `v0.1.0-alpha.7`），使用附注标签（`git tag -a`），创建后不改写指向；包含 `-alpha` / `-beta` / `-rc` 的标签在 GitHub Release 中自动标记为 **Pre-release**。

## CHANGELOG 写法规范

[CHANGELOG.md](../../CHANGELOG.md) 仅记录面向用户的显著变更，不混入流程说明或内部构建细节：

- 格式遵循 Keep a Changelog 1.1.0，顶部始终保留 `## [Unreleased]`；
- 正式版本标题格式固定为 `## [<version>] - YYYY-MM-DD`（发版脚本与 GitHub Actions 严格按此格式提取 Release 正文）；
- 变更按标准类别分组：`### 新增`、`### 变更`、`### 弃用`、`### 移除`、`### 修复`、`### 安全`；
- 文末维护 GitHub `compare` 对比链接，方便直接审阅相邻版本 diff。

## 签名与产物约定

- 本机与 CI 均通过 `:app:assembleRelease -PrequireReleaseSigning=true` 产出正式签名 Release APK，未配置正式签名时直接失败。
- 密钥保存于仓库外（本机默认 `~/.smdaf/smdaf-release.jks`，路径与口令写在 Git 忽略的 `keystore.properties`；CI 通过 GitHub Secrets 注入），配置方法见 [脚本说明](../../scripts/README.md)。
- 本地产物目录（已加入 `.gitignore`）：
  - `artifacts/dev/smdaf-dev.apk`：日常小阶段测试包（每次构建覆盖更新）。
  - `artifacts/releases/v<version>/`：正式版本归档，包含：
    - `smdaf-v<version>.apk`（GitHub Release 附件）
    - `SHA256SUMS.txt`（GitHub Release 附件）
    - `release-notes.md`（GitHub Release 正文）
    - `mapping.txt`（混淆映射，仅本地/CI 私有留存用于崩溃排查，不公开上传）

## 正式发布步骤

1. **确认版本与 Changelog**：
   - 递增 `app/build.gradle.kts` 的 `versionCode` 与 `versionName`；
   - 将 `CHANGELOG.md` 的 `[Unreleased]` 归档为 `## [<version>] - YYYY-MM-DD`，重置空的 `[Unreleased]` 并更新文末对比链接。
2. **本地全量验证与归档**：
   ```powershell
   .\scripts\release\release.ps1
   ```
   脚本会依次校验版本号与 `CHANGELOG.md`、执行 `scripts/test/check.ps1`（全模块单测、Lint、Release 构建、签名校验与 Agent Bridge 测试），并在 `artifacts/releases/v<version>/` 生成归档文件。
3. **提交基线并创建 Tag**：
   ```powershell
   git status --short
   git add -A
   git commit -m "release: v<version>"
   .\scripts\release\release.ps1 -SkipChecks -Force -CreateTag
   ```
4. **发布 GitHub Release（二选一）**：
   - **GitHub Actions 自动发布（推荐）**：推送提交与标签即可触发 [.github/workflows/release.yml](../../.github/workflows/release.yml) 自动构建并创建 Release：
     ```powershell
     git push origin main --follow-tags
     ```
   - **本地发布（需已登录 `gh` CLI）**：
     ```powershell
     git push origin main --follow-tags
     .\scripts\release\release.ps1 -SkipChecks -Force -Publish
     ```

## GitHub Release 正文格式

由 `scripts/release/release.ps1` 与 `.github/workflows/release.yml` 自动生成：

1. `CHANGELOG.md` 中对应版本的用户变更分组（`### 新增` / `### 变更` / `### 修复` / `### 移除`）；
2. `## 校验信息`：安装包文件名、`versionCode`、体积、系统要求与 SHA-256 校验值；
3. `**Full Changelog**`：上一标签到当前标签的 GitHub 完整对比链接。
