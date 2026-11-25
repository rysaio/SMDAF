# 第三方 B 站客户端播放实践

访问日期：2026-10-30。

## 结论

PiliPlus 与 PiliPala 的播放器均明确使用桌面浏览器 User-Agent 和 B 站根路径
Referer。[8][9][10] 两者也都请求 `fnval=4048`，然后按编码与画质选流。
因此，本轮优先修复请求头、编码选择和音频备用地址；保留现有格式请求参数。[1][11]

本项目同一新鲜 DASH URL 的匿名对照中，移动浏览器 User-Agent 返回 HTTP 403，
桌面浏览器 User-Agent 返回 HTTP 206；根路径与具体视频 Referer 的切换未改变该结果。
该证据直接支持调整本项目播放请求的 User-Agent，与上述两个项目的桌面 UA 实践一致。

本次完成 PiliPlus 与 PiliPala 的播放请求、编码选择和播放器请求头源码核实，
并补查 BiliYou 的播放源模型及 BBLL 作者的播放说明。签名过期自动刷新策略和专门的
403 错误处理仍待核实。

## 已核实的项目实践

| 范围 | 源码事实 | 对本项目的意义 |
| --- | --- | --- |
| PiliPlus 播放请求 | `VideoHttp.videoUrl` 的 UGC 参数通过 `WbiSign.makSign` 生成，包含 `cid`、`qn`、`fnval=4048`、`fourk=1`、`fnver=0`。[1] | 保留现有媒体格式请求参数；将接口签名演进作为后续兼容工作，按实际接口错误决定引入。 |
| PiliPlus 播放器请求头 | 播放器调用 `setMediaHeader(userAgent: BrowserUa.pc, referer: HttpString.baseUrl)`；`BrowserUa.pc` 为桌面 Mac Safari UA。[8][9] | 播放器显式使用桌面 UA 与 B 站根路径 Referer，移动设备平台与媒体请求 UA 分别处理。 |
| PiliPala 播放器请求头 | `DataSource` 的 `httpHeaders` 设置桌面 Mac Safari UA 与 `HttpString.baseUrl` Referer。[10] | 第二个项目提供相同的请求头实践依据。 |
| PiliPala 请求与选流 | 播放请求使用 `fnval=4048` 和 WBI；控制器先按画质筛选，再按 `codecs` 前缀匹配当前编码。[10][11] | 格式请求参数与最终选用编码分开；服务器返回顺序只作为数据顺序。 |
| 编码选择 | 编码模型区分 DVH1、AV1、HEVC、AVC；`findTargetVideo` 测试向选择器传入编码列表，并验证目标清晰度与邻近清晰度选择。[2][4] | 将清晰度和编码作为两个条件；避免把相同高度的首条视频直接当作最终选择。 |
| 备用地址模型 | `BaseItem` 解析 `baseUrl/base_url` 和 `backupUrl/backup_url`；`playUrls` 按主地址、备用地址顺序输出。[3] | 播放源模型需要完整保留备用地址。音频的实际 CDN 选择另有测试覆盖。[5] |
| CDN 选择 | CDN 测试覆盖 Akamai 签名主地址、签名备用地址、音频备用地址，以及缺少目标备用时保留原地址。[5] | 使用接口返回的备用地址，保留地址对应的签名参数。 |
| 音频 CDN 配置 | 测试单独覆盖 `isAudio: true` 与 `disableAudioCDN`，证明音频 CDN 选择有独立分支。[5] | 音频地址需要独立参与 CDN 处理。 |
| 签名 URL 完整性 | 测试明确要求选择签名备用时保持 URL 字节原样，并验证严格匹配 Akamai 主机名。[5] | 避免随意重写 CDN 域名或重新拼接签名参数。 |
| API 错误 | 播放请求检查业务 `code`，失败分支返回响应中的 `message`。[1] | 区分 API 拒绝、CDN HTTP 错误、网络连接和设备解码错误，保留可操作的错误信息。 |
| BiliYou 播放源 | `VideoPlayApi` 分别将视频、音频的 `baseUrl` 与 `backupUrl` 加入各自的 URL 列表；播放头包含公共 UA 和 B 站 Referer。[12] | 音视频备用地址分别进入模型；本次仅核实模型，实际故障切换行为待核实。 |
| BBLL 播放说明 | 作者 README 说明使用硬件解码，播放失败可尝试切换视频清晰度和编码；公开主分支目录仅包含 README。[13] | 解码问题单独诊断；该仓库本次可核实范围为作者说明。 |
| 项目维护状态 | GitHub 元数据显示 PiliPlus `archived=false`，PiliPala `archived=true`。[6][7] | 当前实现优先参考 PiliPlus；PiliPala 提供历史实现对照，端点行为以当前实测为准。 |

