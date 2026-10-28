# 当前状态

更新时间：2026-10-28。

## 已实现

- Kotlin + Jetpack Compose 单模块 Android 工程。
- WebView 登录与共享 CookieManager。
- 关注动态视频映射与关注页空状态。
- 主动搜索与联盟推广过滤。
- Media3 DASH/渐进流播放和备份 URL 重试。
- 评论显式加载、本地质量筛选和低权重入口。
- OpenAI 兼容评论提炼客户端。
- Android Keystore 密钥存储。
- Agent Gateway：MCP、REST、Bearer Token、Origin 校验和工具白名单。
- Compose 设置页、悬浮敏感值显示与 Token 轮换。
- 产品、设计、架构、调研、交付和 ADR 文档。
- 官方 Android CLI `android-cli` 技能已安装到 Codex 等 Agent 配置目录。

## 当前验证状态

| 项目 | 状态 | 说明 |
| --- | --- | --- |
| Gradle 配置 | 历史解析成功，当前受阻 | 当前 shell 为 JDK 8；IDE JBR 21 缺少 `jlink` |
| Android SDK | 已准备，有路径告警 | Platform 36 目录存在重复映射；Build Tools 36 可用 |
| Debug 编译 | 历史通过，当前未复验 | 2026-10-27 成功；2026-10-28 工具链门禁失败 |
| JVM 单测 | 历史通过，当前未复验 | 2026-10-27 为 6 个测试；当前受 JDK 工具链阻塞 |
| Android Lint | 历史通过，当前未复验 | 2026-10-27 为 0 errors；不能替代当前结果 |
| APK 安装 | 未执行 | 当前没有连接 Android 设备或模拟器 |
| 匿名 API 探测 | 已执行 | 见接口探测记录 |
| 真实账号关注流 | 未验证 | 自动化环境没有登录 Cookie |
| AI 服务 | 未验证 | 需要用户端点、模型与密钥 |
| 外部 MCP 客户端 | 未验证 | 需要设备运行和 ADB 转发 |

构建与测试证据见 `05-delivery/verification.md`。

## 尚未完成

- 完整 JDK 17/21 工具链与当前构建复验。
- 需求、任务、测试和证据的逐项追踪。
- 四个 ViewModel 的状态转移测试。
- 播放源选择测试；验收文档已列出，代码尚未提供。
- 搜索取消竞态、空评论重复加载和退出登录后的跨页面状态同步。
- Agent 的 REST/MCP/stdio 契约一致性、失败审计和真实客户端验证。
- 真实设备视觉检查与截图。
- 播放进度、分 P 和清晰度选择。
- 关注流分页。
- 网络缓存与离线关注列表。
- 评论规则可配置与回归语料。
- Release 签名与商店分发配置。

## 状态规则

只有当前提交重新执行并通过的命令才能标记“已通过”。文档中的研究探测不能替代构建和设备测试。

当前推进顺序、阻塞和处理门禁见
[Agent 驱动交付路线](agent-delivery-roadmap.md)。

