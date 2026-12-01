plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.smdaf.app.feature.home"
}

dependencies {
    testImplementation(testFixtures(project(":core:model")))

    implementation(libs.compose.ui.tooling.preview)
    implementation(project(":core:model"))
    implementation(project(":core:data"))
    implementation(project(":core:ui"))
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.asProvider())
    implementation(libs.haze)
    implementation(libs.kotlinx.coroutines.android)
}
