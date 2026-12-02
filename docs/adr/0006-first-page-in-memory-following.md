# v0.1 只保留关注流首屏与进程内状态

状态：superseded by [ADR-0009](0009-continuous-following-pagination-and-snapshot-cache.md)

v0.1 只请求关注动态第一页，不提供追加分页或无限下滑；`FollowingRepository` 只在进程内保存当前列表，退出账号时清空，不持久化离线缓存。响应中的 `hasMore` 和 `nextOffset` 只作为首屏元数据，仓库不提供连续加载行为。

## 考虑过的方案

- 接入分页和无限下滑：能增加内容量，但会把订阅收件箱变成连续消费流。
- 建立持久化关注缓存：可减少重复请求，但需要新的失效、账号切换和退出清理规则。
- 首屏加进程内状态：集中验证订阅语义和核心观看闭环，缓存与分页独立评估。

## 后果

应用重启后需要重新获取关注更新，用户不能浏览更早页面。后续引入分页或缓存时，必须另立 ADR，明确 source of truth、登录切换、失效和退出清理语义，不通过既有字段隐式开启。该限制已由 [ADR-0009](0009-continuous-following-pagination-and-snapshot-cache.md) 替代。
