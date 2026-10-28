# 工具链、Agent 协议与发布门禁

更新时间：2026-10-28

本文细化主路线中的 R0、R4、R5、R6。目标是让任务可执行、证据可复核，并明确当前代码与文档之间的契约差异。

## 1. 结论

当前可以进入 Agent 契约收敛，但不能直接进入发布候选。主要依据：

- Agent Gateway、REST、MCP、stdio 适配器已形成代码骨架。
- 当前自动化测试只证明 MCP `initialize`、一次工具调用、缺失 Token 和错误 Origin。
- MCP 工具调用没有写入审计，失败调用也没有生成审计记录，N-10 尚未闭环。
- OpenAPI 的输入约束比运行时更严格；额外参数目前会被忽略。
- 工具返回时间字段混用 epoch 秒、epoch 毫秒和 ISO 时间，工具定义没有输出契约。
- 当前 shell 默认 JDK 8，IDE 运行时缺少 `jlink`，当前 JVM 编译不能复现。
- 当前没有连接 Android 设备，真机与外部 MCP 客户端路径均无证据。
- Release 签名与发布清单尚未配置，已有 Debug APK 不能作为发布产物。

## 2. R0 可复现工具链

### 2.1 当前事实

| 项目 | 观察 |
| --- | --- |
| 默认 Java | 1.8.0_25 |
| `JAVA_HOME` | `C:\JAVA\JDK1.8` |
| 尝试使用的 IDE 运行时 | JBR 21.0.7，缺少 `jlink.exe` |
| Gradle Wrapper | 8.13 |
| AGP / Kotlin | 8.13.2 / 2.2.21 |
| Android SDK | 同时存在 `platforms/android-36` 与 `platforms/android-36-2`，Gradle 报告包路径不一致 |
| Build Tools | 35.0.0、36.0.0 |
| ADB | 可执行，设备列表为空 |
| 已有 APK / 测试报告 | 存在，但属于历史构建产物 |

### 2.2 工作包 R0-01 完整 JDK

前置条件：

- 具有安装软件或下载压缩包的权限。
- 可使用 JDK 17 或 21 的完整发行版。

步骤：

1. 安装或解压完整 JDK 21 到项目外的工具目录，或使用 `tools/` 下已忽略的本地目录。
2. 新开 PowerShell，显式设置 `JAVA_HOME`。
3. 验证 Java 与 `jlink` 均存在。
4. 记录具体发行版、版本号和路径。

示例：

```powershell
$env:JAVA_HOME = '<完整 JDK 21 目录>'
& "$env:JAVA_HOME\bin\java.exe" -version
& "$env:JAVA_HOME\bin\jlink.exe" --version
```

完成证据：

- 两条版本命令均有输出。
- `java -version` 为 JDK 17 或 21。
- `jlink.exe` 存在并返回版本。

### 2.3 工作包 R0-02 Gradle 基线

步骤：

1. 先执行单测与编译，不先清理历史产物。
2. 三项命令均成功后，再决定是否需要额外的干净构建。
3. 若出现 SDK XML 或重复 Platform 警告，记录完整警告并判断是否影响任务。
4. 将当前日期、JDK、Gradle、AGP、Kotlin、SDK 和命令写入验证记录。

```powershell
$env:JAVA_HOME = '<完整 JDK 21 目录>'
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain
```

需要比较的产物：

| 证据 | 位置 |
| --- | --- |
| 单测 XML | `app/build/test-results/testDebugUnitTest/` |
| Lint 报告 | `app/build/reports/lint-results-debug.html` |
| Debug APK | `app/build/outputs/apk/debug/app-debug.apk` |
| APK 元数据 | `app/build/outputs/apk/debug/output-metadata.json` |

退出条件：

- 单测、Lint、Debug 构建均成功。
- 测试数量与仓库中的测试文件一致。
- 当前状态文档改为本次证据，历史结果单独标注。

### 2.4 SDK 路径告警

Gradle 当前观察到：

- `android-36` 的实际包标识与目录名不一致。
- `android-36-2` 才是 `platforms;android-36` 的预期位置。

处理原则：

- 先证明告警不影响构建。
- 若影响构建，使用独立 SDK 或 `sdkmanager` 修复，避免盲改现有目录。
- 修复前后都记录 `compileSdk`、Build Tools 和实际 Platform 路径。

## 3. R4 Agent 契约收敛

