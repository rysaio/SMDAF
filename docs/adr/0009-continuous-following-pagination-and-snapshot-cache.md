# 关注流可持续分页加载与二层快照缓存

状态：accepted（替代 [ADR-0006](0006-first-page-in-memory-following.md)）

## 背景

ADR-0006 将关注动态限制在首屏与进程内状态。实际使用中存在两个明显体验短板：
1. 活跃关注较多时仅看首屏会遗漏较早更新，需要向下浏览达到一定数量后平滑续载更早动态；
2. 应用冷启动重启后必须等待账号校验与关注动态网络往返，首屏空白期长，且短时间内重复进入容易重复请求。

## 决策

### 1. Source of Truth 与二层缓存

- **权威来源（Source of Truth）**：远端 B 站关注动态（`x/polymer/web-dynamic/v1/feed/all`）与关注列表（`x/relation/followings` / `whispers`）。
- **L1 进程内缓存**：`FollowingRepository` 内存状态与活跃账号 `activeUserMid`、刷新时间戳及游标，服务会话内 0ms 切换与持续翻页；受 `DEFAULT_MAX_MEMORY_VIDEOS = 300` 上限保护，防止长会话内存膨胀。
- **L2 本地持久化快照**：复用既有 Room 表 `page_state_snapshots`（[PageStateSnapshotDao](../../core/data/src/main/java/com/smdaf/app/data/local/PageStateSnapshotDao.kt)）与窄接口 `FollowingSnapshotStore`（[FollowingSnapshotStore.kt](../../core/data/src/main/java/com/smdaf/app/data/feed/FollowingSnapshotStore.kt)），持久化最近窗口（最多 `90` 条视频、`60` 位作者及一致的续载游标）。

### 2. 新鲜度、失效与 SWR 策略

- **短新鲜期（3 分钟，`DEFAULT_FRESH_TTL_MS`）**：冷启动自动刷新（`forceRefresh = false`）若命中同一账号 3 分钟内的 L1 状态或 L2 快照，直接展示并免重复打网；用户手动下拉刷新、回顶重选或刚完成登录显式传 `forceRefresh = true`，强制拉取最新数据。
- **离线/SWR 宽限期（24 小时，`DEFAULT_SNAPSHOT_TTL_MS`）**：超过 3 分钟但未满 24 小时的快照先秒出展示（`fromCache = true`），同时后台静默刷新；远端成功后覆盖并回写快照，远端失败时保留快照不清空屏幕。
- **版本与损坏自愈**：读取快照时校验 `schemaVersion`、`expiresAtEpochMillis`、`userMid` 与 JSON 结构；过期或损坏记录自动删除并回退网络拉取。

### 3. 可持续加载与触发门槛

- **触发门槛**：[FollowingScreen.kt](../../feature/home/src/main/java/com/smdaf/app/feature/home/FollowingScreen.kt) 与 [VerticalFeedList.kt](../../core/ui/src/main/java/com/smdaf/app/ui/components/VerticalFeedList.kt) 约定 `loadMoreBuffer = 12`（距尾部剩余不超过 12 条）且 `loadMoreMinVisibleIndex = 29`（至少向下浏览到第 30 条，或短列表触底）时触发续载；监听以 `(shouldTrigger, totalItemsCount)` 去重，保证随着列表增长可持续触发下一批，且首屏零滚动不偷跑第二页。
- **合并续载与游标一致性**：`loadMoreDynamicFeed` 单次最多合并 4 页以稳定补充至少 30 条新视频，遇重复 `offset` 或空页即停止；当总条数在 `90` 条持久化窗口内时同步回写最新游标，超出窗口后锁住窗口末端游标避免重启翻页跳洞；单次续载失败保留已拉取视频与游标，支持继续下滑重试。

### 4. 账号隔离、切换与退出清理

- 快照键按 `following_feed:v1:<userMid>` 隔离；检测到登录账号 `mid` 变化时先清空 L1 状态、游标与单 UP 内存缓存，再读取新账号快照。
- 退出登录（`AppContainer.clearBilibiliSession`）或检测到未登录状态时，立即清空内存状态并清理 `page_state_snapshots`，不留存前账号关注数据。

## 后果

- 冷启动与短时回访首屏显著提速，无网/弱网可先展示 24 小时内最近快照；
- 关注流支持稳定持续向下翻页，并由有界窗口与合并上限控制内存和请求量；
- 引入了快照序列化与游标一致性维护成本，需随 `FollowingRepositoryTest` 与 `UiCoreTest` 持续回归验证。
