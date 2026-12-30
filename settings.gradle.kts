pluginManagement {
    buildscript {
        val isCi = System.getenv("CI").equals("true", ignoreCase = true) ||
            System.getenv("GITHUB_ACTIONS").equals("true", ignoreCase = true)
        repositories {
            google {
                content {
                    includeGroupByRegex("com\\.android.*")
                    includeGroupByRegex("com\\.google.*")
                    includeGroupByRegex("androidx.*")
                }
            }
            if (isCi) {
                // GitHub Actions AWS runners frequently hit 429 from repo.maven.apache.org;
                // prefer Google's official Maven Central GCS mirror in CI with mavenCentral fallback.
                maven(url = "https://maven-central.storage-download.googleapis.com/maven2/")
            }
            mavenCentral()
        }
        dependencies {
            // Kotlin 2.4 requires R8 9.1.29+; AGP 8.13.2 bundles 8.13.19.
            classpath("com.android.tools:r8:9.1.57")
        }
    }
    repositories {
        val isCi = System.getenv("CI").equals("true", ignoreCase = true) ||
            System.getenv("GITHUB_ACTIONS").equals("true", ignoreCase = true)
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        if (isCi) {
            maven(url = "https://maven-central.storage-download.googleapis.com/maven2/")
        }
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        exclusiveContent {
            forRepository {
                ivy {
                    name = "mpvAndroid"
                    url = uri("https://github.com/mpv-android/mpv-android/releases/download")
                    patternLayout { artifact("[revision]/app-default-[classifier]-release.[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeModule("is.xyz.mpv", "mpv-android") }
        }
        val isCi = System.getenv("CI").equals("true", ignoreCase = true) ||
            System.getenv("GITHUB_ACTIONS").equals("true", ignoreCase = true)
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        if (isCi) {
            maven(url = "https://maven-central.storage-download.googleapis.com/maven2/")
            mavenCentral()
        } else {
            mavenCentral()
            maven(url = "https://maven.aliyun.com/repository/google")
            maven(url = "https://maven.aliyun.com/repository/public")
        }
    }
}

rootProject.name = "SMDAF"
include(
    ":app",
    ":core:mpv",
    ":core:model", ":core:data", ":core:navigation", ":core:ui", ":core:memc", ":core:playback", ":core:vfi", ":core:vfi-qnn",
    ":feature:home", ":feature:author", ":feature:search", ":feature:library",
    ":feature:video", ":feature:settings", ":feature:feedback", ":feature:login", ":feature:update",
)
