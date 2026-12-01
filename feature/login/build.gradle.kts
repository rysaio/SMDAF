plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.smdaf.app.feature.login"
}

dependencies {
    implementation(project(":core:ui"))
    implementation(libs.kotlinx.coroutines.android)
}
