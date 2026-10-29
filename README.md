# SMDAF

## 产品概览

一个以“关注更新”为首页的 Android 哔哩哔哩客户端实验。

SMDAF 不展示算法推荐、热搜、排行榜、直播、分区或相关推荐。视频使用原生 Media3 播放，不加载弹幕；评论默认隐藏，只在用户明确操作后抓取，并在展示或交给 AI 前经过本地质量筛选。应用还提供仅绑定本机回环地址的 Agent Gateway，供 OpenClaw、DSH、Codex 或其他支持 MCP/HTTP 的 Agent 调用白名单工具。

> SMDAF 是非官方项目。它使用哔哩哔哩网页端当前可观测的接口行为，接口稳定性、账号权限和内容许可均不由本项目控制。

## 当前能力

- 登录后首页只请求关注动态中的视频更新。
- 搜索页最初为空，提交关键词后才请求视频搜索结果。
- 搜索结果与关注流在映射层丢弃相关推荐字段和联盟推广结果。
- 原生 DASH/渐进流播放，不加载弹幕、广告 UI 或相关推荐列表。
- 评论默认不请求；手动展开后显示经本地规则筛选的评论。
- 可选 OpenAI 兼容 AI 服务，对筛选后的评论生成结构化提炼。
- 本机 Agent Gateway：MCP Streamable HTTP、通用 REST、stdio 适配器和白名单工具。
- B 站 Cookie 由系统 WebView 管理；AI 密钥和 Agent Token 由 Android Keystore 加密。

## 环境与构建

支持 Windows 11、PowerShell 7、完整 JDK 17/21、Android Platform 36、Build Tools
36.0.0 和 Python 3。

JDK 由用户级 `%USERPROFILE%\.gradle\gradle.properties` 指定：

```properties
org.gradle.java.home=<完整 JDK 目录，使用正斜杠>
```

Android SDK 由项目 `local.properties` 指定：

```properties
sdk.dir=<Android SDK 目录>
```

Agent 直接执行下面一条命令；用户级 JDK 和项目 SDK 已配置时，不再导出
`JAVA_HOME` 或 `ANDROID_HOME`：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --offline --console=plain
```

依赖缓存不完整或新增依赖时去掉 `--offline`。Debug APK 输出到
`app/build/outputs/apk/debug/app-debug.apk`。

Agent Bridge 语法检查：

```powershell
python -m py_compile .\integrations\agent-bridge\smdaf_mcp_stdio.py
```

Agent Bridge 使用的变量只有：

| 变量 | 用途 |
| --- | --- |
| `SMDAF_TOKEN` | stdio 接入时的 Bearer Token |
| `SMDAF_URL` | MCP 地址，默认 `http://127.0.0.1:8747/mcp` |

## 使用 Agent Gateway

1. 在应用“设置”中配置 AI 服务。
2. 打开 Agent Gateway，显示并复制 Token。
3. 手机连接电脑后执行：

```powershell
adb forward tcp:8747 tcp:8747
```

4. 配置 stdio 适配器变量并启动：

```powershell
$env:SMDAF_TOKEN = '<Token>'
$env:SMDAF_URL = 'http://127.0.0.1:8747/mcp'
python .\integrations\agent-bridge\smdaf_mcp_stdio.py
```

5. HTTP 客户端使用 `http://127.0.0.1:8747/mcp` 接入 MCP；或使用 `GET /v1/tools` 浏览 REST 能力。
6. 每次请求携带 `Authorization: Bearer <Token>`。

详细接入见 [Agent 集成文档](docs/agent/integration.md)。

## 文档

文档入口与规格、任务、测试、工程标准见 [docs/README.md](docs/README.md)。

## 重要限制

- 关注动态端点需要有效登录态；当前自动化环境未使用真实账号验证关注流响应。
- 哔哩哔哩接口没有面向本客户端的稳定公开合同，升级、风控或版权策略变化可能导致功能失效。
- 应用不注入、拦截或移除视频画面中的创作者商业植入；它只保证不渲染平台广告组件。
- 评论规则筛选能移除明显垃圾、攻击和重复内容，无法可靠识别反讽、规避写法和所有低质量讨论。
- Agent Gateway 随应用进程运行，绑定 `127.0.0.1`。应用进程被系统终止后，Agent 接口同时停止。

本项目用于个人学习与个人客户端实验。使用前应自行核对哔哩哔哩最新用户协议、开发者规则和内容版权要求。

