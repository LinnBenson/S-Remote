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
internal class DesktopPresentation {
    val interaction = InteractionRefresh()
    @Volatile var refresh = FrameRefresh.REALTIME
        private set

    private var shown: Bitmap? = null
    // 少量相距较远的更新分别复制。区域过多时合并，限制每帧的绘制次数。
    private val dirty = Array(4) { Rect() }
    private var count = 0
    private val bounds = RectF()
    private val canvas = Canvas()
    private var lastPresented: Long? = null
    private val copyPaint =
        Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }

    fun reset(mode: FrameRefresh = refresh) {
        interaction.reset()
        refresh = mode
        canvas.setBitmap(null)
        shown = null
        count = 0
        lastPresented = null
    }

    fun display(source: Bitmap): Bitmap? = if (refresh == FrameRefresh.REALTIME) source else shown

    fun changed(left: Int, top: Int, right: Int, bottom: Int) {
        if (refresh == FrameRefresh.REALTIME || left >= right || top >= bottom) return
        for (i in 0 until count) {
            val region = dirty[i]
            if (region.intersects(left - 1, top - 1, right + 1, bottom + 1)) {
                region.union(left, top, right, bottom)
                return
            }
        }
        if (count == dirty.size) {
            for (i in 1 until count) dirty[0].union(dirty[i])
            dirty[0].union(left, top, right, bottom)
            count = 1
        } else dirty[count++].set(left, top, right, bottom)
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
        }
        if (existing == null) {
            canvas.drawBitmap(source, null, bounds, copyPaint)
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
