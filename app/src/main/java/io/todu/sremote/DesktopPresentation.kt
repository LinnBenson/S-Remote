package io.todu.sremote

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/** 限帧时保留上次显示的像素，避免光标刷新绕过帧率限制。 */
internal class DesktopPresentation(val refresh: FrameRefresh) {
    val interaction = InteractionRefresh()

    var shown: Bitmap? = null
        private set
    // 少量相距较远的更新分别复制。区域过多时合并，限制每帧的绘制次数。
    private val dirty = Array(4) { Rect() }
    private var count = 0
    private val bounds = RectF()
    private val canvas = Canvas()
    private var lastPresented: Long? = null
    private val copyPaint =
        Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }

    fun reset() {
        interaction.reset()
        canvas.setBitmap(null)
        shown = null
        count = 0
        lastPresented = null
    }

    fun changed(left: Int, top: Int, right: Int, bottom: Int) {
        if (left >= right || top >= bottom) return
        // 新快照首次呈现需要复制整帧，只保留一个待刷新标记。
        if (shown == null) {
            count = 1
            return
        }
        for (i in 0 until count) {
            val region = dirty[i]
            if (region.intersects(left - 1, top - 1, right + 1, bottom + 1)) {
                region.union(left, top, right, bottom)
                return
            }
        }
        if (count < dirty.size) {
            dirty[count++].set(left, top, right, bottom)
            return
        }
        // 区域满时只扩展额外复制像素最少的一块，避免光标和角落更新跨越整屏。
        var best = dirty[0]
        var minimum = Int.MAX_VALUE
        for (region in dirty) {
            val width = maxOf(region.right, right) - minOf(region.left, left)
            val height = maxOf(region.bottom, bottom) - minOf(region.top, top)
            val extra = width * height - region.width() * region.height()
            if (extra < minimum) {
                minimum = extra
                best = region
            }
        }
        best.union(left, top, right, bottom)
    }

    fun due(now: Long): Long? =
        if (count == 0) null else maxOf(now, lastPresented?.plus(interaction.interval(now, refresh.intervalMs)) ?: now)

    fun present(source: Bitmap, now: Long): Boolean {
        if (due(now) != now) return false
        val existing = shown
        val target =
            if (existing == null) {
                val scale =
                    minOf(1.0, sqrt(8_000_000.0 / (source.width.toDouble() * source.height)))
                Bitmap.createBitmap(
                    (source.width * scale).toInt().coerceAtLeast(1),
                    (source.height * scale).toInt().coerceAtLeast(1),
                    Bitmap.Config.ARGB_8888,
                )
            } else existing
        val sx = target.width.toFloat() / source.width
        val sy = target.height.toFloat() / source.height
        if (existing == null) {
            canvas.setBitmap(target)
            bounds.set(0f, 0f, target.width.toFloat(), target.height.toFloat())
            canvas.drawBitmap(source, null, bounds, copyPaint)
        } else if (target.width == source.width && target.height == source.height) {
            // 原尺寸快照直接拷贝变化区域，无需反复保存画布和裁剪整张位图。
            for (i in 0 until count) {
                val region = dirty[i]
                canvas.drawBitmap(source, region, region, copyPaint)
            }
        } else {
            // 缩小画面时多复制一圈像素，覆盖滤波采样的边界。
            val expand = if (sx < 1f || sy < 1f) 1 else 0
            for (i in 0 until count) {
                val region = dirty[i]
                canvas.save()
                canvas.clipRect(
                    floor(region.left * sx).toInt() - expand,
                    floor(region.top * sy).toInt() - expand,
                    ceil(region.right * sx).toInt() + expand,
                    ceil(region.bottom * sy).toInt() + expand,
                )
                canvas.drawBitmap(source, null, bounds, copyPaint)
                canvas.restore()
            }
        }
        shown = target
        count = 0
        lastPresented = now
        return true
    }
}
