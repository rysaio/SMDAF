# 播放器补帧方法调研：产品、流水线、编码、模型与 Android 落地

调研日期：2026-12-30（2027-01-02 核实修订）。对象为 2D 视频的帧率提升（VFI、FRC、MEMC）；游戏帧生成仅在方法可迁移时提及。

本仓库自研实测与实现记录见 [Android 视频补帧技术路线调研](../research/video-frame-interpolation-2026-12.md)。本文补充外部产品、工程流水线、编码对接、模型前沿与 Android 平台约束。引用数据均标注设备、口径与来源成熟度（`[论文]`、`[成熟开源]`、`[早期PoC]`、`[闭源商用]`、`[社区]`）；SM8850 尚无公开 VFI 实测，相关项标为待验证。

## 0. 结论摘要

- **四类路线**：实时光流（算力低、零等待、大运动与遮挡易鬼影）、实时 AI（画质上限高、吃持续吞吐与功耗）、预先 AI 补帧再编码（画质最高、用等待与磁盘换）、捕获/注入外挂（覆盖第三方应用、受延迟与 DRM 限制）。
- **手机端算力分工已成型**：纯 GPU 跑全分辨率 RIFE 远不达标（骁龙 8 Gen 3 ncnn Vulkan 1080p 约 364 ms/帧）。实测可行的是异构分工：低分辨率光流放 NPU、全分辨率 warp 放 GPU（SM8650 QNN HTP 跑 RIFE 4.9 192×320 光流 W8A16 纯推理 9.89 ms，W8A8 5.80 ms）；或用码流运动矢量先验加纯卷积残差（ANVIL 1080p INT8 纯推理 12.8 ms，30→60 fps 端到端中位 28.4 ms，限 H.264 软解）；或纯 GPU 块匹配光流 SDK（Frayxel v0.9.1 在 Mali-G925 上 1080p 2×/6× 为 8.38/9.74 ms）。
- **画质梯队不能混用榜单**：离线动画画质上限为 GMFSS Fortuna 一类专用模型；Practical-RIFE 2026 基准中 4.18 平均 LPIPS 最低，4.25 仍是官方默认推荐，4.22 Lite 与 4.25 Lite 为轻量档。2024–2026 学术前沿集中在非均匀运动（BiM-VFI、GIMM-VFI）、大运动/遮挡（SGM-VFI、PerVFI）、一步像素扩散（SPEED）与加速器原生架构（ANVIL）。
- **刷新率机制影响倍率策略**：除传统固定刷新率（60/120 Hz）整除约束外，Android 15+ 自适应刷新率（ARR）与 Android 16 `Display.hasArrSupport()` 允许面板在单显示模式内按离散 VSync 步进贴合内容帧率，需在目标机实测支持情况后再定 24→48 与 24→60 的默认策略。
- **Android 平台关键门槛**：DRM L1 安全解码画面 GPU 不可读，无法补帧；NNAPI 自 Android 15 废弃，新 NPU 路径应走 QNN 原生或 LiteRT `CompiledModel` + QNN 委托；Android 12+ 调用 QNN HTP 须处理 CDSP 命名空间、未压缩资产与 SELinux 权限；高通 Adreno 暴露 `GL_QCOM_motion_estimation` / `GL_QCOM_frame_extrapolation`，可作低功耗光流候选。
- **SMDAF 演进重心**：保留 GLES MEMC 兜底与分段 RIFE 4.25 Lite 预处理；优先在 SM8850 上补持续热机吞吐与 ARR/刷新率实测，随后并行验证 QNN 低分辨率光流 + Adreno 合成、QCOM 硬件运动估计、MediaCodec 零拷贝输入 Surface 与 Frayxel Vulkan 实时对照。

## 1. 概念、刷新率与吞吐预算

- **能力边界**：补帧只提高时间采样率、减少低帧率抖动，不能恢复快门曝光期丢失的细节；去运动模糊属独立任务（见 §5.2 VIDUE）。生成第 n 与 n+1 帧之间的中间帧至少引入 1 帧等待延迟，严格低延迟直播与互动场景只适合低开销光流或外推，不适合离线式多帧缓冲。
- **输出帧率与面板同步**：
  - 固定 60 Hz 面板播放 24 fps 会触发 3:2 下拉抖动，24→60 可直接消除。
  - 固定 120 Hz 面板播放 24 fps 原生 5:5 节拍已均匀，补帧收益是平滑运动但也可能带来“肥皂剧感”。若面板锁死 120 Hz，24→48 每帧占 2.5 个 VSync 仍会 2:3 交替抖动，此时 24→60（2:1，需 2.5× 任意相位插帧）更齐；若面板支持切换 48/96/144 Hz 或支持 **Android 15+ ARR**（见 §7.3），24→48 即可整齐上屏。
  - **生成成功不等于呈现成功**：桌面与移动端都存在推理吞吐达标但呈现队列掉帧的情况（见 §2.1 TwixtPlayer），吞吐与上屏帧节奏必须分开度量。
- **吞吐毛预算按“每秒新生成帧数”计算**：

| 片源→输出 | 每秒生成新帧 | 单张生成帧毛预算 | 备注 |
| --- | ---: | ---: | --- |
| 24→48（2×） | 24 | 41.7 ms | 整数倍，每对 1 张 |
| 30→60（2×） | 30 | 33.3 ms | 整数倍，每对 1 张 |
| 24→60（2.5×） | 36 | 27.8 ms | 非整数倍，需单遍任意时刻插帧 |
| 24→120（5×） | 96 | 10.4 ms | 需“一次估计、多次合成”摊薄光流开销 |

  表中毛预算还需扣除解码、色彩转换、合成、编码或呈现以及热节流余量。

## 2. 播放器与工具地图

### 2.1 桌面实时与离线参考

