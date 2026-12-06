# 版本与发布流程

项目将日常开发验证与正式版本发布分为两个阶段：

1. **小阶段验证（本地临时测试构建）**：执行目标域单测并按需构建正式签名测试包（`artifacts/dev/smdaf-dev.apk`），不修改版本号、不建 Tag、不发 GitHub Release；本地构建仅用于非发布的临时测试。
2. **正式发布（CI 先行 + 云端自动构建）**：按 [SemVer 2.0.0](https://semver.org/lang/zh-CN/) 更新项目版本号并提交单一版本变更 commit，**先推送 `main` 等待 [.github/workflows/ci.yml](../../.github/workflows/ci.yml) 变绿**，再创建并推送 `v*` 附注标签触发 [.github/workflows/release.yml](../../.github/workflows/release.yml) 自动构建正式签名 APK、校验单 APK 与签名并发布 GitHub Release（不再本地构建发版包、不再在 `artifacts/` 下留存 release 副本、不再单独维护 `CHANGELOG.md`）。

## 项目版本系统（单一事实源）

参照规范 Kotlin / Gradle 项目惯例（类比 Python 的 `pyproject.toml`）：

- **项目自身版本**统一声明在根目录 [gradle.properties](../../gradle.properties) 的 `version=<semver>`（Gradle 原生 `project.version` 属性，自动作用于全部子模块）。
- **外部依赖与插件版本**集中维护在 [gradle/libs.versions.toml](../../gradle/libs.versions.toml)（Version Catalog），与项目自身版本职责分离。
- 版本号遵循 SemVer：`0.1.0-alpha.N`（内测）、`0.1.0-beta.N`（公测）、`0.1.0-rc.N`（候选）、`0.1.0`（正式版）。
- Android 打包所需的内部整数版本由 [app/build.gradle.kts](../../app/build.gradle.kts) 根据 SemVer 自动单调推导，日常开发、发版流程与 Release Notes 均无需人工维护或额外记录。
- Git Tag 统一带 `v` 前缀（如 `v0.1.0-alpha.8`），使用附注标签（`git tag -a`），创建后不改写指向；包含 `-alpha` / `-beta` / `-rc` 的标签在 GitHub Release 中自动标记为 **Pre-release**。

## 版本提交约定

每次发版提交仅变更根目录 `gradle.properties` 的 `version=` 一行，提交信息固定格式：

```text
🔖 Release Version <version>
```

示例（`gradle.properties` diff）：

```diff
-version=0.1.0-alpha.7
+version=0.1.0-alpha.8
```

## GitHub Release 正文写法（`release-notes.md`）

仓库不再维护 `CHANGELOG.md`，版本变更说明直接体现在 GitHub Release 正文（参照 `tombulled/innertube` 的简洁风格并统一使用中文）：

- **Release 标题**：`v<version>`（与 Tag 一致）
- **正文模板**：

```markdown
## 更新内容

* ✨ [video] 支持长按画面临时 2 倍速播放
* 🐛 [author] 修复合集与系列正序/倒序展示不一致的问题
* 📝 更新版本与发布流程

## 校验信息

- **安装包**：`smdaf-v0.1.0-alpha.8.apk`（约 3.75 MB，Android 8.0+）

**完整变更日志**：https://github.com/rysaio/SMDAF/compare/v0.1.0-alpha.7...v0.1.0-alpha.8
```

正文生成优先级（[.github/workflows/release.yml](../../.github/workflows/release.yml) 与 [scripts/release/release.ps1](../../scripts/release/release.ps1) 保持一致）：

1. **附注标签正文 / `-NotesFile`（可选自定义）**：若附注标签包含多行说明正文（或本地传入 `-NotesFile`），优先直接使用该中文条目作为 `## 更新内容`。
2. **基于提交历史自动生成（默认）**：自动提取上一标签到当前标签之间的非合并提交（自动跳过 `🔖 Release Version ...` 纯发版提交），按 Conventional Commits / Gitmoji 映射为带图标的中文列表，并在文末自动附加 `**完整变更日志**` 对比链接。
3. 配合 [.github/release.yml](../../.github/release.yml)，在 GitHub 网页端使用 PR 与「Generate release notes」时同样输出中文分组。

> 建议日常提交使用简洁的中文 Conventional Commits（如 `feat(video): ...`、`fix(home): ...`、`perf(player): ...`、`docs: ...`）或直接带 Gitmoji 前缀，发版时即可零维护自动生成清晰的中文 Release Notes。

## 签名与产物约定

- 本机与 CI 均通过 `:app:assembleRelease -PrequireReleaseSigning=true` 产出正式签名 Release APK，未配置正式签名时直接失败；两者必须使用同一份正式签名密钥以保证互相覆盖安装。
- 仓库不保留密钥生成脚本。本机密钥保存在项目内受 `.gitignore` 忽略的 `.signing/smdaf-release.jks`（路径与口令写在 Git 忽略的 `keystore.properties` 中，使用相对路径 `storeFile=.signing/smdaf-release.jks`），同时需做好离线加密备份。
- GitHub Actions 采用 CI 与 Release 严格隔离：
  - 普通 Push / PR / Fork PR 运行 [.github/workflows/ci.yml](../../.github/workflows/ci.yml)（只读权限、使用默认 Debug 签名、不接触任何 Release Secrets），执行全模块单测、Lint、Debug 构建与 Agent Bridge 测试；其中 `push` 到 `main` 时若本次推送**仅变更根目录 `gradle.properties`**，则通过 `paths-ignore` 跳过触发，避免发版版本号提交重复跑 CI。
  - 正式 Release 仅由维护者推送 `v*` Tag 触发 [.github/workflows/release.yml](../../.github/workflows/release.yml)：无密钥 `verify` 阶段不再重复执行单测与 Lint，仅校验 Tag 与 `gradle.properties` 一致，并检查目标提交（若目标提交仅为 `gradle.properties` 的 `version=` 变更，则回溯检查最近的非纯版本变更提交）已在 `main` 分支通过 `ci.yml`；未通过则直接失败拦截，通过后再进入受保护的 `release` Environment 注入签名密钥，构建并校验单 APK 元数据与正式签名，最终发布 GitHub Release。
  - PKCS12 密钥库中密钥库口令与别名密钥口令保持一致，因此在 `release` Environment Secrets 中 `SMDAF_KEYSTORE_PASSWORD` 与 `SMDAF_KEY_PASSWORD` 可填写相同值（未设置 `SMDAF_KEY_PASSWORD` 时自动复用 `SMDAF_KEYSTORE_PASSWORD`）。
- 产物存放边界：
  - **本机 `artifacts/`（Git 忽略）**：仅保留 `artifacts/dev/smdaf-dev.apk` 用于不发布的日常临时测试构建，**不再在 `artifacts/` 下保存正式 release 副本**。
  - **正式发版产物（仅由 GitHub Actions 生成与托管）**：
    - `smdaf-v<version>.apk`、`SHA256SUMS.txt` 与 `release-notes.md`（GitHub Release 附件与正文）
    - `mapping.txt`（混淆映射，由 GitHub Actions Workflow Artifact 私有留存 90 天用于崩溃排查，不公开上传）

## 正式发布步骤

发版无需本地构建或本地归档，统一走「先推 `main` 等 CI 变绿 → 再打 Tag 推送」流程，避免 CI 未通过就产生远端脏 Tag：

1. **更新项目版本号并提交**：
   修改根目录 [gradle.properties](../../gradle.properties) 首行的 `version=<新版本>`（例如 `version=0.2.0-alpha.2`）并提交：
   ```powershell
   git add gradle.properties
   git commit -m "🔖 Release Version <version>"
   ```
2. **使用脚本一键完成「推 `main` → 等 CI 变绿 → 打 Tag 并推送」（推荐，无本地构建）**：
   ```powershell
   # 可选：先离线预览 Release Notes 并校验版本号与 Git 状态（不推送、不打 Tag）
   .\scripts\release\release.ps1 -DryRun

   # 正式执行：推送 main -> 等待 ci.yml 变绿 -> 创建附注 Tag -> 推送 Tag 触发 release.yml
   .\scripts\release\release.ps1

   # 如需附带手写精炼中文摘要（写入附注 Tag 正文，不落盘到 artifacts/）
   .\scripts\release\release.ps1 -NotesFile path/to/notes.md
   ```
   - 脚本依赖已登录的 GitHub CLI（`gh auth login`）监控 `.github/workflows/ci.yml`；若 CI 失败会立即中止，不会创建或推送 Tag。
   - 若只想先在本地建好附注 Tag 而不立即推送，可传入 `-NoPushTag`。
3. **或手动执行（不依赖 `gh`）**：
   - 若此前代码提交已推送到 `main` 且 `ci.yml` 已通过，本地仅新增了 `gradle.properties` 版本号提交，可直接打附注 Tag 并用 `--follow-tags` 一次推送（不会触发 `ci.yml`，直接触发 `release.yml` 并校验上一非纯版本变更提交的 CI 记录）：
     ```powershell
     git tag -a v<version> -m "🔖 Release Version <version>"
     git push origin main --follow-tags
     ```
   - 若本次待推送提交中还包含其他代码改动，请先推 `main` 等 `ci.yml` 变绿后再推送 Tag：
     ```powershell
     # 第一步：推送 main，等待 GitHub Actions 中的 CI（ci.yml）变绿
     git push origin main

     # 第二步：确认 CI 变绿后，创建附注 Tag 并仅推送该 Tag 触发 release.yml
     git tag -a v<version> -m "🔖 Release Version <version>"
     git push origin refs/tags/v<version>
     ```
   > 如需在 Release 中展示手写精炼中文摘要，可在打标签时附带第二段 `-m` 正文：
   > ```powershell
   > git tag -a v<version> -m "🔖 Release Version <version>" -m "* ✨ 你的中文摘要条目"
   > ```
