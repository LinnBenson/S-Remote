package io.todu.sremote

import kotlin.math.roundToInt

/** 固定轴取自电脑配置，不能用上一次协商结果反推，否则多次旋转后基准会漂移。 */
enum class AdaptiveFill(val label: String) {
    OFF("关闭"),
    WIDTH("固定宽度"),
    HEIGHT("固定高度");

    /** 服务端要求宽度为偶数。尺寸超限时优先保留固定轴，剩余空间由本地留边。 */
    fun fit(base: Pair<Int, Int>, viewWidth: Int, viewHeight: Int): Pair<Int, Int> {
        if (this == OFF || viewWidth <= 0 || viewHeight <= 0) return base
        val aspect = viewWidth.toDouble() / viewHeight
        return when (this) {
            WIDTH -> {
                val width = base.first.coerceIn(200, 8192) and -2
                val height = (width / aspect).roundToInt().coerceIn(200, minOf(8192, 32_000_000 / width))
                width to height
            }
            HEIGHT -> {
                val height = base.second.coerceIn(200, 8192)
                val width = (height * aspect / 2).roundToInt().coerceIn(100, minOf(4096, 16_000_000 / height)) * 2
                width to height
            }
            OFF -> base
        }
    }
}

/** 自动分辨率开启固定轴时，以连接时的视口为基准，后续只调整另一轴。 */
internal fun Computer.desktopSize(
    viewWidth: Int,
    viewHeight: Int,
    initialViewport: Pair<Int, Int>? = null,
): Pair<Int, Int> {
    val base = when {
        width != null && height != null -> width to height
        adaptiveFill != AdaptiveFill.OFF && initialViewport != null ->
            autoDesktopSize(initialViewport.first, initialViewport.second)
        else -> autoDesktopSize(viewWidth, viewHeight)
    }
    return adaptiveFill.fit(base, viewWidth, viewHeight)
}
