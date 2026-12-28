import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.smdaf.app.vfi"
    defaultConfig.consumerProguardFiles("consumer-rules.pro")
}

val linkAar by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}

check(libs.versions.libmpv.get() == "1.0.0") {
    "Check the FFmpeg headers against the libmpv AAR before updating libmpv."
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:vfi-qnn"))
    linkAar(libs.libmpv.android)
    implementation(libs.libmpv.android)
    implementation(libs.kotlinx.coroutines.android)
}

abstract class BuildVfi @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: DirectoryProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val tools: ConfigurableFileCollection
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val aar: RegularFileProperty
    @get:Input abstract val python: Property<String>
    @get:Input abstract val ndk: Property<String>
    @get:Input abstract val abis: ListProperty<String>
    @get:Internal abstract val script: RegularFileProperty
    @get:OutputDirectory abstract val assets: DirectoryProperty
    @get:OutputDirectory abstract val jniLibs: DirectoryProperty

    @TaskAction
    fun compile() {
        exec.exec {
            executable = python.get()
            args("-B", script.get().asFile, ndk.get(), aar.get().asFile, jniLibs.get().asFile, assets.get().asFile)
            args(abis.get())
        }
    }
}

val scripts = rootProject.layout.projectDirectory.dir("scripts/research")
val localNdk = rootProject.layout.projectDirectory.dir("tmp/vfi/android-ndk-r28c")
val sdkNdk = androidComponents.sdkComponents.sdkDirectory.map { it.dir("ndk/28.2.13676358") }
val windows = System.getProperty("os.name").startsWith("Windows")
val skipVfiNative = providers.gradleProperty("skipVfiNative").orNull.equals("true", ignoreCase = true)
val buildVfi by tasks.registering(BuildVfi::class) {
    sources.set(layout.projectDirectory.dir("src/main/cpp"))
    tools.from(scripts.file("build_vfi.py"), scripts.file("prepare_rife.py"), "nihui-android.patch")
    aar.set(layout.file(linkAar.elements.map { it.single().asFile }))
    script.set(scripts.file("build_vfi.py"))
    python.set(providers.gradleProperty("vfiPython").orElse(if (windows) "python" else "python3"))
    ndk.set(providers.environmentVariable("ANDROID_NDK_HOME").orElse(providers.provider {
        if (localNdk.file("source.properties").asFile.isFile) localNdk.asFile.absolutePath
        else sdkNdk.get().asFile.absolutePath
    }))
    abis.set(listOf("arm64-v8a"))
    if (providers.gradleProperty("vfiX86").orNull == "true") abis.add("x86_64")
    assets.set(layout.buildDirectory.dir("generated/vfi/assets"))
    jniLibs.set(layout.buildDirectory.dir("generated/vfi/jniLibs"))
}

if (!skipVfiNative) {
    androidComponents.onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(buildVfi, BuildVfi::assets)
        variant.sources.jniLibs?.addGeneratedSourceDirectory(buildVfi, BuildVfi::jniLibs)
    }
}
