package io.todu.sremote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network as AndroidNetwork
import android.os.Handler
import android.os.SystemClock

/** 原生重连优先。仅在默认网络发生切换且原生重连已结束后补一次连接。 */
internal class NetworkRecovery(context: Context, private val main: Handler, retry: () -> Unit) {
    private val manager by lazy { context.getSystemService(ConnectivityManager::class.java) }
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var network: AndroidNetwork? = null
    private var changedAt: Long? = null
    private var waiting = false
    private val expire = Runnable { stop() }
    private val resume = Runnable {
        if (waiting && network != null) {
            stop()
            retry()
        }
    }

    fun watch() {
        if (callback != null) return
        val observer = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(value: AndroidNetwork) {
                if (callback !== this || network == value) return
                if (network != null) changedAt = SystemClock.elapsedRealtime()
                network = value
                schedule()
            }

            override fun onLost(value: AndroidNetwork) {
                if (callback !== this || network != value) return
                network = null
                changedAt = SystemClock.elapsedRealtime()
                main.removeCallbacks(resume)
            }
        }
        // 系统拒绝注册时仍可使用 FreeRDP 自带的重连。
        runCatching {
            network = manager.activeNetwork
            manager.registerDefaultNetworkCallback(observer, main)
            callback = observer
        }
    }

    fun afterDisconnect() {
        val changed = changedAt
        if (changed == null || SystemClock.elapsedRealtime() - changed > 60_000) {
            stop()
            return
        }
        waiting = true
        main.postDelayed(expire, 30_000)
        schedule()
    }

    private fun schedule() {
        main.removeCallbacks(resume)
        if (waiting && network != null) main.postDelayed(resume, 800)
    }

    fun stop() {
        main.removeCallbacks(expire)
        main.removeCallbacks(resume)
        callback?.let { runCatching { manager.unregisterNetworkCallback(it) } }
        callback = null
        changedAt = null
        network = null
        waiting = false
    }
}

/** 仅在系统明确给出较低的下行速率时使用低带宽配置，未知速率由 RDP 协商。 */
internal fun Computer.forCurrentNetwork(context: Context): Computer {
    if (network != Network.AUTO) return this
    val kbps = runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        manager.getNetworkCapabilities(manager.activeNetwork)?.linkDownstreamBandwidthKbps
    }.getOrNull() ?: return this
    return if (kbps in 1..2000) copy(network = Network.LOW) else this
}
