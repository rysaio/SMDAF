# 播放与讨论规格

状态：ready  
版本：0.1  
来源：[需求规格](../requirements.md)、[ADR-0002](../../adr/0002-native-media3-playback.md)、[ADR-0003](../../adr/0003-explicit-filtered-comments.md)

## 用户结果

用户可以在原生播放器中观看可用视频，并通过明确操作加载经过本地筛选的评论。打开视频不会自动请求评论，也不会加载弹幕或相关推荐。

进入视频时按视频和分 P 恢复本机断点，首次观看或上次播完从头开始。自动播放直接起播；手动播放在封面显示期间预缓冲，点击后显示视频画面。

## 覆盖需求

- F-05：使用 Media3 原生播放。
- F-06：评论默认隐藏且不预取。
- F-07：手动查看筛选后的评论。
- F-08：显式调用 AI 提炼。
- F-09：配置 OpenAI 兼容服务。
- N-01：不展示相关推荐。
- N-02：评论最少加载。
- N-04：媒体与 API 使用安全传输。
- N-05：详情、播放、评论和 AI 失败可解释。
- N-09：展示和 AI 输入只包含筛选后评论。

## 非目标

- 不加载弹幕或相关推荐。
- 不自动打开网页播放器作为失败兜底。
- 多分 P 选择留待后续版本。
- 不把未筛选评论发送给 AI。

## 验收场景

### AC-PD-01 打开视频不加载评论

- 类型：安全
- Given：视频详情和播放源可用。
- When：用户打开视频并开始播放。
- Then：页面展示详情和播放器；评论服务调用次数为 0；不出现弹幕或相关推荐请求。
- 证据：`VideoViewModelTest.opening video loads detail and playback without comments`；模拟器网络断言待补。

### AC-PD-02 自动与手动画质

- 类型：主流程
- Given：响应包含多个 DASH 编码、视频高度和音频带宽。
- When：解析播放源。
- Then：Media3 根据设备能力和带宽选择音视频，画质菜单列出支持的档位。切换画质保留进度和倍速。缺少分段索引时使用兼容播放路径。
- 证据：`PlaybackSelectorTest` 与[模拟器播放验证](../../delivery/stages/player-ui/verification.md)。

### AC-PD-03 回退渐进流并拒绝不安全 URL

- 类型：边界
- Given：DASH 无可用视频，或媒体地址为 HTTP、非 HTTPS、私有主机、缺失地址。
- When：解析播放源。
- Then：可用 durl 作为回退；不可用 DASH 条目被跳过；私有或非法目标被拒绝；无源时返回清晰错误。
- 证据：`PlaybackSelectorTest` 的 DASH 回退、渐进流、URL 升级/拒绝和无源测试。

### AC-PD-04 详情或播放失败保留可解释状态

- 类型：异常
- Given：视频详情失败，或详情成功但播放源失败。
- When：用户打开视频。
- Then：详情失败时不解析播放；播放失败时保留详情；评论服务均不被调用；页面不跳转网页播放器。
- 证据：`VideoViewModelTest.detail failure stops playback and comments`、
  `VideoViewModelTest.playback failure keeps detail and skips comments`；设备限制提示待验。
- 媒体失败时显示实际 HTTP 状态、网络或解码类别；音视频独立尝试备用地址。
  “重试播放”重新解析地址，保留详情和已加载讨论。
- 重试证据：`CdnRoutesTest`、
  `VideoViewModelTest.playback retry refreshes url once and preserves loaded comments`；
  模拟器记录见[播放验证](../../delivery/stages/playback-fix/verification.md)。

### AC-PD-05 点击讨论后才加载并筛选

- 类型：主流程
- Given：视频详情已加载，评论尚未请求。
- When：用户首次点击“讨论”。
- Then：评论服务恰好调用一次；页面展示保留评论、原始数量和丢弃原因计数；被筛除文本不展示。
- 证据：`VideoViewModelTest.comments load once and expose counts`、`CommentQualityFilterTest`。

### AC-PD-06 空评论复用与失败重试

- 类型：边界
- Given：评论成功返回空结果或请求失败。
- When：用户收起后重新展开，或明确重试。
- Then：成功空结果在本次 ViewModel 生命周期内复用；失败保留错误并允许显式重试；加载中重复点击不产生重叠请求。
- 证据：`VideoViewModelTest.empty comments stay loaded after collapse and reopen`、`clicking while comments load keeps one request and visible state`、`failed comments remain retryable`。

### AC-PD-07 AI 只接收筛选后评论

- 类型：安全
- Given：用户已配置 AI 服务，评论中同时包含保留项和筛除项。
- When：用户显式点击提炼讨论。
- Then：先抓取并筛选评论；请求只含视频标题、关注点、序号、点赞数与保留评论文本；筛除文本不出现在请求体。
- 证据：`AiCommentSummarizerTest.request contains selected comments and returns text content`。

### AC-PD-08 AI 配置与错误边界

- 类型：异常
- Given：AI 地址、模型或 Key 缺失，评论为空，服务返回 HTTP 错误或畸形 JSON。
- When：请求提炼讨论。
- Then：缺少配置或无可提炼内容时不发网络请求；服务错误和畸形响应返回稳定可读消息；Key 不出现在错误或日志中。
- 证据：`AiCommentSummarizerTest` 的配置缺失、空评论、HTTP 错误与畸形响应测试；
  `VideoViewModelTest.duplicate summarize keeps one request`。

### AC-PD-09 扁平播放控制与显隐

- 类型：主流程
- Given：视频已准备就绪。
- When：用户单击画面、点击底部播放/暂停、拖动进度或选择倍速。
- Then：单击切换控制层；播放中闲置 3 秒隐藏；暂停、拖动和倍速菜单展开时保持可见。
  底部显示播放/暂停、时间、倍速与细进度，隐藏后底边保留 2dp 进度；中央在缓冲时显示小号指示。
  拖动目标限制在有效时长内，松手才跳转；播放结束后底部按钮可重新播放。
- 证据：`PlayerControlsStateTest` 覆盖显隐、拖动边界与松手状态；界面操作见
  [播放器阶段验证](../../delivery/stages/player-ui/verification.md)。

### AC-PD-10 播放器固定与返回

- 类型：主流程
- Given：视频详情已加载或正在加载、失败。
- When：用户滚动详情、展开讨论或返回上一页。
- Then：播放器固定在顶部，正文独立滚动；返回按钮位于播放器顶栏，加载与失败时仍可操作。
  页面仅在正文展示标题，UP 主与发布时间共用一行。
- 进入全屏时隐藏正文，返回键先退出全屏。全屏与内嵌共用进度、倍速和播放状态。画面两侧双击快退或快进 10 秒，中间双击暂停或继续。
- 横滑预览时间，松手提交。上滑进入全屏，下滑退出，斜滑与系统返回边缘不触发播放跳转。临时时间提示限制在画面顶部的小区域内。
- 证据：[播放器阶段验证](../../delivery/stages/player-ui/verification.md)。

