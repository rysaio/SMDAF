# Agent 隔离与应用安全规格

状态：accepted  
版本：0.1  
来源：[需求规格](../requirements.md)、[ADR-0007](../../adr/0007-suspend-and-isolate-agent.md)、
[项目结构](../../architecture/structure.md)

## 用户结果

Agent 功能暂停，不进入生产应用。用户设置、登录、关注、搜索、播放、评论、AI
和退出一律只响应用户操作；未完成的 Agent 代码不能监听端口、读取应用状态或
触发其他模块。

## 覆盖需求

- F-10：设置页和主应用不提供 Agent 入口。
- F-11：Agent 不能调用关注、搜索、播放、评论、AI、导航或设置。
- F-12：应用不创建 Agent Gateway，不监听 HTTP/MCP 端口。
- F-13：AI Key 继续由 Keystore 保护。
- N-03：生产包与 Agent 包双向隔离。
- N-10：不生成 Agent Token，Agent 不能读取 Cookie、AI Key 或设置。

## 非目标

- 当前不提供 MCP、REST、stdio、Agent Token 或外部客户端接入。
- 当前不恢复 Agent 语义工具，也不在应用内执行多步 Agent 任务。
- 不通过隐藏设置、广播、Intent、文件或其他旁路开放 Agent 能力。

## 验收场景

### AC-AS-01 设置页无 Agent 入口

- 类型：安全
- Given：用户进入设置页。
- When：查看账号和 AI 配置区域。
- Then：没有 Agent 开关、端口、Token、服务状态或 ADB 转发提示。
- 证据：`SettingsViewModelTest`；Compose 编译；模拟器视觉检查待补。

### AC-AS-02 生产代码不引用 Agent

- 类型：边界
- Given：构建生产 Debug 源码。
- When：扫描 `agent` 包以外的应用源码。
- Then：不存在 `com.smdaf.app.agent` 引用，`AppContainer` 不创建 Gateway。
- 证据：`AgentBoundaryTest.production code outside agent package cannot reference agent`。

### AC-AS-03 Agent 不引用应用模块

- 类型：边界
- Given：Agent 休眠代码保留在仓库。
- When：检查 Agent 包依赖。
- Then：不能依赖 data、navigation、feature、di、AppContainer、账号、关注、评论或 AI。
- 证据：`AgentBoundaryTest.agent package cannot reference application modules`。

### AC-AS-04 无生产监听与 Token

- 类型：安全
- Given：应用启动并进入正常使用流程。
- When：检查本机端口、设置存储和密钥存储。
- Then：Agent 端口不监听；不创建 Agent Token；设置中没有启停接口；
  启动时清理除 AI Key 外的历史秘密。
- 证据：`AgentBoundaryTest` 检查生产装配与秘密清理调用；模拟器端口扫描待补。

### AC-AS-05 无跨模块副作用

- 类型：异常
- Given：外部客户端尝试连接默认 Agent 端口。
- When：应用正在运行。
- Then：连接失败；关注、搜索、播放、评论、AI 或导航状态不发生变化。
- 证据：边界测试；模拟器外部连接与状态检查待补。

### AC-AS-06 主应用功能独立

- 类型：主流程
- Given：Agent 代码处于休眠状态。
- When：用户依次执行登录、关注刷新、搜索、播放、评论、AI 配置和退出。
- Then：全部功能按原需求工作，不依赖 Agent 初始化或 Agent 状态。
- 证据：对应 ViewModel、API、映射与筛选测试；模拟器验收待补。

### AC-AS-07 AI 秘密边界

- 类型：安全
- Given：用户保存 AI Key。
- When：检查 Agent 休眠代码、主应用设置和诊断输出。
- Then：Agent 不能读取 AI Key 或 Cookie；普通偏好不保存秘密。
- 证据：边界测试、`SettingsViewModelTest`、`SecretVault` 测试；Keystore 设备验收待补。

### AC-AS-08 未来恢复门禁

- 类型：边界
- Given：未来有人希望恢复 Agent。
- When：提出重新接线变更。
- Then：必须先新增 ADR，采用依赖反转和独立权限模型，并禁止直接恢复跨模块写操作。
- 证据：ADR-0007 审阅。
