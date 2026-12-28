import java.util.zip.ZipFile
import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

val modelFile = rootProject.layout.projectDirectory.file("tmp/vfi/onnx/rife-4.25-lite-full-1280x768.sm8850.onnx")
val bundleQnn = !providers.gradleProperty("skipVfiNative").orNull.toBoolean() &&
    (providers.gradleProperty("vfiQnn").orNull?.toBoolean() ?: modelFile.asFile.isFile)

android {
    namespace = "com.smdaf.app.vfi.qnn"
    buildFeatures.buildConfig = true
    defaultConfig.buildConfigField("boolean", "BUNDLED", bundleQnn.toString())
    defaultConfig.consumerProguardFiles("consumer-rules.pro")
}

val nativeAars by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    nativeAars(libs.onnxruntime.android)
    nativeAars(libs.qnn.ep)
    nativeAars(libs.qnn.runtime)
    nativeAars(libs.libmpv.android)
}

abstract class BuildQnn @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val libraries: ConfigurableFileCollection
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val model: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE) abstract val api: RegularFileProperty
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: DirectoryProperty
    @get:Input abstract val compiler: Property<String>
    @get:LocalState abstract val work: DirectoryProperty
    @get:OutputDirectory abstract val assets: DirectoryProperty
    @get:OutputDirectory abstract val jniLibs: DirectoryProperty

    @TaskAction
    fun build() {
        val libs = jniLibs.dir("arm64-v8a").get().asFile
        val data = assets.dir("rife-v4.25-lite-qnn").get().asFile
        val scratch = work.get().asFile
        val runtime = setOf("libonnxruntime.so", "libonnxruntime_providers_qnn.so", "libQnnHtp.so",
            "libQnnSystem.so", "libQnnHtpV81Stub.so")
        model.get().asFile.copyTo(data.resolve("model.onnx"), overwrite = true)
        libraries.forEach { file ->
            ZipFile(file).use { archive ->
                for (entry in archive.entries()) {
                    if (entry.isDirectory) continue
                    val name = entry.name.substringAfterLast('/')
                    val target = when {
                        entry.name.startsWith("headers/") || entry.name == "jni/arm64-v8a/libc++_shared.so" -> scratch.resolve(name)
                        entry.name == "jni/arm64-v8a/libQnnHtpV81Skel.so" -> data.resolve(name)
                        entry.name.startsWith("jni/arm64-v8a/") && name in runtime -> libs.resolve(name)
                        entry.name == "NOTICE.txt" || entry.name == "LICENSE.pdf" -> assets.file("rife-licenses/qnn-$name").get().asFile
                        else -> continue
                    }
                    target.parentFile.mkdirs()
                    archive.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
                }
            }
        }
        exec.exec {
            executable = compiler.get()
            environment(mapOf("TMP" to scratch, "TEMP" to scratch, "TMPDIR" to scratch))
            args("--target=aarch64-linux-android26", "-std=c++17", "-O3", "-fPIC", "-fvisibility=hidden",
                "-shared", "-Wl,-soname,libsmdaf_vfi_qnn.so,-z,defs,-z,max-page-size=16384",
                "-I$scratch", "-I${api.get().asFile.parent}", sources.file("qnn_rife.cpp").get().asFile,
                "-L$libs", "-L$scratch", "-lonnxruntime", "-lc++_shared", "-llog", "-o", libs.resolve("libsmdaf_vfi_qnn.so"))
        }
    }
}

if (bundleQnn) {
    val localNdk = rootProject.file("tmp/vfi/android-ndk-r28c")
    val sdk = androidComponents.sdkComponents.sdkDirectory
    val windows = System.getProperty("os.name").startsWith("Windows")
    val clang = if (windows) "windows-x86_64/bin/clang.exe" else "linux-x86_64/bin/clang"
    val ndk = providers.environmentVariable("ANDROID_NDK_HOME").orElse(sdk.map {
        if (localNdk.isDirectory) localNdk.absolutePath else it.dir("ndk/28.2.13676358").asFile.absolutePath
    })
    val buildQnn by tasks.registering(BuildQnn::class) {
        compiler.set(ndk.map { "$it/toolchains/llvm/prebuilt/$clang" })
        libraries.from(nativeAars)
        work.set(rootProject.layout.projectDirectory.dir("tmp/vfi/qnn-arm64"))
        sources.set(layout.projectDirectory.dir("src/main/cpp"))
        api.set(rootProject.layout.projectDirectory.file("core/vfi/src/main/cpp/rife_predictor.h"))
        model.set(modelFile)
        assets.set(layout.buildDirectory.dir("generated/qnn/assets"))
        jniLibs.set(layout.buildDirectory.dir("generated/qnn/jniLibs"))
    }
    androidComponents.onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(buildQnn, BuildQnn::assets)
        variant.sources.jniLibs?.addGeneratedSourceDirectory(buildQnn, BuildQnn::jniLibs)
    }
}
