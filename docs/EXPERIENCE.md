# 开发经验记录（SMDAF）

只记踩实过的坑与验证有效的做法，后续迭代直接照做，避免走回头路。

## 1. 视频页转场与路由：用原生 `OverlayScene` + 独立画布，远离全站 `SharedTransitionLayout`

- **不要全站包 `SharedTransitionLayout`**：它会把 `LookaheadScope` 双遍测量带给整个信息流；搭配 `RemeasureToBounds` 在重列表上极易折叠顿挫。
- **底层保活靠 Navigation 3 原生 `OverlayScene`**：视频页以覆层叠加在底层页面之上，底层列表、`RootBottomBar` 和 `HazeState` 全程不销毁，自然消除返回时顶栏重刷闪烁和底栏延迟弹出。
- **封面与播放画布分离渲染**：点击横版卡片时用非响应式对象采一次 `boundsInRoot()`，视频页用独立画布按纯 GPU `graphicsLayer`（平移/缩放/圆角）+ `clipRect`（底边详情展开）驱动，动画全程零 `LazyColumn` 重测；顶部状态栏底条全程保持纯黑无延伸/无渐变动画，底层页面随展开进度柔和渐消。
- **到位后再显现与列表直切**：无论直接播放还是封面模式，媒体与封面均提前加载但严格等待画布落位后再自黑底显现；播放列表/合集内部切换通过 `replaceTopVideo` 携带 `skipExpandAnimation = true` 直接进入稳态，无需展开过渡动画。
- **缩放下的圆角补偿**：给被 `scaleX/scaleY` 缩小的节点裁切 `RoundedCornerShape` 时，圆角会被一起缩小；按 `targetDp / min(scaleX, scaleY)` 反算可保证视觉圆角一致。
- **缓动曲线与提前释放触控**：
  - 避免强前冲曲线（容易 100ms 瞬移显得太快），用接近均速 + 收尾轻缓冲（展开 `400ms` / 关闭 `420ms`）观感最顺。
  - 展开/关闭中途短暂拦截触控防误触；关闭尾段优先于收缩结束提前释放触控透传底层，并在 `AppNavigator` 标记“关闭中栈顶视频”，允许用户在收尾前直接滚动或点开新页面而不会残留旧路由。
- **悬浮 MiniPlayer**：直接复用 `ActivePlaybackHost.movablePlayerSurface`（`movableContentOf`），与关闭落位共用同一矩形计算公式实现 0px 无缝交接；自由拖动仅做安全区限幅（不吸边）、保持界面极简（无进度条）；MiniPlayer 展开与全屏切换复用同视频健康流与单一画布槽位，播放中元数据改写 `playlistMetadata` 避免重载卡顿；视频页跳转新视频时先静音旧视频并保持画面播放直至新画布覆盖到位再切源。

## 2. Haze 微透模糊与顶栏收缩：布局恒定、状态上提

- **`hazeSource` 与 `hazeEffect` 严格兄弟隔离**，且将 `HazeState` 与折叠状态托管在路由宿主之上，不随页面切换重建。
- **顶栏收缩不改布局尺寸**：用 `derivedStateOf` 在越过滚动阈值时触发一次离散布尔翻转，所有位移、缩放和淡出延后到 `Modifier.graphicsLayer` 绘制阶段读取，零重排、零 Haze 缓冲重建。

## 3. 保高清晰度前提下的加载提速：先抓网络隔离与 B 站上游 RTT

- **Coil 图片必须用独立无 Cookie 的 `OkHttpClient`**：
  - 千万不要让图床复用带 `WebView CookieManager` 的业务 `OkHttpClient`——否则每张封面/头像都会触发 WebView Binder IPC，且默认的 `maxRequestsPerHost = 5` 会被屏外预加载直接堵死，同时拖慢业务 API。
  - 独立无 Cookie 客户端 + 提高单域名并发（如 `16`）+ 连接池保活，在不牺牲分辨率的情况下加载立刻提速。
- **详情页封面复用列表同口径高清 WebP**：不要绕过缓存直接拉未缩放的原始 JPG/PNG 大图（动辄数 MB）。
- **吃透 B 站上游接口减少 RTT**：
  - 视频页优先走 `x/web-interface/view/detail`，单次 RTT 同时拿齐 `View + Related + Tags + Card.following`（4 次请求合 1 次，遇风控自动回退 `x/web-interface/view`）。
  - 播放地址在 WBI 密钥就绪时优先走现代 `x/player/wbi/playurl`（配合视频页 `Referer`，避免旧接口降速降档，失败自动回退）。
  - 作者资料、粉丝统计、投稿与关注态改并发拉取（3 RTT → 1 RTT）；WBI / `buvid3` 初始化加锁去重，避免冷启动并发风暴。
  - 推荐区做两段式呈现：先用 `view/detail` 已拿到的关联视频 0ms 出首屏，二阶段多路 WBI 召回限时（`1.8s`）补强，且跳过未缓存 UP 的额外资料接口。
- **不自动播放时的预缓冲节奏**：不要一进页就立刻和首屏抢带宽，也不要死等点击播放；延后约 `480ms`（等展开动画与首屏数据落定）自动在后台起 ExoPlayer 预缓冲，用户提前点播则 0ms 立即接管。

## 4. 交互手感与边界纪律

- **复用成熟库**：列表继承 Compose 原生滚动行为。排查卡顿时优先检查重复测量与重排。
- **纯竖向列表加水平防误触**：在 `PointerEventPass.Initial` 消费超过 `touchSlop` 的纯横向拖动，避免左右滑被列表项识别成误点击。
- **全屏观看降噪**：非控件呼出态下，全屏播放器隐藏底部常驻细进度条。
