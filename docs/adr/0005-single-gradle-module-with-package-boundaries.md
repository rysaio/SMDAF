# v0.1 保持单 Gradle 模块并按业务包分层

状态：superseded by [ADR-0008](0008-multi-module-build-and-state-ownership.md)

v0.1 保持单一 `:app` Gradle 模块，以 `core`、`domain`、`data`、`feature`、`agent`、`ui` 和 `di` 包表达依赖边界。Now in Android 等参考项目展示了模块化对构建和测试隔离的收益，但当前工程先以功能纵切片和可重复测试稳定边界，避免在团队、复用宿主和构建收益尚不明确时承担多模块配置成本。

## 考虑过的方案

- 立即按 `core`、`data`、`feature` 和 `agent` 拆分 Gradle 模块：边界更显式，但会同时引入跨模块接口、构建配置和迁移成本。
- 按开发阶段创建多个临时模块：初期动作多，后续仍需重新调整模块边界。
- 单 Gradle 模块加包依赖：先保持交付速度，用架构文档、包依赖和测试逐步验证边界。

## 后果

`domain` 保持纯 Kotlin，`feature` 使用共享 `ui`，`di` 作为主应用组合根。
`agent` 休眠且不与应用模块互相依赖。包边界需要持续审查；当出现独立团队、
第二宿主、独立测试或可量化构建收益时，再按稳定边界提取 Gradle 模块。具体承载见
[项目结构](../architecture/structure.md)。
