package io.todu.sremote

import android.graphics.Bitmap
import android.os.Handler
import android.os.SystemClock

/** 与桌面绘制共用一把锁，限帧时只保留一个待执行的刷新任务。 */
internal class FrameScheduler(
    private val main: Handler,
    private val frameLock: Any,
    private val currentFrame: () -> Bitmap?,
    private val repaint: () -> Unit,
) {
    /** 返回是否需要立即重绘。限帧时先合并变化区域，到期后再复制。 */
    fun changedLocked(left: Int, top: Int, right: Int, bottom: Int): Boolean {
        val snapshot = presentation ?: return true
        snapshot.changed(left, top, right, bottom)
        schedulePresentationLocked()
        return false
    }

    // 实时 RDP 与 VNC 直接绘制原始帧，无需创建快照画布。
    @Volatile private var presentation: DesktopPresentation? = null
    private var presentationPosted = false
    private val presentLatest = Runnable {
        val changed =
            synchronized(frameLock) {
                presentationPosted = false
                val source = currentFrame()
                val snapshot = presentation
                if (source == null || snapshot == null) false
                else {
                    val shown = snapshot.present(source, SystemClock.uptimeMillis())
                    schedulePresentationLocked()
                    shown
                }
            }
        if (changed) repaint()
    }

    /** 输入路径不等像素锁，只有已有延时任务时才需要重排。 */
    fun input() {
        val snapshot = presentation ?: return
        if (snapshot.interaction.input(SystemClock.uptimeMillis())) {
            main.post(reschedule)
        }
    }

    private val reschedule = Runnable {
        synchronized(frameLock) {
            if (presentationPosted) {
                main.removeCallbacks(presentLatest)
                presentationPosted = false
                schedulePresentationLocked()
            }
        }
    }

    // 调用方持有帧锁。光标单独刷新时仍使用上次显示的画面。
    internal fun displayedFrame(source: Bitmap): Bitmap? {
        val snapshot = presentation ?: return source
        return snapshot.shown
    }

    private var visible = true

    fun setVisibleLocked(value: Boolean) {
        visible = value
        if (value) schedulePresentationLocked()
        else {
            main.removeCallbacks(presentLatest)
            presentationPosted = false
            // 后台只保留原始桌面，恢复时从最新像素生成一次完整快照。
            val snapshot = presentation ?: return
            val source = currentFrame() ?: return
            snapshot.reset()
            snapshot.changed(0, 0, source.width, source.height)
        }
    }

    private fun schedulePresentationLocked() {
        if (!visible || presentationPosted) return
        val due = presentation?.due(SystemClock.uptimeMillis()) ?: return
        presentationPosted = main.postAtTime(presentLatest, due)
    }

    fun resetLocked(mode: FrameRefresh = presentation?.refresh ?: FrameRefresh.REALTIME) {
        main.removeCallbacks(reschedule)
        main.removeCallbacks(presentLatest)
        presentationPosted = false
        val snapshot = presentation
        when {
            mode == FrameRefresh.REALTIME -> presentation = null
            snapshot?.refresh == mode -> snapshot.reset()
            else -> presentation = DesktopPresentation(mode)
        }
    }
}
