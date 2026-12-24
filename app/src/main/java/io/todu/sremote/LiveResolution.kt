package io.todu.sremote

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** 记录用户请求的分辨率，实际画面尺寸由服务端决定。 */
sealed interface LiveResolution {
    fun update(profile: Computer): Computer

    object Automatic : LiveResolution {
        override fun update(profile: Computer) = profile.resolutionPreset(null)
    }

    data class Manual(val width: Int, val height: Int, val ratio: ResolutionRatio? = null) :
        LiveResolution {
        override fun update(profile: Computer) =
            profile.copy(width = width, height = height, customResolution = true, ratioLock = ratio)
    }
}

internal fun manualSizeError(w: Int?, h: Int?, fill: AdaptiveFill = AdaptiveFill.OFF): String? =
    when {
        fill == AdaptiveFill.HEIGHT -> if (h in 200..8192) null else "高度须为 200–8192"
        fill == AdaptiveFill.WIDTH && w !in 200..8192 -> "宽度须为 200–8192"
        fill == AdaptiveFill.WIDTH -> if (w!! % 2 == 0) null else "会话中宽度须为偶数"
        w == null || h == null -> "请输入宽度和高度"
        w !in 200..8192 || h !in 200..8192 -> "会话中宽高须为 200–8192"
        w % 2 != 0 -> "会话中宽度须为偶数"
        w.toLong() * h > 32_000_000L -> "此尺寸超出本机画面处理上限"
        else -> null
    }

internal enum class LiveResizeResult {
    APPLIED,
    UNAVAILABLE,
    UNCONFIRMED,
    INVALID,
}

internal suspend fun applyMonitoredSize(
    size: Pair<Int, Int>,
    observed: StateFlow<Pair<Int, Int>?>,
    send: (Pair<Int, Int>) -> Boolean,
    timeoutMs: Long = 4000,
    previousRequest: Pair<Int, Int>? = null,
): LiveResizeResult {
    // 上一条不同尺寸的请求可能仍在传输中，即使画面暂时符合预期也要覆盖它。
    if (observed.value == size && (previousRequest == null || previousRequest == size))
        return LiveResizeResult.APPLIED
    if (!send(size)) return LiveResizeResult.UNAVAILABLE
    val actual = withTimeoutOrNull(timeoutMs) { observed.first { it == size } }
    return if (actual == size) LiveResizeResult.APPLIED else LiveResizeResult.UNCONFIRMED
}
