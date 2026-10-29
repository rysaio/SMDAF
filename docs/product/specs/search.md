# 主动搜索规格

状态：ready  
版本：0.1  
来源：[需求规格](../requirements.md)、[用户旅程](../journeys.md)、[行为与数据工作包](../../delivery/roadmap-details/behavior-and-data.md)

## 用户结果

用户主动输入并提交关键词后看到视频搜索结果。输入本身不触发请求，结果中不出现联盟推广、热搜或相关推荐。

## 覆盖需求

- F-04：主动搜索视频。
- N-01：不引入推荐与推广结果。
- N-05：空输入、异常和取消竞态有稳定状态。

## 非目标

- 不提供自动补全、搜索建议、热搜、排行榜或直播结果。
- 不根据滚动或停留时间自动发起新搜索。
- 不为联盟推广结果提供单独展示或过滤开关。

## 验收场景

### AC-SE-01 输入不触发请求

- 类型：主流程
- Given：搜索页初始为空。
- When：用户修改输入框文本但未提交。
- Then：搜索请求次数为 0，页面保持未搜索状态。
- 证据：`SearchViewModelTest.typing does not request search`。

### AC-SE-02 空关键词不提交

- 类型：边界
- Given：用户输入空白字符。
- When：用户提交搜索。
- Then：不调用搜索服务，显示关键词输入提示，`hasSearched=false`。
- 证据：`SearchViewModelTest.blank query remains unsubmitted`。

### AC-SE-03 提交后进入加载并显示结果

- 类型：主流程
- Given：用户输入前后带空格的关键词。
- When：用户提交搜索。
- Then：请求使用 trim 后关键词；页面依次进入加载和结果状态；提交关键词保持可观察。
- 证据：`SearchViewModelTest.submits trimmed query and exposes loading`。

### AC-SE-04 空结果是已完成搜索

- 类型：异常
- Given：搜索请求成功但没有视频。
- When：请求完成。
- Then：`hasSearched=true`、列表为空、加载结束且不显示错误。
- 证据：`SearchViewModelTest.empty result remains a completed search`。

### AC-SE-05 失败保留查询并允许再次提交

- 类型：异常
- Given：用户已提交非空关键词。
- When：搜索服务失败。
- Then：提交关键词保留，列表为空，加载结束并显示可行动错误；用户可以再次提交。
- 证据：`SearchViewModelTest.failed search keeps query and exposes error`。

### AC-SE-06 新请求隔离旧结果

- 类型：边界
- Given：第一次搜索仍在进行。
- When：用户提交第二个关键词，旧请求随后完成或取消。
- Then：旧结果和取消异常都不能覆盖新查询状态。
- 证据：`SearchViewModelTest.new search replaces result from older request`、`SearchViewModelTest.cancelling a running search does not write an error`。

### AC-SE-07 过滤联盟推广与页面标记

- 类型：安全
- Given：搜索结果包含普通视频、`is_union_video=1`、HTML 标题、协议相对封面和缺失 BVID 的条目。
- When：响应映射为领域视频。
- Then：联盟结果和缺 BVID 条目被丢弃；标题清除 HTML；封面规范化为 HTTPS。
- 证据：`BilibiliMapperTest.filters union and malformed search results` 与
  `search-mixed.json` fixture。

