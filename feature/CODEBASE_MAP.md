# feature/* MAP
src: `feature/<name>/src/main/java/com/smdaf/app/feature/<name>/`

LOCATIONS
- 通用结构：各 feature 以 `*Entry.kt` 接入 `app/SmdafApp`，实际页面与逻辑在 `*Screen.kt` / `*ViewModel.kt`，依赖装配在 `app/di/{AppContainer,PageViewModels}`
- `feature/video/`：视频详情、合集顺序与续播分派(`PlaybackContinuation`)、评论/AI；播放序列在 `core/data/`，播放内核/硬解/播控 UI/小窗在 `core/playback/`
- `feature/search/`：搜索输入(`SearchInputViewModel`)、结果(`SearchResultsViewModel`)、发现页(`DiscoverScreen`/`ViewModel`，与关注页在 `app/ui/HomeRootScreen` 组装)、推荐实验室(`RecommendLab`)；推荐算法与画像在 `core/data/.../recommend/`
- `feature/home/`：关注页与全部订阅 UI；关注流与 UP 分类持久化在 `core/data/.../feed/`
- `feature/library/`：我的页、收藏夹与历史见 `LibraryScreen` 和 `LibrarySubPages`。独立下载页 `DownloadsEntry` 与合集共用 `CollectionVideoPage`，列表由 `PageViewModels` 接入 `PlaybackRuntime.downloads`。
- 公共列表卡片与骨架屏：在 `core/ui/`
