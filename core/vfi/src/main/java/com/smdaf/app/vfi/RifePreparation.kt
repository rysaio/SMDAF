package com.smdaf.app.vfi

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class RifePreparation(context: Context) {
    private val app = context.applicationContext

    val isSupported: Boolean
        get() = Process.is64Bit() &&
            Build.SUPPORTED_ABIS.firstOrNull() in supportedAbis &&
            app.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)

    suspend fun prepare(
        input: File, output: File, model: String, divisor: Int, durationMs: Long,
        paused: Flow<Boolean>, onProgress: (percent: Int, frames: Int) -> Unit,
    ) = withContext(Dispatchers.IO) {
        check(isSupported)
        val args = Bundle().apply {
            putString("input", input.absolutePath)
            putString("output", output.absolutePath)
            putString("model", model)
            putString("directory", installModel("rife-v$model").absolutePath)
            putInt("divisor", divisor)
            putLong("duration", durationMs)
        }
        val reports = Channel<Pair<Int, Int>>(Channel.CONFLATED)
        val receiver = Messenger(Handler(Looper.getMainLooper()) { message ->
            when (message.what) {
                RifeWorker.PROGRESS -> reports.trySend(message.arg1 to message.arg2)
                RifeWorker.FINISH -> if (message.arg1 == 0) reports.close()
                    else reports.close(IOException("RIFE 预处理失败 (${message.arg1})"))
            }
            true
        })
        val connected = CompletableDeferred<Messenger>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                connected.complete(Messenger(binder))
            }
            override fun onServiceDisconnected(name: ComponentName) {
                reports.close(IOException("补帧进程已退出"))
            }
        }
        val intent = Intent(app, RifeWorker::class.java)
        if (!app.bindService(intent, connection, Context.BIND_AUTO_CREATE)) throw IOException("补帧进程启动失败")
        val pauseChanges = Channel<Boolean>(Channel.CONFLATED)
        val controls = launch {
            val worker = connected.await()
            var first = true
            paused.collect { stop ->
                val command = if (first) RifeWorker.START else RifeWorker.PAUSE
                worker.send(Message.obtain(null, command, if (stop) 1 else 0, 0).apply {
                    if (first) {
                        data = args
                        replyTo = receiver
                    }
                })
                pauseChanges.trySend(stop)
                first = false
            }
        }
        try {
            var suspended = false
            var finishing = false
            while (true) {
                val timeout = if (finishing) 300_000L else 90_000L
                val more = withTimeoutOrNull(if (suspended) Long.MAX_VALUE else timeout) {
                    select<Boolean> {
                        pauseChanges.onReceive {
                            suspended = it
                            true
                        }
                        reports.onReceiveCatching { next ->
                            next.exceptionOrNull()?.let { throw it }
                            val (percent, frames) = next.getOrNull() ?: return@onReceiveCatching false
                            finishing = percent == 100
                            onProgress(percent, frames)
                            true
                        }
                    }
                } ?: throw IOException(if (finishing) "封装超时" else "补帧超时")
                if (!more) break
            }
        } finally {
            controls.cancel()
            app.unbindService(connection)
        }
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

internal class Progress(private val publish: (Long, Long, Int) -> Boolean) {
    fun update(positionUs: Long, durationUs: Long, frames: Int) = publish(positionUs, durationUs, frames)
}