### 3.1 唯一能力清单

以 `AgentToolRegistry.definitions()` 为运行时唯一来源，当前白名单为 8 个工具。

| 工具 | REST 专用路由 | 读/写 | 评论触发 |
| --- | --- | --- | --- |
| `get_app_context` | `GET /v1/context` | 只读 | 否 |
| `refresh_following` | `POST /v1/following/refresh` | 刷新状态 | 否 |
| `search_videos` | `POST /v1/search` | 只读网络 | 否 |
| `get_video` | 仅通用工具调用 | 只读网络 | 否 |
| `open_video` | `POST /v1/video/open` | UI 导航 | 否 |
| `get_filtered_comments` | `POST /v1/comments/filtered` | 只读网络 | 是 |
| `summarize_comments` | `POST /v1/comments/summarize` | 只读网络 + AI | 是 |
| `navigate` | `POST /v1/navigate` | UI 导航 | 否 |

通用发现与调用：

- `GET /v1/tools`
- `POST /v1/tools/call`
- MCP `tools/list`
- MCP `tools/call`

### 3.2 已确认的契约缺口

| ID | 缺口 | 影响 |
| --- | --- | --- |
| AGT-001 | MCP `tools/call` 没有调用 `recordAudit` | MCP 调用不可审计 |
| AGT-002 | 错误路径不记录 `success=false` | 失败调用不可追踪 |
| AGT-003 | OpenAPI 声明 `additionalProperties:false`，运行时忽略额外参数 | 客户端校验与真实行为不一致 |
| AGT-004 | 工具定义只有输入 schema，没有输出语义或 `outputSchema` | 字段和错误格式靠文档猜测 |
| AGT-005 | 时间字段混用 epoch 秒、epoch 毫秒与 ISO-8601 | Agent 需要按工具猜单位 |
| AGT-006 | `app.version` 与 MCP `serverInfo.version` 硬编码 `0.1.0` | Release 后可能返回错误版本 |
| AGT-007 | MCP 协议版本固定为 `2025-06-18`，没有协商测试 | 新客户端兼容性未知 |
| AGT-008 | OpenAPI 缺少 401、403、404、500 与统一错误 schema | 无法生成完整客户端或做契约校验 |
| AGT-009 | `AgentGatewayTest` 只覆盖 MCP 的 4 类行为 | REST、路由、工具发现、轮换和停止行为无保护 |
| AGT-010 | stdio 只做过 Python 语法检查 | 转发、通知、HTTP 错误和行协议没有测试 |

### 3.3 契约决策

R4 按以下契约进入实现：

1. 参数策略：保持 OpenAPI 的严格输入，未知字段返回 `invalid_argument`。
2. 时间策略：所有跨协议时间字段统一为 UTC ISO-8601 字符串，不再混用 epoch 秒、毫秒和本地时间。
3. 版本策略：应用版本读取 `BuildConfig.VERSION_NAME`，协议版本与应用版本分离。
4. 协议版本策略：按 MCP 官方版本规则支持客户端请求的兼容版本；无法协商时返回明确错误，并保留 `2025-06-18` 兼容测试。
5. 错误策略：REST 保留 HTTP 状态码加 `error.code`；MCP 工具失败保留 `isError=true`，并在文本或结构化内容中提供同一错误码。
6. 审计策略：所有已鉴权工具调用记录成功与失败；不保存 Token、请求体、评论正文、Cookie 或播放 URL。

严格参数策略与 OpenAPI 必须同步；未知字段在协议层拒绝，不进入工具执行。

### 3.4 Gateway 契约测试矩阵

