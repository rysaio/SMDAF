package com.smdaf.app.vfi

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class RifePreparation(context: Context) {
    private val app = context.applicationContext

    val isSupported: Boolean
        get() = Process.is64Bit() &&
            Build.SUPPORTED_ABIS.firstOrNull() in supportedAbis &&
            app.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)

    /** 生成静音 MP4，进度回调在 IO 线程执行。 */
    suspend fun prepare(input: File, output: File, model: String, divisor: Int, onProgress: (Int) -> Unit) =
        withContext(Dispatchers.IO) {
            check(isSupported)
            val context = currentCoroutineContext()
            val directory = installModel("rife-v$model")
            context.ensureActive()
            val result = NativeRife.prepare(
                input.absolutePath,
                output.absolutePath,
                directory.absolutePath,
                model,
                divisor,
                Progress { percent ->
                    if (!context.isActive) return@Progress false
                    onProgress(percent)
                    context.isActive
                },
            )
            context.ensureActive()
            if (result != 0) throw IOException("RIFE 预处理失败 ($result)")
        }

    private suspend fun installModel(modelAsset: String): File = modelLock.withLock {
        val directory = File(app.noBackupFilesDir, "$modelAsset-f1de3a9")
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("无法创建 RIFE 模型目录")
        }
        for (name in modelFiles) {
            val target = File(directory, name)
            if (target.isFile) continue
            val pending = File(directory, "$name.pending")
            try {
                app.assets.open("$modelAsset/$name").use { input ->
                    pending.outputStream().use { output -> input.copyTo(output) }
                }
                if (!pending.renameTo(target)) throw IOException("无法保存 RIFE 模型 $name")
            } finally {
                pending.delete()
            }
        }
        directory
    }

    private companion object {
        val modelFiles = listOf("flownet.param", "flownet.bin")
        val supportedAbis = setOf("arm64-v8a", "x86_64")
        val modelLock = Mutex()
    }
}

internal object NativeRife {
    init {
        System.loadLibrary("smdaf_vfi")
    }

    external fun prepare(input: String, output: String, modelDir: String, model: String, divisor: Int, callback: Progress): Int
}

internal class Progress(private val publish: (Int) -> Boolean) {
    fun update(percent: Int): Boolean = publish(percent)
}
