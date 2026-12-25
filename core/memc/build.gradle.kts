plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.smdaf.app.core.memc"
}

dependencies {
    testImplementation(libs.junit)
}
