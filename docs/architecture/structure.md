# 代码结构承载

## 当前目录

`app` 保持单 Gradle 模块，源码按运行职责和用户任务组织。目录承担稳定边界，Gradle 拆分跟随边界成熟度推进。
这一阶段的模块策略见 [ADR-0005](../adr/0005-single-gradle-module-with-package-boundaries.md)。

```text
app/src/main/java/com/smdaf/app/
├── MainActivity.kt / SmdafApplication.kt / SmdafApp.kt
├── di/                         组合根与 ViewModel 工厂
├── core/
│   ├── settings/               DataStore 设置
│   └── security/               Android Keystore 密钥
├── domain/                     跨功能业务模型
├── data/
│   ├── bilibili/               HTTP、Cookie、DTO、播放流解析
│   ├── feed/                   关注动态仓库
│   ├── comments/               讨论读取与本地筛选
│   └── ai/                     OpenAI 兼容客户端
├── feature/
│   ├── home/                   关注页状态与页面
│   ├── search/                 主动搜索状态与页面
│   ├── video/                  详情、播放、讨论状态与页面
│   │   └── player/             Media3 播放器组合
│   ├── settings/               设置状态与页面
│   └── login/                  WebView 登录页面
├── navigation/                 路由与返回栈
├── agent/
│   ├── gateway/                休眠 HTTP/MCP 协议骨架
│   └── tools/                  休眠 Provider 契约
└── ui/                         主题、共享组件、显示格式化

integrations/agent-bridge/      未接线的休眠 stdio 适配器
```

## 承载契约

| 区域 | 对外提供 | 依赖方向 | 进入条件 |
| --- | --- | --- | --- |
| `domain` | 纯 Kotlin 稳定业务模型 | Kotlin 标准库 | 跨页面复用模型 |
| `data` | 仓库与外部服务适配 | `domain`、平台库 | 数据源或存储策略出现 |
| `feature` | 用户任务状态与事件 | `di`、`data`、`domain`、`ui` | 一个完整用户任务 |
| `ui` | 可复用 Compose 视觉部件 | Compose、`domain` 显示模型 | 两个功能共享呈现 |
| `agent` | 休眠协议骨架 | 仅 Agent 自身、JDK/kotlinx | Agent 功能暂停 |
| `di` | 对象组装与生命周期 | 主应用运行时实现 | 应用启动 |

```text
feature -> data -> external service / local platform
feature -> domain
feature -> ui
agent  -> isolated (no application modules)
di     -> main application implementations only
domain -> pure Kotlin
```

`AppContainer` 是当前组合根。后续可将接口逐步移入 `domain`，让 `feature` 依赖能力接口；实现继续由 `di` 装配。这个动作先服务测试和替换，再考虑 Gradle 模块。

## 功能纵切片

| 功能 | 状态入口 | 数据能力 | 页面位置 | 首要验收 |
| --- | --- | --- | --- | --- |
| 关注更新 | `HomeViewModel` | `FollowingRepository` | `feature/home` | 登录后只呈现关注视频 |
| 主动搜索 | `SearchViewModel` | `BilibiliApi.search` | `feature/search` | 提交后请求并展示视频结果 |
| 视频观看 | `VideoViewModel` | 详情、`PlaybackResolver`、`DiscussionService` | `feature/video` | 详情、原生播放、按需讨论闭环 |
| 账号与设置 | `SettingsViewModel` | `SettingsStore`、`SecretVault` | `feature/settings` | 账号与 AI 配置可用，无 Agent 入口 |
| 登录 | WebView 状态 | `CookieManager` | `feature/login` | 登录态回到关注页并刷新 |

## Gradle 演进

1. 当前阶段使用 `:app`，以包依赖和测试目录表达边界。
2. `domain` 的模型与纯 Kotlin 规则拥有独立测试后，评估 `:core:model`。
3. `data` 的 B 站适配与评论规则拥有复用宿主后，评估 `:data:bilibili`、`:data:comments`。
4. Agent 若恢复，先新增 ADR 并完成依赖反转，再评估独立 `:agent` 模块。
5. 每次拆分保留同一领域模型和功能验收，先迁移依赖再调整目录。
