package com.smdaf.app.vfi

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.smdaf.app.vfi.qnn.QnnRife
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 单个绑定对应一次原生计算。控制消息始终由独立进程的主线程接收。 */
class RifeWorker : Service() {
    @Volatile private var paused = false
    @Volatile private var dirty = false
    private var computation: Job? = null
    private val commands = Messenger(Handler(Looper.getMainLooper()) { message ->
        when (message.what) {
            START -> {
                val args = message.data
                val client = message.replyTo
                paused = message.arg1 != 0
                computation = CoroutineScope(Dispatchers.Main).launch {
                    val result = try {
                        withContext(Dispatchers.IO) {
                            val fallbackUs = args.getLong("duration") * 1000L
                            var lastReport = 0L
                            var lastCommitted = -1
                            var lastStage = -1
                            var finishing = false
                            val directory = args.getString("directory")!!
                            val qnn = args.getBoolean("qnn")
                            val softwareEncoder = args.getBoolean("softwareEncoder", false)
                            val predictor = if (qnn) {
                                client.send(Message.obtain(null, STAGE, NATIVE_STAGE_MODEL_INIT, 0))
                                val initStart = SystemClock.elapsedRealtime()
                                val handle = QnnRife.open(directory, applicationInfo.nativeLibraryDir)
                                val elapsed = SystemClock.elapsedRealtime() - initStart
                                if (handle == 0L) {
                                    Log.e("RifeWorker", "QNN 模型初始化失败 (${elapsed}ms)")
                                    return@withContext QNN_INIT_FAILED
                                }
                                Log.i("RifeWorker", "QNN 模型初始化完成 (${elapsed}ms)")
                                client.send(Message.obtain(null, STAGE, NATIVE_STAGE_INFERENCING, 0))
                                handle
                            } else 0L
                            NativeRife.prepare(
                                args.getString("input")!!, args.getString("output")!!,
                                directory, args.getString("model")!!, args.getInt("divisor"), predictor,
                                softwareEncoder,
                                Progress { positionUs, durationUs, frames, committedFrames, stage ->
                                    if (paused) return@Progress false
                                    val now = SystemClock.elapsedRealtime()
                                    val stageChanged = stage != lastStage
                                    val committedChanged = committedFrames > lastCommitted
                                    if (frames <= 1 || stageChanged || committedChanged ||
                                        now - lastReport >= 500 || positionUs < 0 && !finishing
                                    ) {
                                        finishing = positionUs < 0 || stage == NATIVE_STAGE_ASSEMBLING
                                        val total = durationUs.takeIf { it > 0 } ?: fallbackUs
                                        val percent = when {
                                            finishing -> 100
                                            total > 0 -> (100 * positionUs / total).coerceAtMost(99).toInt()
                                            else -> 0
                                        }
                                        val report = Message.obtain(null, PROGRESS, percent, frames).apply {
                                            data = Bundle(2).apply {
                                                putInt(KEY_COMMITTED, committedFrames)
                                                putInt(KEY_STAGE, stage)
                                            }
                                        }
                                        client.send(report)
                                        lastReport = now
                                        lastCommitted = committedFrames
                                        lastStage = stage
                                    }
                                    true
                                },
                            )
                        }
                    } catch (error: LinkageError) {
                        Log.e("RifeWorker", "无法加载补帧库", error)
                        -1
                    }
                    if (result < 0) dirty = true
                    computation = null
                    client.send(Message.obtain(null, FINISH, result, 0))
                }
            }
            PAUSE -> paused = message.arg1 != 0
        }
        true
    })

    override fun onBind(intent: Intent) = commands.binder

    override fun onUnbind(intent: Intent): Boolean {
        // Vulkan 可能阻塞在驱动中或因设备丢失损坏全局上下文，异常退出时销毁独立进程以重新初始化。
        if (computation != null || dirty) Process.killProcess(Process.myPid())
        return false
    }

    internal companion object {
        const val START = 1
        const val PAUSE = 2
        const val PROGRESS = 3
        const val FINISH = 4
        const val STAGE = 5
        const val YIELDED = 1
        const val QNN_INIT_FAILED = -2
        const val ERR_INFERENCE = -1001
        const val ERR_ENCODER = -1002
        const val ERR_MODEL_INIT = -1003
        const val ERR_MUXER = -1004
        const val NATIVE_STAGE_MODEL_INIT = 1
        const val NATIVE_STAGE_INFERENCING = 2
        const val NATIVE_STAGE_ASSEMBLING = 3
        const val KEY_COMMITTED = "committed"
        const val KEY_STAGE = "stage"
    }
}
