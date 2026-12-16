package io.todu.sremote

import java.net.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** 单个浏览器独占输入。写队列有上限，慢客户端断开后必须重新同步。 */
internal class LanPeer(private val socket: Socket) {
    val address = socket.inetAddress.hostAddress.orEmpty()
    private val outgoing = Channel<String>(32)

    fun offer(message: String) {
        if (outgoing.trySend(message).isFailure) outgoing.close()
    }

    fun close() {
        outgoing.close()
        runCatching { socket.close() }
    }

    suspend fun writeTo(wire: LanWire) {
        try {
            for (message in outgoing) wire.write(message.toByteArray())
        } finally {
            close()
        }
    }
}

/** 监听所有 IPv4 网卡。握手和网络收发在 IO 线程执行，输入状态只在主线程更新。 */
internal class LanServer(
    tls: SSLContext?,
    port: Int,
    password: String,
    private val assets: Map<String, ByteArray>,
    private val main: CoroutineDispatcher,
    private val connected: (LanPeer) -> Unit,
    private val disconnected: (LanPeer) -> Unit,
    private val input: (LanPeer, ByteArray) -> Unit,
) {
    private val secret = ("p" + password).toByteArray()
    private val server = (tls?.serverSocketFactory ?: javax.net.ServerSocketFactory.getDefault())
        .createServerSocket(port, 6, InetAddress.getByName("0.0.0.0")).apply {
            if (this is SSLServerSocket) {
                enabledProtocols = supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
            }
        }
    val localPort get() = server.localPort
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private var current: LanPeer? = null
    private var token: String? = null
    private var failures = 0
    private var retryAt = 0L

    fun close() {
        runCatching { server.close() }
        sockets.forEach { runCatching { it.close() } }
    }

    suspend fun listen() = supervisorScope {
        try {
            while (isActive && !server.isClosed) {
                val socket = server.accept()
                sockets.add(socket)
                if (server.isClosed || sockets.size > 8 ||
                    socket.localAddress !is Inet4Address || !socket.inetAddress.isLanClient()) {
                    sockets.remove(socket)
                    socket.close()
                    continue
                }
                launch(Dispatchers.IO) {
                    try {
                        socket.use { serve(it) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // 超时、断线和不完整请求只终止当前连接，绝不记录输入内容。
                    } finally {
                        sockets.remove(socket)
                    }
                }
            }
        } finally {
            close()
        }
    }

    @Synchronized
    private fun authenticate(peer: LanPeer, data: ByteArray): String {
        val now = System.nanoTime() / 1_000_000
        if (now < retryAt) return "wait"
        val resume = token?.let { MessageDigest.isEqual(("r" + it).toByteArray(), data) } == true
        if (!resume && !MessageDigest.isEqual(secret, data)) {
            failures++
            retryAt = now + if (failures >= 5) 30_000 else 800
            return "denied"
        }
        if (current != null) return "busy"
        failures = 0
        current = peer
        val ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(
            ByteArray(24).also { SecureRandom().nextBytes(it) }
        )
        token = ticket
        return "ok " + ticket
    }

    private suspend fun serve(socket: Socket) {
        socket.soTimeout = 6000
        socket.tcpNoDelay = true
        val wire = LanWire(socket)
        // 使用本次连接实际到达的网卡地址校验 Host 和 Origin，不能固定成二维码地址。
        val host = "${socket.localAddress.hostAddress}:$localPort"
        if (!wire.open(host, assets)) return
        val (kind, data) = wire.read(256)
        require(kind == 1)
        val peer = LanPeer(socket)
        val response = authenticate(peer, data)
        if (!response.startsWith("ok ")) {
            wire.write(response.toByteArray())
            return
        }
        try {
            wire.write(response.toByteArray())
            withContext(main) { connected(peer) }
            coroutineScope {
                val writer = launch(Dispatchers.IO) { peer.writeTo(wire) }
                try {
                    var start = System.nanoTime()
                    var count = 0
                    while (isActive && !server.isClosed) {
                        val (op, bytes) = wire.read(16390)
                        val now = System.nanoTime()
                        if (now - start >= 1_000_000_000) {
                            start = now
                            count = 0
                        }
                        require(++count <= 500)
                        when (op) {
                            8 -> break
                            9 -> wire.write(bytes, 10)
                            10 -> continue
                            2 -> if (bytes.isEmpty()) peer.offer("pong") else withContext(main) { input(peer, bytes) }
                            else -> break
                        }
                    }
                } finally {
                    peer.close()
                    writer.cancel()
                }
            }
        } finally {
            withContext(NonCancellable + main) { disconnected(peer) }
            synchronized(this) { if (current === peer) current = null }
        }
    }
}

// 保留局域网范围，并允许使用共享地址段的虚拟组网设备。
internal fun InetAddress.isLanClient(): Boolean {
    if (this !is Inet4Address) return false
    if (isSiteLocalAddress || isLoopbackAddress || isLinkLocalAddress) return true
    val bytes = address
    return bytes[0].toInt() == 100 && bytes[1].toInt() in 64..127
}
