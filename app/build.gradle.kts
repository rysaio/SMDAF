import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val appVersion = providers.gradleProperty("version")
    .orElse(provider { project.version.toString() })
    .get()
    .trim()
    .also {
        require(it.isNotEmpty() && it != "unspecified") {
            "请在仓库根目录 gradle.properties 中声明项目版本（例如 version=0.1.0-alpha.7）。"
        }
    }

fun deriveAndroidPackageVersion(semver: String): Int {
    val pattern = Regex("""^(\d+)\.(\d+)\.(\d+)(?:-(alpha|beta|rc)(?:\.(\d+))?)?(?:\+[0-9A-Za-z.-]+)?$""")
    val match = pattern.matchEntire(semver)
        ?: error("无效的项目版本号 '$semver'，请遵循 SemVer（如 0.1.0-alpha.7、0.1.0-rc.1、0.1.0）。")
    val major = match.groupValues[1].toInt()
    val minor = match.groupValues[2].toInt()
    val patch = match.groupValues[3].toInt()
    val stage = match.groupValues[4]
    val preNum = match.groupValues[5].takeIf { it.isNotEmpty() }?.toInt() ?: 0
    require(major in 0..209 && minor in 0..99 && patch in 0..99 && preNum in 0..199) {
        "项目版本号 '$semver' 超出 Android 安装包编码范围。"
    }
    val stageOffset = when (stage) {
        "alpha" -> 100 + preNum
        "beta" -> 300 + preNum
        "rc" -> 500 + preNum
        "" -> 900
        else -> error("不支持的预发布标识：$stage")
    }
    return major * 10_000_000 + minor * 100_000 + patch * 1_000 + stageOffset
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.isFile) {
        file.inputStream().use(::load)
    }
}

fun signingValue(envName: String, propName: String): String? =
    providers.environmentVariable(envName).orNull?.trim()?.takeIf { it.isNotEmpty() }
        ?: keystoreProperties.getProperty(propName)?.trim()?.takeIf { it.isNotEmpty() }

val releaseStoreFilePath = signingValue("SMDAF_KEYSTORE_PATH", "storeFile")
val releaseStorePassword = signingValue("SMDAF_KEYSTORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingValue("SMDAF_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = signingValue("SMDAF_KEY_PASSWORD", "keyPassword") ?: releaseStorePassword
val hasReleaseSigning = !releaseStoreFilePath.isNullOrBlank() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()
val requireReleaseSigning = (findProperty("requireReleaseSigning")?.toString()?.toBoolean() == true)

if (requireReleaseSigning) {
    check(hasReleaseSigning) {
        "未配置正式签名：请在仓库根目录准备 keystore.properties 并放置项目内密钥文件（如 .signing/smdaf-release.jks，参考 keystore.properties.example），或设置环境变量 SMDAF_KEYSTORE_PATH/SMDAF_KEYSTORE_PASSWORD/SMDAF_KEY_ALIAS/SMDAF_KEY_PASSWORD。"
    }
    val store = rootProject.file(releaseStoreFilePath!!)
    check(store.isFile) {
        "正式签名密钥文件不存在：${store.absolutePath}"
    }
}

android {
    namespace = "com.smdaf.app"

    defaultConfig {
        applicationId = "com.smdaf.app"
        targetSdk = 36
        versionCode = deriveAndroidPackageVersion(appVersion)
        versionName = appVersion

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFilePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        create("r8") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs.useLegacyPackaging = true
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:data"))
    implementation(project(":core:navigation"))
    implementation(project(":core:ui"))
    implementation(project(":core:playback"))
    implementation(project(":feature:home"))
    implementation(project(":feature:author"))
    implementation(project(":feature:search"))
    implementation(project(":feature:library"))
    implementation(project(":feature:video"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:login"))
    implementation(project(":feature:update"))

    constraints {
        implementation(libs.guava) {
            because("CVE-2026-102554")
        }
    }
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.savedstate)
    implementation(libs.haze)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
}

