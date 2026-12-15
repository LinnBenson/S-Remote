package io.todu.sremote

import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class ClipboardMode(val native: String) {
    OFF("off"),
    BOTH("all"),
    TO_REMOTE("remote"),
    FROM_REMOTE("local"),
}

enum class AudioMode(val native: String) {
    OFF("none"),
    DEVICE("redirect"),
    REMOTE("server"),
}

enum class Encoder {
    AUTO,
    AVC420,
    COMPATIBILITY,
}

enum class FrameRefresh(val intervalMs: Long, val label: String) {
    REALTIME(0, "实时"),
    TENTH_SECOND(100, "每 0.1 秒"),
    QUARTER_SECOND(250, "每 0.25 秒"),
    HALF_SECOND(500, "每 0.5 秒"),
    ONE_SECOND(1000, "每 1 秒"),
    TWO_SECONDS(2000, "每 2 秒"),
}

enum class Network(val native: String) {
    AUTO("auto"),
    LOW("broadband-low"),
    LAN("lan"),
}

data class ResolutionRatio(val width: Int, val height: Int) {
    init {
        require(width > 0 && height > 0)
    }

    fun heightAt(newWidth: Int): Int =
        if (newWidth <= 0) 0
        else
            ((newWidth.toLong() * height + width / 2) / width)
                .coerceIn(1L, Int.MAX_VALUE.toLong())
                .toInt()
}

internal val resolutionPresets = listOf(1280 to 720, 1920 to 1080)

/** 关闭独立配置时仍保留上次填写的内屏尺寸。 */
data class InnerResolution(
    val enabled: Boolean = false,
    val width: Int? = null,
    val height: Int? = null,
    val custom: Boolean = false,
    val ratio: ResolutionRatio? = null,
)

