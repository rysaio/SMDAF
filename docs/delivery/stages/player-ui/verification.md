# 播放器验证

## 2026-11-20 · Android 16

Android 16（API 36）Google APIs x86_64 模拟器，Media3 1.11.1，匿名播放 `BV1GJ411x7h7`。

| 检查 | 结果 |
| --- | --- |
| 首帧 | 同一播放源固定 480p AVC 和同一音轨。原逐文件播放三次为 1659、729、696 ms，分段播放为 539、516、779 ms。中位数由 729 降至 539 ms。计时从创建播放器到首帧，接口解析另计，本次为 383 ms。 |
| 独立换线 | 在测试中同时令音视频主地址连接失败，两个失败请求各出现一次，使用各自备用地址后出现首帧并进入有声轨的播放状态。 |
| 解码恢复 | 在 00:38 暂停、1.5 倍速时注入视频解码错误，播放器从 HEVC 改选 AVC，恢复首帧时位置、倍速和暂停状态一致。 |
| 控件 | 搜索框提交 BV 号直接播放。自动画质显示 480p，可手动选择 360p。全屏双击快进 10 秒，系统返回后画质、倍速和进度连续。 |
| 单手操作 | 画面右滑从 00:00 定位到 00:40，上滑进入横屏，下滑退出后仍在 00:40。首次全屏保留系统导航，未出现沉浸模式确认窗。 |
| 滑动反馈 | 仅在顶部短暂显示目标时间，提示区域上限为画面的 7.2%。斜滑保持在 00:41，双击左侧回退到 00:31。 |
| 构建 | 89 项 JVM 测试、6 项 Python 测试、Lint、Debug 和未签名 Release 构建通过。 |

