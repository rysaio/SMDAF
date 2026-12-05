# feature/* MAP
src: feature/<name>/src/main/java/com/smdaf/app/feature/<name>/

RULES
- 单入口 *Entry.kt 接入 app/SmdafApp；依赖装配集中在 app/di/{AppContainer,PageViewModels}。
- feature 间禁直接依赖；跨页跳转经回调 -> app/SmdafApp -> core/navigation。
- 生命周期: 根 Tab 共享 ViewModel 由 PageViewModels 持有；详情页(video/author)随导航条目创建与销毁。

NON-OBVIOUS ROUTING
- 播放内核/硬解/播控 UI/小窗在 core/playback/，不在 feature/video/（此处仅管详情、队列、评论/AI）。
- 推荐实验室(RecommendLab)在 feature/search/（算法与画像在 core/data/.../recommend/）。
- 发现页(DiscoverScreen/ViewModel)在 feature/search/，由 app/HomeRootScreen 与关注页组装为同一首页；召回与过滤在 core/data/.../recommend/DiscoverRepository。
- feature/settings/ 禁依赖 core/playback/，且严禁暴露 Agent 入口(AgentBoundaryTest)。
- 关注流/UP 分类持久化在 core/data/.../feed/，不常驻 feature/home/。

VERIFY
.\scripts\test\scope.ps1 <home|author|search|library|video|settings|login>