data class Computer(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val host: String = "",
    val port: Int = 3389,
    val username: String = "",
    val width: Int? = null,
    val height: Int? = null,
    val colorDepth: Int? = null,
    val encoder: Encoder = Encoder.AUTO,
    val clipboard: ClipboardMode = ClipboardMode.OFF,
    val audio: AudioMode = AudioMode.OFF,
    val mic: Boolean = false,
    val network: Network = Network.AUTO,
    val bitmapCache: Boolean = true,
    val effects: Boolean = false,
    val initialZoom: Float = 1f,
    val zoomByLayout: Map<KeyboardViewport, Float> = emptyMap(),
    val symbol: ComputerSymbol = ComputerSymbol.DESKTOP,
    val tint: ComputerTint = ComputerTint.BLUE,
    val mouseLayouts: Set<KeyboardViewport> = emptySet(),
    val keyboardModes: Map<KeyboardViewport, KeyboardMode> = emptyMap(),
    val keyboardHeights: Map<KeyboardViewport, Float> = emptyMap(),
    val keyboardFraction: Float? = null,
    val customResolution: Boolean = false,
    val ratioLock: ResolutionRatio? = null,
    val frameRefresh: FrameRefresh = FrameRefresh.REALTIME,
    val keyboardFn: Boolean = false,
    val adaptiveFill: AdaptiveFill = AdaptiveFill.OFF,
    val innerResolution: InnerResolution = InnerResolution(),
) {
    internal fun usesInner(layout: KeyboardViewport) = innerResolution.enabled &&
        (layout == KeyboardViewport.LARGE_PORTRAIT || layout == KeyboardViewport.LARGE_LANDSCAPE)

    internal fun forScreen(inner: Boolean): Computer {
        val size = innerResolution
        return if (inner && size.enabled) copy(
            width = size.width, height = size.height, customResolution = size.custom, ratioLock = size.ratio,
        ) else this
    }

    internal fun withInnerSize(size: Computer) = copy(
        innerResolution = InnerResolution(true, size.width, size.height, size.customResolution, size.ratioLock)
    )

    internal fun updateScreen(inner: Boolean, choice: LiveResolution): Computer =
        if (inner && innerResolution.enabled) withInnerSize(choice.update(forScreen(true)))
        else choice.update(this)

    internal fun liveSize(): LiveResolution =
        if (width != null && height != null) LiveResolution.Manual(width, height, ratioLock)
        else LiveResolution.Automatic

    fun error(): String? {
        if (name.isBlank()) return "请输入电脑名称"
        if (
            host.trim().isEmpty() ||
                host.trim().any { !it.isLetterOrDigit() && it !in ".-_:%[]" } ||
                host.count { it == '[' } > 1 ||
                host.count { it == ']' } > 1 ||
                (host.contains('[') || host.contains(']')) &&
                    !(host.startsWith('[') && host.endsWith(']'))
        )
            return "请输入主机名或 IP 地址，不要附带端口或路径"
        if (port !in 1..65535) return "端口须在 1–65535 之间"
        sizeError(width, height)?.let { return it }
        if (innerResolution.enabled) {
            sizeError(innerResolution.width, innerResolution.height)?.let { return "内屏分辨率：$it" }
        }
        if (colorDepth != null && colorDepth !in setOf(16, 24, 32)) return "色深无效"
        return null
    }

    private fun sizeError(width: Int?, height: Int?): String? {
        // 独立配置需要在会话中动态切换，两块屏都要符合显示控制通道的尺寸限制。
        if (width != null && height != null) {
            if (innerResolution.enabled) return manualSizeError(width, height, adaptiveFill)
            // 普通配置沿用原有尺寸范围，固定轴由 fit 在发起请求前规范化。
            if (adaptiveFill != AdaptiveFill.OFF) {
                val axis = if (adaptiveFill == AdaptiveFill.WIDTH) width else height
                return if (axis in 1..16384) null else "请输入有效的固定尺寸"
            }
        }
        if (
            (width == null) != (height == null) ||
                width != null && (width !in 1..16384 || height!! !in 1..16384)
        )
            return "请输入有效的自定义宽高"
        if (width != null && width.toLong() * height!! > 32_000_000L) return "该桌面尺寸超出安卓端可处理的范围"
        return null
    }

    fun resolutionIsCustom(): Boolean =
        width != null && (customResolution || (width to height) !in resolutionPresets)

    fun resolutionPreset(value: Pair<Int, Int>?): Computer =
        copy(
            width = value?.first,
            height = value?.second,
            customResolution = false,
            ratioLock = null,
        )

    fun editCustomResolution(): Computer =
        copy(width = width ?: 1600, height = height ?: 900, customResolution = true)

    fun toggleRatio(): Computer {
        if (ratioLock != null) return copy(ratioLock = null)
        val w = width ?: return this
        val h = height ?: return this
        return if (w > 0 && h > 0) copy(ratioLock = ResolutionRatio(w, h), customResolution = true)
        else this
    }

    fun editResolutionWidth(value: Int): Computer =
        copy(
            width = value,
            height = if (adaptiveFill == AdaptiveFill.OFF) ratioLock?.heightAt(value) ?: height else height,
            customResolution = true,
        )

    fun editResolutionHeight(value: Int): Computer =
        if (ratioLock != null && adaptiveFill == AdaptiveFill.OFF) this else copy(height = value, customResolution = true)

    fun resolution() = when {
        width == null -> "自动"
        adaptiveFill == AdaptiveFill.WIDTH -> "宽 $width"
        adaptiveFill == AdaptiveFill.HEIGHT -> "高 $height"
        else -> "$width × $height"
    }

    fun arguments(viewWidth: Int, viewHeight: Int, micAllowed: Boolean) =
        buildList {
                require(error() == null)
                val h = host.trim().removePrefix("[").removeSuffix("]")
                val endpoint = if (h.contains(':')) "[$h]:$port" else "$h:$port"
                add("sremote")
                add("/v:$endpoint")
                // 凭据仅通过认证回调传递，不能写入启动参数。
                val size = desktopSize(viewWidth, viewHeight)
                add("/size:${size.first}x${size.second}")
                // 手动分辨率也要协商显示控制通道，以便在会话中切换分辨率。
                add("+dynamic-resolution")
                add("/network:${network.native}")
                add("/audio-mode:${audio.native}")
                if (audio == AudioMode.DEVICE) add("/sound:sys:opensles")
                if (mic && micAllowed) add("/microphone:sys:opensles")
                if (colorDepth != null) add("/bpp:$colorDepth")
                if (encoder == Encoder.AVC420) add("/gfx:AVC420")
                if (encoder == Encoder.COMPATIBILITY) add("-gfx")
                add("/cache:bitmap:${if (bitmapCache) "on" else "off"},glyph:off")
                add(
                    if (clipboard == ClipboardMode.OFF) "-clipboard"
                    else "/clipboard:direction-to:${clipboard.native},files-to:off"
                )
                if (!effects) {
                    add("-wallpaper")
                    add("-menu-anims")
                    add("-themes")
                }
                add("+auto-reconnect")
                add("/auto-reconnect-max-retries:3")
            }
            .toTypedArray()
}

internal val zoomLevels = listOf(1f, 1.25f, 1.5f, 1.75f, 2f)

internal fun zoomLevelLabel(value: Float): String =
    if (value == 1f) "铺满" else "${value.toString().removeSuffix(".0")}×"

internal fun autoDesktopSize(w: Int, h: Int): Pair<Int, Int> {
    val sourceW = w.coerceAtLeast(1).toDouble()
    val sourceH = h.coerceAtLeast(1).toDouble()
    // 限制像素总量时等比缩放，避免单独限制高度后改变画面比例。
    // 展开屏幕时，比例失配会导致画面两侧被裁切。
    val limit = minOf(4096.0 / sourceW, 4096.0 / sourceH, sqrt(8_000_000.0 / (sourceW * sourceH)))
    val floor = maxOf(320.0 / sourceW, 200.0 / sourceH).coerceAtMost(limit)
    val factor = 1.0.coerceIn(floor, limit)
    val outW = ((sourceW * factor).roundToInt().coerceIn(320, 4096) and -2)
    val outH = (sourceH * factor).roundToInt().coerceIn(200, minOf(4096, 8_000_000 / outW))
    return outW to outH
}

