# 版本与发布流程

项目将日常开发验证与正式版本发布分为两个阶段：

1. **小阶段验证**：执行目标域单测并构建正式签名测试包（`artifacts/dev/smdaf-dev.apk`），不修改版本号、不建 Tag、不发 GitHub Release。
2. **正式发布**：攒批验证通过后，按 [SemVer 2.0.0](https://semver.org/lang/zh-CN/) 更新项目版本号并提交单一版本变更 commit，推送 `v*` 标签触发 GitHub Actions 自动构建、签名校验并发布 GitHub Release（不再单独维护 `CHANGELOG.md`）。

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
  - 普通 Push / PR / Fork PR 仅运行 [.github/workflows/ci.yml](../../.github/workflows/ci.yml)（只读权限、使用默认 Debug 签名、不接触任何 Release Secrets）。
  - 正式 Release 仅由维护者推送 `v*` Tag 触发 [.github/workflows/release.yml](../../.github/workflows/release.yml)（先在无密钥 `verify` 阶段执行全量校验，再在受保护的 `release` Environment 中注入签名密钥并发布）。
  - PKCS12 密钥库中密钥库口令与别名密钥口令保持一致，因此在 `release` Environment Secrets 中 `SMDAF_KEYSTORE_PASSWORD` 与 `SMDAF_KEY_PASSWORD` 可填写相同值（未设置 `SMDAF_KEY_PASSWORD` 时自动复用 `SMDAF_KEYSTORE_PASSWORD`）。
- 本地产物目录（已加入 `.gitignore`）：
  - `artifacts/dev/smdaf-dev.apk`：日常小阶段测试包（每次构建覆盖更新）。
  - `artifacts/releases/v<version>/`：正式版本本地归档，包含：
    - `smdaf-v<version>.apk`（GitHub Release 附件）
    - `SHA256SUMS.txt`（GitHub Release 附件）
    - `release-notes.md`（GitHub Release 正文）
    - `mapping.txt`（混淆映射，仅本地/CI 私有留存用于崩溃排查，不公开上传）

## 正式发布步骤

1. **更新项目版本号**：
   修改根目录 [gradle.properties](../../gradle.properties) 首行的 `version=<新版本>`（例如 `version=0.1.0-alpha.8`）。
2. **提交版本变更并创建附注 Tag**：
   ```powershell
   git add gradle.properties
   git commit -m "🔖 Release Version <version>"
   git tag -a v<version> -m "🔖 Release Version <version>"
   ```
   > 如需在 Release 中展示手写精炼中文摘要，可在打标签时附带第二段 `-m` 正文：
   > ```powershell
   > git tag -a v<version> -m "🔖 Release Version <version>" -m "* ✨ 你的中文摘要条目"
   > ```
3. **推送并触发自动发布（推荐）**：
   推送提交与标签后，[.github/workflows/release.yml](../../.github/workflows/release.yml) 会自动校验版本号、校验签名密钥、运行单测与 Lint、构建并验证 Release APK，最终发布 GitHub Release：
   ```powershell
   git push origin main --follow-tags
   ```
4. **本地全量验证 / 预发归档 / 辅助打 Tag（可选）**：
   ```powershell
   # 本地执行全量验证并在 artifacts/releases/v<version>/ 归档与预览 release-notes.md
   .\scripts\release\release.ps1

   # 本地验证并创建附注 Tag（仍由推送 Tag 触发 GitHub Actions 正式发布，不再支持本地直发）
   .\scripts\release\release.ps1 -SkipChecks -Force -CreateTag
   git push origin main --follow-tags
   ```
