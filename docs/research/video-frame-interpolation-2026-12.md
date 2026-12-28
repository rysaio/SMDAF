# Android 视频补帧技术路线调研

调研日期：2026-12-26。

## 目标与边界

SMDAF 面向 Snapdragon 8 Elite Gen 5（SM8850）及性能更高的 Android 设备。8 Elite Gen 5
与前代 Snapdragon 8 Elite（SM8750）是不同平台；涉及 QNN、NPU 或性能预算时，需要写明
具体型号，不能用“8 Elite”同时指代两者。

目标是提高普通视频的运动流畅度和运动清晰度，优先利用 Adreno、Hexagon 和硬件视频编解码器。
可以接受播放前或后台预处理一段时间的帧，画质和可持续吞吐优先于零等待启动。

当前 `core/memc` 是 OpenGL ES 光流补帧，Media3 输出、GPU 计算与合成均由现有播放链路管理。
`core/vfi` 独立实现 AI 补帧，按视频启用。

补高帧率和去运动模糊是两项能力。插帧生成新的时间点；运动模糊来自原始曝光或合成重影，
需要专门的清晰度处理。离线边缘测试中，当前光流方案在快速移动时出现叠影，因此 AI 补帧的
评价不能只看输出帧率。

## 框架选择

| 方案 | 适合承担的工作 | 现状 | 研究优先级 |
| --- | --- | --- | --- |
| NCNN + Vulkan | RIFE 等神经网络在 Adreno 上执行，以及 GPU 图像变形、合成 | 已有面向 RIFE 的 Vulkan 参考实现 | 建立可运行基线 |
| ONNX Runtime + QNN | 将 ONNX 插帧模型映射到 Hexagon | QNN 执行提供程序列出 `GridSample` 等算子，仍需验证完整模型和量化精度 | 验证完整图在 NPU 的执行比例 |
| Qualcomm QNN 原生 | 针对 SM8850 编译、运行和优化算子 | 控制力最强，模型转换、内存管理和版本维护成本最高 | 取得基线后定向优化 |
| LiteRT + QNN | CompiledModel、AOT 编译与 QNN HTP 执行 | 官方支持目标平台；当前文档未列 `GridSample`，可以拆解或扩展算子 | 与原生 QNN 并行验证 |
| MNN | Vulkan/OpenCL GPU、QNN 等后端 | 多后端有价值，尚未验证 RIFE 光流路径的完整性和性能 | 保留备选 |

评分高低只代表当前证据和试验成本，不是最终采用结论。模型算子未被某一套件的文档列出，
可以通过基础算子组合、图改写、自定义算子或 GPU/NPU 分布式执行继续探索。需要区分转换成功、
模型能运行、执行落到 NPU 和端到端速度达标。

## 首选神经网络路线

以 **nihui RIFE 4.6 + ncnn Vulkan** 为复现基准，优先用 4.25 Lite 测量分段预处理。
默认按片源选择 24→48、23.976→47.952、30→60fps。模型只需要图像和时间，
后续可以沿用 H.264 软解，也可以接入其他能提供画面的解码器。

