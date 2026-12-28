package com.smdaf.app.vfi

import android.app.Service
import android.content.Intent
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
                            var finishing = false
                            val directory = args.getString("directory")!!
                            val predictor = if (args.getBoolean("qnn")) {
                                QnnRife.open(directory, applicationInfo.nativeLibraryDir).also {
                                    if (it == 0L) return@withContext -1
                                }
                            } else 0L
                            NativeRife.prepare(
                                args.getString("input")!!, args.getString("output")!!,
                                directory, args.getString("model")!!, args.getInt("divisor"), predictor,
                                Progress { positionUs, durationUs, frames ->
                                    if (paused) return@Progress false
                                    val now = SystemClock.elapsedRealtime()
                                    if (frames <= 1 || now - lastReport >= 500 || positionUs < 0 && !finishing) {
                                        finishing = positionUs < 0
                                        val total = durationUs.takeIf { it > 0 } ?: fallbackUs
                                        val percent = when {
                                            finishing -> 100
                                            total > 0 -> (100 * positionUs / total).coerceAtMost(99).toInt()
                                            else -> 0
                                        }
                                        client.send(Message.obtain(null, PROGRESS, percent, frames))
                                        lastReport = now
                                    }
                                    true
                                },
                            )
                        }
                    } catch (error: LinkageError) {
                        Log.e("RifeWorker", "无法加载补帧库", error)
                        -1
                    }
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
        // Vulkan 可能阻塞在驱动中，不能等下一帧才能取消。
        if (computation != null) Process.killProcess(Process.myPid())
        return false
    }

    internal companion object {
        const val START = 1
        const val PAUSE = 2
        const val PROGRESS = 3
        const val FINISH = 4
        const val YIELDED = 1
    }
}
