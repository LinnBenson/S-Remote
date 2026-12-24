package io.todu.sremote

import android.content.Context
import java.net.NetworkInterface
import androidx.compose.runtime.*
import androidx.core.content.edit
import java.net.Inet4Address
import kotlinx.coroutines.*

/** 服务跟随前台使用期，浏览器可先配对，只有桌面就绪后才接收输入。 */
internal class LanKeyboard(private val context: Context, private val scope: CoroutineScope) {
    private val prefs by lazy { context.getSharedPreferences("lan-keyboard", Context.MODE_PRIVATE) }
    var port by mutableIntStateOf(prefs.getInt("port", 8920))
        private set
    var secure by mutableStateOf(prefs.getBoolean("secure", true))
        private set
    private val scheme get() = if (secure) "https" else "http"
    var saving by mutableStateOf(false)
        private set
    var peer by mutableStateOf<LanPeer?>(null)
        private set
    var running by mutableStateOf(false)
        private set
    var fingerprint by mutableStateOf("")
        private set
    var error by mutableStateOf("")
        private set
    var starting by mutableStateOf(false)
        private set
    private var server: LanServer? = null
    private class InvalidPassword : Exception()
    private var generation = 0
    var deck: LanDeck? = null
        private set

    private var sending: Job? = null

    fun submit(client: LanPeer, session: RdpSession, text: String, epoch: Long) {
        if (client !== peer || deck == null) return
        if (sending?.isActive == true) {
            client.offer("failed 正在输入，请稍后再试")
            return
        }
        // 剪贴板写入和粘贴之间有等待时间，断开时取消，防止粘贴到下一次会话。
        sending = scope.launch {
            val failure = session.inputMessage(text, epoch, fromEditor = true)
            client.offer(if (failure == null) "sent" else "failed $failure")
        }
    }

    fun attach(client: LanPeer, next: LanDeck) {
        if (peer !== client) return
        if (deck != null) detach()
        deck = next
        next.start()
    }

    fun detach() {
        sending?.cancel()
        sending = null
        deck?.cancel()
        deck = null
        peer?.offer("idle")
    }

    fun stop() {
        generation++
        starting = false
        detach()
        peer = null
        running = false
        server?.let { old -> scope.launch(Dispatchers.IO + NonCancellable) { old.close() } }
        server = null
    }

    /** 网卡枚举仅用于展示地址，默认路由由 VPN 接管时也能启动服务。 */
    suspend fun addresses(): List<String> = withContext(Dispatchers.IO) {
        runCatching {
            NetworkInterface.getNetworkInterfaces().toList().flatMap { nic ->
                val rank = when {
                    nic.name.startsWith("wlan") -> 0
                    nic.name.startsWith("eth") -> 1
                    nic.name.startsWith("rmnet") -> 3
                    else -> 2
                }
                nic.inetAddresses.toList().filterIsInstance<Inet4Address>()
                    .filter { !it.isLoopbackAddress && it.isLanClient() }
                    .map { rank to "$scheme://${it.hostAddress}:$port" }
            }.sortedBy { it.first }.map { it.second }.distinct()
        }.getOrDefault(emptyList())
    }

    suspend fun savedPassword() = withContext(Dispatchers.IO) {
        PasswordStore(context).readLanPassword().orEmpty()
    }

    fun save(newPort: Int, password: String, useTls: Boolean, done: () -> Unit) {
        if (saving || starting || running || newPort !in 1024..65535 || password.length > 16) return
        error = ""
        saving = true
        scope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    PasswordStore(context).saveLanPassword(password)
                }
                if (!saved) {
                    error = "密码保存失败"
                    return@launch
                }
                prefs.edit {
                    putInt("port", newPort)
                    putBoolean("secure", useTls)
                }
                port = newPort
                secure = useTls
                done()
            } finally {
                saving = false
            }
        }
    }

    fun toggle() {
        if (running || starting) stop() else start()
    }

    private fun start() {
        if (saving || starting || server != null || port !in 1024..65535) return
        val id = ++generation
        starting = true
        error = ""
        scope.launch {
            var listener: LanServer? = null
            try {
                val hash = withContext(Dispatchers.IO) {
                    val password = PasswordStore(context).readLanPassword()
                        ?.takeIf { it.length <= 16 } ?: throw InvalidPassword()
                    val identity = if (secure) LanTls.identity() else null
                    val assets = listOf(
                        "manifest.webmanifest", "icon-180.png", "icon-192.png", "icon-512.png",
                        "index.html", "deck.css", "deck.js", "sounds.js",
                        "01-soft.wav", "02-wood.wav", "03-click.wav", "04-digital.wav",
                    ).associate { path ->
                        val bytes = context.assets.open("lan/$path").use { it.readBytes() }
                        when (path) {
                            "index.html" -> "/" to if (password.isEmpty()) {
                                bytes.decodeToString().replace("required maxlength", "hidden disabled maxlength").toByteArray()
                            } else bytes
                            else -> "/$path" to bytes
                        }
                    }
                    listener = LanServer(identity?.first, port, password, assets, Dispatchers.Main.immediate,
                        connected = { client ->
                            if (id == generation) {
                                peer = client
                                client.offer("idle")
                            }
                        },
                        disconnected = { client ->
                            if (peer === client) {
                                detach()
                                peer = null
                            }
                        },
                        input = { client, data -> if (peer === client) deck?.receive(data) },
                    )
                    identity?.second.orEmpty()
                }
                if (id != generation) return@launch
                val active = checkNotNull(listener)
                server = active
                fingerprint = hash
                running = true
                starting = false
                withContext(Dispatchers.IO) { active.listen() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (id == generation) error = when (e) {
                    is InvalidPassword -> "请在设置中重新保存局域网键盘密码"
                    is java.net.BindException -> "端口已占用，请更换端口"
                    else -> "局域网键盘启动失败或连接已中断"
                }
            } finally {
                if (id == generation) stop()
                withContext(NonCancellable + Dispatchers.IO) { listener?.close() }
            }
        }
    }
}
