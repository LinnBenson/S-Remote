package io.todu.sremote

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 单独串行写入，等待远端画面时鼠标和键盘仍然可用。 */
internal class VncClient {
    private val socket = Socket()
    private val writes = Channel<DataOutputStream.() -> Unit>(512)
    private var mask = 0
    @Volatile private var region = VncRegion(0, 0, 1, 1)
    @Volatile private var monitor: VncMonitor? = null
    private var wheelMultiplier = 1

    fun requestSize(w: Int, h: Int): Boolean {
        val screen = monitor ?: return false
        if (w !in 1..8192 || h !in 1..8192 || w.toLong() * h > 32_000_000L) return false
        return send { if (screen == monitor) setDesktopSize(screen, w, h) }
    }

    fun close() {
        writes.cancel()
        runCatching { socket.close() }
    }

    private fun send(packet: DataOutputStream.() -> Unit): Boolean {
        if (writes.trySend(packet).isSuccess) return true
        // 丢弃松键会使远端一直按住按键，网络严重积压时结束会话。
        close()
        return false
    }

    private fun DataOutputStream.keyEvent(symbol: Int, down: Boolean) {
        writeByte(4)
        writeBoolean(down)
        writeShort(0)
        writeInt(symbol)
    }

    fun key(code: Int, down: Boolean): Boolean {
        val symbol = vncKey(code)
        return symbol != 0 && send { keyEvent(symbol, down) }
    }

    fun text(value: String) = send {
        var index = 0
        while (index < value.length) {
            val c = value.codePointAt(index)
            index += Character.charCount(c)
            val symbol = when (c) {
                9 -> 0xff09
                10, 13 -> 0xff0d
                in 32..255 -> c
                else -> 0x01000000 or c
            }
            keyEvent(symbol, true)
            keyEvent(symbol, false)
        }
    }

    fun clipboard(text: String): Boolean {
        if (text.any { it.code > 255 }) return false
        return send {
            writeInt(6 shl 24)
            writeInt(text.length)
            writeBytes(text)
        }
    }

    fun button(x: Int, y: Int, right: Boolean, down: Boolean): Boolean {
        val bit = if (right) 4 else 1
        mask = if (down) mask or bit else mask and bit.inv()
        return pointer(x, y)
    }

    fun pointer(x: Int, y: Int, wheel: Int = 0): Boolean {
        val held = mask
        val a = region
        val px = a.x + x.coerceIn(0, a.width - 1)
        val py = a.y + y.coerceIn(0, a.height - 1)
        // 滚轮按下和松开成对发送，整组只刷新一次输出流。
        return send {
            if (wheel == 0) pointerEvent(held, px, py)
            else repeat(wheelMultiplier) {
                pointerEvent(held or wheel, px, py)
                pointerEvent(held, px, py)
            }
        }
    }

    private fun DataOutputStream.pointerEvent(buttons: Int, x: Int, y: Int) {
        writeByte(5)
        writeByte(buttons)
        writeShort(x)
        writeShort(y)
    }

    private fun requestFrame(a: VncRegion, incremental: Boolean) = send {
        writeByte(3)
        writeBoolean(incremental)
        writeShort(a.x)
        writeShort(a.y)
        writeShort(a.width)
        writeShort(a.height)
    }

    suspend fun run(
        profile: Computer,
        password: String,
        visible: StateFlow<Boolean>,
        resize: (VncRegion, Boolean, Boolean) -> Unit,
        paint: (Int, Int, Int, Int, IntArray) -> Unit,
        clipboard: ((String) -> Unit)?,
        connected: () -> Unit,
        present: () -> Unit,
    ) = coroutineScope {
        try {
            socket.tcpNoDelay = true
            socket.keepAlive = true
            socket.soTimeout = 15000
            socket.connect(InetSocketAddress(profile.host.trim().removeSurrounding("[", "]"), profile.port), 10000)
            val input = DataInputStream(socket.getInputStream().buffered(65536))
            val output = DataOutputStream(socket.getOutputStream().buffered())
            authenticateVnc(input, output, password)
            wheelMultiplier = profile.vncWheel
            val frames = VncFrames(input, clipboard, profile, { area, single, changed ->
                region = area
                monitor = single
                resize(area, single != null, changed)
            }, paint)
            frames.use {
                frames.initialize()
                output.configureVnc(profile.vncLowColor)
                launch(Dispatchers.IO) {
                    try {
                        for (packet in writes) {
                            packet(output)
                            output.flush()
                        }
                    } finally {
                        close()
                    }
                }
                connected()
                var incremental = false
                var pending = false
                while (true) {
                    if (!pending) {
                        visible.first { it }
                        if (!requestFrame(frames.region, incremental)) break
                    }
                    pending = false
                    socket.soTimeout = if (incremental) 0 else 30000
                    // 收到本帧最后一块的头部后提前请求下一帧，让网络与解码并行。
                    incremental = frames.update {
                        if (visible.value && profile.frameRefresh == FrameRefresh.REALTIME)
                            pending = requestFrame(frames.region, true)
                    }
                    present()
                    delay(profile.frameRefresh.intervalMs)
                }
            }
        } finally {
            close()
        }
    }
}
