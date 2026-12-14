package io.todu.sremote

import kotlin.math.hypot

/** 用触摸事件时间计算速度，避免主线程调度和屏幕刷新率影响手感。 */
internal class PointerAcceleration(private val density: Float) {
    var eventTime = 0L
    private var lastTime = 0L
    private var speed = 0f

    fun reset(time: Long) {
        lastTime = time
        speed = 0f
    }

    fun gain(dx: Float, dy: Float, time: Long = eventTime): Float {
        val elapsed = (time - lastTime).coerceAtLeast(4L)
        lastTime = time
        val sample = hypot(dx, dy) / (density * elapsed)
        // 慢移便于定位，快速滑动逐渐加速，停顿后不沿用之前的高速。
        speed = if (elapsed > 80) sample else speed + (sample - speed) * elapsed / (elapsed + 14f)
        val fraction = ((speed - .08f) / .85f).coerceIn(0f, 1f)
        return .75f + 1.75f * fraction
    }
}
