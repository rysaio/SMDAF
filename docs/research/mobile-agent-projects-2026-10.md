# DeepSeek 刷 B 站与手机独立运行调研

调研日期：2026-10-28。版本以当天读取的项目 README、版本文件和源码为准。

## 结论

**可以在手机上独立使用 SMDAF。** 现有播放、搜索和评论 AI 已在 Android 应用内执行，AI 请求由手机直接发到配置的模型服务。自然语言操作还需加入应用内 Agent 循环。手机运行 Agent、云端完成模型推理，就能让电脑只承担开发调试。

本项目依据：[应用依赖组装](../../app/src/main/java/com/smdaf/app/di/AppContainer.kt)、[AI 请求实现](../../app/src/main/java/com/smdaf/app/data/ai/AiCommentSummarizer.kt)。现有 Debug APK 已构建，登录、播放与 AI 的实际体验继续以真机验收为准。

## 最近的“DeepSeek 刷 B 站”怎样实现

这波项目主要由 [DeepSeek Harness（DSH）](https://github.com/deepseek-ai/deepseek-harness) 配合社区插件完成。DSH 执行“请求模型 → 调用工具 → 回传结果”的循环，插件提供 B 站能力，见[官方架构](https://github.com/deepseek-ai/deepseek-harness/blob/master/docs/architecture.md)。

| 近期实现 | 源码中可确认的做法 |
| --- | --- |
| [c1overzz/dsh-bili-scroll](https://github.com/c1overzz/dsh-bili-scroll)，README 安装示例 v2.0.2 | 内置 Python [bilibili-mcp](https://github.com/adoresever/bilibili-mcp)，定时启动 headless DSH；读取字幕，演示类视频可取故事板画面，另提供本地 Whisper 转写 |
| [Alterssss/dsh-bili-whale](https://github.com/Alterssss/dsh-bili-whale)，0.4.6，10 月 25 日扫码增补 | Node 工具请求 B 站，宿主调度器唤醒专用会话；字幕与 ffmpeg 抽帧用于理解视频，日记和已看记录维持连续任务 |
| [jisongmuli 整合版](https://github.com/jisongmuli/dsh-bili-whale) | 增加原音轨、画面理解和持续记忆，接入 Gemini；作者主要验证 Windows 桌面宿主 |

**账号操作靠登录态与工具函数。** 扫码后保存 `SESSDATA` 等 Cookie，工具携带登录态请求 B 站；写入操作附带 `bili_jct` 对应的 CSRF，部分接口使用 WBI 签名。模型选择工具、填写参数，程序执行请求。可直接对照[扫码源码](https://github.com/Alterssss/dsh-bili-whale/blob/main/lib/auth.js)、[评论源码](https://github.com/Alterssss/dsh-bili-whale/blob/main/tools/commands/comment.mjs)与 [Bili Toolkit API 封装](https://github.com/hxtx-hi/dsh-bili-toolkit/blob/master/src/bilibili-api.ts)。

[Bili Toolkit](https://github.com/hxtx-hi/dsh-bili-toolkit)还实现了点赞、投币、收藏和关注。这种按动作封装工具的方式与 SMDAF 现有 `AgentToolRegistry` 相配，应用内模型可以复用当前搜索、播放和讨论入口完成多步任务。

“自己刷”来自程序调度。[whale 调度器](https://github.com/Alterssss/dsh-bili-whale/blob/main/lib/scheduler.js)检查计划后向会话投递任务。“看懂”来自提供给模型的内容材料，[debrief 源码](https://github.com/Alterssss/dsh-bili-whale/blob/main/tools/commands/debrief.mjs)组合字幕和抽帧。DeepSeek 当前官方已支持 [`deepseek-flash` 图像输入](https://api-docs.deepseek.com/guides/vision)，手机可直接发送采样画面。

## 其他值得用的项目

| 项目 | Agent 循环 | 手机是否独立 | 可借鉴点 |
| --- | --- | --- | --- |
| [DSHBox](https://github.com/wsk-build/DSHBox) | Android 内 PRoot Debian + Node | 是；README v1.5.0 标注 Android 10+、ARM64、无需 Root/Termux | 把 DSH 宿主、Node 运行时和手机安装流程合在一个 APK/用户空间；模型端点仍按配置调用 |
| [deepseek-harness-android](https://github.com/dphmoblie/deepseek-harness-android) | Android 内 PRoot Ubuntu 24.04 + Node 24.19 | 是；README 标注 Android 8+、ARM64 | 用 PRoot 承载现成 CLI，手机直接发起模型请求；SMDAF 可把稳定循环逐步迁入 Kotlin |
| [Operit](https://github.com/AAswordman/Operit) | Android App 内工具调用、工作流和模型适配 | 是；Android 8+、ARM64；云模型请求从手机发出，也支持 MNN/GGUF | MCP、ToolPkg、工作流、Accessibility/Shizuku/Root 自动化；适合验证 SMDAF MCP 接入 |
| [dsh-mobile](https://github.com/saya-ch/dsh-mobile) | 电脑运行 DSH，手机显示并控制会话 | 电脑保持运行；README 插件版本 0.6.18 | 手机界面、任务状态和接管体验 |
| [Open-AutoGLM](https://github.com/zai-org/Open-AutoGLM) | 外部 Python Phone Agent，通过 ADB 操作 Android | 官方入门链路由电脑运行 Python 和 ADB | 完成动作后重新观察状态的循环 |

[PiliPlus](https://github.com/bggRGjQaUbCoE/PiliPlus)也值得参考，重点看手机登录、字幕和记忆播放，逐项映射到当前 Kotlin/Media3 实现。

## 怎么用到 SMDAF

短期可用 DSHBox 或 Operit 尝试调用 SMDAF 的 `http://127.0.0.1:8747/mcp`，携带设置页 Token；REST `/v1/tools/call` 也可用于验证。两个应用同机运行，直接访问手机回环地址，省去电脑端 `adb forward`。这是基于现有协议提出的接入方案，下一步用真机确认客户端传输支持和后台切换。

日常版本建议在 SMDAF 增加对话入口和 Kotlin `AgentRunner`。现有 [AgentToolRegistry](../../app/src/main/java/com/smdaf/app/agent/tools/AgentToolRegistry.kt)已经提供搜索和打开视频等工具：把定义转换成模型的 `tools` 参数，收到 `tool_calls` 后直接调用 Kotlin 函数，将结果追加为 `role=tool` 消息，继续请求至任务完成。这与 [DeepSeek 官方示例](https://api-docs.deepseek.com/guides/tool_calls)一致。当前 AI 客户端处理评论提炼，完整工具循环是本次建议新增的部分。

刷 B 站项目值得移植的经验是**先轻读、再按需深读**：先看关注更新的标题与简介，用户选中后读取带时间戳字幕，必要时补几张画面。字幕工具是当前内容理解的优先增量。保存 BV 号和简短任务记录，可以复用已经读过的内容；评论沿用用户显式请求的入口。

前台交互先用协程完成。以后增加每日关注摘要时，可用 [WorkManager](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work)安排周期任务：最短周期 15 分钟，执行时间由系统调度。跨应用持续任务再按具体用途采用[前台服务](https://developer.android.com/develop/background-work/services/fgs)，配合可见通知。

真机验收可以直接关闭电脑，在手机输入“找出今天关注里提到 Kotlin 的视频并打开第一条”，检查登录、工具调用与播放，再显式请求评论提炼。本次完成源码与文档调研，端到端运行留给这一步验证。

