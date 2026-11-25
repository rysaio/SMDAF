# 账号与关注规格

状态：ready  
版本：0.1  
来源：[需求规格](../requirements.md)、[用户旅程](../journeys.md)、[ADR-0006](../../adr/0006-first-page-in-memory-following.md)

## 用户结果

用户通过哔哩哔哩网页完成登录后，可以手动刷新并查看关注账号的视频更新；退出账号后，关注列表和登录展示立即清空。

## 覆盖需求

- F-01：通过 WebView 登录哔哩哔哩。
- F-02：首页显示关注账号的视频更新。
- F-03：手动刷新关注更新。
- N-01：不引入算法推荐内容。
- N-05：登录和关注流失败可以解释。
- N-08：构建与接口版本固定。

## 非目标

- 不遍历关注列表逐页拼装动态。
- 不提供分页、无限滚动或持久化离线关注列表。
- 不展示热门、直播、分区、相关推荐或登录失效后的推荐兜底。

## 验收场景

### AC-AF-01 登录后进入关注首页

- 类型：主流程
- Given：应用未登录，设备可访问哔哩哔哩登录页。
- When：用户完成 WebView 登录并返回首页。
- Then：系统重新检查登录状态；首页显示账号名并刷新关注视频；密码不进入应用偏好或日志。
- 证据：`LoginUrlPolicyTest`；模拟器 WebView 流程待验。

### AC-AF-02 只显示关注动态中的视频

- 类型：主流程
- Given：账号已登录，关注动态包含视频、非视频动态、重复视频和推荐附加字段。
- When：首页加载第一页关注动态。
- Then：每个 BVID 最多出现一次；非视频和推荐字段不进入领域模型；不请求首页推荐、热门或直播端点。
- 证据：`HomeViewModelTest.logged in account refreshes following feed`、
  `BilibiliMapperTest.keeps only unique videos in current and legacy following shapes`；
  模拟器网络断言待验。

### AC-AF-03 空关注流与失败可解释

- 类型：异常
- Given：账号已登录。
- When：关注动态返回空列表或请求失败。
- Then：空列表显示已登录空状态；失败不伪装成空成功；已有视频在刷新失败时保留。
- 证据：`HomeViewModelTest` 的空关注流、账号检查失败、关注刷新失败保留列表与
  失败后重试场景；`BilibiliApiTest` 覆盖登录失效、HTTP、解析和网络错误。

### AC-AF-04 重复刷新保持单请求

- 类型：边界
- Given：首次账号检查或关注刷新仍在进行。
- When：用户连续触发刷新。
- Then：同一时刻最多有一个账号检查和一个关注刷新；正在加载的状态保持稳定。
- 证据：`HomeViewModelTest.refresh while account check is running does not overlap`。

### AC-AF-05 退出后跨页面清空会话

- 类型：主流程
- Given：用户已登录，首页已有视频。
- When：用户在设置页退出账号并返回首页。
- Then：登录状态和账号名为空，关注视频立即清空；迟到的旧账号响应不能恢复登录。
- 证据：`HomeViewModelTest.session clear immediately resets home state`、`HomeViewModelTest.account result finishing after session clear cannot restore login`、`SettingsViewModelTest.logout clears session and local account state`；Cookie 清理设备验收待补。

### AC-AF-06 限制登录导航域名

- 类型：安全
- Given：登录 WebView 正在运行。
- When：页面尝试打开外部域名、HTTP 页面、文件地址或本机地址。
- Then：导航被拒绝；只允许预期的哔哩哔哩 HTTPS 页面。
- 证据：`LoginUrlPolicyTest.allows bilibili https pages`、`LoginUrlPolicyTest.blocks external insecure and local pages`。

