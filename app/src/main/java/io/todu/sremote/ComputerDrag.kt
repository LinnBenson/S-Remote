package io.todu.sremote

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toOffset
import kotlin.math.abs
import kotlinx.coroutines.flow.collectLatest

/** 拖动副本始终以按下位置为基准，不叠加网格重排和滚动产生的偏移。 */
internal class ComputerDrag(
    val device: Computer,
    val size: IntSize,
    private val grab: Offset,
    start: Offset,
    initial: List<Computer>,
    private val grid: LazyGridState,
) {
    var order by mutableStateOf(initial)
        private set
    var position by mutableStateOf(start)
    var released by mutableStateOf(false)
    private var index = initial.indexOf(device)
    private val origin = start

    fun move(point: Offset) {
        position = point - grab
        updateSlot()
    }

    private fun updateSlot() {
        val center = position + Offset(size.width / 2f, size.height / 2f)
        val info = grid.layoutInfo
        // 抓住卡片上沿向下拖时，卡片中心可能已移出视口，仍以最后可见的一排判断。
        val inset = minOf(size.height * .4f, info.viewportSize.height / 2f)
        val local = Offset(
            center.x,
            center.y.coerceIn(inset, info.viewportSize.height - inset) - info.beforeContentPadding,
        )
        // 目标槽位向内收窄，边界附近的小幅手抖不会来回换位。
        val target = info.visibleItemsInfo.firstOrNull { item ->
            item.index in order.indices && insideSlot(local - item.offset.toOffset(), item.size)
        }?.index ?: return
        if (target == index) return
        // 首个可见项换位时固定滚动锚点，避免网格跟着旧的首项跳动。
        val first = grid.firstVisibleItemIndex
        if (index <= first || target <= first) {
            grid.requestScrollToItem(first, grid.firstVisibleItemScrollOffset)
        }
        order = order.toMutableList().apply { add(target, removeAt(index)) }
        index = target
    }

    /** 边缘滚动按显示帧的实际间隔推进，手指离开边缘时停止。 */
    suspend fun scrollAtEdge(edge: Float, speed: Float) {
        val height = grid.layoutInfo.viewportSize.height.toFloat()
        val zone = minOf(edge, height / 3f)
        fun velocity() = edgeVelocity(position.y + grab.y, height, zone)
        // 不在边缘时挂起，避免手指静止时仍逐帧唤醒。
        snapshotFlow {
            abs(position.y - origin.y) > zone / 5 && velocity() != 0f
        }.collectLatest { nearEdge ->
            if (!nearEdge) return@collectLatest
            var previous = withFrameNanos { it }
            while (!released) {
                val now = withFrameNanos { it }
                val seconds = ((now - previous) / 1e9f).coerceAtMost(.032f)
                previous = now
                if (released || grid.scrollBy(velocity() * speed * seconds) == 0f) break
                updateSlot()
            }
        }
    }

    fun destination(): Offset? {
        val info = grid.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return null
        return item.offset.toOffset() + Offset(0f, info.beforeContentPadding.toFloat())
    }
}

internal fun insideSlot(local: Offset, size: IntSize): Boolean {
    val margin = minOf(size.height, size.width) * .08f
    return local.x in margin..(size.width - margin) && local.y in margin..(size.height - margin)
}

internal fun edgeVelocity(y: Float, height: Float, zone: Float): Float {
    if (zone <= 0f) return 0f
    return when {
        y < zone -> (y / zone - 1f).coerceAtLeast(-1f)
        y > height - zone -> ((y - height) / zone + 1f).coerceAtMost(1f)
        else -> 0f
    }
}

/** 到时振动一次。若主线程暂时繁忙，按事件时间判断，避免第一帧拖动被滚动手势抢走。 */
internal suspend fun AwaitPointerEventScope.trackLongPress(
    down: PointerInputChange,
    view: View,
    moving: ComputerDrag,
    start: () -> Unit,
): Boolean {
    val deadline = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
    var active = false
    val begin = Runnable {
        if (!active) {
            active = true
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            start()
        }
    }
    val handler = view.handler ?: return false
    handler.postAtTime(begin, deadline)
    try {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val finger = event.changes.singleOrNull() ?: return false
            if (finger.id != down.id || finger.isConsumed) return false
            if (!active && finger.uptimeMillis >= deadline) begin.run()
            if (!active) {
                if (!finger.pressed ||
                    (finger.position - down.position).getDistance() > viewConfiguration.touchSlop
                ) return false
                if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) return false
                continue
            }
            finger.consume()
            if (!finger.pressed) return true
            moving.move(finger.position)
        }
    } finally {
        handler.removeCallbacks(begin)
    }
}
