plugins {
    alias(libs.plugins.android.library)
}

// 使用原有的 Kotlin/JNI 接口，播放器和 FFmpeg 取自同一版 mpv-android。
val bridge by configurations.creating { isCanBeConsumed = false; isTransitive = false }
val runtimeApks by configurations.creating { isCanBeConsumed = false; isTransitive = false }
val nativeRuntime by configurations.creating { isCanBeResolved = false }
val release = "2026-04-25"
val abis = buildList {
    add("arm64-v8a")
    if (providers.gradleProperty("vfiX86").orNull == "true") add("x86_64")
}

val playerApi by tasks.registering(Sync::class) {
    from(bridge.elements.map { zipTree(it.single().asFile) }) { include("classes.jar") }
    into(layout.buildDirectory.dir("api"))
}

val nativeDir = layout.buildDirectory.dir("native")
val playerLibraries by tasks.registering(Sync::class) {
    from(bridge.elements.map { zipTree(it.single().asFile) }) {
        for (abi in abis) include("jni/$abi/libplayer.so")
    }
    from(runtimeApks.elements.map { apks -> apks.map { zipTree(it.asFile) } }) {
        include("lib/*/*.so")
        exclude("lib/*/libplayer.so")
    }
    eachFile { path = path.substringAfter('/') }
    includeEmptyDirs = false
    into(nativeDir)
}

android {
    namespace = "com.smdaf.app.core.mpv"
    sourceSets["main"].jniLibs.srcDir(nativeDir)
}

tasks.named("preBuild") { dependsOn(playerLibraries) }

artifacts {
    add(nativeRuntime.name, nativeDir) { builtBy(playerLibraries) }
}

dependencies {
    bridge(libs.libmpv.android)
    for (abi in abis) runtimeApks("is.xyz.mpv:mpv-android:$release:$abi@apk")
    api(files(layout.buildDirectory.file("api/classes.jar")).builtBy(playerApi))
}
