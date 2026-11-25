# 播放器界面与控制层实现调研

访问日期：2026-10-31。

## 结论

- 本轮按用户要求实现普通扁平风格；第三方玻璃版本用于研究控制层与渲染分离，材质实现留作资料。
- 保留 `PlayerView`，设 `useController = false`，控制层用 Compose 自绘。本轮不引入新依赖。[1][2]
- 当前采用黑色渐变与白色控件。Haze、Backdrop 的依赖和视频采样限制见“玻璃材质方案”。[5][6][7]
- `media3-ui-compose` 1.11.1 会把 Compose 从 1.9.4 拉到 1.11.1，公开 API 均为 `@UnstableApi`，暂不采用。[3][4]
- PiliPlus 的控制层布局、遮罩、显隐和进度条数值可直接借鉴。弹幕、投屏、画质、选集等入口超出
  v0.1 范围，不照搬。[8]
- 全屏前要先解决转屏重建播放器的问题，见“转屏与全屏”。

PiliPlus 数值由调研代理从源码副本摘录；实施前按来源链接核对要采用的值。

## PiliPlus 播放器

版本：`bggRGjQaUbCoE/PiliPlus` main `cb17739`（2026-10-30）。数值单位为 dp/sp；“约”表示由源码数值推算。

### 控制层

| 部位 | 设计 |
| --- | --- |
| 顶栏 | 上下内边距 12；按钮 42×34、白色；返回图标 15，其余 19–20。标题只在横屏或全屏显示，单行 16sp |
| 底栏 | 外边距水平 10、垂直 12。上层进度条，再缩进左右 10、底部 7；下层按钮分左右两组，超宽时整行等比缩小 |
| 播放/暂停 | 底栏左组，42×34，图标 20；播放与暂停图标 200ms 变形 |
| 时间 | 两行等宽数字 10sp、行高 1.4：当前位置白色，总时长 `#D0D0D0` |
| 右组 | 图标按钮 35×30（全屏时宽 42），图标 22，全屏图标 24；文字按钮 13sp |
| 中央 | 不放播放按钮 |
| 遮罩 | 顶栏自下而上、底栏自上而下，透明到 `#BF000000`，铺满栏高（顶栏约 58、底栏约 79） |

### 显隐与动画

- 单击切换控制层；显示 3s 后自动隐藏，暂停时同样隐藏，拖动进度时不隐藏。
- 只有平移动画：100ms 线性，顶栏自 -100% 滑入，底栏自 +120% 滑入。

### 进度条

- 控制层内：轨道 3.5、圆头；拇指半径 7，拖动光晕半径 25（主色，alpha 80/255）。
- 颜色：底轨 `#33FFFFFF`，缓冲段为主色 40%，已播段为主色；亮色主题用 `inversePrimary`。
- 控制层隐藏时：底边贴一条细进度条，可见高度约 2。

### 手势

| 手势 | 行为与提示 |
| --- | --- |
| 方向判定 | 累计位移 \|dx\| > 3\|dy\| 为横向，\|dy\| > 3\|dx\| 为纵向 |
| 双击 | 左 1/4 快退、中 1/2 播放/暂停、右 1/4 快进，步长 10s；400ms 内连点累加，停手 400ms 后跳转 |
| 长按 | 300ms 触发 3.0 倍速，松手恢复；顶部居中胶囊 `#88000000`、圆角 16、13sp |
| 横向拖动 | 滑满全宽为 90s；胶囊显示“01:23/10:00”，12sp |
| 纵向拖动 | 左 1/3 亮度、中 1/3 全屏、右 1/3 音量；居中胶囊显示“NN%” |

### 加载、错误、结束与全屏

- 缓冲：居中圆形底（black26 径向渐变到透明），白色加载动画高 25，下方“加载中...” 12sp。
- 错误：只用 toast，3s 后自动重载。SMDAF 保留播放器内错误提示和“重试播放”。
- 结束：无结束页，播完暂停并退出全屏。
- 全屏：在详情页内把播放器高度切到整屏并隐藏系统栏；竖视频锁竖屏，其余锁横屏，退出后恢复。

### 详情页与列表

- 播放器 16:9；状态栏区纯黑。
- 简介区：左右 12、上 10；依次为 UP 行、标题、元信息、展开区和操作栏，间隔 8，操作栏高 48。
  标题 16sp 常规字重，折叠时 2 行；元信息 12sp，`outline` 色。
