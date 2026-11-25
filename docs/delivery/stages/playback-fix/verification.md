# alpha.2 播放修复验证

日期：2026-10-30。工作区版本：`0.1.0-alpha.2`，`versionCode=2`。

## 结论

已复现旧版播放请求的 CDN 403，并通过同一签名媒体地址的 User-Agent 对照定位
直接触发条件。修复使用桌面浏览器 User-Agent，补齐音频备用、编码选择和具体错误提示。
JVM、Lint、Debug/Release 构建和 APK 签名检查通过。
2026-10-31 已在 API 36 模拟器验证画面、音频解码、连续播放、暂停、
进度拖动和后台恢复。

本轮为工作区修复版本；alpha.1 历史产物和记录保留。

## 复现与原因

用户报告安卓安装版所有视频都显示“播放流不可用，可能受登录、版权或 CDN 限制”。
该文字来自播放器对所有 `PlaybackException` 的统一处理。

使用公开 BV `BV1GJ411x7h7` 匿名请求，详情和播放接口均返回 `code=0`。
保持同一新鲜 DASH 地址与 Range 请求一致，仅改变 User-Agent 和 Referer：

| User-Agent | Referer | 结果 |
| --- | --- | --- |
| 原 Android 移动浏览器 | 根路径 | HTTP 403 |
| 原 Android 移动浏览器 | 具体视频路径 | HTTP 403 |
| 桌面浏览器 | 根路径 | HTTP 206，`video/mp4` |
| 桌面浏览器 | 具体视频路径 | HTTP 206，`video/mp4` |

原请求头下，选中的音视频主地址及所有备用地址均返回 HTTP 403。
桌面请求头下额外探测标准 DASH 和 HTML5 MP4，两者均取得 HTTP 206。
本轮保留 `fnval=4048`；PiliPlus 同样使用该参数。

以上为当前 Windows 网络的匿名实验；手机网络与解码结果单独验收。
实验只保留状态和格式结论，签名 URL、完整响应和请求头不入库。

## 修复范围

- API 与媒体请求统一使用桌面浏览器 User-Agent。
- AVC 编码优先，同编码下取最高可用画质；缺少 AVC 时保留其他编码选择。
- Media3 启用设备解码器回退。
- 保留音频备用 URL，仅切换实际失败轨道，保留播放位置与播放意图。
- HTTP、网络与解码失败分别提示；用户可重新解析源，并保留详情和已加载评论。

第三方源码与来源见
[第三方播放实践](../../../research/third-party-playback-practices-2026-10.md)。

## 构建与行为检查

JDK 读取用户级 `%USERPROFILE%/.gradle/gradle.properties` 中的
`org.gradle.java.home`，启动器沿用同一 JDK；使用项目已有 Gradle 8.13。
本机 `local.properties` 改用相对 SDK 路径，保持 Git 忽略。

在沙箱外执行项目统一检查入口：

```powershell
$jdkProperty = Get-Content -LiteralPath (Join-Path $env:USERPROFILE '.gradle/gradle.properties') |
    Where-Object { $_ -match '^org\.gradle\.java\.home\s*=' } |
    Select-Object -Last 1
$env:JAVA_HOME = ($jdkProperty -split '=', 2)[1].Trim()
.\scripts\test\check.ps1 -Offline -GradlePath .\tools\gradle-8.13\bin\gradle.bat `
    -GradleArguments @('--no-daemon', '-Pkotlin.compiler.execution.strategy=in-process')
