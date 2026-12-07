# core/data MAP
src: core/data/src/main/java/com/smdaf/app/{data,core}/

OWNERSHIP
- Room(data/local/, smdaf.db v2): 历史/收藏/点赞/搜索、UP 分类与进度；改表须写无损 Migration 并导出 schema 到 core/data/schemas/。
- DataStore: 全局偏好(core/settings/)、推荐画像(data/recommend/)，须保留损坏恢复。
- 凭据与流: AI 密钥存 Keystore(SecretVault，AgentBoundaryTest 禁新增非生产 key)；B 站 Cookie 走 WebView CookieManager；流 URL 仅驻内存。
- 选流边界: data/bilibili/ 仅做接口、WBI 签名、响应映射与原始流解析；硬解检测与最终选轨在 core/playback/。

GOTCHAS
- BilibiliMappers 主动剥离推广/广告/相关推荐字段，禁止回流。
- BilibiliSearchRepository 提供综合与用户搜索，优先 App gRPC，回退至 App REST、Web WBI。分页沿用服务端游标或页码，关注提示汇入 AuthorRepository。
- DiscoverRepository 走官方号空间投稿与限定主题词搜索，搜索召回复用 BilibiliSearchRepository。质量过滤规则与离线蒸馏模型在 data/recommend/。
- 本地存储经 LibraryLocalDataSource 接口解耦以支持纯 JVM 单测；脱敏 API fixture 在 core/data/src/test/resources/。

VERIFY
.\scripts\test\scope.ps1 bilibili,home,library,discussion
