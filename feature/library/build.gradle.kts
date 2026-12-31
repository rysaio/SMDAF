plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.smdaf.app.feature.library"
}

dependencies {
    testImplementation(testFixtures(project(":core:model")))
    testImplementation(libs.androidx.arch.core.testing)
    testImplementation(libs.okhttp)

    implementation(project(":core:model"))
    implementation(project(":core:data"))
    implementation(project(":core:ui"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.asProvider())
    implementation(libs.androidx.lifecycle.viewmodel.savedstate)
    implementation(libs.androidx.lifecycle.livedata.ktx)
    implementation(libs.compose.runtime.livedata)
    implementation(project(":core:navigation"))
    implementation(libs.kotlinx.coroutines.android)
}
