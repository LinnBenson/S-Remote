package io.todu.sremote

import android.os.SystemClock
import android.util.Log

/** 仅记录本次连接的耗时和重连次数，不记录主机、账号或连接参数。 */
internal class ConnectionTiming {
    private var started = 0L
    private var retries = 0
    @Volatile private var awaitingFrame = false

    fun start() {
        retries = 0
        started = SystemClock.elapsedRealtime()
        awaitingFrame = true
    }

    fun reconnecting() {
        retries++
        started = SystemClock.elapsedRealtime()
        awaitingFrame = true
    }

    fun connected() = report("已连接")

    fun firstFrame() {
        if (!awaitingFrame) return
        awaitingFrame = false
        report("首帧到达")
    }

    private fun report(event: String) {
        val elapsed = SystemClock.elapsedRealtime() - started
        Log.d("SRemote", "$event，耗时 ${elapsed}ms，重连 $retries 次")
    }
}
