package io.todu.sremote

import java.io.DataInputStream
import java.io.EOFException
import java.util.zip.Inflater

/** 复用固定大小的条带，网络读取和解压都在画面锁外完成。 */
internal class VncFrames(
    private val input: DataInputStream,
    private val clipboard: ((String) -> Unit)?,
    private val profile: Computer,
    private val layout: (VncRegion, VncMonitor?, Boolean) -> Unit,
    private val paint: (Int, Int, Int, Int, IntArray) -> Unit,
) : AutoCloseable {
    private var width = 0
    private var height = 0
    lateinit var region: VncRegion
        private set
    private var published: VncRegion? = null
    private val pixels = IntArray(65536)
    private val bytes = ByteArray(pixels.size * 4)
    private val compressed = ByteArray(32768)
    private val inflater = Inflater()
    private var remaining = 0

    private fun size(w: Int, h: Int, monitors: List<VncMonitor> = emptyList(), initial: Boolean = false) {
        if (w == 0 || h == 0 || w.toLong() * h > 128_000_000L)
            throw VncFailure("请降低远端屏幕分辨率。")
        width = w
        height = h
        val area = profile.visibleRegion(w, h, monitors)
        region = area
        // 首次响应可能先返回分屏布局，避免先为合并桌面分配一张大位图。
        if (initial) return
        val single = monitors.singleOrNull()?.takeIf {
            profile.vncArea.allowsResize &&
                it.region == VncRegion(0, 0, w, h)
        }
        publish(single)
    }

    private fun publish(single: VncMonitor?) {
        if (region.width.toLong() * region.height > 32_000_000L)
            throw VncFailure("画面过大，请在电脑设置中选择半屏或自定义区域。")
        layout(region, single, published != region)
        published = region
    }

    private fun skip(count: Int) {
        if (count !in 0..4194304) throw VncFailure("VNC 消息长度异常。")
        var left = count
        while (left > 0) {
            val n = input.skipBytes(left)
            if (n == 0) throw EOFException()
            left -= n
        }
    }

    fun initialize() {
        val w = input.readUnsignedShort()
        val h = input.readUnsignedShort()
        skip(16)
        skip(input.readInt())
        size(w, h, initial = true)
    }

    /** 响铃和剪贴板通知不消耗当前画面请求。 */
    fun update(prefetch: () -> Unit): Boolean {
        while (true) {
            when (input.readUnsignedByte()) {
                0 -> break
                2 -> continue
                3 -> {
                    skip(3)
                    val length = input.readInt()
                    if (clipboard != null && length in 0..MAX_CLIPBOARD_CHARS) {
                        val text = ByteArray(length).also(input::readFully)
                        clipboard.invoke(text.toString(Charsets.ISO_8859_1))
                    } else skip(length)
                }
                else -> throw VncFailure("不支持该 VNC 消息。")
            }
        }
        input.readUnsignedByte()
        val count = input.readUnsignedShort()
        repeat(count) { index ->
            val x = input.readUnsignedShort()
            val y = input.readUnsignedShort()
            val w = input.readUnsignedShort()
            val h = input.readUnsignedShort()
            val encoding = input.readInt()
            if (encoding == -308) {
                val screens = input.readMonitors()
                // 拒绝请求时沿用原布局。扩展布局通知后继续增量请求，避免反复触发通知。
                if (x != 1 || y == 0) {
                    if (screens.any { !it.region.fits(w, h) }) throw VncFailure("VNC 屏幕布局异常。")
                    size(w, h, screens)
                }
                return@repeat
            }
            if (encoding == -223 && index == count - 1) {
                size(w, h)
                return false
            }
            if (encoding != 0 && encoding != 6) throw VncFailure("不支持该 VNC 画面编码。")
            if (w == 0 || h == 0 || x + w > width || y + h > height)
                throw VncFailure("VNC 画面区域异常。")
            if (published == null) publish(null)
            if (index == count - 1) prefetch()
            rectangle(x, y, w, h, encoding == 6)
        }
        return true
    }

    private fun rectangle(x: Int, y: Int, w: Int, h: Int, zipped: Boolean) {
        if (zipped) {
            remaining = input.readInt()
            if (remaining !in 1..(w * h * 5 + 65536)) throw VncFailure("VNC 压缩数据长度异常。")
        }
        var row = 0
        while (row < h) {
            val rows = minOf(h - row, pixels.size / w)
            val length = w * rows * if (profile.vncLowColor) 2 else 4
            if (zipped) {
                var offset = 0
                while (offset < length) offset += inflate(offset, length - offset)
            } else input.readFully(bytes, 0, length)
            paintVisible(x, y + row, w, rows)
            row += rows
        }
        // 同一条连接的所有 Zlib 矩形共用字典，消费完同步标记再读下一个矩形。
        if (zipped) {
            while (remaining > 0 || !inflater.needsInput()) {
                if (inflate(0, 1) != 0) throw VncFailure("VNC 解压尺寸异常。")
            }
        }
    }

    /** 部分服务端会返回跨屏的矩形，只转换与当前屏幕相交的像素。 */
    private fun paintVisible(x: Int, y: Int, w: Int, h: Int) {
        val a = region
        val left = maxOf(x, a.x)
        val top = maxOf(y, a.y)
        val right = minOf(x + w, a.x + a.width)
        val bottom = minOf(y + h, a.y + a.height)
        if (left >= right || top >= bottom) return
        var dst = 0
        for (row in top until bottom) {
            val start = (row - y) * w + left - x
            if (profile.vncLowColor) {
                for (i in start until start + right - left) {
                    val v = (bytes[2 * i].toInt() and 255) or ((bytes[2 * i + 1].toInt() and 255) shl 8)
                    val rgb = ((v and 0xf800) shl 8) or ((v and 0x7e0) shl 5) or ((v and 31) shl 3)
                    pixels[dst++] = -0x1000000 or rgb or ((rgb ushr 5) and 0x070007) or ((rgb ushr 6) and 0x300)
                }
            } else {
                for (i in start until start + right - left) {
                    val j = i * 4
                    pixels[dst++] = -0x1000000 or ((bytes[j + 2].toInt() and 255) shl 16) or
                        ((bytes[j + 1].toInt() and 255) shl 8) or (bytes[j].toInt() and 255)
                }
            }
        }
        paint(left - a.x, top - a.y, right - left, bottom - top, pixels)
    }

    private fun inflate(offset: Int, length: Int): Int {
        if (inflater.needsInput()) {
            if (remaining == 0) throw EOFException()
            val n = minOf(remaining, compressed.size)
            input.readFully(compressed, 0, n)
            inflater.setInput(compressed, 0, n)
            remaining -= n
        }
        val n = inflater.inflate(bytes, offset, length)
        if (n == 0 && !inflater.needsInput()) throw VncFailure("VNC 压缩数据异常。")
        return n
    }

    override fun close() = inflater.end()
}
