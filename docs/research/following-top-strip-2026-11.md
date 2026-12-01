# 关注页顶部磨砂与选中态调研

访问日期：2026-11-30。

## 结论

沿用现有背景采样，接入同版本的官方薄磨砂材质。顶部背景覆盖头像栏和右侧「全部」，主体均匀透色；底部只用 2dp 完成透明度变化，以材质与正文的对比形成边界。[1][2]

头像横向渐隐作用于头像内容，背景保持连续。头像间距、圆环内侧缝隙、纯色圆环宽度分别控制，保留头像与名称的对应关系。[3][4]

关注页的上下栏共用一次列表背景录制。页面切换期间，顶栏只采样关注列表，底栏沿用根页面采样。

## 方案比较

| 方案 | 判断 |
| --- | --- |
| Haze 官方薄磨砂材质 | 复用已有采样和缓存；材质包与现有库同为 1.7.1，本机已有依赖缓存。本轮采用 |
| Compose 内容模糊 | 直接作用于组件自身，不能独立承担背景采样；适合局部内容效果 [3] |
| 渐进模糊 | 随位置改变模糊强度，本次只需均匀模糊与窄范围透明度变化 [2] |
| 自行组合背景录制与滤镜 | 与现有库职责重复，本次没有替换采样引擎的必要 |

以官方薄磨砂预设为基础，模糊半径由 24dp 提高 30% 至 31.2dp，染色不透明度提高 20%：白昼由 0.60 至 0.72，深色由 0.65 至 0.78。基础值来自对应版本源码。[1] 保留项目原有的轻微颗粒和低版本纯色回退。底边效果强度从 0.65 向上升至 1，以上区域保持一致。

## 尺寸与颜色

以下为本次需求的落地值，尺寸单位为 dp；实际像素随设备密度换算。数值来自需求与现有布局，不是教程的通用推荐值。

| 部位 | 原值 | 调整后 |
| --- | --- | --- |
| 展开态头像栏高度（不含状态栏） | 82 | 86，底边下移 4 |
| 缩小态头像栏高度（不含状态栏） | 52 | 52，沿用原高度 |
| 顶栏与首个视频的背景留白 | 8 | 32 |
| 关注页视频卡片间距 | 6 | 8，增加 1/3 |
| 缩小态头像垂直位置 | 当前基线 | 上移 4 |
| 展开态头像外缘净间距 | 10 | 15 |
| 缩小态头像外缘净间距 | 8 | 12 |
| 头像外缘到圆环内缘的缝隙 | 约 1 | 2，按原有实际布局约束取两倍上限 |
| 纯色圆环宽度 | 2 | 20/7，约 2.86，增加 3/7 |
| 白昼选中圈 | 黑色、透明度 0.88 | 柔和深灰 `#55555B` |
| 非选中名字 | 次级文字色 | 略微向白色提亮，保留与选中名字的层级 |

原槽位宽 60，左右各留 2，圆环容器实际被限制为 56 宽；头像直径 50、圆环宽 2，内侧缝隙因此约为 1。新的圆环按头像外缘定位，扩大色带时仍保留透明缝隙。透明度图层包含头像外侧留白，使顶部圆弧在淡入期间也能完整绘制。[3] 头像本身的大小、选中时的轻微放大和名称淡出沿用原有表现。

## 选中后的横条定位

以本次和上一次选中的头像位置比较：展开态相隔至少 2 个位置、缩小态相隔至少 3 个位置时，向新选中的方向平滑跟随。这分别对应包含选中头像的 3 个、4 个计数。较近的选择只补齐被边缘遮住的部分。

定位使用 Compose 原生列表滚动，按头像身份匹配目标，等待横条滚动和尺寸变化结束后执行；后一次选择替换前一次定位请求。可见范围扣除右侧「全部」宽度，末尾留白与其一致。[6]

## UI/UX 教程与采纳

