import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.isFile) {
        file.inputStream().use(::load)
    }
}

fun signingValue(envName: String, propName: String): String? =
    System.getenv(envName)?.trim()?.takeIf { it.isNotEmpty() }
        ?: keystoreProperties.getProperty(propName)?.trim()?.takeIf { it.isNotEmpty() }

val releaseStoreFilePath = signingValue("SMDAF_KEYSTORE_PATH", "storeFile")
val releaseStorePassword = signingValue("SMDAF_KEYSTORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingValue("SMDAF_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = signingValue("SMDAF_KEY_PASSWORD", "keyPassword")
val hasReleaseSigning = !releaseStoreFilePath.isNullOrBlank() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()
val requireReleaseSigning = (findProperty("requireReleaseSigning")?.toString()?.toBoolean() == true)

if (requireReleaseSigning) {
    check(hasReleaseSigning) {
        "未配置正式签名：请在仓库根目录准备 keystore.properties（参考 keystore.properties.example 或运行 .\\scripts\\release\\init-keystore.ps1），或设置环境变量 SMDAF_KEYSTORE_PATH/SMDAF_KEYSTORE_PASSWORD/SMDAF_KEY_ALIAS/SMDAF_KEY_PASSWORD。"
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
        versionCode = 7
        versionName = "0.1.0-alpha.7"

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
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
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