主推理流程、着色器和 4.6 权重取自 [nihui 原版 20221029](https://github.com/nihui/rife-ncnn-vulkan/tree/a7532fc3f9f8f008cd6eecd6f2ffe2a9698e0cf7)。
参考 [k4yt3x 分支](https://github.com/k4yt3x/librife-ncnn-vulkan/tree/f1de3a97c49e1bed4a625aa8eef92586a4871e74)
处理对齐，复用其 Warp 兼容实现和两个 4.25 模型，链接 [ncnn Android Vulkan 20261020](https://github.com/Tencent/ncnn/releases/tag/20261020)。
4.6、4.25、4.25 Lite 分别按 32、64、128 补齐宽高，输出裁回原始尺寸。
目标时刻在两帧间的相对位置为 `(目标 PTS - 前帧 PTS) / (后帧 PTS - 前帧 PTS)`。

### Android 连续视频复现

[实验入口](../../scripts/research/rife.ps1)在 Android 上依次执行 H.264 软解、libswscale 转 RGB24、
RIFE 插帧和 RGB24 输出。按首帧 PTS 加输出序号计算时刻，重合处复用原帧，处理到最后一个输入 PTS。
当前范围为固定尺寸 SDR 短片，独立于正式播放器。

以下为早期固定 60fps 的结果，现可用 `-Fps 60` 复查。

| API 36 模拟器 | 输入 | 60fps 输出 | 验证结果 |
| --- | --- | --- | --- |
| x86_64 | 24fps，13 帧 | 7 张原帧 + 24 张生成帧 | 三个模型的 CPU 和 Vulkan 均通过，最大中心误差 0.600 像素 |
| ARM64 转译 | 30fps，16 帧 | 16 张原帧 + 15 张生成帧 | 同上，最大中心误差 0.951 像素 |

两组样片为 158×86 匀速平移圆形，首尾时间戳相隔 0.5 秒，含首尾共 31 个采样点。
另测 206×114、24fps、含 16 张 B 帧的 25 帧短片，三个模型均在 Vulkan 输出 61 帧，其中 48 帧为生成帧。
模拟器使用宿主 RTX 4050 Laptop GPU，结果仅验证功能。armeabi-v7a 仅完成构建。SM8850 持续播放能力待测。

沿用下文软解环境，另需 Python 3、Git 和支持 libx264 的 FFmpeg。首次运行将上游源码、模型和 ncnn 缓存在
`tmp/vfi/`。验证脚本可用 `--ffmpeg` 指定可执行文件，按连接设备选择 ABI。

```powershell
python scripts/research/verify_rife.py --abi x86_64 --fps 24
python scripts/research/verify_rife.py --abi arm64-v8a --fps 30
./scripts/research/rife.ps1 -Video ./tmp/sample.mp4 -Model 4.6,4.25,4.25-lite -Backend vulkan
```

输出位于 `tmp/vfi/rife/<ABI>/`。CSV 记录微秒 PTS、尺寸、相对时刻和推理调用耗时，`t=1` 表示复用原帧。
RGB 文件每帧占宽 × 高 × 3 字节。设备端运行后清除输入视频与原始画面，保留模型和运行库。

### 720p 与 1080p

在同一模拟器上，用横向移动的 H.264 SDR 测试图输入 7 张原帧，每组生成 6 张中间帧。
下表为去掉首张后的 5 次插帧耗时中位数，包含图像上传、推理、合成和回读。
样本量只够检查执行路径，实机选型还需长片测试。

| 模型与输出 | 原版完整推理 | 原尺寸预测后单独合成 | 预测宽高减半 | 预测宽高各取 1/4 |
| --- | ---: | ---: | ---: | ---: |
| 4.6，720p | 213 ms | 134 ms | 100 ms | 93 ms |
| 4.6，1080p | 352 ms | 222 ms | 127 ms | 124 ms |
| 4.25 Lite，720p | 337 ms | 212 ms | 157 ms | 170 ms |
| 4.25 Lite，1080p | 501 ms | 317 ms | 196 ms | 223 ms |

`-MotionDivisor 0` 走原版。取 1 至 4 时，[Vulkan 路径](../../core/vfi/src/main/cpp/rife_motion.cpp)
用缩小后的图像预测双向运动和融合权重，按位移比例采样两张原图。取 1 时与原版输出的平均
绝对通道差小于 0.001（满值 255）。1080p 的 4.6 在 2 和 4 之间仅差约 3 ms，优先试 2，
运动边界、细字和切镜需要另外检查。

### 分段预处理和起播

用 `-Prepare` 启用 Android MediaCodec AVC 编码。编码线程与 ncnn 推理并行，队列最多保留两帧，
复用生成帧缓冲。每段独立封装 MP4，尾段按视频轨时长补足最后一帧。目前仅生成视频轨。
设备端实验会保留整条视频的分段，脚本拉回后清理。

```powershell
$index = ./scripts/research/rife.ps1 -Video ./tmp/sample.mp4 -Model 4.25-lite -MotionDivisor 4 -Prepare
python scripts/research/verify_rife_cache.py $index
```

[帧率选择](../../core/vfi/src/main/cpp/output_cadence.h)按片源帧率和全局输出序号计算时间戳。
24fps 每段 48 帧，24000/1001 每段 48 帧、时长 1001 ms。其余片源默认 60fps。
`-Fps` 可指定整数目标帧率，`-SerialEncode` 用于串行编码对照。

[预处理时钟](../../core/vfi/src/main/cpp/preparation_clock.h)以 1 倍速和视频总时长估算起播时间。
先收集两个完整段，排除首段的模型加载，按最近三段最慢耗时增加 10% 做预测，每段留出 150 ms。
候选起播时间随新段完成修正。片长未知时实验等待完整输出。索引中的 `ready_us` 是完成封装的时间，
`launch_us` 是当时预计起播时间，均从预处理开始计时。事后可用各段“就绪时间减播放起点”的最大值
核对最早连续播放时间，普通网络缓存时长单独统计。

### 4.25 Lite 分段验证

API 36 x86_64 模拟器，RTX 4050 Laptop GPU，720p SDR 平移测试片，运动预测宽高各取 1/4。
同版串行和并行各跑一次，计时从初始化到末段就绪。两组解码后逐帧 YUV 完全一致。

| 输入 | 输出帧数 | 串行准备 | 并行准备 | 并行预计起播 |
| --- | ---: | ---: | ---: | ---: |
| 24fps，2.25 秒 | 108 | 16.01 秒 | 14.64 秒 | 13.54 秒 |
| 30fps，3.2 秒 | 192 | 27.72 秒 | 24.99 秒 | 22.97 秒 |

24fps 样片从固定 60 改为 48 后，神网调用由 106 次降到 53 次。两种帧率下最后一个输出时刻都复用末帧。
另在 ARM64 转译下验证 1080p 24→48，0.5 秒样片输出 24 帧。

独立 Media3 1.11.1 应用在进程内读取新完成的分段。720p 24000/1001 样片约 3.21 秒，
第 19.29 秒起播，第 22.00 秒完成生成。四段共 154 次视频帧回调，起播后缓冲和报告掉帧均为 0。
原始时间戳最大误差 0.5 微秒。另测相同输入经 [MediaMuxer 封装](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/main/media/libstagefright/MPEG4Writer.cpp)
后，90 kHz 时间基使段内峰值误差达到 65.1 微秒，下一段重回全局起点。长片和真机持续性能待测。

### 早期 4.6 分段实验

4.6 在预测宽高各取 1/4 时，720p 和 1080p 的 3.2 秒测试片均生成 4 段共 192 帧。
1080p 四段于 6.21、10.16、14.26、15.06 秒就绪，预计 12.65 秒起播，最小余量 0.39 秒。
独立 Media3 1.11.1 测试应用按上述就绪时间依次加入预生成文件，收到 192 次视频帧回调，
起播后缓冲 0 次，三次切段的帧释放间隔均为 16.7 ms。首次准备时已显示首帧。
另在 ARM64 转译下用 4.25、预测宽高各取 1/3，720p 24→60 输出 2.25 秒共 135 帧。

### 应用内 AI 补帧与双窗对比

Media3 播放设置的「画质」下方提供「AI 补帧」。入口要求 64 位 Vulkan 设备，当前 DASH 视频
含最高 1080p、最高 30fps 的 H.264 SDR 候选轨道。选择满足条件的最高分辨率，保留原音轨。
原片可以继续播放，准备期间可取消。整段处理完成后可切换播放、恢复原片或打开「双窗对比」。
两窗共用播放、暂停和进度条，原片出声。切换视频或释放内核时清理本次缓存。

应用路径使用 4.25 Lite、半宽高运动预测和原图合成，复用相邻帧的 GPU 输入。重复画面及检测到的
硬切保持前帧。应用生成单个 MP4，便于 Media3 合并原音轨并保留拖动定位。分段边算边播仍在实验脚本中。

在 API 36 模拟器上通过本地 HTTP 提供独立的 720p AVC 和 AAC 轨道，应用内核回读到 48fps 视频与
48kHz 双声道音频。验证了双窗横竖屏排列、暂停与拖动。SM8850 的持续吞吐、温升和长片耗电待测。

用 [合成样本](../../scripts/research/verify_rife_quality.py) 留出 720p 中间时刻作为真值。下表为
指定区域的平均绝对通道误差（满值 255，越低越好）。这些样本只能代表列出的运动场景。

| 场景 | 原先 1/4 宽高 | 应用 1/2 宽高及切镜保护 |
| --- | ---: | ---: |
| 纹理平移 | 9.48 | 4.25 |
| 遮挡边界 | 23.48 | 16.31 |
| 硬切 | 67.67 | 0 |

复用 GPU 输入前后，两段 720p 片源的 25 和 107 张 RGB 输出分别逐字节一致。
较长样片推理总耗时由 6.03 秒降至 5.89 秒，短样片由 1.33 秒升至 1.54 秒，暂未证实稳定提速。

### 问题与改进记录

| 现象 | 处理与依据 |
| --- | --- |
| 4.6 原版 CPU 输出错行 | 206×114 输入补宽至 224。按 224 还原官方 Windows CPU 输出，能恢复的前 104 行与修正结果完全相同。[补丁](../../core/vfi/nihui-android.patch)改成逐行裁剪，ARM64 结果与官方 Vulkan 最大通道差 2/255 |
| CPU 初始化崩溃 | 新版 ncnn 设置 Vulkan 设备时读取空指针，CPU 路径跳过设备绑定。原版 pack8 选项也已移除，采用分支的 Warp 实现 |
| 32 位 ARM 链接失败 | Warp 依赖数学库中的 floorf，显式链接 libm 后通过 |
| 模拟器缺少 FP16 存储支持 | 按设备能力选择数据存储方式。256×128 样本在 0.4、0.5 两个时刻，Android 4.6 CPU 和 Vulkan 对官方 Windows CPU 的最大通道差均为 1/255 |
| 4.25 Lite 局部偏移 | 30fps 样本 350ms 处目标中心偏左 0.951 像素，CPU 与 Vulkan 一致。后续检查运动边界、遮挡与不同输入尺寸 |
| 转换和回读开销 | ARM64 转译日志提示 YUV420P 转 RGB24 缺少加速。当前合成后回读 RGB，后续测量直接交给编码器的收益 |
| Vulkan 常量未生效 | ncnn 20261020 按名称和标量字段数量解析推送常量。两个合成着色器已统一布局，初始化时核对常量计数 |

### 早期 4.25 Lite 双帧实验

在 Android API 36 x86_64 模拟器上，项目软解库解出两张 256×128 的 H.264 画面，
PTS 为 0 和 41667 微秒，圆形目标向右移动约 32 像素。桌面 FFmpeg 将 YUV 转成 RGB，
回传 Android 后分别运行 CPU 和 Vulkan FP32 推理。x86_64 原生和 ARM64 转译两次测试均使用
宿主机 RTX 4050 Laptop GPU，测得的目标位置相同。

| 相对时刻 | 匀速运动预期中心 X（像素） | Vulkan 输出中心 X（像素） |
| ---: | ---: | ---: |
| 0.2 | 118.35 | 119.13 |
| 0.4 | 124.75 | 125.33 |
| 0.5 | 127.95 | 127.50 |
| 0.6 | 131.15 | 130.52 |
| 0.8 | 137.56 | 136.49 |

按红色通道大于 130 的像素计算目标中心。五个时刻的位置最大偏差为 1.06 像素，
CPU 与 Vulkan 输出的 8 位 RGB 各通道最大差值为 1。每张生成帧的 18 次 `rife.Warp`
均调用 Vulkan 实现，统计范围仅限该自定义算子。

下一步在 SM8850 上测量 540p、720p、1080p 的持续吞吐与热机表现。30→60fps 持续播放需要每秒生成约 30 帧。
若 GPU 吞吐或功耗受限，再评估 Hexagon 上的模型分区与量化。

## InterpAny 与动画拖影

[验证脚本](../../scripts/research/verify_interpany.py)留出原片中间帧，只用前后两帧重建同一时刻。
以原片中的拉伸、拖影和动作形变为准。[InterpAny](https://github.com/zzh-tech/InterpAny-Clearer) 的
D-IFRNet 直接估计中点，DR-IFRNet 先生成 1/4 位置的参考帧再估计中点。两者均用官方双帧权重。

[MPI Sintel Final](https://sintel.is.tue.mpg.de/downloads) 1024×436，取 ambush_5 的第 28、30、…、48 帧，
market_5 的第 2、4、…、22 帧，ambush_7 的第 34、36、…、48 帧。以下为 30 帧等权平均。

| 模型 | 运动区 RGB MAE ↓ | 局部细节减弱 ↓ | 局部细节增强 ↓ |
| --- | ---: | ---: | ---: |
| RIFE 4.25 Lite，应用 1/3 预测 | 17.81 | 22.00% | 14.40% |
| RIFE 4.25 Lite，完整推理 | 16.73 | 24.35% | 9.33% |
| D-IFRNet | 16.60 | 34.75% | 7.98% |
| DR-IFRNet | 17.81 | 35.12% | 6.65% |

运动区取三张原帧中任一通道变化至少 24/255 的像素。亮度减去 σ=1.5 的高斯平滑结果，取绝对值后在
21×21 邻域求均值。相对同位置原帧，减弱和增强分开累加，各除以原帧区域细节总量。错位、重影也会
改变这两个指标，需配合画面判断。ambush_5 第 40 帧两版 IFRNet 都破坏了手与武器的连接。
两版各有 6/30 帧的减弱与增强之和低于应用方案，暂保留为实验模型。

使用 Python 3.11、PyTorch 2.11、NumPy 2、OpenCV、Pillow 和 imageio。`--rife` 复用 Android 双帧实验环境，
`--onnx` 另需 onnx、onnxruntime。首次运行下载源码和权重，原帧、各模型 PNG 与 scores.csv 位于 `tmp/vfi/interpany/`。

```powershell
python scripts/research/verify_interpany.py tmp/vfi/interpany/training/final/ambush_5 --start 26 --count 11 --rife
python scripts/research/verify_interpany.py tmp/clip.mp4 --start 0 --count 5 --onnx
```

`--start` 是第一张输入帧的零基序号，`--step` 是输入到中点的帧距，视频采用固定帧率。
ONNX 输入为宽高补齐至 16 倍数的 BGR NCHW 浮点数，范围 0 到 1。864×480 单对样本上，
ONNX Runtime CPU 相对 PyTorch FP32 的最大通道差为 D 0.0083/255、DR 0.0096/255，Hexagon 待验证。

## RIFE 与 LiteRT

RIFE 的 `warp` 使用双线性 `grid_sample`，根据光流从输入画面取像素。当前 LiteRT QNN 编译器
支持表没有直接列出该算子，但列出了 `GATHERND`、`FLOOR`、`CAST`、`MINIMUM`、`MAXIMUM`、
`SUB`、`MUL`、`ADD` 等运算，因此可以研究以下路径：

1. 将坐标限制、四邻域取样和双线性加权写成静态基础算子图，完整交给 QNN 编译。
2. 神经网络负责运动估计、遮挡和残差修复，Adreno 负责采样、变形与合成。
3. 在 LiteRT 注册自定义 GPU 算子，或者扩展 Qualcomm 编译器，直接实现采样。

### 已完成的轻量验证

2026-12-26 使用 LiteRT 2.5.0 在 Windows CPU 上构建了不依赖 `GridSample` 的双线性采样图，
输入为随机图像和像素坐标，结果与参考采样比较。

| 输入尺寸 | 静止、平移、随机运动 | 最大绝对误差 |
| --- | --- | --- |
| 64×36 | 三种运动全部通过 | 1.19×10⁻⁷ |
| 320×192 | 三种运动全部通过 | 1.19×10⁻⁷ |
| 640×360 | 三种运动全部通过 | 1.19×10⁻⁷ |

实验脚本与模型属于临时实验产物，未纳入版本库。结论限于 LiteRT 运行时、FP32 和该采样
算法：替代图数值等价，不代表整套 RIFE 可以转换成功，也没有完成 QNN 编译或 SM8850
推理测试。

社区曾将 Practical-RIFE 4.25 Lite 的静态 ONNX 模型转换为 TFLite，FP32 转换可用，INT8
量化出现输出错误。因此量化必须和算子映射分别验证，不能用文件生成成功作为验收条件。

## H.264 软件解码与运动矢量

ANVIL 使用编码器已有的运动矢量做预对齐，再让神经网络修复残差。其 Android 示例使用
H.264 软件解码导出运动矢量；公开的 Snapdragon 8 Gen 3 数据为 1080p 30→60fps，
补帧管线中位耗时 28.4ms，未覆盖完整播放的全部开销，也没有 SM8850 数据。

### H.264 软解验证

[独立软解库](../../core/vfi/src/main/cpp/h264_decoder.h)直接链接项目所用
`dev.jdtech.mpv:libmpv:1.0.0` 中的 FFmpeg 8.1 动态库 `libavcodec` 和 `libavutil`。
运行时还需包内的 `libswresample`。测试程序用 `libavformat` 读取本地文件。

输入为按解码顺序提交的 H.264 完整访问单元，支持 avcC 长度前缀和 Annex B 两种格式。
输出为按显示顺序排列的 AVFrame，保留原始像素格式、各平面行跨度和微秒 PTS。
运动矢量默认关闭，开启时随帧读取。跳转时清空解码器，从关键帧重新送入数据。

Android API 36 x86_64 模拟器上，各样片输出的 YUV 与桌面 FFmpeg 逐字节一致。

| 样片 | 帧数 | 验证内容 |
| --- | ---: | --- |
| MP4，1080p30 | 60 | 取首帧后回到开头，42 个 B 帧按显示顺序输出，58 个帧间编码帧带运动矢量 |
| MPEG-TS，1080p30 | 60 | Annex B，无 B 帧，关闭运动矢量 |
| 分片 MP4，854×480，24fps | 24 | 10 位 YUV、非零起始时间戳、音视频分轨 |

最终动态库另测两组短片，逐帧核对 YUV、帧型和微秒 PTS，全部与桌面 FFmpeg 一致。
同一模拟器通过 ARM64 转译运行 arm64-v8a 版本，重置后完整输出 47 帧可变帧率视频
（含 31 个 B 帧，首帧 1.25 秒）。x86_64 版本完整输出 7 帧 10 位分片 MP4。
armeabi-v7a 仅完成交叉编译。SM8850 实机吞吐和温升待测。

Windows 使用 PowerShell 7.3+、Android NDK（验证版本 r28c，可用 `-Ndk` 指定路径）和 Gradle 已缓存的 libmpv AAR。
[验证脚本](../../scripts/research/h264.ps1)首次运行下载 FFmpeg 8.1 源码提取头文件，产物位于 `tmp/vfi/`。

```powershell
./scripts/research/h264.ps1 -Abi arm64-v8a
./scripts/research/h264.ps1 -Video ./tmp/sample.mp4 -Reset -MotionVectors -Raw > ./tmp/frames.csv
```

第一条生成 `jni/arm64-v8a/libsmdaf_h264.so`。第二条按 ADB 设备架构构建并验证短片，
`-Raw` 将原始画面写入 `tmp/vfi/frames.yuv`。支持 ARM64 转译的模拟器可追加
`-Abi arm64-v8a` 运行 ARM64 动态库。

### 播放器分工

预处理由独立软解库和 RIFE 执行，Media3 读取准备好的视频文件，管理选流、音视频同步和显示。
当设备能持续按时生成新帧时，可评估[自定义视频渲染器](https://developer.android.com/reference/androidx/media3/exoplayer/video/DecoderVideoRenderer)
直接显示合成结果以节省重新编码开销。当前应用仍使用原有硬解策略和 GLES 补帧。

mpv 可通过自定义视频滤镜把自身解码的画面和运动矢量传给共用的帧处理逻辑。
这需要构建带滤镜的 mpv。共享 FFmpeg 动态库只复用代码，两个播放器各自管理解码帧。

### 运动矢量研究

值得比较三条路线：

1. 完整软件解码并导出运动矢量，最快复现 ANVIL。
2. 硬件解码生成画面，软件只解析码流并导出运动信息，避免完整执行两遍像素解码。
3. 硬件解码输出画面，由神经网络重新估计运动，不使用编码运动矢量。

FFmpeg 提供 `export_mvs` 和部分跳过像素重建的选项，H.264 还有通过解码器修改提取运动信息的
研究实现。跳过像素后的元数据完整性和两路时间戳同步仍需实测。
[FFmpeg 的运动矢量](https://github.com/FFmpeg/FFmpeg/blob/n8.1/libavutil/motion_vector.h)
只标记参考方向，缺少精确参考帧编号。含 B 帧或多个参考帧的视频需要单独评估相邻帧对齐效果。
HEVC、AV1 的码流运动信息也有研究工具，但尚未达到可直接接入播放器的成熟度。

## 神经网络模型方向

| 模型 | 值得研究的能力 | 主要工程问题 |
| --- | --- | --- |
| RIFE 4.25 / 4.25 Lite | 任意时间点插帧，已有 NCNN Vulkan 实现 | 快速运动重影；LiteRT/QNN 需要验证算子、精度与同步 |
| RIFE 4.6 | 移动 GPU/HVX 部署参考较多 | 作为性能和实现基线，不能代表最高画质 |
| ANVIL | 编码运动矢量、GPU 变形与 NPU 卷积残差分工 | 依赖 H.264 运动矢量，当前主要验证倍率插帧和受控片源 |
| M2M-VFI | 一次运动估计后生成多个目标时间点 | 原始实现依赖 CUDA；适合研究 GPU/NPU 分工与运动缓存 |
| CAIN | 不依赖显式光流，使用通道注意力和卷积 | 可测试纯 NPU 路径，需要验证高分辨率吞吐与是否支持任意时间点 |
| IFRNet | 轻量运动与特征联合估计 | 可作移动端对照模型，量化误差需评估 |
| FLAVR | 直接从多帧预测多个中间帧 | 固定倍率与 3D 卷积适合离线，需测 QNN 支持 |
| GIMM-VFI | 连续运动建模、任意时间点 | 更偏高画质离线对照，计算量较高 |
| VIDUE | 联合插帧与曝光运动去模糊 | 更贴近接近原生高帧率清晰度的目标，移动部署尚早 |

优先顺序取决于目标。建立可运行的移动基线选 RIFE；探索 Hexagon 利用率选 RIFE/LiteRT 或
ANVIL；研究一次估计、多次插帧选 M2M；研究运动清晰度选 VIDUE 或训练带去模糊能力的模型。

## 预处理与吞吐约束

允许播放前处理会降低单帧延迟约束，但长期吞吐仍决定能否持续播放。30fps 转 60fps 每秒需要
生成约 30 张新帧，24fps 转 48fps 每秒约需 24 张。

若持续生成吞吐为 Q 帧/秒、所需中间帧速率为 R，片长为 T 秒，1 倍速下理论起播等待下限为
`max(0, (R/Q - 1) × T)` 秒。实际还要计入冷启动、封装、吞吐波动和解码准备。

预处理器应输出带时间戳、可丢弃的帧队列，而不是把推理缓存当成解码缓存。模型推理和 GPU
合成可以流水执行，按播放时钟选取或丢弃帧。模型评估需要报告持续生成吞吐、热机后吞吐、
首段可播放所需时间、GPU/NPU 执行耗时、量化误差和队列欠载率。

## 建议的试验顺序

1. ncnn Vulkan + RIFE：已验证 Android 连续出帧，下一步验证 SM8850 持续吞吐。
2. LiteRT + QNN：先验证算子替代后的完整 RIFE，检查 NPU 分区、FP32/INT8 误差和主机端转换成本。
3. ONNX Runtime + QNN 或原生 QNN：对 RIFE 的算子映射和调度做交叉验证，比较实际吞吐。
4. H.264 运动矢量分支：以完整软解复现 ANVIL，再评估硬解加轻量码流解析。
5. 根据瓶颈决定是否研究 M2M 运动复用、VIDUE 去模糊或自定义算子。

AI 补帧目前由用户在播放设置中手动启用，默认播放沿用原有路径。

## 主要来源

- [LiteRT Qualcomm NPU 指南](https://developers.google.com/edge/litert/next/qualcomm)
- [LiteRT QNN 编译器支持](https://github.com/google-ai-edge/LiteRT/blob/main/litert/vendors/qualcomm/compiler/Qualcomm_QNN_Compiler.md)
- [LiteRT NPU 与图分区](https://developers.google.com/edge/litert/next/npu)
- [ONNX Runtime QNN 执行提供程序](https://onnxruntime.ai/docs/execution-providers/QNN-ExecutionProvider.html)
- [RIFE 原始实现](https://github.com/hzwer/ECCV2022-RIFE) · [Practical-RIFE](https://github.com/hzwer/Practical-RIFE)
- [nihui/rife-ncnn-vulkan](https://github.com/nihui/rife-ncnn-vulkan) · [Tencent/ncnn](https://github.com/Tencent/ncnn)
- [RIFE 4.25 Lite TFLite 转换案例](https://github.com/PINTO0309/onnx2tf/issues/729)
- [ANVIL 论文](https://arxiv.org/abs/2603.26835) · [Android 实现](https://github.com/NihilDigit/mpv-android-anvil)
- [FFmpeg Codecs 文档](https://ffmpeg.org/ffmpeg-codecs.html) · [de-mo](https://github.com/supermartian/de-mo) · [videoparser-ng](https://github.com/aveq-research/videoparser-ng)
- [M2M-VFI](https://github.com/feinanshan/M2M_VFI) · [CAIN](https://github.com/open-mmlab/mmagic/blob/main/configs/cain/README.md) · [FLAVR](https://github.com/tarun005/FLAVR)
- [GIMM-VFI](https://github.com/GSeanCDAT/GIMM-VFI) · [VIDUE](https://github.com/shangwei5/VIDUE)
- [MNN NPU 后端](https://github.com/alibaba/MNN/blob/master/docs/inference/npu.md)
