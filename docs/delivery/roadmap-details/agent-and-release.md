# 工具链、Agent 隔离与发布门禁

更新时间：2026-10-29

本文维护 R0、R4、R5、R6。Agent 功能暂停，不作为当前产品能力开发。

## 1. 结论

- R0 当前工作区可编译和运行定向测试，但新增文件尚未提交，干净检出未复验。
- Agent 已从 `AppContainer`、设置页、偏好、Token 流程和工具注册中移除。
- 生产代码不得引用 Agent；Agent 包不得引用数据、导航、功能页或应用容器。
- Agent 协议与 stdio 文档仅作为休眠设计保留，不代表当前可用能力。
- 没有连接 Android 设备，R5 与 Release 门禁仍阻塞。

## 2. R0 可复现基线

### 当前事实

| 项目 | 观察 |
| --- | --- |
| JDK | Microsoft OpenJDK 21.0.9 |
| Gradle | 8.13；当前终端 Wrapper 无法复用缓存分发，需使用本地发行版 |
| 编译模式 | Kotlin 进程内编译可规避 daemon 临时目录权限问题 |
| Android SDK | Platform 36 目录映射持续告警，但定向编译可执行 |
| ADB | 无连接设备 |
| 版本控制 | 本轮新增源码、规格与测试尚未提交 |

### 退出条件

- 提交本轮新增文件后，在干净检出中执行当前全量单测、Lint 和 Debug 构建。
- 验证记录包含 JDK、Gradle、SDK、命令和日期。
- Android SDK 重复路径告警被修复或有明确接受记录。

## 3. R4 Agent 隔离

### 生产边界

- 不创建 `AgentGateway`。
- 不注册 `AgentToolProvider`。
- 不生成或读取 Agent Token。
- 不订阅 Agent 设置，不启动任何 HTTP/MCP 端口。
- 设置页不显示 Agent 开关、端口、Token、状态或 ADB 命令。
- 不提供 MCP、REST 或 stdio 接入。

### 代码边界

| 规则 | 验证 |
| --- | --- |
| `agent` 包以外的生产代码不得引用 `com.smdaf.app.agent` | `AgentBoundaryTest` |
| `agent` 包不得引用 data、di、feature、navigation 或 AppContainer | `AgentBoundaryTest` |
| Agent 不提供任何应用操作 Provider | 已删除应用耦合的 ToolRegistry |
| 设置只保留账号与 AI 配置 | `SettingsViewModelTest` 与 Compose 编译 |

### 隔离验收矩阵

| ID | 场景 | 预期 |
| --- | --- | --- |
| ISO-01 | 扫描主源码 | 生产包无 Agent 引用 |
| ISO-02 | 扫描 Agent 包 | 无应用模块依赖 |
| ISO-03 | 打开设置 | 无 Agent 控件或敏感值 |
| ISO-04 | 启动应用 | 无 Agent 端口与 Token 操作 |
| ISO-05 | 外部连接默认端口 | 连接失败，应用状态不变 |

ISO-01 至 ISO-03 已有 JVM/编译证据；ISO-04 与 ISO-05 需要真机验证。

## 4. R5 真机与安全验收

### 主应用

- 登录、关注、搜索、播放、评论、AI 配置和退出清理。
- 评论请求只在用户显式操作后出现。
- 不请求弹幕、相关推荐或首页推荐。
- 文字缩放、触控目标、错误提示和后台恢复。
- Keystore、备份规则和日志中无秘密。

### Agent 隔离

- 应用启动、前台、后台及重新打开设置后，默认 Agent 端口均不可连接。
- 外部客户端无法触发关注刷新、搜索、播放、评论、AI 或导航。
- 设置和数据存储中不出现 Agent Token。
- 应用进程终止后不存在任何 Agent 监听。

### 退出条件

- 设备矩阵有设备、API、网络、日期和脱敏证据。
- Agent 隔离 ISO-04、ISO-05 通过。
- 未通过项明确为阻塞、降级或移出 v0.1。

## 5. R6 发布候选

- 配置 Release 签名、版本号和发布说明。
- 执行 Release 构建、安装和关键路径冒烟。
- 同步 README、状态、风险和限制。
- 发布清单明确 Agent 当前不可用。
- 所有发布门禁具有当前证据。

## 6. 执行顺序

```text
提交与干净检出复验
  -> 主应用与 Agent 边界回归
  -> 连接真机
  -> 主流程与 Agent 端口隔离验收
  -> Release 配置与冒烟
```
