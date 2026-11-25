# Android 16 模拟器验证

使用 Android 16（API 36）Google APIs x86_64 镜像。启动已有模拟器，读出序列号，再安装本次构建。

```powershell
& "$env:USERPROFILE/.android/bin/android-cli.exe" --sdk=./tools/android-sdk emulator start SMDAF_API36 --headless
.\tools\android-sdk\platform-tools\adb.exe devices
.\scripts\test\emulator.ps1 -Serial emulator-5554 -WorkPackage player-ui -Install
```

脚本确认模拟器、API 版本和启动状态，覆盖安装时保留应用数据。每次运行的版本、启动结果和验收表位于 `docs/delivery/stages/<工作包>/evidence/<运行>/result.md`。

| 用例 | 操作与预期 |
| --- | --- |
| E-01 匿名首页 | 打开关注页，显示登录引导。 |
| E-02 主动搜索 | 输入关键词后提交，检查结果或错误。提交 BV 号或视频链接直接进入详情。 |
| E-03 播放与评论 | 播放公开视频，切换画质和倍速，横滑定位，双击快进快退。上滑进入全屏，下滑或系统返回退出，进度与倍速连续。首次展开讨论时加载评论，再次展开时复用。 |
| E-04 设置与 Agent 隔离 | 检查账号和 AI 设置。应用运行时检查旧端口 8747 的连接结果。 |
| E-05 失败与恢复 | 在模拟器内断网，检查错误提示。恢复网络后重试。 |
| E-06 字体与后台恢复 | 放大系统字体检查主要控件，再恢复字体。播放中切后台 30 秒，返回后继续播放。 |

将实际结果和脱敏证据写入对应行。网络请求时序可用 Android Studio Network Inspector 核实。发布构建按同一矩阵回归，签名与归档见[版本流程](version-workflow.md)。
