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
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log
import com.smdaf.app.domain.PlaybackDebugTrace
import com.smdaf.app.domain.RifeBackend
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.vfi.qnn.QnnRife
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class RifeStage(val label: String) {
    BINDING("绑定进程"),
    MODEL_INIT("模型初始化"),
    INFERENCING("推理"),
    ENCODING("编码"),
    PAUSING("暂停保存"),
    ASSEMBLING("封装"),
}

data class RifeProgressUpdate(
    val percent: Int,
    val frames: Int,
    val committedFrames: Int,
    val stage: RifeStage,
)

class RifeStalled(
    message: String,
    val stage: RifeStage = RifeStage.INFERENCING,
    val stageElapsedMs: Long = 0L,
    val lastFrames: Int = 0,
    val committedFrames: Int = 0,
    val useCurrentStage: Boolean = false,
) : IOException(message)

fun mapRifeFinishError(code: Int, qnn: Boolean): Exception? = when (code) {
    0 -> null
    RifeWorker.QNN_INIT_FAILED -> IOException("QNN 模型初始化失败")
    -android.system.OsConstants.ETIMEDOUT -> RifeStalled("编码超时", RifeStage.ENCODING)
    RifeWorker.ERR_ENCODER -> RifeStalled("编码中断", RifeStage.ENCODING)
    RifeWorker.ERR_INFERENCE -> RifeStalled(if (qnn) "QNN 推理中断" else "渲染中断", RifeStage.INFERENCING)
    RifeWorker.ERR_MODEL_INIT -> RifeStalled("模型初始化失败", RifeStage.MODEL_INIT)
    RifeWorker.ERR_MUXER -> IOException("封装失败")
    else -> IOException(if (qnn) "QNN 补帧失败" else "RIFE 预处理失败 ($code)")
}

class RifePreparation(context: Context) {
    private val app = context.applicationContext

    fun supports(model: RifeModel): Boolean = Process.is64Bit() && when (model.backend) {
        RifeBackend.QNN -> QnnRife.supported
        RifeBackend.VULKAN -> Build.SUPPORTED_ABIS.firstOrNull() in supportedAbis &&
            app.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
    }

    private sealed interface WorkerEvent {
        data class Stage(val stage: RifeStage, val committedFrames: Int) : WorkerEvent
        data class Progress(val percent: Int, val frames: Int, val committedFrames: Int, val stage: RifeStage) : WorkerEvent
        data object Yielded : WorkerEvent
    }

