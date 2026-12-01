# 按业务拆分构建模块并限定页面状态作用域

状态：accepted，2026-12-01。替代 [ADR-0005](0005-single-gradle-module-with-package-boundaries.md)。

## 决策

应用壳负责 Android 入口、依赖装配与功能联动。模型、数据、导航、公共界面、播放器和七个业务功能分别构建；休眠 Agent 独立编译，脱离生产依赖图。

功能模块接收页面状态与明确的业务依赖，页面装配集中在应用壳。公共组件移到共享模块，依赖方向由 Gradle 模块边界约束。源码保留现有包名，Room 表结构与迁移历史随数据模块保存。

详情页状态归 Navigation 3 的页面条目管理；根页面共享状态由宿主明确限定。轻量恢复信息使用 SavedStateHandle，持久业务数据使用 Room。仓库保留 Flow，ViewModel 向需要观察的界面暴露 LiveData。界面对象与生命周期观察归界面所有。

## 取舍

- 数据层先作为一个模块承载现有仓库与存储，避免为每个接口增加构建模块。
- 播放会话独立于详情页 ViewModel，服务通过宿主契约获取播放器，支持后台与小窗连续播放。
- 工具链保留 SDK 36、JDK 17 与 AGP 8.13.2，依赖选取该组合可用的稳定版本。更高 SDK 要求的版本另行升级工具链。
- 原有单测暂留应用目录，本轮以生产编译、APK、Lint 与依赖核查验收；单测模块迁移单独进行。

## 依据

- [Android 模块化指南](https://developer.android.google.cn/topic/modularization)
- [ViewModel 与作用域](https://developer.android.google.cn/topic/libraries/architecture/viewmodel/viewmodel-apis)
- [Navigation 3 保存状态](https://developer.android.google.cn/guide/navigation/navigation-3/save-state)
- [LiveData 与 Room](https://developer.android.google.cn/topic/libraries/architecture/livedata)

模块职责见 [项目结构](../architecture/structure.md)，兼容版本与验证记录见 [构建说明](../../scripts/README.md)。
