# 模块与包结构

## Gradle 模块

| 模块 | 当前职责 |
| --- | --- |
| `:app` | Android 入口、Compose UI、ViewModel、数据适配、播放与 Agent Gateway |

## 包结构

| 包 | 职责 | 允许依赖 |
| --- | --- | --- |
| `di` | AppContainer、ViewModel 工厂、共享实例组装 | data、domain、navigation、agent |
| `core.settings` | DataStore 设置 | domain |
| `core.security` | Android Keystore 密钥 | 平台 API |
| `domain` | 领域模型，不依赖 Android UI | 无 |
| `data.bilibili` | B 站接口、DTO、Cookie、播放源解析 | domain、OkHttp |
| `data.comments` | 评论抓取协调与本地质量筛选 | domain、bilibili、ai |
| `data.ai` | OpenAI 兼容总结客户端 | domain、core settings |
| `data.feed` | 关注流状态与刷新 | domain、bilibili |
| `feature.*` | 页面、ViewModel 状态与用户意图 | di、domain、data、ui |
| `navigation` | 顶层路由与返回栈 | 无 Android UI |
| `agent.gateway` | HTTP/MCP 协议与鉴权 | agent.tools |
| `agent.tools` | 工具白名单、调用与审计 | data、navigation、domain |
| `ui` | 共享 Compose 组件、主题、显示格式化 | domain、Compose |

## 依赖方向

```text
feature -> data/domain/ui
feature.video -> player -> PlaybackSource
agent.gateway -> agent.tools -> data/domain/navigation
di -> composition root
domain -> no Android dependency
```

`domain` 不引用 Compose、OkHttp 或 WebView。`ui` 不解析 B 站 JSON。`agent.tools` 不直接构造 HTTP 请求访问 B 站，而是调用已有业务能力。

## 后续拆分条件

满足以下任一条件时再拆分 Gradle 模块：

- 关注、搜索、视频、设置分别由不同团队维护。
- Agent Gateway 需要独立测试或作为独立库复用。
- 构建时间成为主要瓶颈，包边界已稳定。
- B 站适配层需要同时服务 Android 和桌面网关。

拆模块时优先保证 domain 与筛选逻辑纯 Kotlin，不先拆零碎 UI 组件。

