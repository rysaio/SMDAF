# 当前状态

更新时间：2026-10-29。

## 已实现

- Kotlin + Jetpack Compose 单模块 Android 工程。
- WebView 登录与共享 CookieManager。
- 关注动态视频映射与关注页空状态。
- 主动搜索与联盟推广过滤。
- Media3 1.11.1 DASH/渐进流播放、备份 URL 重试和媒体 URL 安全校验。
- 评论显式加载、本地质量筛选和低权重入口。
- OpenAI 兼容评论提炼客户端。
- Android Keystore 密钥存储。
- Compose 设置页，仅包含账号与 AI 配置。
- 产品、设计、架构、调研、交付和 ADR 文档。
- R1 四份纵切片规格与 23 项 F/N 需求追踪表。
- 最小脱敏 B 站 fixture 与纯 DTO 映射测试。
- B 站登录失效、HTTP、解析和网络错误路径测试。
- R2 四类 ViewModel 的成功、加载、空、失败与重试状态已闭环，共 31 个定向测试。
- 评论筛选扩展为 7 个语料/上限测试。
- Agent 已退出生产装配和设置界面；生产代码不引用 Agent，Agent 不引用应用模块。
- Agent 边界由 JVM 架构测试持续检查；应用启动时无 Agent 端口和 Token 操作。
- 启动时清理除 AI Key 外的历史秘密，旧版 Agent Token 不再残留。
- 官方 Android CLI `android-cli` 技能已安装到 Codex 等 Agent 配置目录。

## 当前验证状态

| 项目 | 状态 | 说明 |
| --- | --- | --- |
| Gradle 配置 | 全量通过 | 仓库内 Gradle 8.13 + 完整 JDK 21 可执行；Wrapper 分发下载当前超时 |
| Android SDK | 已准备，有路径告警 | Platform 36 目录存在重复映射；Build Tools 36 可用 |
| Debug 源码编译 | 当前通过 | 当前 Debug 主源码与测试源码编译通过 |
| JVM 单测 | 全量通过 | 12 个测试类共 79 项，0 failures、0 skipped |
| Debug APK | 当前产物 | 当前源码构建成功，16,709,998 字节 |
| Android Lint | 当前通过 | 0 errors，8 个工具或依赖版本更新提示 |
| 版本控制完整性 | 待提交 | 本轮新增源码、规格、fixture、边界测试仍需随下次提交纳入 |
| APK 安装 | 未执行 | 当前没有连接 Android 设备或模拟器 |
| 匿名 API 探测 | 当前通过 | 搜索、详情、评论和播放流返回 `code=0`；未登录关注流返回 `-101` |
| 真实账号关注流 | 未验证 | 自动化环境没有登录 Cookie |
| AI 服务 | 未验证 | 需要用户端点、模型与密钥 |
| 外部 Agent 接入 | 已暂停 | 生产应用无 Agent 入口或监听端口 |

构建与测试证据见 `delivery/verification.md`。

## 尚未完成

- 干净环境构建复验与 Android SDK 重复路径清理。
- 将本轮新增源码、规格和测试纳入版本控制，并用干净检出复验。
- 按追踪表补齐设备和外部服务证据。
- AI 外部服务与 Android Keystore 的真机验证。
- 真实账号 DTO 样本与完整评论回归语料。
- 真机确认默认 Agent 端口不可连接且不产生跨模块状态变化。
- 真实设备视觉检查与截图。
- 播放进度、分 P 和清晰度选择。
- 关注流分页。
- 网络缓存与离线关注列表。
- Release 签名与商店分发配置。

## 状态规则

只有当前提交重新执行并通过的命令才能标记“已通过”。文档中的研究探测不能替代构建和设备测试。

当前推进顺序、阻塞和处理门禁见
[Agent 驱动交付路线](agent-delivery-roadmap.md)。