| ID | 场景 | 预期证据 |
| --- | --- | --- |
| AGT-T01 | 服务默认停止，启用后绑定 `127.0.0.1` | 停止时连接失败；启用后本机连接成功 |
| AGT-T02 | `/health`、`/v1/context`、`/v1/tools` 无 Token | 全部返回 401，并带 `WWW-Authenticate: Bearer` |
| AGT-T03 | 所有语义路由无 Token | 不执行工具，统一返回 401 |
| AGT-T04 | 错误 Origin | 返回 403；允许 localhost 与 127.0.0.1 |
| AGT-T05 | REST `/v1/tools` 与 MCP `tools/list` | 工具名称、顺序和输入 schema 完全一致 |
| AGT-T06 | 8 个工具逐一调用 | 参数、成功字段、错误码符合契约 |
| AGT-T07 | 未知工具、缺失必填、额外参数 | 返回稳定错误码，且不执行副作用 |
| AGT-T08 | `open_video` 后检查 FakeTools 调用记录 | 只导航，不调用评论服务 |
| AGT-T09 | `get_filtered_comments` | 返回保留评论和丢弃原因计数 |
| AGT-T10 | `summarize_comments` | 仅发送筛选评论；未配置 AI 返回明确错误 |
| AGT-T11 | Token 轮换 | 新 Token 成功，旧 Token 立即 401 |
| AGT-T12 | 关闭 Gateway | 新连接失败，活动连接关闭 |
| AGT-T13 | 请求头与请求体边界 | 超过 32 KiB / 1 MiB 返回 `bad_request` |
| AGT-T14 | 审计 REST、MCP 与失败调用 | 最近 50 条包含成功状态，无敏感字段 |
| AGT-T15 | 返回体敏感字段扫描 | 不含 Cookie、AI Key、Agent Token、播放 URL |

测试实施顺序：

1. 先补网关路由、鉴权、发现一致性与审计测试。
2. 再补工具参数和输出字段测试。
3. 最后做 stdio 与真实客户端测试。

### 3.5 stdio 验收

| ID | 场景 | 预期 |
| --- | --- | --- |
| PYB-T01 | 未设置 `SMDAF_TOKEN` | 退出码 2，stderr 提示，不输出 stdout |
| PYB-T02 | 非法 JSON 行 | 输出 JSON-RPC `-32700`，继续处理下一行 |
| PYB-T03 | 通知请求 | 不产生响应行 |
| PYB-T04 | HTTP 401、400、500 | 输出对应 JSON-RPC error，不泄漏 Token |
| PYB-T05 | 多行请求 | 每个请求产生独立响应，stdout 不混入日志 |

需要增加一个可本地替身的 HTTP 服务器测试夹具，不依赖真机即可验证转发行为。

### 3.6 外部 MCP 客户端测试

至少选择一条实际路径：

- 支持 Streamable HTTP 的通用客户端。
- 通过 `smdaf_mcp_stdio.py` 接入的 OpenClaw 或 DSH。

记录：

- 客户端名称与版本。
- 配置字段，Token 用占位符替换。
- `initialize` 返回的协商版本。
- `tools/list` 的 8 个工具。
- 一次只读调用和一次错误调用的响应。
- 客户端日志中无 Token、Cookie 和评论正文。

外部客户端版本不固定时，文档必须写明“已测试版本”，不能给出无条件的兼容声明。

## 4. R5 真机与安全验收

### 4.1 设备矩阵

当前 `adb devices` 为空。最低建议：

| 设备槽 | 目的 |
| --- | --- |
| 一台 API 36 真机 | 主目标行为、WebView、Media3、Keystore |
| 一台 API 26 或接近最低版本的设备/模拟器 | 最低系统兼容与 UI 基线 |
| 一台 API 35 设备或模拟器 | 相邻系统版本回归，可选 |

每个设备记录：

- 厂商、型号、Android API。
- 屏幕尺寸、字体缩放。
- 网络类型。
- App 版本与 `versionCode`。
- 测试日期与操作者。

### 4.2 设备验收工作包

#### DEV-01 登录与订阅

- 冷启动且未登录时，不请求关注流。
- WebView 完成登录后关闭页面，首页刷新一次。
- 首页只渲染关注动态视频，不出现推荐、热门、直播和分区入口。
- 退出登录后 Cookie 清除、关注列表清空，重启后保持未登录。

#### DEV-02 搜索与播放

- 搜索页初始不请求；输入不请求；提交后才请求。
- 联盟推广结果不展示。
- 可用视频能播放，DASH 与渐进流至少各验证一个样本。
- 失败视频保留详情，并显示播放限制；不跳转网页播放器。
- 播放页没有相关推荐和弹幕 UI。

#### DEV-03 评论与 AI

- 打开视频和播放成功时不请求评论。
- 首次点击“讨论”后才出现评论请求。
- 展示内容和 AI 输入只包含筛选后评论。
- 未配置 AI 时有设置引导；配置错误时有可行动错误。

#### DEV-04 Agent Gateway

