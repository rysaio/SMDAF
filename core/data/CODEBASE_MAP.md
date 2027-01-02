# core/data MAP
src: `core/data/src/main/java/com/smdaf/app/{data,core}/`

LOCATIONS
- Room：`data/local/`（`smdaf.db`：历史/收藏/点赞/搜索、UP 分类、关注快照、播放进度、视频标签与方向缓存）；schema 在 `core/data/schemas/`；单测解耦接口 `LibraryLocalDataSource`
- DataStore：全局设置 `core/settings/SettingsStore`；推荐画像与已读 `data/recommend/`
- 凭据与会话：AI 密钥 `core/security/SecretVault`；App 授权会话 `core/security/BilibiliAppSessionStore`；网页 Cookie 走系统 `WebView CookieManager`
- B 站协议与解析：`data/bilibili/`（`BilibiliApi`、`BilibiliMappers`、`WbiSigner`、`PlaybackResolver`、`BilibiliSearchRepository`、`BilibiliAppAuth`、`BilibiliAppSearch`）
- 播放序列：`data/playlist/PlaybackQueueStore` 维护基础列表、一次性插播、编辑与当前项，输出 `activePlaylist`。
- 业务仓库与缓存：关注/UP 分类 `data/feed/`、作者 `data/author/`、片库 `data/library/`、推荐与发现 `data/recommend/`（`DiscoverRepository`、`RecommendationRepository`、`LocalNeuralRanker`、`LocalInterestGraph`、`LocalReranker`、`RecommendFeatures`、`VideoMetadataCacheStore`）、评论/AI 总结 `data/comments/` & `data/ai/`；内存缓存见 `data/bilibili/TtlLruCache`
- 测试样本：脱敏 API fixture 在 `core/data/src/test/resources/`
