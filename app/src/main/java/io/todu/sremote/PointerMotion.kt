package io.todu.sremote

import android.view.Choreographer

/** 主线程立即发出首个坐标，同一显示帧后续的悬停移动只保留终点。 */
internal class PointerMotion(private val send: (Int, Int) -> Unit) : Choreographer.FrameCallback {
    private var scheduled = false
    private var pending = false
    private var x = 0
    private var y = 0

    fun move(px: Int, py: Int) {
        if (scheduled) {
            x = px
            y = py
            pending = true
            return
        }
        send(px, py)
        scheduled = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (pending) {
            flush()
            Choreographer.getInstance().postFrameCallback(this)
        } else scheduled = false
    }

    /** 按键、点击和滚轮必须在最后一次移动之后到达远端。 */
    fun flush() {
        if (!pending) return
        pending = false
        send(x, y)
    }

    fun reset() {
        if (scheduled) Choreographer.getInstance().removeFrameCallback(this)
        scheduled = false
        pending = false
    }
}