| 资料 | 要点 | 本轮应用 |
| --- | --- | --- |
| [NN/g：视觉设计五项原则][5] | 明暗、尺寸、间距共同构成视觉层级 | 用更宽的纯色圆环保持选中反馈，同时减轻纯黑的视觉重量 |
| [NN/g：邻近原则][4] | 相邻元素的距离表达分组关系 | 增加头像之间的净空，头像与名称的组内距离沿用原值 |
| [Android：Compose 图形修饰符][3] | 绘制层位移与布局占位分离；离屏合成可限定透明度遮罩的作用范围 | 上移缩小头像只影响绘制；横向间距调整布局；右侧渐隐只影响头像内容 |
| [Haze：官方材质源码][1] | 提供统一模糊、透色和不同厚度的预设 | 采用薄磨砂，避免在整条栏上叠加宽渐变带 |

深灰是结合现有中性灰和白昼背景选择的本项目色值；实际视频色彩透过磨砂后的辨识度仍需设备观感确认。

## 冷启动首滑复查（2026-12-01）

实机反馈为首屏出现后立刻拖动有卡顿，等待约两秒再滑明显改善，推迟其他页面初始化后仍可复现。当前没有首滑帧耗时记录。

头像槽原先在 200 毫秒的收放过程中逐帧改变测量宽度。现按目标形态取 65dp 或 43dp，通过 Compose 列表的位置动画横移。头像与名称仍按展开宽度测量，中心偏移随同一收放进度更新。

| 候选方案 | 适用条件与取舍 |
| --- | --- |
| Haze 自适应采样 | 现有顶栏按全分辨率计算磨砂。1.7.1 对当前带遮罩的大半径模糊支持半宽、半高采样，输入像素约为四分之一。可优先对照超时帧及 2dp 渐隐边缘的外观。[2][7] |
| Compose 原生惯性 | 关注页已直接使用 Compose Foundation 的平台惯性，只保留无状态速度缩放。AndroidX 自己处理衰减和高刷帧采样，手指拖动阶段仍需单独观察布局与绘制。[8][9] |
| MotionLayout、BlurView | MotionLayout 可表达顶栏展开与收起，现有 Compose 列表已支持头像横移。BlurView 需要原生视图采样容器，迁移前应先确认磨砂确实占用帧预算。[10][11] |
| Coil 3 | 可复用现有 OkHttp 网络栈，需迁移图片请求及缓存配置。若帧轨迹指向封面解码或纹理上传，先用相同封面与解码尺寸做对照。[12] |
| 应用 Baseline Profile | 若首次进入列表时主线程耗在类加载后的代码执行或 JIT 编译，可为启动、首次拖动与收栏生成预编译配置。[13] |

建议在同一台 120 Hz 真机上，用可分析的非调试包、相同视频和相同磁盘缓存，分别重复「首屏出现即滑」和「两秒后滑」。用 Macrobenchmark 记录超时帧占比和第 95 百分位帧超时，结合 Perfetto 分看手指拖动、收栏和松手惯性。一次只更换一个候选项。[14]

[1]: https://github.com/chrisbanes/haze/blob/1.7.1/haze-materials/src/commonMain/kotlin/dev/chrisbanes/haze/materials/HazeMaterials.kt
[2]: https://github.com/chrisbanes/haze/blob/1.7.1/haze/src/commonMain/kotlin/dev/chrisbanes/haze/HazeChild.kt
[3]: https://developer.android.com/develop/ui/compose/graphics/draw/modifiers
[4]: https://www.nngroup.com/articles/gestalt-proximity/
[5]: https://www.nngroup.com/articles/principles-visual-design/
[6]: https://developer.android.com/reference/kotlin/androidx/compose/foundation/lazy/LazyListState
[7]: https://github.com/chrisbanes/haze/blob/1.7.1/haze/src/commonMain/kotlin/dev/chrisbanes/haze/HazeEffectNode.kt
[8]: https://developer.android.com/reference/kotlin/androidx/compose/foundation/gestures/ScrollableDefaults
[9]: https://github.com/androidx/androidx/blob/androidx-main/compose/foundation/foundation/src/commonMain/kotlin/androidx/compose/foundation/gestures/Scrollable.kt
[10]: https://developer.android.com/develop/ui/views/animations/motionlayout
[11]: https://github.com/Dimezis/BlurView
[12]: https://coil-kt.github.io/coil/upgrading_to_coil3/
[13]: https://developer.android.com/topic/performance/baselineprofiles/overview
[14]: https://developer.android.com/topic/performance/benchmarking/macrobenchmark-metrics