每条轨道保留接口返回的完整签名地址，Media3 根据设备解码能力和带宽选轨。[PiliPlus 线路测试](https://github.com/bggRGjQaUbCoE/PiliPlus/blob/main/test/utils/cdn_url_test.dart) · [PiliPala 播放选择](https://github.com/guozhigq/pilipala/blob/main/lib/pages/video/detail/controller.dart) · [Media3 DASH](https://developer.android.com/media/media3/exoplayer/dash)

## 2026-10-31 · 扁平控件

日期：2026-10-31。工作区版本：`0.1.0-alpha.2`。工作包：`WP-PLAYER-UI`。
状态：扁平控制层与固定布局已实现，JVM、Lint、Debug 构建及控制层预览通过；真实视频操作待复验。

### 当期结论

- `PlayerView` 已关闭默认控制器，使用 Compose 扁平控件；播放/暂停、进度、时间与倍速集中在底部。
- 返回与画质随顶部控制层显示；暂停、拖动和倍速菜单展开时保持可见，播放中闲置 3 秒隐藏。
- 播放器已移出正文列表并固定在顶部，标题只在正文显示，UP 主与发布时间合为一行。
- 按用户要求实现普通扁平风格。参考实现与核验边界见
  [播放器控制层调研](../../../research/player-ui-references-2026-10.md)。

## 调研基线（实现前）

截图：`../playback-fix/evidence/20261031-emulator-playback/04-paused.png`（API 36 模拟器，Git 忽略，仅本机）。
代码路径相对 `app/src/main/java/com/smdaf/app/`。

| 问题 | 位置 | 原因 |
| --- | --- | --- |
| 画面中央显示上一个、快退 5 秒、播放、快进 15 秒、下一个 | `feature/video/player/NativeVideoPlayer.kt:159` | `useController = true`，使用 Media3 默认控制器 |
| 播放中缓冲时中央显示默认转圈 | `NativeVideoPlayer.kt:160` | `SHOW_BUFFERING_WHEN_PLAYING` |
| 底部时间和设置齿轮被 16:9 区域截断 | 默认控制器布局 | 默认布局高度超过内嵌播放器 |
| 画质角标常驻左上 | `NativeVideoPlayer.kt:167-177` | 不随控制层显隐 |
| 标题出现两次，正文标题 `headlineSmall` 占两到三行 | `feature/video/VideoScreen.kt:56-63`、`136-140` | 顶栏和正文各显示一次 |
| 播放器随内容滚出屏幕 | `VideoScreen.kt:124-133` | 播放器是 `LazyColumn` 第一项；做全屏要先移出列表 |
| 转屏后播放器重建，进度回到 0 并暂停（按代码判断，未在设备复现） | `app/src/main/AndroidManifest.xml`、`NativeVideoPlayer.kt:79-83` | 未声明 `configChanges`；ExoPlayer 和进度保存在组合 `remember` 中 |
| 没有暂停和全屏图标 | `gradle/libs.versions.toml` | 只依赖 `material-icons-core`；用自定义 `ImageVector`，不引入 extended 图标库 |
| 字号和圆角分散在各页面 | `ui/theme/Theme.kt`、`ui/components/Components.kt` | 主题只定义颜色，没有 Typography 和 Shapes |
| 底色为暖米色 `#F4F0E8` | `ui/theme/Color.kt` | 与 [视觉系统](../../../design/visual-system.md) 一致；调整前先改规范 |

## 当期范围

- 不加入弹幕、相关推荐、投屏、画质切换和分 P 选集入口：
  [播放与讨论规格](../../../product/specs/playback-and-discussion.md)、需求 F-05。
- 全屏、双击、长按倍速和拖动调节属于新增能力：先补规格和验收场景，再进入任务表
  （[交付路线](../../agent-delivery-roadmap.md) 第 8 节）。
- 改变底色或强调色要先改写 [视觉系统](../../../design/visual-system.md)；
  该规范目前规定暖色纸张背景和深青主色，不使用大面积 B 站粉。
- 依赖版本不变：Compose BOM `2025.10.01`（Compose 1.9.4）、Kotlin 2.2.21、Media3 1.11.1、minSdk 26。

## 原定实施顺序（历史）

1. 控制层重绘（不改变范围）
   - `NativeVideoPlayer.kt`：`useController = false`；删除缓冲转圈设置；`ARTWORK_DISPLAY_MODE_OFF`；
     快门层透明；`setKeepContentOnPlayerReset(true)`。
   - 新增 Compose 控制层：顶部渐变放返回和画质，底部渐变放播放/暂停、时间和进度条；
     中央只在缓冲时显示小号指示。
   - 显隐：单击切换，播放中 3 秒自动隐藏，拖动进度时保持显示；隐藏时底边保留细进度条。
   - 显隐计时和拖动位置放进纯 Kotlin 状态类，用 JVM 测试覆盖。
2. 视频页布局
   - 播放器移出 `LazyColumn` 固定在顶部；去掉 `TopAppBar`，返回按钮放进播放器顶栏，状态栏区为黑色。
     加载中和加载失败状态仍需返回入口。
   - 正文标题降到 16sp 量级并限制行数；UP 主与发布时间合为一行元信息。
3. 全屏（范围确认后）：按调研文档“转屏与全屏”实施，先加 `configChanges`，再切换 modifier。
4. 全局样式（视觉规范确认后）：`Color.kt` 调整色值，`Theme.kt` 增加 Typography 和 Shapes，
   `Components.kt` 与关注、搜索、设置、登录页改用主题值。

## 本轮取舍

| 事项 | 可选方案 | 影响 |
| --- | --- | --- |
| 控制层 | 普通扁平风格 | 黑色渐变、白色按钮、细进度条 |
| 页面主题 | 现有暖纸张底 + 深青 | 标题与播放器布局按本轮规范调整 |
| 全屏与手势 | 后续独立任务 | 先处理转屏生命周期，再扩展交互 |

## 验证方式

- JVM：`.\gradlew.bat :app:testDebugUnitTest --offline`；完整门禁 `.\scripts\test\check.ps1 -Offline`。
- 设备：`.\scripts\test\emulator.ps1 -Serial emulator-5554 -WorkPackage player-ui -Install`，
  原始记录写入本目录 `evidence/<运行>/`（Git 忽略）。
- 截图覆盖：内嵌播放、暂停、缓冲、播放失败、控制层隐藏、亮色与暗色主题，以及关注、搜索、设置页。
- 结果追加到本文。范围确认后在 [交付路线](../../agent-delivery-roadmap.md) 第 6 节登记工作包，
  并更新 [追踪表](../../traceability.md) 的 F-05 行。

## 本轮验证

命令：`gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --offline --console=plain`。
使用已有 JDK 21、SDK 36、Android CLI 与 `SMDAF_API36` 模拟器。

| 检查 | 结果 |
| --- | --- |
| JVM | 14 类、86 项，0 failures、0 errors；新增 3 项控制层状态测试 |
| Android Lint | 0 errors、8 个既有依赖版本提示 |
| Debug 构建 | `BUILD SUCCESSFUL`；`app/build/outputs/apk/debug/app-debug.apk` |
| 模拟器安装与启动 | 现有 Android CLI 覆盖安装并启动成功，序列号 `emulator-5554` |
| 控制层视觉 | Compose `PreviewActivity` 展示同一控制组件；亮色、暗色和隐藏状态截图通过，圆点与轨道共用中心线 |
| 控制层单击 | 预览页点击画面后控件隐藏，底边保留细进度，见 `03-controls-hidden.png` |
| Python 适配器 | 6 项通过 |
| 真实视频操作 | `Kotlin` 与 `Compose` 搜索均返回 HTTP 412，当前会话未进入视频详情；播放、拖动、倍速与隐藏的设备验收待可用搜索恢复 |

首轮编译发现自定义 Slider 需要 `ExperimentalMaterial3Api` 声明，补齐后上述构建通过。
现有 SDK XML 与平台目录告警保持在工具链记录中。

原生预览截图在 `evidence/20261031-flat-player/`，使用纯色背景和固定时间，验证范围为控件布局、
主题和单击显隐。Android CLI 的 `preview render` 因 Google 预览组件下载超时未运行成功，
改用 Debug 包已有的 Compose `PreviewActivity`，没有新增 Activity 或网络入口。

首次截图发现 Slider 默认布局令自绘轨道与圆点中心错开，现已将轨道、缓冲段、已播段与圆点放在同一 Canvas 中绘制。
亮色 `01-flat-light.png`、暗色 `02-flat-dark.png` 均已目视确认对齐。

JDK 默认配置：项目 `gradle.properties` 设置 `org.gradle.java.home`（盘符使用 `C\:/`），
Windows 用户级 `JAVA_HOME` 指向同一 `jdk-21.0.9.10-hotspot`。
`gradlew.bat --version --offline` 确认 Launcher 与 Daemon 均为 JDK 21；新终端和重启后的 Codex 自动继承默认值。
当前旧会话仅需从用户环境刷新一次，项目保留标准 Wrapper 入口。
修改路径后 Lint 曾复用旧报告，单独重跑 `:app:lintAnalyzeDebug --rerun :app:lintDebug` 后通过。

## 接续说明

- 工作区中未提交的改动来自播放修复和结构整理阶段，接手时不要回退。
- 调研源码副本在 `.tmp/ui-research/`（Git 忽略）：`piliplus-player/`、`player-glass/`、`simplebili-glass-official/`。
- SimpleBili、PiliPlus 玻璃版本与 BiliPai 的现有源码已补读；B 站官方客户端当前界面待核验，见调研文档补充记录。
- Bash 命令不使用 `cd`；工作目录已是仓库根，项目内路径写相对路径。
