# 版本流程

已归档内部基线为 `0.1.0-alpha.1`；当前工作区播放修复版为
`0.1.0-alpha.2`，构建、签名检查和本地 APK 已完成，版本提交待完成。

## 固定顺序

1. 确认产品范围；更新 `app/build.gradle.kts` 的版本、根 `CHANGELOG.md` 和当前状态。
2. 执行 JVM 测试、Lint、Debug/Release 构建与休眠 Python 适配器测试。
3. 检查待提交清单，将源码、fixture、规格和流程一起纳入 Git；排除账号、Key、
   Cookie、签名材料、设备原始证据和二进制产物。
4. 在当前分支提交版本基线；从该提交克隆到项目 `.tmp` 下的新目录。
5. 干净检出只复用外部工具链、依赖缓存与本机 SDK 路径，重新构建并测试。
6. 回写验证记录并提交。给通过验证的代码创建本地附注标签 `v0.1.0-alpha.1`。
7. 使用标签对应 Debug APK 在 Android 16 模拟器执行验收；结论进入设备记录。
8. 配置正式签名，构建、安装并回归 Release，另建 RC 版本和标签。

后续发放的 APK 必须递增 `versionCode`；alpha 使用 `0.1.0-alpha.N`，RC 使用
`0.1.0-rc.N`，稳定版使用 `0.1.0`。标签创建后保留原指向，修复使用新版本。

## 构建与干净检出

先按根 README 配置 JDK 21。以下命令在仓库根运行：

```powershell
.\scripts\test\check.ps1 -Offline
git status --short
```

Wrapper 分发不可用时可使用本机已安装的 Gradle 8.13，明确记录实际命令。

```powershell
$baselinePath = Join-Path $PWD '.tmp/version-clean-alpha1'
git clone --no-hardlinks --no-checkout . $baselinePath
git -C $baselinePath checkout --detach main
Copy-Item -LiteralPath ./local.properties -Destination $baselinePath
$gradlePath = Join-Path $PWD 'tools/gradle-8.13/bin/gradle.bat'
& (Join-Path $baselinePath 'scripts/test/check.ps1') -Offline -GradlePath $gradlePath `
  -GradleArguments @('--no-daemon', '-Pkotlin.compiler.execution.strategy=in-process')
```

每次复验使用新目录。提交清单通过后执行 `git add`、`git commit`，最终使用
`git tag -a v0.1.0-alpha.1 -m 'SMDAF 0.1.0-alpha.1 internal validation baseline'`。
远程推送和对外发布在交付渠道确定后执行。

## 产物与签名

- 内部测试：`app/build/outputs/apk/debug/app-debug.apk`，由本机 Debug Key 签名。
- Release 配置当前保持未签名；它与 Debug APK 的可安装状态分别记录。
- 正式签名使用用户持有的长期密钥，通过本机环境或用户 Gradle 属性注入。
- 密钥文件与密码保存在仓库外；仓库忽略 `*.jks`、`*.keystore`。
- Debug 和正式签名使用同一 applicationId，切换签名通常需要卸载重装；在专用 AVD 执行，先记录测试数据。
- 本地产物放在 `artifacts/<version>/`，设备证据放在 `docs/delivery/stages/<stage>/evidence/<run>/`，均已忽略。

构建验证通过后，按 Gradle 元数据归档；已有同名产物保留：

```powershell
.\scripts\release\archive.ps1 -Variant Debug
.\scripts\release\archive.ps1 -Variant Release
```

命名为 `smdaf-<version>-debug.apk` 或 `smdaf-<version>-release-unsigned.apk`。
正式签名构建使用 `-release.apk` 后缀，签名校验与设备安装仍需单独完成。

## 完成门禁

版本归档完成：Git 已提交、干净检出构建通过、本地标签存在、版本说明齐全。
设备可用：Android 16 模拟器用例有证据，失败项已修复或形成明确范围决定。
发布候选：签名 Release 安装与关键路径通过，已知限制与产物一并交付。