    suspend fun prepare(
        input: File, output: File, model: RifeModel, divisor: Int, durationMs: Long,
        paused: Flow<Boolean>, preferSoftwareEncoder: Boolean = false,
        onProgress: (RifeProgressUpdate) -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        check(supports(model))
        val qnn = model.backend == RifeBackend.QNN
        val args = Bundle().apply {
            putString("input", input.absolutePath)
            putString("output", output.absolutePath)
            putString("model", model.version)
            putBoolean("qnn", qnn)
            putBoolean("softwareEncoder", preferSoftwareEncoder)
            putString("directory", installModel("rife-v${model.version}", qnn).absolutePath)
            putInt("divisor", divisor)
            putLong("duration", durationMs)
        }
        val events = Channel<WorkerEvent>(Channel.UNLIMITED)
        val receiver = Messenger(Handler(Looper.getMainLooper()) { message ->
            when (message.what) {
                RifeWorker.STAGE -> {
                    val stage = nativeStage(message.arg1)
                    events.trySend(WorkerEvent.Stage(stage, message.arg2))
                }
                RifeWorker.PROGRESS -> {
                    val committed = message.data.getInt(RifeWorker.KEY_COMMITTED, 0)
                    val stage = nativeStage(message.data.getInt(RifeWorker.KEY_STAGE, RifeWorker.NATIVE_STAGE_INFERENCING))
                    events.trySend(WorkerEvent.Progress(message.arg1, message.arg2, committed, stage))
                }
                RifeWorker.FINISH -> when (message.arg1) {
                    0 -> events.close()
                    RifeWorker.YIELDED -> events.trySend(WorkerEvent.Yielded)
                    else -> events.close(mapRifeFinishError(message.arg1, qnn))
                }
            }
            true
        })
        var currentStage = RifeStage.BINDING
        var stageStartedMs = SystemClock.elapsedRealtime()
        var lastFrames = 0
        var lastCommittedFrames = 0

        fun enterStage(next: RifeStage) {
            if (currentStage == next) return
            val now = SystemClock.elapsedRealtime()
            val elapsed = now - stageStartedMs
            val msg = "model=${model.version} backend=${model.backend.label} stage=${currentStage.label}->${next.label} elapsed=${elapsed}ms frames=$lastFrames committed=$lastCommittedFrames"
            Log.i("RifePreparation", msg)
            PlaybackDebugTrace.record("Rife") { msg }
            currentStage = next
            stageStartedMs = now
        }

        val connected = CompletableDeferred<Messenger>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                connected.complete(Messenger(binder))
            }
            override fun onServiceDisconnected(name: ComponentName) {
                events.close(RifeStalled("补帧进程已退出", useCurrentStage = true))
            }
        }
        val intent = Intent(app, RifeWorker::class.java)
        if (!app.bindService(intent, connection, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)) {
            throw IOException("补帧进程启动失败")
        }
        val pauseChanges = Channel<Boolean>(Channel.CONFLATED)
        val controls = launch {
            val worker = connected.await()
            events.trySend(WorkerEvent.Stage(RifeStage.MODEL_INIT, 0))
            var first = true
            paused.collect { stop ->
                val command = if (first) RifeWorker.START else RifeWorker.PAUSE
                try {
                    worker.send(Message.obtain(null, command, if (stop) 1 else 0, 0).apply {
                        if (first) {
                            data = args
                            replyTo = receiver
                        }
                    })
                } catch (_: RemoteException) {
                    events.close(RifeStalled("补帧进程已退出", useCurrentStage = true))
                    return@collect
                }
                pauseChanges.trySend(stop)
                first = false
            }
        }
        try {
            var suspended = false
            var finishing = false
            var yielded = false
            while (true) {
                val timeout = when {
                    suspended -> 30_000L
                    finishing -> 300_000L
                    else -> 90_000L
                }
                val more = withTimeoutOrNull(timeout) {
                    select<Boolean> {
                        pauseChanges.onReceive {
                            suspended = it
                            if (it) enterStage(RifeStage.PAUSING)
                            true
                        }
                        events.onReceiveCatching { next ->
                            next.exceptionOrNull()?.let { cause ->
                                val elapsed = SystemClock.elapsedRealtime() - stageStartedMs
                                val enriched = if (cause is RifeStalled) {
                                    RifeStalled(
                                        message = cause.message ?: "补帧超时",
                                        stage = if (cause.useCurrentStage) currentStage else cause.stage,
                                        stageElapsedMs = elapsed,
                                        lastFrames = lastFrames,
                                        committedFrames = lastCommittedFrames,
                                    )
                                } else cause
                                Log.w(
                                    "RifePreparation",
                                    "exit model=${model.version} stage=${currentStage.label} elapsed=${elapsed}ms frames=$lastFrames committed=$lastCommittedFrames reason=${enriched.message}",
                                )
                                PlaybackDebugTrace.record("Rife") {
                                    "exit model=${model.version} stage=${currentStage.label} elapsed=${elapsed}ms frames=$lastFrames committed=$lastCommittedFrames reason=${enriched.message}"
                                }
                                throw enriched
                            }
                            when (val event = next.getOrNull()) {
                                null -> false
                                WorkerEvent.Yielded -> {
                                    yielded = true
                                    false
                                }
                                is WorkerEvent.Stage -> {
                                    if (event.committedFrames > lastCommittedFrames) {
                                        lastCommittedFrames = event.committedFrames
                                    }
                                    if (!suspended) enterStage(event.stage)
                                    true
                                }
                                is WorkerEvent.Progress -> {
                                    lastFrames = maxOf(lastFrames, event.frames)
                                    lastCommittedFrames = maxOf(lastCommittedFrames, event.committedFrames)
                                    finishing = event.percent == 100 || event.stage == RifeStage.ASSEMBLING
                                    if (!suspended) enterStage(if (finishing) RifeStage.ASSEMBLING else event.stage)
                                    onProgress(RifeProgressUpdate(event.percent, event.frames, lastCommittedFrames, currentStage))
                                    true
                                }
                            }
                        }
                    }
                } ?: run {
                    val elapsed = SystemClock.elapsedRealtime() - stageStartedMs
                    val timeoutStage = when {
                        suspended -> RifeStage.PAUSING
                        finishing -> RifeStage.ASSEMBLING
                        else -> currentStage
                    }
                    val reason = when (timeoutStage) {
                        RifeStage.BINDING -> "绑定补帧进程超时"
                        RifeStage.MODEL_INIT -> "模型初始化超时"
                        RifeStage.PAUSING -> "暂停保存超时"
                        RifeStage.ASSEMBLING -> "封装超时"
                        RifeStage.ENCODING -> "编码超时"
                        RifeStage.INFERENCING -> "补帧超时"
                    }
                    Log.w(
                        "RifePreparation",
                        "timeout model=${model.version} stage=${timeoutStage.label} elapsed=${elapsed}ms frames=$lastFrames committed=$lastCommittedFrames reason=$reason",
                    )
                    PlaybackDebugTrace.record("Rife") {
                        "timeout model=${model.version} stage=${timeoutStage.label} elapsed=${elapsed}ms frames=$lastFrames committed=$lastCommittedFrames reason=$reason"
                    }
                    throw RifeStalled(reason, timeoutStage, elapsed, lastFrames, lastCommittedFrames)
                }
                if (!more) break
            }
            !yielded
        } finally {
            controls.cancel()
            app.unbindService(connection)
        }
    }

    private fun nativeStage(code: Int): RifeStage = when (code) {
        RifeWorker.NATIVE_STAGE_MODEL_INIT -> RifeStage.MODEL_INIT
        RifeWorker.NATIVE_STAGE_ASSEMBLING -> RifeStage.ASSEMBLING
        else -> RifeStage.INFERENCING
    }

    private suspend fun installModel(modelAsset: String, qnn: Boolean): File = modelLock.withLock {
        val revision = if (qnn) "htp81-2.53.0-blocks2" else "f1de3a9"
        val directory = File(app.noBackupFilesDir, "$modelAsset-$revision")
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("无法创建 RIFE 模型目录")
        }
        for (name in if (qnn) QnnRife.files else modelFiles) {
            val target = File(directory, name)
            if (target.isFile) continue
            target.parentFile?.mkdirs()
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

    external fun prepare(
        input: String, output: String, modelDir: String, model: String, divisor: Int,
        predictor: Long, softwareEncoder: Boolean, callback: Progress,
    ): Int
}

internal class Progress(private val publish: (Long, Long, Int, Int, Int) -> Boolean) {
    fun update(positionUs: Long, durationUs: Long, frames: Int, committedFrames: Int, stage: Int) =
        publish(positionUs, durationUs, frames, committedFrames, stage)
}
