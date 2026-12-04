# 架构决策记录

| ADR | 决策 | 状态 |
| --- | --- | --- |
| [0001](0001-subscription-feed-as-home.md) | 关注动态作为首页唯一内容来源 | accepted |
| [0002](0002-native-media3-playback.md) | 使用原生 Media3，不使用网页播放器 | accepted |
| [0003](0003-explicit-filtered-comments.md) | 评论显式读取并统一筛选 | accepted(frozen) |
| [0007](0007-suspend-and-isolate-agent.md) | Agent 暂停并从生产应用隔离 | accepted |
| [0008](0008-multi-module-build-and-state-ownership.md) | 按业务拆分构建模块并限定页面状态作用域 | accepted |
| [0009](0009-continuous-following-pagination-and-snapshot-cache.md) | 关注流可持续分页加载与二层快照缓存 | accepted |

ADR 只记录难以逆转、需要解释且存在真实取舍的决定。普通 UI 调整、依赖小版本变化和容易回滚的实现细节不单独建 ADR。

