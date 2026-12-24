package io.todu.sremote

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewConfiguration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.nio.ByteBuffer
import org.json.JSONArray
import org.json.JSONObject

/** 网页按调整后的键帽位置命中，组合键、长按和触控板手势共用本机实现。 */
internal class LanDeck(
    private val session: RdpSession,
    private val peer: LanPeer,
    private val settings: KeyboardSettings,
    private val epoch: Long,
    private var numbers: Boolean,
    private val vnc: Boolean,
    private val voice: LanVoice,
    private val menu: () -> Unit,
) : DeckInput.Output {
    private val generation = ++serial
    private val handler = Handler(Looper.getMainLooper())
    private val acceleration = PointerAcceleration(1f)
    private val router = DeckInput(8f, 12f * 100 / settings.scrollSpeed,
        ViewConfiguration.getDoubleTapTimeout().toLong(), this,
        ViewConfiguration.getLongPressTimeout().toLong(), settings.instant, separatePad = true,
        padAction = { session.padAction(it, epoch) })
    private var width = 0
    private var height = 0
    private val keys = mutableListOf<DeckKey>()
    private val fingers = mutableSetOf<Long>()
    private var padGesture = false
    private val held = linkedSetOf<Int>()
    private val buttons = mutableSetOf<Boolean>()
    private var selecting = false
    private var lastSignal = 0L
    private var lastVoiceState: String? = null
    private var highlighted = emptySet<DeckKey>()
    private var pad: Boolean? = null
    private var scheduledAt = Long.MAX_VALUE
    private val wake = Runnable {
        scheduledAt = Long.MAX_VALUE
        val now = SystemClock.uptimeMillis()
        if (!session.acceptsWeb(epoch) || hasContact && now - lastSignal >= 1500) {
            cancel()
        } else {
            router.expire(now)
            schedule(now)
        }
    }

    private val hasContact get() = fingers.isNotEmpty() || voice.pressed

    fun syncVoice() {
        if (voice.panelOpen && fingers.isNotEmpty()) cancel()
        publishVoice()
    }

    private fun publishVoice() {
        val state = voice.state
        if (lastVoiceState == state) return
        lastVoiceState = state
        peer.offer("voice $state")
    }

    fun detach() {
        cancel()
        voice.disconnect()
    }

    fun start() = peer.offer("ready $generation")

    private fun schedule(now: Long) {
        val limit = if (hasContact) lastSignal + 1500 else Long.MAX_VALUE
        val at = minOf(limit, router.nextWake(now) ?: Long.MAX_VALUE)
        // 高频移动只延后失联期限，已有的较早唤醒可以复用。
        if (at != Long.MAX_VALUE && scheduledAt <= at) return
        if (scheduledAt != Long.MAX_VALUE) handler.removeCallbacks(wake)
        scheduledAt = at
        if (at != Long.MAX_VALUE) handler.postAtTime(wake, at)
    }

    fun cancel() {
        handler.removeCallbacks(wake)
        scheduledAt = Long.MAX_VALUE
        if (voice.pressed) {
            voice.cancelPress()
            publishVoice()
        }
        router.cancel()
        held.toList().asReversed().forEach { key(it, false) }
        buttons.toList().forEach { button(it, false) }
        fingers.clear()
        selecting = false
    }

    /** 每帧带会话代次，旋转或切换会话后丢弃旧触点。移动帧可合并多个手指。 */
    fun receive(bytes: ByteArray) {
        if (bytes.size < 5 || !session.acceptsWeb(epoch)) return
        val data = ByteBuffer.wrap(bytes)
        if (data.int != generation) return
        val now = SystemClock.uptimeMillis()
        lastSignal = now
        val kind = data.get().toInt()
        // 面板打开时不把普通按键穿透到远端。保留布局、心跳和录音手势。
        if (voice.panelOpen || voice.pressed) {
            if (kind in 1..3) return
            if (kind == 5) {
                peer.offer("failed 请先在手机上结束语音输入")
                return
            }
        }
        when (kind) {
            0 -> {
                require(data.remaining() == 4)
                cancel()
                width = data.short.toInt()
                height = data.short.toInt()
                require(width in 1..8192 && height in 1..8192)
                if (width < 120 || height < 72) {
                    keys.clear()
                    return
                }
                render()
            }
            1, 2, 3 -> contact(kind, data, now)
            4 -> cancel()
            5 -> {
                cancel()
                val text = bytes.decodeToString(5, throwOnInvalidSequence = true)
                require(text.length <= 4096)
                session.lan.submit(peer, session, text, epoch)
            }
            6 -> Unit
            7 -> {
                require(data.remaining() == 1)
                if (fingers.isNotEmpty()) return
                val event = data.get().toInt()
                if (event == 0) router.cancel()
                voice.handle(event)
                syncVoice()
            }
            else -> error("未知键盘事件")
        }
        schedule(now)
    }

    /** 网页键帽只需要触点编号和按键索引。触控板保留坐标和抬手前的末段位移。 */
    private fun contact(kind: Int, data: ByteBuffer, now: Long) {
        if (keys.isEmpty()) return
        val key = if (kind == 1) keys.getOrNull(data.short.toInt()) ?: return else null
        val onPad = if (key != null) key.action == DeckAction.PAD else padGesture
        val id = data.int.toLong()
        if (key == null && id !in fingers) return
        if (key != null && fingers.isNotEmpty() && onPad != padGesture) return
        when (kind) {
            1 -> {
                val point = if (onPad) data.padPoint(id) else DeckInput.Point(id, 0f, 0f)
                require(!data.hasRemaining())
                if (fingers.isEmpty()) {
                    padGesture = onPad
                    if (onPad) acceleration.reset(now)
                }
                require(fingers.size < 10 && fingers.add(id))
                router.down(point, key, now, key?.mouseButton)
            }
            2 -> {
                require(onPad && data.remaining() in 8..116 && (data.remaining() - 8) % 12 == 0)
                val first = data.padPoint(id)
                val points = if (!data.hasRemaining()) listOf(first) else buildList {
                    add(first)
                    while (data.hasRemaining()) add(data.padPoint(data.int.toLong()))
                }
                router.motion(points)
            }
            3 -> {
                if (onPad) router.motion(listOf(data.padPoint(id)))
                require(!data.hasRemaining())
                fingers.remove(id)
                router.up(id, now)
            }
        }
    }

    private fun ByteBuffer.padPoint(id: Long): DeckInput.Point {
        val point = DeckInput.Point(id, float, float)
        require(point.x in -256f..width + 256f && point.y in -256f..height + 256f)
        return point
    }

    override fun key(vk: Int, down: Boolean) {
        if (down) {
            if (session.webKey(vk, true)) held.add(vk)
        } else if (held.remove(vk)) session.webKey(vk, false)
    }

    override fun button(right: Boolean, down: Boolean) {
        dragButton(right, down)
    }

    override fun dragButton(right: Boolean, down: Boolean): Boolean {
        val ok = session.webButton(right, down)
        if (!down) buttons.remove(right) else if (ok) buttons.add(right)
        return ok
    }

    override fun highlightSelection(active: Boolean) { selecting = active }

    override fun relative(dx: Float, dy: Float) {
        val gain = if (selecting) 1f else acceleration.gain(dx, dy, SystemClock.uptimeMillis())
        val scale = gain * settings.pointerSpeed / 100f
        session.relative(dx * scale, dy * scale)
    }

    override fun scroll(direction: DeckScroll) = session.scrollDeck(direction)
    override fun toggleMenu() = menu()

    override fun fn() {
        // 两层顶行的键数、位置和宽度相同，切换时保留其他按键和正在操作的触控板。
        numbers = !numbers
        val row = JSONArray()
        DeckLayout.topRow(numbers).forEachIndexed { index, key ->
            keys[index] = key
            row.put(JSONArray(listOf(key.label, key.shifted.orEmpty(), settings.theme.face(key, false).css())))
        }
        peer.offer("layer " + JSONArray().put(numbers).put(row))
    }

    override fun highlight(keys: Set<DeckKey>) {
        if (highlighted == keys) return
        highlighted = keys
        peer.offer("lit " + this.keys.indices.filter { this.keys[it] in keys }.joinToString(","))
    }

    override fun highlightPadButton(right: Boolean?) {
        if (pad == right) return
        pad = right
        peer.offer("pad " + (right?.toString() ?: "none"))
    }

    private fun Color.css() = "#" + (toArgb() and 0xffffff).toString(16).padStart(6, '0')

    private fun render() {
        val theme = settings.theme
        val cells = DeckLayout.cells(DeckLayout.rows(numbers), width, height,
            minOf(settings.spacingDp, width / 72, height / 40), settings.maxKeyHeightDp)
        keys.clear()
        val layoutKeys = JSONArray()
        for (cell in cells) {
            val key = cell.key
            keys.add(key)
            val face = when {
                key.mouseButton != null -> theme.button
                key.action == DeckAction.PAD -> theme.pad
                else -> theme.face(key, false)
            }
            val label = when {
                vnc && key.code == 0x5B -> "Cmd"
                vnc && key.code == 0xA4 -> "Opt"
                else -> key.label
            }
            layoutKeys.put(JSONArray(listOf(cell.left, cell.top, cell.width, cell.height, label,
                key.shifted.orEmpty(), key.icon.orEmpty(), face.css(), key.mouseButton?.toString().orEmpty())))
        }
        val layout = JSONObject().put("keys", layoutKeys).put("w", width).put("h", height)
            .put("numbers", numbers).put("base", theme.base.css()).put("ink", theme.text.css())
            .put("hint", theme.hint.css()).put("accent", theme.accent.css()).put("on", theme.onAccent.css())
        peer.offer("layout $layout")
        if (highlighted.isNotEmpty()) {
            val previous = highlighted
            highlighted = emptySet()
            highlight(previous)
        }
    }

    private companion object {
        var serial = 0
    }
}