| 名称 | 类型与成熟度 | 引擎与核心能力 | 对移动端有价值的参考点 |
| --- | --- | --- | --- |
| [SVP 4](https://www.svp-team.com/wiki/Main_Page) | 实时 `[闭源商用]` | SVPflow 光流、NVIDIA Optical Flow、RIFE（TensorRT / vs-mlrt），支持 HDR 与 VR | “低成本光流 + 高画质 AI”并存的成熟范本；论坛 2026 讨论聚焦 **SVP RIFE v2 封装模型**（降低显存与 PCIe 流量，非 2020 年 RIFE 2.0）、帧节奏与 TensorRT-RTX（RTX 5090 Laptop 实测 RIFE 4.26 Heavy 引擎构建从 99–112 s 缩至 0.5 s，4K 快 5%–8%） |
| [Bluesky FRC](https://bluesky-soft.com/en/BlueskyFRC.html) | 实时 `[闭源免费]` | DirectShow 滤镜，AMD Fluid Motion Video/Frames（RDNA 支持 10bit）、Intel Arc AI 补帧（x2/x4）；v5.2.2（2026-12） | 60i 先 IVTC 到 24p 再补帧；DXVA 与 EVR/madVR/D3D11 零拷贝 |
| [Lossless Scaling / lsfg-vk](https://github.com/PancakeTAS/lsfg-vk) | 实时 `[闭源+成熟开源层]` | LSFG 3.1 / LSFG 4（Lossless Scaling 3.3 引入，一次运动估计供多张合成）；`lsfg-vk`（4.7k★，v2.0.0-dev，2026-08）支持 Linux Vulkan 层与 HDR | 窗口/层捕获思路及 Android 移植上游；社区有 PotPlayer 插件 [potplayer-ls-plugin](https://github.com/mykim0409/potplayer-ls-plugin)（`[早期PoC]`，0★，支持 LSFG 4 与 DirectShow PTS，但走系统内存回读、跳过 PQ/HLG） |
| [TwixtPlayer](https://github.com/SamyJoe-1/TwixtPlayer) | 实时 `[早期PoC]` | 0★，mpv + VapourSynth，封装 MVTools / RIFE（vs-mlrt TRT）/ SVPflow | 反面教材价值高：RTX 4070 SUPER 上 vspipe 吞吐 120–134 fps，真播 120 fps 却掉帧，72 fps（180 Hz 屏）仍掉 5.1 fps；同机 RIFE 止步 ~34 fps **并非算力不足**（GPU 仅 13% 占用、210 MHz 空闲频率、仅 21% 墙钟在推理），而是突发调度开销与模型缺 `scale` 杠杆 |
| [Practical-RIFE](https://github.com/hzwer/Practical-RIFE) + [vs-mlrt](https://github.com/AmusementClub/vs-mlrt) | 离线/脚本 `[成熟开源]` | RIFE 官方仓库（1.1k★，MIT）；vs-mlrt（500★，最新 **v16.4.test1**，2026-10，支持 TRT 11.4 / TRT-RTX 1.7 / ORT / OpenVINO / NCNN-VK / MIGraphX）；[VapourSynth](https://github.com/vapoursynth/vapoursynth) 最新 **R83**（2026-12） | 桌面端基准：`enhancr` 测 RIFE 4.6 1080p 2× 为 3090 Ti NCNN 86.2 / TRT 122.7 fps，4090 NCNN 136.1 / TRT 170.9 fps；vs-mlrt 官方 wiki 测 4090 TRT FP16 RIFE 4.10–4.15 单流 119.1 fps、多流 349.8 fps |
| [Flowframes](https://github.com/n00mkrad/flowframes) / SVFI | 离线 GUI `[成熟开源/闭源]` | Flowframes（2.1k★，GPL-3.0）封装 RIFE/DAIN/FLAVR；SVFI（Steam 商用）动画预设为 GMFSS pg104（最高质）、RIFE 4.13（高质）、RIFE 4.6（速度），另含去重与 Tariff 快模型 | 面向动画的“先去重复帧再补帧”流程参考 |
| [Topaz Video](https://docs.topazlabs.com/topaz-video/filters/frame-interpolation) / [RTX Video Studio](https://github.com/Aftrel/rtx-video-studio) | 离线 `[闭源商用 / 早期PoC]` | Topaz Apollo（非线性运动、批量最高 8× 慢放）与 Chronos（通用）；RTX Video Studio（0★，调用 LSFG 或 NVIDIA Maxine VFG 2×，Ada/Blackwell，支持 8/10bit SDR 与 BT.2020 PQ/HLG 全 GPU 内存链路） | 展示 GPU 内存直通 NVENC 编码与 HDR10 传递曲线保持的工程形态 |

说明：SVP 论坛 2026 年的 [“RIFE is dead?”](https://svp-team.com/forum/viewtopic.php?pid=88314)（`[社区]`）反映的是高端 GPU + 120 Hz 下精调光流加帧混合可压低大部分重影，回帖已指出开箱仍不如 RIFE；对移动端而言，这印证了低算力下保留高质量光流路线的长期价值。

### 2.2 Android 上的补帧产品与开源项目

| 项目 | 成熟度与许可 | 接入方式与引擎 | 关键事实与现实约束 |
| --- | --- | --- | --- |
| [SVPlayer](https://svp-team.com/wiki/SVPlayer) | `[闭源商用]` | 自带 mpv 播放器 + SVP ME/MC，目标 48/60/120 fps、x2/x3 | 1080p 建议骁龙 855 / A13 以上，官方直言耗电接近大型游戏；1.4 起支持 SVPcast 卸载到 PC；Android TV 要求 RK3588 级 64 位 Android 10+ |
| [Frayxel FXFG](https://github.com/shiquc/Frayxel-Frame-Generation) + [MPV-FXFG](https://github.com/xlocalmanx/MPV-FXFG) | `[活跃开源]` MIT（83★） / `[早期PoC]` GPL-3.0（3★） | Frayxel 为 GPU 双向块匹配光流 SDK（带小规模合成数据训练的融合权重，无需外部推理框架），2×–6×、SDR/HDR，Windows v0.8.1 / Android Vulkan v0.9.1 开发版；MPV-FXFG 经 AHardwareBuffer 捕获 libmpv 离屏输出再 Vulkan 上屏 | **已有安卓真机数据**（见 §7.1）：1080p 2×→6× 增量很小（一次光流多次合成）；支持切镜检测、遮挡边缘与固定 HUD/文字保护；未测真实播放器端到端功耗与长时热稳 |
| [LSFG-Android](https://github.com/FrankBarretta/LSFG-Android) | `[成熟开源]` 864★（2026-05 后停更；App 限非商用禁上架，底层 MIT） | MediaProjection 虚拟屏 + ImageReader AHardwareBuffer + 系统悬浮窗；内置 `lsfg-vk` 1.0.0 Android 分支（LSFG 3.1/3.1P，2×–8×） | 需用户自备正版 `Lossless.dll` 提取着色器；v0.1.1 在 120 Hz 抓 30 fps 时前置剔除最多 75% 重复帧；比 Linux Vulkan 层多 **50–80 ms 延迟**，且 DRM、无障碍透传与商店政策是硬伤 |
| [lsfg-hexagon](https://github.com/daniel-h-0/lsfg-hexagon) | `[早期开源]` GPL-3.0+QNN 例外（4★，2026-12 活跃） | 直接用 Clang 18 编译 Hexagon DSP 代码运行 LSFG 3.1（Tier 1/2）与 **LSFG 4**（Tier 1 运动估计），支持可选 BacterIA（MIT）神经 HUD 保护 | SD 8 Gen 2 实测 LSFG 4 720p 光流 8.3 ms（见 §7.1）；暴露出 **SELinux enforcing 会拦截普通 App 启动原始 cDSP 会话** 的关键系统限制 |
| [Bilibili Innocent Lab](https://github.com/jichuo1/Bilibili_Innocent_Lab) | `[成熟开源]` AGPL-3.0（250★，2026-12 活跃） | Xposed/LSPosed/LSPatch 注入官方 B 站（8.84–9.23）；自动探测 GPU 特性（Adreno/Mali/Xclipse/PowerVR、FP16/Subgroup/AHB），高通支持硬件运动估计时优先 QCOM，否则回退 **RIFE v4.22 Lite**（旧版曾用 v4.6） | 支持 8-bit SDR（BT.601/BT.709）最高 4K，HDR 与受保护内容直通不补帧；支持自定义上限与温控降档开关；运行时 hook 随宿主版本变动 |
| [SM8650 QNN PoC](https://github.com/krisreynolds78-hub/sm8650-qnn-video-npu-poc) | `[早期PoC]` GPL-3.0（0★，2026-12-24） | 基于 Next Player，Media3 + GLES 3.0 + QNN HTP v75 跑 RIFE 4.9 7 通道任意时刻光流，Adreno 全分辨率双向 warp + SAD 切镜门控 + 可选 CAS/GAN 超分 | 单设备（小米 14）、无预编 APK、v75 context binary 不跨代（脚本含未验证的 `--soc sm8850` 选项）；源帧率 >45 fps 禁用；沉淀了宝贵的 Android 12+ QNN 与 W8A16 校准避坑记录（见 §7.2） |
| [ANVIL Demo](https://github.com/NihilDigit/mpv-android-anvil) | `[论文伴随]` MIT（14★，2026-03） | 定制 mpv-android，H.264 软解导出 MV → CPU 稠密化与 4× 降采样 → Vulkan 滤波预对齐 → QNN HTP INT8 4 级 U-Net 残差（855K 参数）→ Vulkan 后处理 | 已测 SM8650 / SM8550 / SM7475（720p），论文另测天玑 9300/9400+；当前强绑定 **H.264 + 1080p + 软解 `hwdec=no`**，固定 2× |
| SMDAF | 本仓库 | Media3/mpv 双内核；`core/memc` 实时 GLES 3.1 双向光流；`core/vfi` 独立进程 RIFE 4.25 Lite 预处理 + MediaCodec 分段编码 | QNN/LiteRT 验证中，详见配套文档 |

### 2.3 厂商与独显方案

- **SoC 内部通路**：[MediaTek MiraVision](https://728015.hs-sites.com/zh-cn/technology/miravision-for-smartphones) 将 ClearMotion MEMC 与 AI-SR 集成在芯片与显示通路内（宣称解码高分辨率高帧率可省电高达 50%）；高通面向游戏提供专有 **AFME 2.0/3.0**（Snapdragon Elite Gaming），第三方视频播放器无法直接调用。
- **外挂独显芯片**：vivo/iQOO 自研 V2 芯片（[iQOO 11 报道](https://news.pconline.com.cn/broadcasting/2212/15689665.html)称突破原生帧率实现 144 fps，视频插帧支持爱优腾 B 四大平台）与 [Pixelworks X7](https://www.pingwest.com/a/287460)（[逐点半导体访谈](https://laoyaoba.com/n/868090)介绍游戏端 720p30 渲染后由独显芯片超分与 2×/3×/4× 插帧至 120 fps）。这类方案共同特点是系统级白名单与硬件闭环，省电稳定但不向通用播放器开放。

## 3. 实时补帧的接入架构

三种接管层级：

1. **播放器内部（首选）**：在解码输出后、送显前接入（Media3 自定义 `DecoderVideoRenderer` / `GlShaderProgram`，mpv 滤镜或 VapourSynth，FFmpeg `libavfilter`）。零拷贝、精确掌握 PTS 与字幕层，只覆盖自家播放器。
2. **渲染器外挂**：捕获最终画面后自行合成显示（MPV-FXFG 用 libmpv 离屏 + AHardwareBuffer 接管；LSFG-Android 用 MediaProjection + 悬浮窗）。可覆盖第三方应用，代价是额外拷贝与 50–80 ms 级延迟、DRM 失效、旋转与触控透传复杂。
3. **系统/厂商或远端卸载**：OEM 白名单或 PC 端 SVPcast 串流，客户端无算法控制权。

实时流水线共性设计：

- **GPU 驻留零拷贝**：解码输出保持在 `AHardwareBuffer` / `SurfaceTexture` / EGLImage，经 [Vulkan 外部内存](https://registry.khronos.org/vulkan/specs/latest/man/html/VK_ANDROID_external_memory_android_hardware_buffer.html)（`VkSamplerYcbcrConversion`）或 GLES 外部纹理直接采样，规避 UBWC/tiled 格式回退 CPU 拷贝。
- **运动估计与合成分离**：光流/特征预测降分辨率跑在 NPU 或轻量着色器，warp 与融合留在 GPU 原分辨率保边缘锐度。
- **时钟与降级**：按有理数源帧率（如 24000/1001）与目标 PTS 驱动，推理与显示异步；超时直接丢生成帧或降档，不阻塞音频时钟。Media3 24/25→60 单源帧周期需发射 3–4 张输出帧，下游纹理池需留足槽位（QNN PoC 用 8 槽 `GlTextureInfo` 池防死锁）。
- **字幕/OSD 后置**：字幕、弹幕、UI 在补帧后叠加，或对固定区域做掩码保护，避免被运动场拉扯。

## 4. 预先补帧与编码器对接

### 4.1 适用边界

当设备持续生成速度 Q 小于所需生成帧率 R 时，只能预生成或边生成边播。1× 播放起播等待理论下限为 `max(0, (R/Q − 1) × T)`（T 为片长），实测需叠加上模型加载、封装、热降频波动与首段缓冲。SMDAF 的分段预估就绪时间、先播原片、就绪即切队列，是“允许等待换画质”的合理形态；一旦旗舰端实时 AI 吞吐达标，应优先应用内直显以省去重编码耗时、体积与代际损失。

### 4.2 编码对接要点

`解复用/解码（可选导出 MV）→ 有理数 PTS 计算 → 生成中间帧 → 显示序合成 → 色彩/格式对齐 → MediaCodec 输入 Surface → 封装复用原音轨`

- **Surface 直入编码**：通过 `MediaCodec.createInputSurface()` 与 EGL `eglPresentationTimeANDROID`（或 Vulkan/GL 互操作）直喂编码器，省掉 SMDAF 当前的 GPU→CPU RGB 回读拷贝。
- **能力探测与参数**：按目标帧率配置编码器并对齐分段 GOP；48/60 fps、H.264 High Level 4.2 / HEVC、B 帧与 10bit 支持因 SoC 而异，均需读取 `CodecCapabilities`。
- **时间基与边界**：24000/1001 用整数微秒累计防漂移；留意 `MediaMuxer` 90 kHz 时间基在切段处的舍入跳变，校准片尾末帧与音轨时长（优先复用原音轨不二次转码）。
- **色彩与对齐**：保持 YUV↔RGB 矩阵（BT.601/BT.709）、范围与位深一致；多数开源移动端模型仅验证 8bit SDR，10bit/PQ/HLG 需独立评估。RIFE 输入需按模型要求补齐再裁回（4.25 常见 64 对齐，4.25 Lite 常见 128 对齐）；任意时刻插帧应单遍直算目标 t，避免串行 2× 叠加模糊。

### 4.3 码率与解码侧补帧

- 预补帧后重编码会增加帧数与语法开销，尽管生成帧与邻帧高相关、编码器可用低残差/跳过块压缩，实际体积仍须以同 VMAF 实测为准。
- 相反思路是**编码端发低帧率、客户端解码侧补帧**：早期有 [H.264 解码侧超分+插帧（DCC 2013）](https://ieeexplore.ieee.org/document/6543044) 与 [HEVC RDO 整合 FRUC（IEEE TIP 2018，降 21%–42% BD-BR）](https://ieeexplore.ieee.org/document/8089419)；2026 年 [插值感知码率阶梯（ICASSP 2026）](https://ieeexplore.ieee.org/document/11464354) 将客户端补帧纳入自适应流媒体码率阶梯优化（注：IEEE 付费全文未公开复核，原摘录报告 Inter4K 上结合 RIFE 同 PSNR 码率降 15.37%、同 VMAF 降 9.89%、解码耗时增 14.62%，作方向参考）。对播放器而言，带宽或存储受限时“原帧率存储 + 端侧实时补帧”优于预生成大文件，前提是端侧实时算力与功耗过关。

## 5. 画质、模型前沿与评测

### 5.1 常见失真与对策

| 场景 | 典型失真 | 工程缓解 |
| --- | --- | --- |
| 大运动、遮挡、出画 | 重影、肢体断裂、拖尾 | 遮挡感知/非对称融合（PerVFI）、全局匹配（SGM-VFI）、码流 MV 先验、置信度回退 |
| 24 fps 固有运动模糊 | 中间帧双影或发糊更明显 | 与去模糊解耦（离线联合建模参考 VIDUE），不把补帧当清晰度增强 |
| 硬切、闪白、转场 | 前后镜头叠化鬼影 | SAD / 直方图切镜门控，直接复用前帧 |
| 动画赛璐璐、细线、口型 | 线条断裂、抖动、背景涂抹 | 离线优先 GMFSS Fortuna；RIFE 选 4.25/4.26 或动画社区偏好的 4.13/4.22 Lite；动画先去重复帧再补 |
| 胶片颗粒、规则纹理、慢动 | 颗粒闪烁、纹理游走、局部碎裂 | 静态区域保护、帧混合回退；社区反馈 RIFE 4.17–4.26 部分慢动偶发“碎片式平滑”，需结合留出集实测 |
| 字幕、台标、HUD | 文字边缘扭曲、台标重影 | 字幕/OSD 后合成；固定区域掩码（Frayxel 平衡/标准档、lsfg-hexagon BacterIA） |
| 隔行、3:2 下拉、VFR | 梳齿、节拍抖动、音画漂移 | 前置反交错、60i IVTC 至 24p、VFR 归一为 CFR |

### 5.2 模型范式地图（按 AceVFI 分类）

综述 [AceVFI（IEEE TCSVT，`arXiv:2506.01061`）](https://arxiv.org/abs/2506.01061) 覆盖 250+ 篇论文，按学习范式分为**中心时刻插帧（CTFI）**与**任意时刻插帧（ATFI）**。端侧播放器若要支持 24→60 等非整数倍或自适应目标帧率，ATFI 能力是硬门槛。

| 家族 | 代表工作 | 核心思路与范式 | 强项 | 短板与移动端部署现状 |
| --- | --- | --- | --- | --- |
| 经典块匹配光流 | MVTools、SVPflow、FFmpeg `minterpolate`、QCOM ME、[Frayxel](https://github.com/shiquc/Frayxel-Frame-Generation) | 分块搜索 + 双向光流 + 后向 warp（Frayxel 另带轻量训练融合权重）；ATFI | 算力低、可实时、易驻留 GPU/硬件块 | 大运动与非刚性遮挡易撕裂，依赖切镜与遮挡工程调参 |
| 显式光流深度学习 | [RIFE](https://github.com/hzwer/Practical-RIFE)、IFRNet、GMFSS、[SGM-VFI（CVPR 2024）](https://arxiv.org/abs/2404.06913)、[PerVFI（CVPR 2024）](https://arxiv.org/abs/2404.06692) | 粗到细估计双向/中间流与掩码再合成；SGM-VFI 加稀疏全局匹配攻克大运动；PerVFI 用非对称融合压制模糊鬼影；多数支持 ATFI | RIFE 是实时部署事实标准；GMFSS 为离线动画上限；SGM/PerVFI 显著改善大运动与感知锐度 | `GridSample`/Warp 与迭代光流对 NPU 极不友好，INT8 易掉点（见 §7.2） |
| 隐式与非均匀运动 | [GIMM-VFI（2024）](https://arxiv.org/abs/2407.08680)、[InterpAny（ECCV 2024 Oral）](https://www.ecva.net/papers/eccv_2024/papers_ECCV/html/4908_ECCV_2024_paper.php)、[BiM-VFI（CVPR 2025）](https://arxiv.org/abs/2412.11365) | 坐标网络隐式编码时空运动先验（GIMM）、距离索引消解速度歧义（InterpAny）、双向运动场建模加减速（BiM-VFI）；原生 ATFI | 解决匀速假设带来的轨迹模糊；GIMM 可一次估计生成多张 | 计算偏重，移动端与 VapourSynth 插件生态薄弱；SMDAF 实测 D-/DR-IFRNet 动画细节偏弱 |
| 一次估计多次合成 | [M2M-VFI（CVPR 2022）](https://arxiv.org/abs/2204.03513)、LSFG 4、Frayxel、GIMM | 每对源帧只算一次运动场，复用合成多张中间帧；ATFI | 高倍率（3×–6×）显著摊薄最贵的光流开销 | 原始 M2M-VFI 偏 CUDA；工程落地见 LSFG 4 与 Frayxel |
| 状态空间模型 | [VFIMamba（NeurIPS 2024）](https://neurips.cc/virtual/2024/poster/96629) | Mixed-SSM Block 交错排布相邻帧 token + 通道注意力，线性复杂度全局感受野 | 2K/4K 高分辨率大运动基准 SOTA | 移动端算子、量化与播放器实践缺失 |
| 码流运动矢量先验 | [ANVIL（2026，投 TCSVT）](https://arxiv.org/abs/2603.26835) | 复用 H.264 解码器导出 MV 预对齐，4 级纯卷积 U-Net 修复残差；CTFI（固定 2×） | 全 Conv+ReLU，HTP 计算密集占比 77%（论文称 RIFE 约 5%），INT8 仅掉 0.19 dB | 强绑定 H.264 软解导出 MV、固定倍率，HEVC/AV1 尚未打通 |
| 扩散与生成式 | [MoMo（AAAI 2025）](https://arxiv.org/abs/2406.17256)、[SPEED（ACM MM 2026）](https://arxiv.org/abs/2607.15585) | MoMo 对光流做运动解耦扩散；SPEED 用一步像素扩散 + 动态 patch + 仅更新噪声注意力 | 极端大运动与 4K 感知 SOTA（SPEED 称 SNU-FILM LPIPS 降 8.8%、快 63.3%、4K LPIPS 最高改善 51.5%） | 仍远非手机实时，适合离线慢动作或修复 |
| 联合去模糊 / 核方法 | [VIDUE（CVPR 2023）](https://arxiv.org/abs/2303.15043)、CAIN、FLAVR | 多帧联合插值去模糊（VIDUE）；3D 卷积/通道注意力直接合成（FLAVR/CAIN） | 无显式光流或直指原生高帧率清晰度 | 计算重或固定倍率，仅作离线/NPU 算子对照 |

### 5.3 RIFE 版本选型事实

据 [Practical-RIFE README](https://github.com/hzwer/Practical-RIFE) 与 [protocol 记录](https://github.com/hzwer/Practical-RIFE/blob/main/docs/model-performance.md)：

- **版本谱系**：4.7–4.10 借鉴 SAFA 优化动画；4.17 引入 FILM gram loss；4.25（2024-09）增加 flow block 与新 `scale_list`，作者称动画明显改善，目前仍是官方默认推荐；4.25 Lite（2024-10）为低算力档；4.26 为复现基线；4.9 属早期 7 通道结构，SM8650 QNN PoC 选用它是看重其单步图结构与 NPU 校准匹配，而非榜单名次。所有官方下载权重为 MIT。
- **官方 192 例 CPU 基准（须注意口径）**：样本为 Vimeo（448×256）、Vimeo7（448×256，1/7→4）与 ATD-12K 社区镜像（960×540）各 64 例，CPU 4 线程 FP32，输入补齐至 128 倍数。结果：4.18 平均 LPIPS 最低（0.019009，607.7 ms），4.22 Lite 最划算（0.020387，509.1 ms），4.26（0.020685，607.7 ms），4.25（0.020813，596.4 ms），原论文 RIFE（0.030309，693.0 ms），FFmpeg MCI search16（0.037804，218.6 ms，**含每帧对起子进程与 RGB/YUV 转换**；神经网络耗时不含加载与前处理）。4.25 Lite 不在该五模型表内。数据不可外推为手机 1080p GPU/NPU 延迟，但证明模型并非越新感知越优。
- **离线动画上限**：GMFSS Fortuna（union / SVFI pg104）在受控 A/B 中重影和线条断裂仍少于 RIFE 4.25/4.26，但 1080p 在 RTX 4090 PyTorch 上仅约 16 fps（A4000 TRT 约 7 fps），且 `vs-gmfss_fortuna` 封装自 2023-04 停更。

### 5.4 评测方法

- **真值数据集**：常规用 Vimeo90K、SNU-FILM（含 extreme 档）、X4K1000FPS、Middlebury、Sintel、DAVIS；**动画专项必含 ATD-12K**。指标组合：PSNR 偏爱平滑，感知与运动一致性须配 LPIPS、FloLPIPS、VMAF 与时间一致性指标（tOF / warping error / 逐帧差人工盲测）。
- **无真值留出测试**：对原生 60 fps 素材抽奇数帧重建并回比原生帧，配合合成平移/遮挡/硬切/细线/字幕样片（沿用 SMDAF 现有 MAE、局部细节衰减与硬切误差协议）。
- **端到端播放口径**：同机同温测冷启与热机 10–30 分钟持续吞吐、P50/P95 单帧耗时、生成/丢弃/重复帧计数、起播与 seek 恢复时间、温升与功耗；按内容分桶（实拍慢/快动、动画、屏幕文字、低光、HDR）出结论。

## 6. 推理栈与运行时选型

| 层级 | 选项 | 现状与取舍 |
| --- | --- | --- |
| GPU 通用推理 | [ncnn](https://github.com/Tencent/ncnn)（Vulkan）、MNN（Vulkan/OpenCL） | ncnn Vulkan 是 Android 跑 RIFE 最成熟开源路径，无厂商绑定，适合离线/分段预处理与跨 SoC 兜底 |
| 跨平台 NPU 委托 | **LiteRT `CompiledModel` + Qualcomm QNN 委托**、ONNX Runtime（QNN EP） | **NNAPI 自 Android 15 已废弃**，新项目禁止押注；[LiteRT `CompiledModel` 的 Qualcomm 后端](https://ai.google.dev/edge/litert/next/qualcomm)支持 AOT 与端侧编译，省去直接维护 QNN 胶水代码；算子覆盖需按模型逐一验证 |
| 原生 NPU / DSP | Qualcomm QNN（QAIRT SDK）、MediaTek NeuroPilot、原始 Hexagon DSP（如 `lsfg-hexagon`） | 性能与能效上限最高；代价是 context binary 与 HTP 架构强绑定（v73/v75/v79/v81 不互通）、算子与量化敏感、受系统权限约束 |
| 实时光流 SDK | [Frayxel FXFG](https://github.com/shiquc/Frayxel-Frame-Generation)（MIT，Android Vulkan）、`lsfg-vk` Android 分支 | Frayxel 授权干净且具备安卓真机基线，最适合与自研 GLES MEMC 对照；LSFG 受商业 DLL 授权与捕获模式限制 |

## 7. Android 硬件实测、NPU 避坑与系统硬约束

### 7.1 移动端实测汇总（口径严格区分）

| 平台 | 方案 | 实测结果 | 口径与来源成熟度 |
| --- | --- | --- | --- |
| 骁龙 8 Gen 3 / Adreno 750 | RIFE 4.6 ncnn Vulkan FP16 | 320×180 ~8.5 ms、480p ~80 ms、720p ~164 ms、1080p ~364 ms、4K ~1.79 s | vivo V2403A（Android 16，未 root）CLI 单帧调用，未剥离进程/PNG 开销；同机 4 层演示 NPU 超分 720p→1440p 9.3 ms、1080p→4K 24.8 ms。[muka.cool](https://muka.cool/android-realtime-sr-memc) `[个人实测]` |
| 骁龙 8 Gen 3 / HTP v75 | RIFE 4.9 7 通道任意 t 光流（QNN）+ Adreno 全尺寸 warp | 纯 NPU：192×320 W8A16 **9.89 ms**（57.95 dB，0.017 px MAE）；192×320 W8A8 **5.80 ms**（0.239 px）；128×256 W8A8 **3.35 ms**（0.233 px） | 小米 14，Media3 + GLES3，输出覆盖 360p–4K（≤45 fps 源至 60 fps）；表内为纯 NPU 延迟，不含 warp 与呈现。[SM8650 QNN PoC](https://github.com/krisreynolds78-hub/sm8650-qnn-video-npu-poc) `[早期PoC]` |
| 骁龙 8 Gen 3 / HTP v75 | ANVIL：H.264 MV 先验 + 855K 纯卷积 U-Net（INT8） | 纯 NPU 1080p **12.8 ms**（SM8550 15.5 ms，天玑 9300/9400+ 论文级 24.4/25.5 ms）；30 分钟端到端 30→60 中位 **28.4 ms**（CPU 2.9 + GPU 3.7 + 拷贝 0.9 + 异步 HTP **17.0** + GPU 后处理 3.3 ms） | 54,623 帧全日志（含全帧日志额外 ~4°C 温升），INT8 掉点 −0.19 dB；仅 H.264 1080p 软解固定 2×。[ANVIL](https://github.com/NihilDigit/mpv-android-anvil) `[论文伴随]` |
| REDMI K80 Ultra / Mali-G925 MC12 | Frayxel FXFG v0.9.1 Android Vulkan | GPU（光流+合成）中位数：720p 平衡 2× **3.44 ms** / 性能 2× **2.43 ms**；1080p 平衡 2× **8.38 ms** / 4× **8.94 ms** / 6× **9.74 ms**，性能 2× **6.31 ms** | Android 17，游戏实录片段，未锁频；未含真实播放采集、呈现延迟与长时热稳。[Frayxel 实验记录](https://github.com/shiquc/Frayxel-Frame-Generation/blob/main/experiments/android/v0.9.1/README.md) `[活跃开源]` |
| 骁龙 8 Gen 2 / Hexagon V73 | `lsfg-hexagon`（Hexagon DSP 跑 LSFG） | LSFG 3.1 1080p 2× ~11 ms；LSFG 4 光流：576×324 **2.5 ms**、960×540 **4.9 ms**、1280×720 **8.3 ms**（矩阵单元）/ 11.1 ms（纯向量）；并发 1080p 游戏 1280×720 光流均值 7 ms / 最坏 10.3 ms | AYN Thor（需开启 cDSP 且 SELinux permissive）；依赖用户自备 `Lossless.dll`。[lsfg-hexagon](https://github.com/daniel-h-0/lsfg-hexagon) `[早期开源]` |
| SM8850 / 8 Elite Gen 5 | 硬件规格（无公开 VFI 实测） | [Adreno 840](https://news.qq.com/rain/a/20250925A06VL300) 分片架构 + HPM；Hexagon NPU（V81）较上代提速 37%、能效升 16%，新增 INT2 / FP8 与硬件矩阵加速 | [高通产品简报](https://www.qualcomm.com/content/dam/qcomm-martech/dm-assets/documents/Snapdragon-8-Elite-Gen-5-product-brief.pdf) `[厂商宣称]`，待 SMDAF 实机测得真实 VFI 吞吐 |

### 7.2 硬件运动估计扩展与 NPU 工程避坑

- **Adreno 硬件运动估计与外推扩展**：
  - [GL_QCOM_motion_estimation](https://registry.khronos.org/OpenGL/extensions/QCOM/QCOM_motion_estimation.txt)（GLES 扩展 #326，2020）：`TexEstimateMotionQCOM(ref, target, output)` 与带区域掩码（`GL_R8UI`）的 `TexEstimateMotionRegionsQCOM`。输入须为 `GL_R8` 或含亮度面的 `EGLImage`，且**宽高必须是 `MOTION_ESTIMATION_SEARCH_BLOCK_X/Y_QCOM`（常见 8×8）的整数倍**；输出 `GL_RGBA16F`（R/G 为像素位移 X/Y，B/A 保留），warp 与融合由应用着色器完成。[高通官方示例](https://github.com/RodrigoHolztrattner-QuIC/adreno-gpu-opengl-es-code-sample-framework)含 `motion_estimation` 完整工程，B 站 Innocent Lab 亦将其作为首选路径。
  - [GL_QCOM_frame_extrapolation](https://registry.khronos.org/OpenGL/extensions/QCOM/QCOM_frame_extrapolation.txt)（#333，2020）：`ExtrapolateTex2DQCOM(src1, src2, output, scaleFactor)`。正值外推未来帧，规范同时定义 **负 `scaleFactor` 指向 `src2` 之前的时刻**（插值语义，但画质未作规范保证且取决于驱动支持）。SM8850 上需先实测两项扩展是否保留及输出质量。
- **Android QNN / Hexagon NPU 实机坑清单**（综合 QNN PoC、`lsfg-hexagon` 与 `muka.cool`）：
  1. **Android 12+（`targetSdk ≥ 31`）CDSP 链接命名空间**：Manifest 必须声明 `<uses-native-library android:name="libcdsprpc.so" android:required="false" />`（及 `libadsprpc.so`/`libsdsprpc.so`），Gradle 保持 `useLegacyPackaging = true` 且禁止 strip `libQnn*.so`（`keepDebugSymbols += "**/libQnn*.so"`），否则 `QnnDsp` 报 `deviceCreate error 14001`。
  2. **零拷贝加载 context binary**：Gradle 配置 `noCompress += "bin"`，使 `AAsset_getBuffer()` 直接 mmap 映射避免堆拷贝。
  3. **SELinux 与未签名模块差异**：零售机行为不统一。vivo 骁龙 8 Gen 3 放行 QNN 未签名 HTP 模块（`muka.cool`），小米 14 跑通 QNN HTP；而原始 Hexagon cDSP 路径（`lsfg-hexagon`）在 SELinux enforcing 下会被拦，部分骁龙 8 Elite 掌机甚至禁止 App 加载高通 NPU 库。应用必须做运行时探测与平滑回退。
  4. **量化与算子陷阱**：ANVIL 证明迭代光流状态在 INT8 PTQ 下会因量化误差累积崩塌；QNN PoC 发现 RIFE 4.9 的 `GridSample` 在 HTP FP16 模式崩塌，且 W8A16 若仅单向采样校准会产生偏移/双倍流，必须用 `±dx/±dy` 对称平移样本覆盖 `t ∈ [0.08, 0.92]` 校准才能把光流误差压到 0.017 px。

### 7.3 解码、显示、ARR 与 DRM 硬约束

- **解码与 DRM**：补帧要求解码帧输出到应用可读 Surface，不能走 Tunneled 模式。Widevine L1 受保护视频解密后位于安全内存（TrustZone），GPU 不可读，仅 HWC/DPU 硬件叠加层可消费（见 [SmartPerfetto 管线说明](https://github.com/Gracker/SmartPerfetto/blob/6de987e5620c670fe3a067f3680f0c2f864f1a41/rendering_pipelines/video_overlay_hwc.md)）。补帧只适用于本地文件、明文流或 L3，悬浮窗捕获同样绕不过安全内存。
- **刷新率 API 与 Android 15/16 ARR**：
  - 按 [Android 帧率指南](https://developer.android.com/media/optimize/performance/frame-rate)，视频应用调用 `Surface.setFrameRate(rate, FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)`（两参兼容性标志自 **Android 11 / API 30** 引入；**Android 12 / API 31** 新增第三参 `changeFrameRateStrategy`），并配合 `MediaCodec.releaseOutputBuffer(index, renderTimestampNs)` 与 Choreographer 控节奏。
  - **Android 15 起引入自适应刷新率（ARR）**，将面板物理 VSync 频率与显示模式解耦，支持的面板可在单一显示模式内按离散 VSync 步进贴合内容帧率，避免模式切换卡顿；**Android 16** 进一步提供 `Display.hasArrSupport()` 与 `getSuggestedFrameRate()`。是否能无抖动播放 24→48，应以运行时 ARR 与面板模式查询为准，不再静态写死假设。
- **热控与电量门控**：补帧在移动端属于游戏级重负载（SVPlayer 官方口径；ANVIL 30 分钟实测受 DVFS 节流影响显著）。默认关闭、由用户显式开启，并接入 `PowerManager` 热状态与 ADPF `PerformanceHint` / Thermal API，过热或低电量时自动降档至光流或直通原帧。

## 8. 选型方法论

| 业务场景 | 首选方案 | 备选与前提 |
| --- | --- | --- |
| 本地/非 DRM 视频，接受等待，追画质 | 分段 AI 预处理 + 硬编码（SMDAF 现有路线） | 旗舰端实时 AI 达标后切应用内直显，省等待与磁盘 |
| 实时零等待，中低端或长续航优先 | GPU/硬件光流（GLES MEMC、QCOM 运动估计、Frayxel Vulkan） | 叠加切镜保护、固定区域掩码与帧混合回退 |
| 实时零等待，旗舰机追画质 | 应用内异构 AI：NPU 低分辨率光流 + GPU 全分辨率 warp | 须先过热机 30 分钟吞吐、功耗与权限探测门槛 |
| 24 fps 电影在现代高刷屏 | 面板支持 ARR 或 48/96/144 Hz 时可用 24→48；锁 120 Hz 时优先 24→60（2:1）或原生 5:5 | 由用户决定是否要“平滑感”，不强推补帧 |
| 覆盖第三方非 DRM App | 仅作研究项（参考 LSFG-Android 捕获悬浮窗） | 接受 50–80 ms 延迟、系统弹窗与无法上架商店的约束 |

落地闭环：先按 §1 算吞吐与等待预算 → 同机跑 10–30 分钟热机端到端评测（30→60 与 24→48 分测）→ 过留出集画质与时间一致性门槛 → 白名单按实测吞吐分档上线，保留播放器内一键 A/B 对比与自动降档。

## 9. 工程技巧速查

| 技巧 | 做法 | 依据与边界 |
| --- | --- | --- |
| 刷新率与 ARR 先探测、倍率后定 | 启动时查 `Display.hasArrSupport()` 与可用模式，再在 24→48、24→60 与原生 5:5 间选整除目标；非整数倍走单遍任意 t，不叠串行 2× | 避免 2:3 节拍不齐与串行 2× 模糊叠加 |
| 运动低分辨率、合成全分辨率 | 运动预测压到 1/2–1/4 宽高或固定 192×320，warp/融合留在原尺寸 | SMDAF `MotionDivisor`；QNN PoC 192×320 光流输出至 4K；需核对细线与字幕边缘 |
| NPU 算光流/残差、GPU 做采样合成 | 把 `GridSample`/warp 留给 Adreno，NPU 只跑低分辨率光流（W8A16 对称校准）或纯 Conv+ReLU 残差 | 绕开 HTP `GridSample` FP16 崩塌与 INT8 迭代光流掉点 |
| 一次估计、多次合成 | ≥3× 倍率时每对源帧只跑一次光流，按多相位分别合成 | Frayxel 1080p 2×→6× 仅增 1.36 ms（8.38→9.74 ms）；LSFG 4 同理 |
| 复用硬件 ME 或码流 MV | 优先探测 `GL_QCOM_motion_estimation` 替代自研金字塔光流；H.264 软解场景可参考 ANVIL 导出 MV 预对齐 | QCOM 扩展需输入为搜索块整数倍；ANVIL 路线受编码格式与软解功耗限制 |
| 静帧、重复帧与硬切前置门控 | 帧差低于阈值复用、切镜 SAD 门控直通；捕获源先去重 | LSFG-Android 120 Hz 抓 30 fps 丢 75% 重复帧；2D 动画拍二/拍三必先去重 |
| 裁黑边再推理 | 2.39:1 宽银幕先裁上下黑边再推理，输出贴回 | 省 20%–30% 像素并消除黑边光流畸变；注意宽高对齐与动态画幅切换 |
| GPU Surface 直入编码器 | 预补帧合成后经 `MediaCodec.createInputSurface()` + EGL 时间戳直编，省 CPU RGB 回读 | 需同步校验 `CodecCapabilities` 与 90 kHz 时间基切段精度 |
| 字幕后置 + 静态 HUD 掩码 | 字幕/弹幕在补帧后叠加；烧录台标/固定 UI 用掩码保护 | 防止文字扭曲；参考 Frayxel 与 BacterIA 1/4 分辨率掩码方案 |
| 呈现日志驱动调优 | 始终用播放器真实呈现/丢帧计数验证，不拿离线单帧吞吐当真播结论 | TwixtPlayer 与 SVP 社区均验证管线突发调度可令高算力 GPU 掉帧 |
| 版本选型看留出集，不追最新号 | 4.25/4.25 Lite 为基线，4.18 与 4.22 Lite 纳入离线对照；动画高质对照 GMFSS | Practical-RIFE 192 例基准中 4.18 LPIPS 低于 4.25/4.26 |
| 仅亮度光流 / 色度降载（待验） | 仅取 Y 平面做运动估计（QCOM ME 已要求亮度输入），色度由原帧 warp 或简化混合 | 省带宽与算力；需验证彩色细字与 HDR 色边 |

## 10. 对 SMDAF 的建议

现有路线（ncnn Vulkan + RIFE 4.25 Lite 分段预处理；GLES MEMC 实时；QNN/LiteRT 验证中）方向成立，无需推倒重来。按投入产出排序：

1. **SM8850 持续热机基线（最高优先）**：1080p 30→60 与 24→48 各跑 10–30 分钟，拆项记录冷/热机 P50/P95 推理、合成、编码耗时、掉帧与温升，对照 §1 预算（33.3 / 41.7 ms）并测 `MotionDivisor` 1/2/4 曲线。
2. **ARR 与刷新率整除验证**：在目标机实测 `Display.hasArrSupport()` 与 `Surface.setFrameRate(rate, FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)` 的真实面板切换行为，对比“24 原生 120 Hz 5:5”“24→48（ARR/切频）”“24→60”“30→60”的观感与掉帧，再定默认倍率。
3. **QNN 低分辨率光流 + Adreno 合成**：对照现有 `core/vfi-qnn` 整图路线，测试 HTP v81 上低分辨率光流（重点验证 W8A16 双向对称校准与 W8A8 精度/速度拐点）+ Adreno 全尺寸 warp，并按 §7.2 补齐 Android 12+ CDSP 打包与 `noCompress += "bin"` 配置。
4. **QCOM 硬件运动估计探测**：做最小原型确认 SM8850 驱动是否保留 `GL_QCOM_motion_estimation`（及 `GL_QCOM_frame_extrapolation` 负 `scaleFactor` 行为），评估替换 GLES MEMC 五级金字塔光流或作为残差网络输入的能效收益。
5. **预编码零拷贝改造**：将分段预处理从“GPU 合成→CPU RGB 回读→编码器”改为直喂 MediaCodec 输入 Surface，实测单位时间生成量提升与长片 PTS 精度。
6. **Frayxel Vulkan 实时对照**：将 Frayxel FXFG（MIT，Android Vulkan v0.9.1）与现有 GLES MEMC 在 SM8850 上同片源 A/B，重点比大运动、切镜、HUD 保护与长时功耗。
7. **码流 MV 先验（ANVIL 式）小范围验证**：仅针对 H.264 定倍率 2× 评估 CPU 导出 MV + GPU 预对齐 + 轻量纯卷积残差在 HTP v81 上的端到端耗时与软解功耗账，决定是否值得投入。
8. **画质回归补齐**：将 ATD-12K / 原生高帧率留出集、时间一致性指标与字幕/细线场景纳入回归；HDR/10bit 单开分支评估，未过门槛不合入主路径。捕获悬浮窗仅保留为研究参考。

## 11. 来源汇总

产品与工程：

- [SVP 4 Wiki](https://www.svp-team.com/wiki/Main_Page) · [SVPlayer Wiki](https://svp-team.com/wiki/SVPlayer) · [SVP 论坛：RIFE is dead?（2026-02）](https://svp-team.com/forum/viewtopic.php?pid=88314) · [New RIFE filter / TRT-RTX 讨论](https://svp-team.com/forum/viewtopic.php?pid=88936)
- [Bluesky Frame Rate Converter](https://bluesky-soft.com/en/BlueskyFRC.html) · [TwixtPlayer](https://github.com/SamyJoe-1/TwixtPlayer) · [PancakeTAS/lsfg-vk](https://github.com/PancakeTAS/lsfg-vk) · [PotPlayer LS 插件](https://github.com/mykim0409/potplayer-ls-plugin)
- [Frayxel Frame Generation](https://github.com/shiquc/Frayxel-Frame-Generation)（[Android v0.9.1 实测](https://github.com/shiquc/Frayxel-Frame-Generation/blob/main/experiments/android/v0.9.1/README.md) · [权重来源](https://github.com/shiquc/Frayxel-Frame-Generation/blob/main/PROVENANCE.md)） · [MPV-FXFG](https://github.com/xlocalmanx/MPV-FXFG)
- [LSFG-Android](https://github.com/FrankBarretta/LSFG-Android) · [lsfg-hexagon](https://github.com/daniel-h-0/lsfg-hexagon) · [Bilibili Innocent Lab](https://github.com/jichuo1/Bilibili_Innocent_Lab) · [SM8650 QNN PoC](https://github.com/krisreynolds78-hub/sm8650-qnn-video-npu-poc) · [muka.cool 骁龙 8 Gen 3 实测](https://muka.cool/android-realtime-sr-memc)
- [Flowframes（官方）](https://github.com/n00mkrad/flowframes) · [Topaz Video 帧插值文档](https://docs.topazlabs.com/topaz-video/filters/frame-interpolation) · [RTX Video Studio](https://github.com/Aftrel/rtx-video-studio) · [vs-mlrt](https://github.com/AmusementClub/vs-mlrt) · [VapourSynth](https://github.com/vapoursynth/vapoursynth)

模型、算法与评测：

- [Practical-RIFE](https://github.com/hzwer/Practical-RIFE)（[评测协议](https://github.com/hzwer/Practical-RIFE/blob/main/docs/model-performance.md)） · [ECCV2022-RIFE](https://github.com/hzwer/ECCV2022-RIFE) · [nihui/rife-ncnn-vulkan](https://github.com/nihui/rife-ncnn-vulkan) · [HolyWu/vs-rife](https://github.com/HolyWu/vs-rife) · [HolyWu/vs-gmfss_fortuna](https://github.com/HolyWu/vs-gmfss_fortuna)
- [AceVFI 综述（TCSVT）](https://arxiv.org/abs/2506.01061) · [ANVIL 论文](https://arxiv.org/abs/2603.26835) · [ANVIL Android Demo](https://github.com/NihilDigit/mpv-android-anvil) · [SPEED（ACM MM 2026）](https://arxiv.org/abs/2607.15585)
- [BiM-VFI（CVPR 2025）](https://arxiv.org/abs/2412.11365) · [MoMo（AAAI 2025）](https://arxiv.org/abs/2406.17256) · [VFIMamba（NeurIPS 2024）](https://neurips.cc/virtual/2024/poster/96629) · [GIMM-VFI](https://arxiv.org/abs/2407.08680) · [InterpAny（ECCV 2024 Oral）](https://www.ecva.net/papers/eccv_2024/papers_ECCV/html/4908_ECCV_2024_paper.php) · [SGM-VFI（CVPR 2024）](https://arxiv.org/abs/2404.06913) · [PerVFI（CVPR 2024）](https://arxiv.org/abs/2404.06692) · [VIDUE（CVPR 2023）](https://arxiv.org/abs/2303.15043) · [M2M-VFI（CVPR 2022）](https://arxiv.org/abs/2204.03513)
- [4q4r/anime_upscale 个人调研归档（2026-10，二手参考）](https://github.com/4q4r/anime_upscale/blob/61f4985f9897f776bf5f6f64a5f2ace9c7643fdf/research/01-interpolation.md)

编码、平台与硬件：

- [Interpolation-Aware Bitrate Ladder Optimization（ICASSP 2026）](https://ieeexplore.ieee.org/document/11464354) · [H.264 解码侧超分与插帧（DCC 2013）](https://ieeexplore.ieee.org/document/6543044) · [FRUC 与 HEVC RDO 整合（TIP 2018）](https://ieeexplore.ieee.org/document/8089419)
- [GL_QCOM_motion_estimation](https://registry.khronos.org/OpenGL/extensions/QCOM/QCOM_motion_estimation.txt) · [GL_QCOM_frame_extrapolation](https://registry.khronos.org/OpenGL/extensions/QCOM/QCOM_frame_extrapolation.txt) · [Adreno GLES 示例框架](https://github.com/RodrigoHolztrattner-QuIC/adreno-gpu-opengl-es-code-sample-framework)
- [Android 帧率指南](https://developer.android.com/media/optimize/performance/frame-rate) · [Android 自适应刷新率（ARR）](https://developer.android.com/develop/ui/views/animations/adaptive-refresh-rate) · [NNAPI 迁移指南](https://developer.android.com/ndk/guides/neuralnetworks/migration-guide) · [LiteRT Qualcomm NPU](https://ai.google.dev/edge/litert/next/qualcomm) · [Vulkan AHardwareBuffer 外部内存](https://registry.khronos.org/vulkan/specs/latest/man/html/VK_ANDROID_external_memory_android_hardware_buffer.html) · [SmartPerfetto DRM Overlay 管线](https://github.com/Gracker/SmartPerfetto/blob/6de987e5620c670fe3a067f3680f0c2f864f1a41/rendering_pipelines/video_overlay_hwc.md)
- [Snapdragon 8 Elite Gen 5 产品简报](https://www.qualcomm.com/content/dam/qcomm-martech/dm-assets/documents/Snapdragon-8-Elite-Gen-5-product-brief.pdf) · [Adreno 840 / Hexagon 发布报道](https://news.qq.com/rain/a/20250925A06VL300) · [MediaTek MiraVision](https://728015.hs-sites.com/zh-cn/technology/miravision-for-smartphones) · [Pixelworks X7](https://www.pingwest.com/a/287460) · [iQOO 11 V2 报道](https://news.pconline.com.cn/broadcasting/2212/15689665.html) · [逐点半导体访谈](https://laoyaoba.com/n/868090)