- 设置开关能立即启动和停止服务。
- 执行 `adb forward tcp:8747 tcp:8747` 后，本机可访问 `/health` 与 `/mcp`。
- Token 显示、隐藏和轮换行为正确。
- 应用进入后台、被系统终止后，客户端看到连接失败，不宣称永久在线。

#### DEV-05 安全、可访问性与恢复

- 普通偏好、日志、截图和 Agent 响应不含秘密。
- 云备份与设备迁移规则生效。
- 系统字体放大后关键文本不截断，主要触控目标约 48dp。
- TalkBack 能读出关键图标与错误状态。
- 视频页返回、旋转或后台恢复不重复加载评论。

### 4.3 网络断言

设备验证至少保留以下证据：

- 关注流请求域与搜索结果域。
- 视频详情、播放流请求。
- 评论请求首次发生的时间点。
- 无弹幕端点、相关推荐端点和首页推荐端点的请求。

优先使用日志或代理记录。若使用截图，只保留脱敏后的请求数量和时序，避免泄漏 Cookie 与签名 URL。

### 4.4 真机退出条件

- 每项验收有设备、日期、操作、结果和证据路径。
- 失败项有明确处置：修复、降级、移出 v0.1 或接受风险。
- 不接受“JVM 测试通过”替代 WebView、Media3、Keystore 与进程生命周期验证。

## 5. R6 发布候选

### 5.1 当前发布配置

| 项目 | 当前值 | 发布前动作 |
| --- | --- | --- |
| `applicationId` | `com.smdaf.app` | 确认正式包名 |
| `versionName` | `0.1.0` | 与发布清单一致 |
| `versionCode` | `1` | 每次发布递增 |
| Release minify | 关闭 | 决定是否保留，并记录原因 |
| Release 签名 | 未配置 | 使用本地或 CI 环境变量注入 |
| back up | 全局关闭 | 复验 data extraction 规则 |
| 明文外网 | 禁止 | 复验只允许本机例外 |

签名密钥与密码不能进入仓库。可使用被忽略的本地属性文件或 CI Secret；文档只记录变量名。

### 5.2 发布工作包

| ID | 工作 | 完成证据 |
| --- | --- | --- |
| REL-01 | 固定版本策略与版本来源 | `BuildConfig` 与发布清单一致 |
| REL-02 | 配置 Release 签名 | `assembleRelease` 成功，产物已签名 |
| REL-03 | 执行 Release Lint 与单测 | 报告无 error |
| REL-04 | 安装 Release APK | `adb install` 成功，冷启动正常 |
| REL-05 | 关键路径冒烟 | 登录、订阅、搜索、播放、评论、Gateway |
| REL-06 | 同步状态与限制 | README、status、risks、verification 一致 |
| REL-07 | 生成发布清单 | 产物路径、大小、支持版本、限制、回滚方式 |

### 5.3 发布清单字段

- 版本名、版本代码与 Git 分支；只有发布复现或完整性检查需要时才记录提交标识。
- Release APK/AAB 名称、大小与签名验证结果。
- `minSdk`、`targetSdk`、`compileSdk`。
- 构建 JDK、Gradle、AGP、Kotlin 版本。
- 自动化测试、Lint、设备矩阵结果。
- B 站接口、AI 服务、MCP 客户端未验证或已接受的限制。
- 安装、升级与回滚步骤。
- 非官方声明和内容许可提示。

### 5.4 发布门禁

进入发布候选必须同时满足：

- R0 当前构建证据通过。
- R4 协议与安全矩阵无阻塞项。
- R5 主设备验收通过。
- Release 产物可安装并完成关键路径冒烟。
- 文档不把未验证能力写为已通过。

## 6. 执行顺序

```text
完整 JDK
  -> R0 当前 Debug 基线
  -> R4 契约决策
  -> Gateway 自动化矩阵
  -> stdio 自动化和真实客户端
  -> 连接真机
  -> R5 设备与安全验收
  -> Release 签名和冒烟
  -> R6 发布清单
```

R4 可以与 R2、R3 并行，但必须在真机 Agent 验收前完成协议和审计修正。

## 7. 阶段证据模板

```markdown
### 证据 <ID>

- 日期：
- 需求 / 风险：
- 环境：OS、JDK、Gradle、设备、App 版本
- 命令或操作：
- 结果：passed / failed / blocked
- 证据路径：
- 未验证项：
```

阶段门只接受本次执行证据。历史报告应标记日期并保留，不能覆盖当前失败记录。

