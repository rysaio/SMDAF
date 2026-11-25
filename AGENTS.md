# AGENTS.md

## 代码

- 修改代码前先查阅 [CODEBASE_MAP.md](CODEBASE_MAP.md) 锁定目标 `Scope` 入口；只读、只改该 `Scope` 的源码与归口测试，不读取、不修改、不删除无关模块的历史代码。
- 保持实现简单、职责集中；每个 `feature/*` 通过 `*Entry.kt` 暴露统一入口。单一代码文件行数有限。
- 前端 UI、图标、毛玻璃、骨架屏与动效开发优先复用 `ui/designsystem/`（`SmdafTokens`、`SmdafMotion`、`SmdafGlass`、`SmdafSurfaces`、`SmdafIcons`、`SmdafLottie`）及既定成熟 SDK（Material 3 / Compose Animation / Haze / Compose Shimmer / Lucide Icons / Lottie Compose / Coil），禁止在业务模块手写重造模糊、阴影边框、骨架屏或零散动画曲线。
- 接口紧凑精简，不要写超大函数，结构承载面清晰分散。
- 错误处理，优先将报错、处置部分外置，业务部分减少防御考虑。架构避免过分预测未来，习惯设置通用疏通道路。
- 流程阶段清晰，少混合编辑和运行步骤，明确自己在做什么。

## 测试与空间

- 业务行为和风险边界优先测试；新用例直接追加到所属 `Scope` 的归口测试文件中，不新建零散测试文件。
- 分层验证（不每次跑全量）：
  1. 单域开发/优化：`.\scripts\test\scope.ps1 <scope>`（按需附加 `-Compile` / `-Apk`）。
  2. 跨模块修改或任务收尾：`.\scripts\test\scope.ps1 <s1,s2> -Lint -Apk`（跨边界改动加 `boundary`）。
  3. 仅发版或全量回归：`.\scripts\test\check.ps1 -Offline`。
- 目录空间约定：临时文件放 `.tmp/`，构建产物在 `app/build/`，发版归档在 `artifacts/`，设备验收在 `docs/delivery/stages/`；禁止向仓库根目录或源码树堆放临时文件。

## 文字

- 使用中文 Markdown，先给结论，再给必要依据。
- 审查、概览、计划和说明区分开。
- 直接描述事实。删去防御性铺垫、重复解释和无关过程。

## Git 提交

- 完成改动并通过所属 `Scope` 验证（单测及收尾要求的 `-Lint -Apk`）后，自动执行 `git add`、`git commit` 与 `git push`；仅当用户明确要求暂不提交或验证未通过时跳过。
- 提交前检查 `git status`：禁止提交 `.tmp/`、构建产物与密钥/敏感配置；若工作区存在与当前任务无关的未提交改动，仅精确暂存本次任务涉及文件，除非用户要求全部一起提交。
- 提交信息采用 Conventional Commits：`<type>(<scope>): <summary>`（`type` 取 `feat` / `fix` / `perf` / `refactor` / `test` / `docs` / `chore`，`scope` 对齐 `CODEBASE_MAP.md` 域名称），简明直述变更事实。
- 禁止 `git push --force`、禁止 `--no-verify` 跳过钩子、禁止改写已推送历史；若推送因网络或 SSH 鉴权失败，保留本地提交并直接汇报原因。
