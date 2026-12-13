import com.adarshr.gradle.testlogger.TestLoggerExtension
import com.adarshr.gradle.testlogger.theme.ThemeType
import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.logging.LogLevel
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.test.logger) apply false
}

subprojects {
    apply(plugin = "com.adarshr.test-logger")
    configure<TestLoggerExtension> {
        theme = ThemeType.PLAIN
        logLevel = LogLevel.QUIET
        showExceptions = true
        showStackTraces = true
        showFullStackTraces = false
        showCauses = true
        showSummary = true
        showSimpleNames = true
        showPassed = false
        showSkipped = false
        showFailed = true
        showStandardStreams = false
        showFailedStandardStreams = true
    }

    pluginManager.withPlugin("com.android.application") {
        extensions.configure<ApplicationExtension> {
            compileSdk = 36
            buildToolsVersion = "36.0.0"
            defaultConfig.minSdk = 26
            testOptions.unitTests.isReturnDefaultValues = true
            lint {
                textReport = true
                sarifReport = true
                explainIssues = false
                checkDependencies = false
            }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
        }
    }
    pluginManager.withPlugin("com.android.library") {
        extensions.configure<LibraryExtension> {
            compileSdk = 36
            buildToolsVersion = "36.0.0"
            defaultConfig.minSdk = 26
            testOptions.unitTests.isReturnDefaultValues = true
            lint {
                textReport = true
                sarifReport = true
                explainIssues = false
                checkDependencies = false
            }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
        }
    }
    pluginManager.withPlugin("org.jetbrains.kotlin.android") {
        extensions.configure<KotlinAndroidProjectExtension> {
            compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
        }
    }
    pluginManager.withPlugin("org.jetbrains.kotlin.plugin.compose") {
        extensions.findByType<ApplicationExtension>()?.buildFeatures?.compose = true
        extensions.findByType<LibraryExtension>()?.buildFeatures?.compose = true
        dependencies.add("implementation", dependencies.platform(libs.compose.bom))
        dependencies.add("implementation", libs.compose.ui)
        dependencies.add("implementation", libs.compose.foundation)
        dependencies.add("implementation", libs.compose.material3)
    }
}

