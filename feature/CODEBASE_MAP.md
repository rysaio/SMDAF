# feature/* MAP
src: feature/<name>/src/main/java/com/smdaf/app/feature/<name>/

RULES
- 单入口 *Entry.kt 接入 app/SmdafApp；依赖装配集中在 app/di/{AppContainer,PageViewModels}。
- feature 间禁直接依赖；跨页跳转经回调 -> app/SmdafApp -> core/navigation。
- 生命周期: PageViewModels 装配依赖；搜索输入、搜索结果、视频与作者页各自使用导航条目的 ViewModel。结果页替换关键词时复用当前条目。

NON-OBVIOUS ROUTING
- 播放内核/硬解/播控 UI/小窗在 core/playback/，不在 feature/video/（此处仅管详情、队列、评论/AI）。
- 搜索输入与历史在 SearchInputViewModel，结果页在 SearchResultsViewModel。综合与用户各自维护排序和分页；卡片与共享骨架屏在 core/ui。
- 推荐实验室(RecommendLab)在 feature/search/（算法与画像在 core/data/.../recommend/）。
- 发现页(DiscoverScreen/ViewModel)在 feature/search/，由 app/HomeRootScreen 与关注页组装为同一首页；召回与过滤在 core/data/.../recommend/DiscoverRepository。
- feature/settings/ 禁依赖 core/playback/，且严禁暴露 Agent 入口(AgentBoundaryTest)。
- 关注流/UP 分类持久化在 core/data/.../feed/，不常驻 feature/home/。

VERIFY
.\scripts\test\scope.ps1 <home|author|search|library|video|settings|login>