/** 画面刷新和触摸共用变换结果，只有尺寸、缩放或平移变化时重新计算。 */
internal class DesktopTransformCache {
    private var last: DesktopTransform? = null
    private var width = 0
    private var height = 0
    private var zoom = 0f
    private var x = 0f
    private var y = 0f
    private var fit = false

    fun get(w: Int, h: Int, srcW: Int, srcH: Int, level: Float, dx: Float, dy: Float, contain: Boolean): DesktopTransform {
        val cached = last
        if (cached != null && cached.srcW == srcW && cached.srcH == srcH &&
            w == width && h == height && zoom == level && dx == x && dy == y && fit == contain
        ) return cached
        width = w
        height = h
        zoom = level
        x = dx
        y = dy
        fit = contain
        return remoteViewTransform(w, h, srcW, srcH, level, dx, dy, contain).also { last = it }
    }
}

internal fun remoteViewTransform(
    w: Int,
    h: Int,
    remoteW: Int,
    remoteH: Int,
    zoom: Float,
    panX: Float,
    panY: Float,
    showEntireAtBase: Boolean,
): DesktopTransform =
    if (showEntireAtBase && zoom <= 1.001f) DesktopTransform.contain(w, h, remoteW, remoteH)
    else DesktopTransform.cover(w, h, remoteW, remoteH, zoom, panX, panY)

data class DesktopTransform(
    val scale: Float,
    val left: Float,
    val top: Float,
    val srcW: Int,
    val srcH: Int,
) {
    fun x(view: Float) = ((view - left) / scale).roundToInt().coerceIn(0, srcW - 1)

    fun y(view: Float) = ((view - top) / scale).roundToInt().coerceIn(0, srcH - 1)

    fun contains(x: Float, y: Float): Boolean =
        x >= left && x < left + srcW * scale && y >= top && y < top + srcH * scale

    // 计算让指针保持可见的平移量，不改变缩放比例。
    fun panToReveal(x: Float, y: Float, w: Int, h: Int, margin: Float): Pair<Float, Float> {
        fun offset(target: Float, start: Float, view: Int, source: Int): Float {
            val overflow = (source * scale - view).coerceAtLeast(0f)
            val m = margin.coerceIn(0f, view / 4f)
            val at = target * scale + start
            return (start + (at.coerceIn(m, view - m) - at)).coerceIn(-overflow, 0f) + overflow / 2f
        }
        return offset(x, left, w, srcW) to offset(y, top, h, srcH)
    }

    companion object {
        fun contain(w: Int, h: Int, sourceW: Int, sourceH: Int): DesktopTransform {
            require(w > 0 && h > 0 && sourceW > 0 && sourceH > 0)
            val scale = minOf(w.toFloat() / sourceW, h.toFloat() / sourceH)
            return DesktopTransform(
                scale,
                (w - sourceW * scale) / 2f,
                (h - sourceH * scale) / 2f,
                sourceW,
                sourceH,
            )
        }

        fun cover(
            w: Int,
            h: Int,
            sourceW: Int,
            sourceH: Int,
            zoom: Float = 1f,
            panX: Float = 0f,
            panY: Float = 0f,
        ): DesktopTransform {
            require(w > 0 && h > 0 && sourceW > 0 && sourceH > 0)
            val scale = max(w.toFloat() / sourceW, h.toFloat() / sourceH) * zoom.coerceIn(1f, 4f)
            val dx = (sourceW * scale - w).coerceAtLeast(0f)
            val dy = (sourceH * scale - h).coerceAtLeast(0f)
            return DesktopTransform(
                scale,
                (-dx / 2 + panX).coerceIn(-dx, 0f),
                (-dy / 2 + panY).coerceIn(-dy, 0f),
                sourceW,
                sourceH,
            )
        }
    }
}

object Keyboard {
    data class Key(val label: String, val vk: Int, val shift: String? = null)

    val letters =
        listOf("QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM").map { s ->
            s.map { Key(it.toString(), it.code) }
        }
    val sides =
        listOf(
            listOf(Key("`", 0xC0, "~")) to listOf(Key("\\", 0xDC, "|")),
            listOf(Key("-", 0xBD, "_"), Key("=", 0xBB, "+")) to
                listOf(Key("[", 0xDB, "{"), Key("]", 0xDD, "}")),
            listOf(Key(";", 0xBA, ":"), Key("'", 0xDE, "\"")) to
                listOf(Key(",", 0xBC, "<"), Key(".", 0xBE, ">"), Key("/", 0xBF, "?")),
        )
    val numbers =
        "1234567890".mapIndexed { i, c -> Key(c.toString(), c.code, "!@#\$%^&*()"[i].toString()) } +
            listOf(Key("-", 0xBD, "_"), Key("=", 0xBB, "+"))
    val function = (1..12).map { Key("F$it", 0x6F + it) }
}
