# 当前状态

更新时间：2026-11-29。

当前工作区版本为 `0.1.0-alpha.6`（`versionCode=6`），栏目推入与视频转场恢复见[版本记录](../../CHANGELOG.md)。
Debug APK 已归档，包内版本与配置一致，APK v2 签名校验通过。
alpha.2 的修复包、JVM 测试与 CDN 对照见[播放修复验证](stages/playback-fix/verification.md)。
已归档的内部基线、干净检出与模拟器记录见
[alpha.1 交付记录](releases/0.1.0-alpha.1.md)。

## 已实现

- Kotlin + Jetpack Compose 单模块 Android 工程。
- WebView 登录与共享 CookieManager。
- 关注动态视频映射与关注页空状态。
- 主动搜索与联盟推广过滤。
- Media3 1.11.1 DASH/渐进流播放、备份 URL 重试和媒体 URL 安全校验。
- DASH 按设备能力和带宽选轨，音视频各自切换备用线路，视频解码失败后可改选编码。
- “重试播放”重新解析地址，保留详情与已加载讨论；alpha.2 Debug APK 已生成并校验签名。
- alpha.2 已在 API 36 模拟器验证 480p 视频画面、AAC 解码、连续播放超过 60 秒、
  暂停恢复、进度拖动与后台 30 秒后续播。
- 播放器支持手动画质、倍速、横滑定位、双击快进快退与上下滑进出全屏。实测见[播放器验证](stages/player-ui/verification.md)。
- 项目与 Windows 用户环境均配置 JDK 21，Launcher 与 Gradle daemon 版本已确认。
- 评论显式加载、本地质量筛选和低权重入口。
- OpenAI 兼容评论提炼客户端。
- Android Keystore 密钥存储。
- Compose 设置页，仅包含账号与 AI 配置。
- 产品、设计、架构、调研、交付和 ADR 文档。
- R1 四份纵切片规格与 23 项 F/N 需求追踪表。
- 最小脱敏 B 站 fixture 与纯 DTO 映射测试。
- B 站登录失效、HTTP、解析和网络错误路径测试。
- R2 四类 ViewModel 的成功、加载、空、失败与重试状态已闭环，共 32 个定向测试。
- 评论筛选扩展为 7 个语料/上限测试。
- Agent 已退出生产装配和设置界面；生产代码不引用 Agent，Agent 不引用应用模块。
- Agent 边界由 JVM 架构测试持续检查；应用启动时无 Agent 端口和 Token 操作。
- 启动时清理除 AI Key 外的历史秘密，旧版 Agent Token 不再残留。
- 官方 Android CLI `android-cli` 技能已安装到 Codex 等 Agent 配置目录。
- 版本说明、内部版本提交与干净检出复验已完成。
- Android 16 模拟器的安装脚本与验收表已建立。
- 结构文档合并为单一目录与包依赖说明；适配器源码、测试与工程脚本按职责归类。
- 历史验证和设备证据归入 alpha.1 阶段，新增统一验证与 APK 归档入口。

## alpha.2 验证记录

| 项目 | 状态 | 说明 |
| --- | --- | --- |
| Gradle 配置 | 本机验证通过 | 统一验证入口使用 Gradle 8.13 + 完整 JDK 21 离线通过；Wrapper 分发问题保留在历史记录 |
| Android SDK | 已准备，有路径告警 | Platform 36 目录存在重复映射；Build Tools 36 可用 |
| Debug/Release 源码编译 | 本轮通过 | 播放修复源码与测试重新编译通过 |
| JVM 单测 | 本轮通过 | 89 项通过，覆盖独立选线、播放状态和滑动边界 |
| Debug APK | 本轮通过 | alpha.2，versionCode=2，APK v2 签名校验通过 |
| Android Lint | 本轮通过 | 无问题 |
| 版本控制完整性 | alpha.1 已归档；工作区改动待提交 | 结构整理和播放修复保留在工作区 |
| APK 安装与播放 | alpha.2 模拟器通过 | 480p 连续播放、拖动与后台续播通过 |
| Release 构建 | 本轮未签名产物通过 | 正式签名与安装门禁待完成 |
| 匿名播放探测 | 本轮通过 | 详情、播放接口 `code=0`；同一媒体地址由原移动 UA 的 403 改为桌面 UA 的 206 |
| 真实账号关注流 | 未验证 | 自动化环境没有登录 Cookie |
| AI 服务 | 未验证 | 需要用户端点、模型与密钥 |
| 外部 Agent 接入 | 已暂停 | 生产应用无 Agent 入口或监听端口 |

历史构建与设备证据见 [alpha.1 阶段记录](stages/alpha1/verification.md)。
播放修复的模拟器记录见 [alpha.2 验证](stages/playback-fix/verification.md)。

## 尚未完成

- 无缓存环境构建复验与 Android SDK 重复路径清理；本机缓存下干净检出已通过。
- 按追踪表补齐外部服务证据。
- AI 外部服务与 Android Keystore 验证。
- 真实账号 DTO 样本与完整评论回归语料。
- 分 P 选择。
- 关注流分页。
- 网络缓存与离线关注列表。
- Release 签名与商店分发配置。

## 状态规则

只有当前提交重新执行并通过的命令才能标记“已通过”。文档中的研究探测不能替代测试与构建验证。

当前推进顺序、阻塞和处理门禁见
[Agent 驱动交付路线](agent-delivery-roadmap.md)。

