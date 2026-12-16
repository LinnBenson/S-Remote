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
    private val menu: () -> Unit,
) : DeckInput.Output {
    private val generation = ++serial
    private val handler = Handler(Looper.getMainLooper())
    private val acceleration = PointerAcceleration(1f)
    private val router = DeckInput(8f, 12f * 100 / settings.scrollSpeed,
        ViewConfiguration.getDoubleTapTimeout().toLong(), this,
        ViewConfiguration.getLongPressTimeout().toLong(), settings.instant, separatePad = true)
    private var width = 0
    private var height = 0
    private var cells = emptyList<DeckLayout.Cell>()
    private val fingers = mutableSetOf<Long>()
    private var padGesture = false
    private val held = linkedSetOf<Int>()
    private val buttons = mutableSetOf<Boolean>()
    private var selecting = false
    private var lastSignal = 0L
    private var highlighted = emptySet<DeckKey>()
    private var pad: Boolean? = null
    private var scheduledAt = Long.MAX_VALUE
    private val wake = Runnable {
        scheduledAt = Long.MAX_VALUE
        val now = SystemClock.uptimeMillis()
        if (!session.acceptsWeb(epoch) || fingers.isNotEmpty() && now - lastSignal >= 1500) {
            cancel()
        } else {
            router.expire(now)
            schedule(now)
        }
    }

    fun start() = peer.offer("ready $generation")

    private fun schedule(now: Long) {
        val limit = if (fingers.isEmpty()) Long.MAX_VALUE else lastSignal + 1500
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
        when (kind) {
            0 -> {
                require(data.remaining() == 4)
                cancel()
                width = data.short.toInt()
                height = data.short.toInt()
                require(width in 1..8192 && height in 1..8192)
                if (width < 120 || height < 72) {
                    cells = emptyList()
                    return
                }
                render()
            }
            1, 2, 3 -> {
                // 键位索引只在落指时发送，后续移动保留原始像素距离。
                val index = if (kind == 1) data.short.toInt() else -1
                require(cells.isNotEmpty() && data.remaining() in 12..120 && data.remaining() % 12 == 0)
                fun point(): DeckInput.Point {
                    val p = DeckInput.Point(data.int.toLong(), data.float, data.float)
                    require(p.x in -256f..width + 256f && p.y in -256f..height + 256f)
                    return p
                }
                val p = point()
                when (kind) {
                    1 -> {
                        val key = cells.getOrNull(index)?.key ?: return
                        val onPad = key.action == DeckAction.PAD
                        // 跨区第二指不能把正在输入的按键变成滚动或右键。
                        if (fingers.isEmpty()) {
                            padGesture = onPad
                            acceleration.reset(now)
                        } else if (padGesture != onPad) return
                        require(fingers.size < 10 && fingers.add(p.id))
                        router.down(p, key, now, key.mouseButton)
                    }
                    2 -> if (padGesture) {
                        val points = if (!data.hasRemaining()) listOf(p) else buildList {
                            add(p)
                            while (data.hasRemaining()) add(point())
                        }
                        router.motion(points)
                    }
                    3 -> if (fingers.remove(p.id)) {
                        if (padGesture) router.motion(listOf(p))
                        router.up(p.id, now)
                    }
                }
            }
            4 -> cancel()
            5 -> {
                cancel()
                val text = bytes.decodeToString(5, throwOnInvalidSequence = true)
                require(text.length <= 4096)
                session.lan.submit(peer, session, text, epoch)
            }
            6 -> Unit
            else -> error("未知键盘事件")
        }
        schedule(now)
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
        numbers = !numbers
        render()
    }

    override fun highlight(keys: Set<DeckKey>) {
        if (highlighted == keys) return
        highlighted = keys
        peer.offer("lit " + cells.indices.filter { cells[it].key in keys }.joinToString(","))
    }

    override fun highlightPadButton(right: Boolean?) {
        if (pad == right) return
        pad = right
        peer.offer("pad " + (right?.toString() ?: "none"))
    }

    private fun Color.css() = "#" + (toArgb() and 0xffffff).toString(16).padStart(6, '0')

    private fun render() {
        val theme = settings.theme
        cells = DeckLayout.cells(DeckLayout.rows(numbers), width, height,
            minOf(settings.spacingDp, width / 72, height / 40), settings.maxKeyHeightDp)
        val keys = JSONArray()
        for (cell in cells) {
            val key = cell.key
            val face = when {
                key.mouseButton != null -> theme.button
                key.action == DeckAction.PAD -> theme.pad
                else -> theme.face(key, false)
            }
            val label = when {
                key.action == DeckAction.VOICE -> "输入文字"
                vnc && key.code == 0x5B -> "Cmd"
                vnc && key.code == 0xA4 -> "Opt"
                else -> key.label
            }
            keys.put(JSONArray(listOf(cell.left, cell.top, cell.width, cell.height, label,
                key.shifted.orEmpty(), key.icon.orEmpty(), face.css(), key.mouseButton?.toString().orEmpty())))
        }
        val layout = JSONObject().put("keys", keys).put("w", width).put("h", height)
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
