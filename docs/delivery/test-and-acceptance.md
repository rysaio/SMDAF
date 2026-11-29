# 测试与验收

版本提交与标签见 [版本流程](version-workflow.md)。

## JVM 单元测试

### CommentQualityFilter

状态：已实现，现有 7 个测试。

- 保留有具体数字、步骤、时间点、问题和反驳的评论。
- 丢弃空评论、纯表情、纯 666、重复标点、明显推广和攻击。
- 规范化重复文本只保留一条。
- 被点赞的低信息短句仍被丢弃。
- 批评视频质量的理性评论被保留。
- 空文本、零宽字符和纯表情代码被丢弃。
- 合法资料链接与个人实测保留。
- 摘要选择默认 60 条，硬上限 80 条。

### PlaybackResolver / PlaybackSelector

选流与线路恢复由 `PlaybackSelectorTest` 和 `PlayerLogicTest`（`CdnRoutes` 路由部分）覆盖。

- 保留音视频编码、分段索引和完整签名地址。不同轨道独立切换备用线路。
- DASH 缺失或不可用时回退到 durl。
- 保留渐进流与备用地址顺序。
- 拒绝不安全、私有或缺失的媒体 URL，并返回清晰错误。

### 功能状态

状态：已覆盖。四个 ViewModel 已建立最小依赖接口，JVM 测试当前覆盖 32 个状态场景：

- 首页 9 个测试：登录成功、匿名、空关注、退出同步、迟到结果隔离、重复刷新、失败保留与失败重试。
- 搜索 8 个测试：输入不请求、空关键词、提交加载、空结果、失败、失败重试、旧请求隔离和取消不报错。
- 视频 9 个测试：评论零调用、显式加载、空结果复用、加载并发、评论重试、详情失败、播放失败、AI 单请求和视频重试隔离。
- 设置 6 个测试：状态映射、AI 配置保存、失败保留与重试、Key 清除和退出。
- AI：已覆盖配置缺失、空评论、请求内容、标准/数组响应和错误边界，共 6 个测试。

### BilibiliMapper

状态：最小 fixture 回归已实现，当前 5 个测试。

- nav 登录与头像地址。
- 搜索联盟推广、缺 BVID 和 HTML 标记过滤。
- 关注动态 `items`、旧 `cards`、非视频过滤和重复 BVID 去重。
- 视频详情与评论字段映射。
- 空 `result` 与 `replies` 映射为空内容。

### BilibiliProtocol（API 错误路径与 WBI 签名）

状态：已实现，归口于 `BilibiliProtocolTest`。

- `code=-101` 映射为需要登录。
- HTTP 非成功状态显示状态码。
- 畸形 JSON 显示解析错误。
- 网络异常显示统一重试提示。

## Agent 隔离测试

当前 JVM 证据为 `AgentBoundaryTest` 的 3 个测试：

- 生产包不引用 Agent。
- Agent 包不引用 data、di、feature、navigation 或 AppContainer。
- 设置项与状态中不存在 Agent 开关、端口、Token 或 Gateway 状态。

`integrations/agent-bridge` 的 6 个 stdio 测试只保护休眠代码，不属于当前产品验收。

## 构建验收命令

单域验证未明确说明不构建时一律执行 `.\scripts\test\scope.ps1 <scope> -Apk`（运行对应 Scope JVM 单测并构建 Debug APK），仅在明确说明不构建时省略 `-Apk`；完整环境配置与全量构建命令见根 [README.md](../../README.md#环境与构建)。

最终报告必须记录命令、构建类型、测试日期与未验证项。

