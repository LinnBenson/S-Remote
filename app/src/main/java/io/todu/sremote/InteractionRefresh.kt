package io.todu.sremote

/** 仅限帧模式使用。最后一次操作后保留短暂的响应窗口，覆盖远端回显。 */
internal class InteractionRefresh {
    @Volatile private var until = 0L

    /** 只有从空闲进入交互时需要提前唤醒已有任务。 */
    fun input(now: Long): Boolean {
        val wake = now >= until
        until = now + 350L
        return wake
    }

    fun interval(now: Long, configured: Long): Long =
        if (now < until) minOf(configured, 33L) else configured

    fun reset() {
        until = 0L
    }
}
