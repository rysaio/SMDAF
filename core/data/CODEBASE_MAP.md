# core/data MAP
src: core/data/src/main/java/com/smdaf/app/{data,core}/

OWNERSHIP
- Room(data/local/, smdaf.db v2): 历史/收藏/点赞/搜索、UP 分类与进度；改表须写无损 Migration 并导出 schema 到 core/data/schemas/。
- DataStore: 全局偏好(core/settings/)、推荐画像(data/recommend/)，须保留损坏恢复。
- 凭据与流: AI 密钥存 Keystore(SecretVault，AgentBoundaryTest 禁新增非生产 key)；B 站 Cookie 走 WebView CookieManager；流 URL 仅驻内存。
- 选流边界: data/bilibili/ 仅做接口、WBI 签名、响应映射与原始流解析；硬解检测与最终选轨在 core/playback/。

GOTCHAS
- BilibiliMappers 主动剥离推广/广告/相关推荐字段，禁止回流。
- BilibiliSearchRepository 提供综合与用户搜索，优先 Web WBI，自动回退至 App 签名 REST（App gRPC 默认关闭，保留开关与底层实现）；内置通道熔断、45s LRU 缓存与并发请求合并，关注提示汇入 AuthorRepository。
- DiscoverRepository 默认优先走 Web WBI 首页推荐流（自动兜底 B 站 App 端 `x/v2/feed/index`，带预取缓冲）；设置开启「应用推送」后切为官方号与限定词多路召回，过滤/去重/打分在 data/recommend/。
- 本地存储经 LibraryLocalDataSource 接口解耦以支持纯 JVM 单测；脱敏 API fixture 在 core/data/src/test/resources/。

VERIFY
.\scripts\test\scope.ps1 bilibili,home,library,discussion
