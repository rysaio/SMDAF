# 系统区域关系

## 运行时区域

```mermaid
flowchart LR
    APP[应用壳] --> FEATURE[功能区域]
    FEATURE --> DOMAIN[领域区域]
    FEATURE --> DATA[数据区域]
    DATA --> BILI[B 站适配]
    DATA --> LOCAL[本地平台]
    FEATURE --> UI[共享 UI]
    AGENT[Agent 边界] --> DATA
    AGENT --> NAV[Navigation]
    BRIDGE[桌面 Agent Bridge] --> AGENT
    DATA --> AI[AI 服务]
```

### 应用壳

`MainActivity` 提供 Android 入口，`SmdafApplication` 创建 `AppContainer`，`SmdafApp` 绑定导航、ViewModel 和 Compose 主题。应用壳集中生命周期与依赖组装，让页面保持面向用户任务。

### 功能区域

每个 `feature` 形成一条纵向任务链：用户事件进入 ViewModel，状态通过 `StateFlow` 返回页面，数据请求经由仓库或服务完成。`home` 承载关注更新，`search` 承载主动搜索，`video` 承载观看和显式讨论，`settings` 承载本机配置与 Agent 状态，`login` 承载 WebView 登录。

### 数据区域

`data` 把外部协议转换成领域对象。`data/bilibili` 维护 B 站接口与播放流，`data/feed` 维护关注流，`data/comments` 维护讨论筛选，`data/ai` 维护 AI 请求。Cookie、密钥和设置由 `core` 的平台适配保存。

### Agent 边界

`agent/gateway` 提供回环 HTTP/MCP 入口，`agent/tools` 将外部请求映射为语义工具。工具调用复用 `data` 的业务能力，导航调用经过 `AppNavigator`。`integrations/agent-bridge` 连接桌面端 stdio 客户端，协议内容与 Android 网关保持同一份工具契约。

## 任务流

| 任务 | 起点 | 经过 | 结果 |
| --- | --- | --- | --- |
| 关注更新 | `FollowingScreen` | `HomeViewModel` → `FollowingRepository` → `BilibiliApi` | `SubscriptionVideo` 状态 |
| 主动搜索 | `SearchScreen` | `SearchViewModel` → `BilibiliApi.search` | `SearchVideo` 列表 |
| 观看视频 | `VideoScreen` | `VideoViewModel` → 详情/播放解析 → Media3 | `VideoDetail` + 播放源 |
| 读取讨论 | 视频页动作 | `DiscussionService` → `CommentQualityFilter` | 筛选后的评论 |
| Agent 调用 | MCP/REST/stdio | Gateway → ToolRegistry → 同一仓库/服务 | JSON 语义结果 |

## 承载原则

1. **领域语言集中**：跨页面共享的模型放在 `domain`，页面状态留在功能区域。
2. **请求入口清晰**：网络、Cookie、播放、AI 和本地存储分别由对应数据适配承载。
3. **功能闭环优先**：新增能力先落入一个功能纵切片，再提取共享服务。
4. **协议复用业务**：UI 与 Agent 通过同一仓库和服务完成任务，保持结果语义一致。
5. **平台能力靠近边界**：Android API 集中在 `core`、`data`、`feature` 的平台接入点，纯规则持续保持 JVM 可测。

## 未来扩展槽位

- 关注流缓存进入 `data/feed`，由本地模型和远端数据源共同实现仓库契约。
- 多分 P 与清晰度选择进入 `feature/video` 的播放模型，Media3 组合保持在 `player`。
- AgentRunner 进入 `agent`，先复用工具注册，再承载应用内多步任务。
- Gradle 模块沿 `domain`、数据适配和 Agent 契约的独立测试边界提取。