- 竖卡：圆角 12，封面 16:10；时长角标 black45 底、11sp 粗体、圆角 3；标题 2 行，行高 1.38。
- 横卡：封面 16:10、圆角 10，与文字间距 10；标题 `bodyMedium` 2 行，行高 1.42；下行 12sp。
- 主题：默认 Material You 动态取色；关闭后种子色 `#5CB67B`。图片圆角 10、页面边距 12、卡片间距 8。

## Media3 自绘控制层要点

依据 Media3 1.11.1 `PlayerView` 源码。[2]

- `useController = false` 会隐藏并断开默认控制器，同时 `setClickable(false)`，触摸交给 Compose。
- 关闭控制器后仍需处理：
  - 缓冲转圈：默认不显示；项目当前设为 `SHOW_BUFFERING_WHEN_PLAYING`，自绘后删除该设置。
  - 封面图：设 `ARTWORK_DISPLAY_MODE_OFF`。
  - 快门层：首帧前和重置时遮住画面；`setShutterBackgroundColor(Color.TRANSPARENT)` 可露出 Compose 占位。
  - 错误文字：未设置 `errorMessageProvider` 时不显示。
  - 字幕：`SubtitleView` 仍会渲染。
- `setKeepContentOnPlayerReset(true)`：切换备用地址或重新准备时保留最后一帧，避免黑闪。
- `setResizeMode`：内嵌用 FIT，全屏可选 ZOOM。
- 代码创建的 `PlayerView` 固定使用 SurfaceView；TextureView 只能通过 XML `app:surface_type` 指定。

## 玻璃材质方案

| 方案 | 依赖影响 | 能否模糊视频 |
| --- | --- | --- |
| `media3-ui-compose` 1.11.1 及 `-material3` | Compose BOM 拉到 `2026.05.00`（Compose 1.11.1）；公开 API 为 `@UnstableApi`，部分重载为 `@ExperimentalApi`；本机无缓存 | 不涉及 |
| Haze 2.0.1（`dev.chrisbanes.haze:haze`） | Kotlin stdlib 2.4.20、Compose Multiplatform 1.12.1；API 31 以下降级为半透明遮罩 | 不能，官方建议改用 TextureView |
| Backdrop 2.0.1（`io.github.kyant0:backdrop`） | Kotlin stdlib 2.4.10、Compose 1.12.0 | 文档未说明；采样机制相同，推断不能 |
| 自实现：`rememberGraphicsLayer` + `BlurEffect` | Compose 1.9.4 已有；仅 API 31+ 生效 | 不能，SurfaceView 不经过 Compose 绘制 |

- 视频上方：黑色渐变遮罩、半透明面板加 1dp 描边。
- 非视频区域需要真模糊时：模糊封面图（API 31+），低版本退回半透明色。
- 只有改用 TextureView 才能模糊视频，代价是功耗、帧时序、HDR 和 DRM 输出变差；Media3 推荐 SurfaceView。[1]

## 转屏与全屏

现状见 [数据、网络与播放](../architecture/data-and-playback.md) 的“原生播放”：转屏会重建 Activity 和播放器。

建议做法：

1. `MainActivity` 声明
   `android:configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden"`，
   转屏时不重建 Activity 和 SurfaceView。
2. ExoPlayer 移入 `VideoViewModel`，在 `onCleared` 释放，覆盖其他重建场景。
3. 播放器节点保持同一组合位置，只切换 modifier（`aspectRatio(16f / 9f)` 与 `fillMaxSize()`）；
   必须跨分支移动时用 `movableContentOf`，否则 `AndroidView` 会重建。
4. 进入全屏：`requestedOrientation = SCREEN_ORIENTATION_SENSOR_LANDSCAPE`；`WindowInsetsControllerCompat`
   设 `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE` 后隐藏 `systemBars()`。[9]
5. 退出全屏：恢复 `SCREEN_ORIENTATION_UNSPECIFIED` 并显示系统栏；`BackHandler(enabled = isFullscreen)`
   处理返回；`DisposableEffect` 在离开页面时恢复方向和系统栏。

## 2026-10-31 补充源码核验

本轮直接阅读已收集的副本。下表路径均相对 `.tmp/ui-research/simplebili-glass-official/`；
这些副本未附完整仓库地址与版本记录，因此结论限定为本机现有源码。