上述源码事实描述读取时的 `main` 分支。仓库元数据中的更新时间包含仓库活动，
不能单独用于判断某段播放实现的修改时间。

## 本项目的对照证据

本轮主任务使用公开 BV `BV1GJ411x7h7`，匿名取得详情和播放源，两个 API 均返回
`code=0`。当前响应同一高度同时包含 HEVC、AVC 和 AV1，HEVC 排在 AVC 前面。
原选择器只比较高度，因此该响应会选中 HEVC。

同一新鲜 DASH URL 的请求对照由主任务执行，保持媒体签名地址一致：

| User-Agent | Referer | 结果 |
| --- | --- | --- |
| Android 移动浏览器 | B 站根路径 | HTTP 403 |
| Android 移动浏览器 | 具体视频路径 | HTTP 403 |
| 桌面浏览器 | B 站根路径 | HTTP 206 |
| 桌面浏览器 | 具体视频路径 | HTTP 206 |

该实验在当前 Windows 网络执行，可证明这次请求中 User-Agent 与 CDN 拒绝直接相关。
HTTP 403 本身无法确定
账号、版权或地区权限；应结合 API 业务状态、媒体请求结果和重试结果判断。

## 建议采纳

1. 统一 API 与媒体请求的桌面浏览器 User-Agent，保留 B 站 Referer 和 Origin。
2. 优先 AVC 兼容源，再选择该编码下可用的最高画质；已有设备能力检测时可继续扩展。
3. 保留音视频各自的备用 URL，仅切换实际失败轨道，保持签名地址完整。
4. 播放失败显示 HTTP 状态、网络错误或解码类别，并提供重新解析播放源的入口。
5. WBI、签名过期自动重取和渐进流二次请求按后续复现证据推进；本轮已有匿名
   `code=0` 与媒体 206 证据，优先完成安装包和模拟器验证。

## 来源

1. [PiliPlus：视频请求 `VideoHttp.videoUrl`](https://github.com/bggRGjQaUbCoE/PiliPlus/blob/main/lib/http/video.dart#L215)
2. [PiliPlus：编码类型](https://github.com/bggRGjQaUbCoE/PiliPlus/blob/main/lib/models/common/video/video_decode_type.dart#L3)
3. [PiliPlus：播放源与音视频模型](https://github.com/bggRGjQaUbCoE/PiliPlus/blob/main/lib/models/video/play/url.dart#L249)
4. [PiliPlus：画质与编码选择测试](https://github.com/bggRGjQaUbCoE/PiliPlus/blob/main/test/utils/video_quality_select_test.dart#L32)
5. [PiliPlus：CDN 及签名 URL 测试](https://github.com/bggRGjQaUbCoE/PiliPlus/blob/main/test/utils/cdn_url_test.dart#L19)
6. [PiliPlus：GitHub 仓库元数据](https://api.github.com/repos/bggRGjQaUbCoE/PiliPlus)
7. [PiliPala：GitHub 仓库元数据](https://api.github.com/repos/guozhigq/pilipala)
8. [PiliPlus：播放器媒体请求头](https://github.com/bggRGjQaUbCoE/PiliPlus/blob/main/lib/plugin/pl_player/controller.dart#L883)
9. [PiliPlus：桌面与移动浏览器 UA 常量](https://github.com/bggRGjQaUbCoE/PiliPlus/blob/main/lib/http/browser_ua.dart#L6)
10. [PiliPala：编码选择与播放器请求头](https://github.com/guozhigq/pilipala/blob/main/lib/pages/video/detail/controller.dart#L218)
11. [PiliPala：播放请求参数](https://github.com/guozhigq/pilipala/blob/main/lib/http/video.dart#L139)
12. [BiliYou：播放请求头和音视频备用地址模型](https://github.com/lucinhu/bili_you/blob/main/lib/common/api/video_play_api.dart#L11)
13. [BBLL：作者关于播放与硬件解码的说明](https://github.com/xiaye13579/BBLL/blob/main/README.md#L21)
