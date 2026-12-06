# 本地开发测试包构建说明（非 Release）

本说明规范日常开发阶段的本地 APK 构建路径，与 [版本与发布流程](version-workflow.md) 形成两阶段分工：**不改版本号、不建 Tag、不发 GitHub Release**，但测试包本身必须严格走与正式版一致的压缩、混淆与正式签名构建链路。

## 硬性约束

1. **必须走 Release 构建链路**：本地测试包与 `artifacts/dev/smdaf-dev.apk` 必须通过 `:app:assembleRelease -PrequireReleaseSigning=true` 生成，强制启用：
   - R8 代码压缩与混淆（`isMinifyEnabled = true`）；
   - 资源压缩（`isShrinkResources = true`）；
   - 正式签名（V1/V2/V3，与已安装版本证书一致以支持真机直接覆盖安装）。
2. **禁止降级替代**：不得使用 `:app:assembleDebug` 生成的未压缩、未混淆、Debug 签名包覆盖或替代 `artifacts/dev/smdaf-dev.apk`。
3. **缺少签名凭据即快速失败**：若本机尚未配置 `keystore.properties` 或对应签名环境变量，构建直接报错终止，禁止绕过签名校验或降级打包。

## 本机环境与密钥准备

1. **Android SDK**：设置环境变量 `ANDROID_HOME`，或在仓库根目录创建 `local.properties`（参考 [local.properties.example](../../local.properties.example)）。
2. **正式签名密钥**（本机与 GitHub Actions 共用同一份密钥，仓库不提供密钥生成脚本）：
   - 将既有正式签名密钥放置于项目内被 `.gitignore` 忽略的 `.signing/smdaf-release.jks`（并保留离线加密备份），按以下任一方式提供凭据（严禁提交密钥或口令至 Git）：
     - **方式一（推荐）**：复制 [keystore.properties.example](../../keystore.properties.example) 为仓库根 `keystore.properties`，使用项目内相对路径 `storeFile=.signing/smdaf-release.jks` 并填写 `storePassword`、`keyAlias`、`keyPassword`；
     - **方式二**：在当前终端或系统用户环境变量中设置 `SMDAF_KEYSTORE_PATH`、`SMDAF_KEYSTORE_PASSWORD`、`SMDAF_KEY_ALIAS`（PKCS12 格式下 `SMDAF_KEY_PASSWORD` 可与 `SMDAF_KEYSTORE_PASSWORD` 相同或省略）。

## 标准构建命令

### 1. 按变更域单测并构建测试包（推荐）

```powershell
# 查看可用 Scope
.\scripts\test\scope.ps1 -List

# 按当前 git 改动自动识别域并运行局部单测（不触发全量构建，日志落盘 .tmp/test-logs/）
.\scripts\test\scope.ps1 -Changed

# 运行对应模块单测 + 压缩混淆正式签名构建，并自动归档到 artifacts/dev/smdaf-dev.apk
.\scripts\test\scope.ps1 video,settings,ui -Apk
```

如需顺带执行所选模块的局部编译或 Android Lint（或附加 `-Raw` 查看完整 Gradle 输出）：

```powershell
.\scripts\test\scope.ps1 video,settings,ui -Lint -Apk
```

### 2. 全量本地门禁校验（可选，大改后本地排查）

```powershell
.\scripts\test\check.ps1
```

该脚本依次执行全模块 `testDebugUnitTest`、`:agent:test`、`:core:model:test`、`:app:lintDebug`、`:app:assembleRelease -PrequireReleaseSigning=true`、`apksigner verify` 正式签名校验及 Agent Bridge 测试。

## 产物位置与核对

- **本地开发测试包**：`artifacts/dev/smdaf-dev.apk`（Git 忽略，每次执行 `scope.ps1 -Apk` 覆盖更新，体积通常为 ~3.7~4.5 MB，并打印 SHA-256）。
- **混淆映射文件**：`app/build/outputs/mapping/release/mapping.txt`（仅用于本地崩溃堆栈还原）。
- 正式发版流程请继续参见 [版本与发布流程](version-workflow.md) 与 [脚本说明](../../scripts/README.md)。