| 对照 | 可复查源码 | 实现事实与本轮采纳 |
| --- | --- | --- |
| SimpleBili | `simplebili/player_page.dart`：`build`、`_buildPlayerControlsOverlay`、`_buildProgressBar` | `Video` 使用 `NoVideoControls`，控制层独立绘制；内嵌与全屏共用同一视频节点，拖动期间保存预览位置，松手才 seek。采纳控制层分离、时间与进度同步、拖动提交时机。 |
| PiliPlus | `.tmp/ui-research/piliplus-player/lib/plugin/pl_player/widgets/bottom_control.dart`、`widgets/app_bar_ani.dart` | 进度在按钮行上方，上下渐变独立于播放器，隐藏后保留细进度；本轮采用同类布局，48dp 按钮触控区域。 |
| PiliPlus 玻璃修改版 | `pyh-piliplus/src/lib_plugin_pl_player_widgets_bottom_control.dart`、`video_glass.dart`、`pr18.txt` | 控制层可切换普通与玻璃分支；玻璃分支重画视频 `TextureLayer` 再滤镜处理。采纳视频与控件解耦；当前 SurfaceView 继续负责视频输出。PR 中的帧率为作者报告，本轮未复测。 |
| BiliPai | `bilipai/BottomBarGlassMaterialPolicy.kt`、`LiquidGlassTuning.kt` | 玻璃颜色、折射、模糊与降级策略独立成材质模型。文件针对导航底栏，播放器实现仍需单独核验；本轮保持普通扁平控件。 |
| iOS 修改分支 | `ios-forks/michaelxiao-readme.md` | README 说明 Flutter 播放业务与 iOS Liquid Glass 适配；本轮核验范围为作者说明。 |

官方实现资料：现有 Android CLI 成功读取 [Media3 PlayerView 官方文档](https://developer.android.com/media/media3/ui/playerview)，
确认 `PlayerView` 与 `PlayerControlView` 的职责及 `setPlayer` 绑定方式。
本轮查看 B 站官方网页播放器时，浏览器的受管网络策略阻止访问；官方客户端当前界面与私有实现保持待核验，
本次实现依据已有第三方源码和 Android 官方 API。

本轮交互取舍：播放中闲置 3 秒自动隐藏，暂停与拖动时保留控件；倍速菜单展开期间暂停隐藏计时。
界面采用平面渐变、细轨道与简单图标。

## 来源

1. [Android Developers：PlayerView 与 surface 类型](https://developer.android.com/media/media3/ui/playerview#surfacetype)（本轮未重新抓取）
2. [Media3 1.11.1：PlayerView.java](https://github.com/androidx/media/blob/1.11.1/libraries/ui/src/main/java/androidx/media3/ui/PlayerView.java)
3. [Media3 1.11.1：ui_compose PlayerSurface.kt](https://github.com/androidx/media/blob/1.11.1/libraries/ui_compose/src/main/java/androidx/media3/ui/compose/PlayerSurface.kt#L58-L207)、
   [ui_compose_material3 Player.kt](https://github.com/androidx/media/blob/1.11.1/libraries/ui_compose_material3/src/main/java/androidx/media3/ui/compose/material3/Player.kt#L55-L100)、
   [1.11 版本说明](https://github.com/androidx/media/blob/1.11.1/RELEASENOTES.md#L345-L378)
4. [media3-ui-compose 1.11.1 module 元数据](https://dl.google.com/android/maven2/androidx/media3/media3-ui-compose/1.11.1/media3-ui-compose-1.11.1.module)
5. [Haze：平台支持](https://chrisbanes.github.io/haze/latest/blur/platforms/)
6. [Haze：相机与视频场景](https://github.com/chrisbanes/haze/blob/main/docs/scenarios/camera.md#L32-L40)
7. [Backdrop 文档](https://kyant.gitbook.io/backdrop)、[AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)
8. [PiliPlus `cb17739`](https://github.com/bggRGjQaUbCoE/PiliPlus/tree/cb17739)：
   控制层 `lib/plugin/pl_player/widgets/app_bar_ani.dart`、`lib/plugin/pl_player/widgets/bottom_control.dart`；
   手势、显隐与全屏 `lib/plugin/pl_player/view/view.dart`、`lib/plugin/pl_player/controller.dart`；
   进度条 `lib/common/widgets/progress_bar/audio_video_progress_bar.dart`；
   详情页 `lib/pages/video/view.dart`、`lib/pages/video/introduction/ugc/view.dart`；
   卡片 `lib/common/widgets/video_card/video_card_v.dart`、`lib/common/widgets/video_card/video_card_h.dart`；
   主题 `lib/main.dart`、`lib/utils/theme_utils.dart`
9. [Android Developers：沉浸模式](https://developer.android.com/develop/ui/views/layout/immersive)、
   [运行时配置变更](https://developer.android.com/guide/topics/resources/runtime-changes)（本轮未重新抓取）
