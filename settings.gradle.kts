pluginManagement {
    buildscript {
        repositories {
            google()
            mavenCentral()
        }
        dependencies {
            // Kotlin 2.4 requires R8 9.1.29+; AGP 8.13.2 bundles 8.13.19.
            classpath("com.android.tools:r8:9.1.57")
        }
    }
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven(url = "https://maven.aliyun.com/repository/google")
        maven(url = "https://maven.aliyun.com/repository/public")
    }
}

rootProject.name = "SMDAF"
include(
    ":app", ":agent",
    ":core:model", ":core:data", ":core:navigation", ":core:ui", ":core:playback",
    ":feature:home", ":feature:author", ":feature:search", ":feature:library",
    ":feature:video", ":feature:settings", ":feature:login", ":feature:update",
)

