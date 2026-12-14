package io.todu.sremote

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration

/** 把鼠标模式下的桌面当成整块触控板，与自绘键盘共用点击、拖选和滚动判定。 */
internal class DesktopMouseGestures(
    slop: Float,
    wheelStep: Float,
    output: DeckInput.Output,
) {
    private val input = DeckInput(
        slop, wheelStep, ViewConfiguration.getDoubleTapTimeout().toLong(), output,
        holdMs = ViewConfiguration.getLongPressTimeout().toLong(),
    )
    private val points = ArrayList<DeckInput.Point>(2)
    private val handler = Handler(Looper.getMainLooper())
    private var scheduled: Long? = null
    private val timer = Runnable {
        scheduled = null
        input.expire(SystemClock.uptimeMillis())
        schedule()
    }

    private fun schedule() {
        val next = input.nextWake(SystemClock.uptimeMillis())
        if (scheduled == next) return
        if (scheduled != null) handler.removeCallbacks(timer)
        scheduled = next
        if (next != null) handler.postAtTime(timer, next)
    }

    private fun MotionEvent.point(index: Int) =
        DeckInput.Point(getPointerId(index).toLong(), getX(index), getY(index))

    fun handle(event: MotionEvent) {
        val action = event.actionMasked
        val index = event.actionIndex
        when (action) {
            MotionEvent.ACTION_CANCEL -> return cancel()
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (action == MotionEvent.ACTION_DOWN) input.finishGesture()
                input.down(event.point(index), DeckLayout.pad, event.eventTime)
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                // 抬起事件也可能带有最后一段位移，先处理位移再释放按钮。
                points.clear()
                for (i in 0 until event.pointerCount) points.add(event.point(i))
                input.motion(points)
                if (action != MotionEvent.ACTION_MOVE) {
                    input.up(event.getPointerId(index).toLong(), event.eventTime)
                    if (action == MotionEvent.ACTION_UP) input.finishGesture()
                }
            }
        }
        schedule()
    }

    fun cancel() {
        handler.removeCallbacks(timer)
        scheduled = null
        input.cancel()
    }
}
