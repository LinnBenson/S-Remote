package io.todu.sremote

import kotlin.math.abs
import kotlin.math.hypot

internal enum class PadAction { ZOOM_IN, ZOOM_OUT, PREVIOUS, DESKTOP, CLOSE }

/** 两端使用各自的触摸阈值，缩放不受滚轮速度设置影响。 */
internal class PadGesture(private val slop: Float, private val send: (PadAction) -> Unit) {
    private var span = 0f

    fun begin(a: DeckInput.Point, b: DeckInput.Point) {
        begin(hypot(a.x - b.x, a.y - b.y))
    }

    fun begin(distance: Float) {
        span = distance
    }

    /** 指距变化要明显大于中心位移，避免平行滚动时误判。锁定后按指距分档。 */
    fun pinch(a: DeckInput.Point, b: DeckInput.Point, travel: Float, locked: Boolean): Boolean =
        pinch(hypot(a.x - b.x, a.y - b.y), travel, locked)

    fun pinch(distance: Float, travel: Float, locked: Boolean): Boolean {
        val delta = distance - span
        if (!locked && (abs(delta) < slop * 2 || abs(delta) < travel * 1.5f)) return false
        val step = slop * 2.5f
        val count = (abs(delta) / step).toInt()
        if (count > 0) {
            val expand = delta > 0
            // 跳帧或触点突变时限制一次发送量，不把多余步数积压到下一帧。
            repeat(minOf(count, 3)) { send(if (expand) PadAction.ZOOM_IN else PadAction.ZOOM_OUT) }
            span = distance - delta % step
        }
        return true
    }

    /** 逐指判断方向，斜滑或只有部分手指移动时不执行窗口操作。 */
    private fun direction(dx: Float, dy: Float): PadAction? = when {
        abs(dx) >= slop * 4 && abs(dx) > abs(dy) * 1.5f -> PadAction.PREVIOUS
        abs(dy) < abs(dx) * 1.5f -> null
        dy <= -slop * 3 -> PadAction.DESKTOP
        dy >= slop * 4 -> PadAction.CLOSE
        else -> null
    }

    fun swipe(starts: List<DeckInput.Point>, ends: List<DeckInput.Point>) {
        val dx = ends[0].x - starts[0].x
        val action = direction(dx, ends[0].y - starts[0].y) ?: return
        for (i in 1..2) {
            val x = ends[i].x - starts[i].x
            if (direction(x, ends[i].y - starts[i].y) != action) return
            if (action == PadAction.PREVIOUS && x * dx <= 0) return
        }
        send(action)
    }
}