```

结果：`BUILD SUCCESSFUL`。

| 检查 | 结果 |
| --- | --- |
| JVM | 13 类、83 项，0 failures、0 errors、0 skipped |
| 播放业务回归 | 9 项选流、2 项独立轨道备用、10 项视频状态测试全部通过 |
| Lint | 0 errors、8 个既有依赖版本提示 |
| Debug | 构建通过，APK v2 签名校验通过 |
| Release | 未签名产物构建通过 |
| Python 适配器 | 6 项通过 |
| 补丁空白检查 | `git diff --check` 通过 |

SDK 仍提示 Platform 36 路径重复及工具 XML 版本差异，本轮构建完成。
沙箱内构建曾无法解析缓存的 Android Gradle 插件；沙箱外使用同一用户级 JDK 配置通过。

Debug 安装包：
`artifacts/0.1.0-alpha.2/smdaf-0.1.0-alpha.2-debug.apk`。
包名 `com.smdaf.app`，版本 `0.1.0-alpha.2`，`versionCode=2`；
包含 ARM64、ARMv7、x86 和 x86_64 原生库。

## 2026-10-31 模拟器播放复验

结论：alpha.2 的公开视频播放主链路通过模拟器复验，本轮样本未出现
原“登录、版权或 CDN”失败。

### 环境与方法

- 使用已有 API 36 Google APIs x86_64 镜像、WHPX 和软件图形渲染。
- 在项目 `.tmp/playback-emulator-20261031/` 建立独立 AVD 副本，
  名称 `SMDAF_Playback_API36`，ADB 序列号 `emulator-5560`。
- 宿主执行器返回 `setup refresh had errors`，因此使用工作区内的临时副本完成验证。
- 使用现有 SDK 的 `emulator.exe` 和 `adb.exe`；Android CLI 用户缓存锁访问受限。
- 覆盖安装已归档的 alpha.2 Debug 包，设备确认 `versionCode=2`。
- 匿名搜索 `Kotlin`，打开首个结果“2026 现代 Android 开发完整课程｜
  Kotlin + Jetpack Compose”，作者“黑马pink讲前端”，首个分 P 为 5 分 04 秒。
- 原始截图、安装记录保存在被 Git 忽略的
  `evidence/20261031-emulator-playback/`。

### 结果

| 检查 | 结果与证据 |
| --- | --- |
| 安装、启动与匿名首页 | passed；显示登录引导，安装记录确认 alpha.2 |
| 主动关键词搜索 | passed；`Kotlin` 返回结果 |
| 视频准备 | passed；480p 首帧、05:04 时长、初始暂停，见 `01-prepared.png` |
| 连续播放 | passed；画面变化，进度从 00:00 前进至 01:22，见 `02-playing.png`、`04-paused.png` |
| 暂停、恢复 | passed；暂停后画面保持，恢复后继续推进，见 `08-pause-stable-start.png`、`09-pause-stable-end.png` |
| 进度拖动 | passed；拖到约 02:40 后继续播放至 02:46，见 `10-seek-playing.png` |
| 后台 30 秒后返回 | passed；后台音轨转暂停，热启动返回同一播放器后续播至 03:19，见 `11-background-return.png` |
| 视频与音频解码 | passed；创建 `c2.goldfish.h264.decoder` 和 `c2.android.aac.decoder`，AudioFlinger 有应用活动音轨和非静音信号 |
| 播放错误 | 本轮日志中 `Playback error`、`ExoPlaybackException`、`InvalidResponseCodeException` 和 `FATAL EXCEPTION` 均为 0 |

返回前台后的应用日志中，播放器初始化 1 次、释放 0 次，支持同一播放器恢复的结论。
本轮只记录脱敏日志结论，保留原有 JVM 与构建结果，未重新运行构建。

### 限制与后续

- 输入 BV 号作为搜索词时，搜索接口返回 HTTP 412；普通 `Kotlin` 搜索成功。
  该结果属于搜索请求限制，本轮通过可用搜索结果完成真实媒体验证。
- 宿主日志显示 `Could not init dsound audio driver`。已确认 AAC 解码和 Android
  音频轨道输出，电脑扬声器听感与声画同步保持待人工确认。
- 本轮未覆盖登录后权限、强制 CDN 故障切换与失败后重新解析地址。
