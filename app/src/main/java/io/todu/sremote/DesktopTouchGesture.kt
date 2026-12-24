package io.todu.sremote

import kotlin.math.abs

/** 桌面触摸模式独立判定平移和滚动，缩放阈值与键盘触控板一致。 */
internal class DesktopTouchGesture(
    private val slop: Float,
    zoomContent: (PadAction) -> Unit,
    private val scroll: (DeckScroll) -> Unit,
    private val pan: (Float, Float) -> Unit,
) {
    private enum class Mode { WAIT, PINCH, PAN, HORIZONTAL, VERTICAL }

    private val pinch = PadGesture(slop, zoomContent)
    private var mode = Mode.WAIT
    private var fingers = 0
    private var localPan = false
    private var lastX = 0f
    private var lastY = 0f
    private var wheel = 0f

    fun begin(count: Int, x: Float, y: Float, span: Float, zoom: Float) {
        fingers = count
        mode = Mode.WAIT
        localPan = count == 3 || zoom > 1f
        lastX = x
        lastY = y
        wheel = 0f
        pinch.begin(span)
    }

    /** 以全部触点的中心计算位移。方向一旦确定，本次滑动不再切换成缩放。 */
    fun move(count: Int, x: Float, y: Float, span: Float, step: Float) {
        if (fingers != count || count !in 2..3) return
        val dx = x - lastX
        val dy = y - lastY
        val travel = maxOf(abs(dx), abs(dy))
        if (count == 2 && (mode == Mode.WAIT || mode == Mode.PINCH) &&
            pinch.pinch(span, travel, mode == Mode.PINCH)
        ) {
            mode = Mode.PINCH
            return
        }
        if (mode == Mode.WAIT) {
            if (travel < slop) return
            mode = when {
                localPan -> Mode.PAN
                abs(dx) > abs(dy) -> Mode.HORIZONTAL
                else -> Mode.VERTICAL
            }
        }
        lastX = x
        lastY = y
        if (mode == Mode.PAN) {
            pan(dx, dy)
        } else {
            val horizontal = mode == Mode.HORIZONTAL
            wheel = scrollByDistance(wheel + if (horizontal) dx else dy, step, horizontal, scroll)
        }
    }

    // 抬起任意一指后不降级为另一种手势，避免三指平移结束时误滚动。
    fun end() {
        fingers = 0
    }
}
