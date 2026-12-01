# 工程脚本

## 环境与依赖

安装 JDK 17、Android SDK Platform 36 和 Build Tools 36.0.0。将 `JAVA_HOME` 指向 JDK 17 安装目录，Android Studio 的 Gradle JDK 也选择 17。项目使用 Gradle Wrapper 8.14.8，首次构建需要联网下载 Gradle 和依赖。

将 `ANDROID_HOME` 指向 Android SDK 目录，或将仓库根目录的模板复制为 `local.properties` 并填写 `sdk.dir`。Windows 路径使用正斜杠。Git 忽略填写后的文件。 [SDK 配置模板](../local.properties.example)

插件和库的版本由 Gradle 版本目录管理，R8 版本在 Gradle 设置中指定。 [版本目录](../gradle/libs.versions.toml) · [Gradle 设置](../settings.gradle.kts)

## 构建 APK

在仓库根目录运行。Windows 使用：

```powershell
.\gradlew.bat :app:assembleDebug
```

Linux 和 macOS 使用：

```sh
sh ./gradlew :app:assembleDebug
```

Debug APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。将任务换为 `:app:assembleRelease` 可生成未签名的 Release APK，产物位于 `app/build/outputs/apk/release/`。

## 产物归档

构建后可在 PowerShell 7 中将 APK 按版本归档到 `artifacts/<版本>/`。Git 忽略该目录。

```powershell
.\scripts\release\archive.ps1 -Variant Debug
.\scripts\release\archive.ps1 -Variant Release
```
