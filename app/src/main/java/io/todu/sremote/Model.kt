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

internal val remoteScaleLevels = (100..300 step 5).toList()

// xrdp 等服务可从虚拟屏幕的毫米尺寸推算 DPI。以 96 DPI 为 100%，默认不覆盖。
internal fun remoteMillimeters(pixels: Int, scale: Int?): Int {
    if (scale == null) return 0
    val dpi = 96 * scale
    return ((pixels * 2540 + dpi / 2) / dpi).coerceIn(10, 10000)
}

data class Computer(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val host: String = "",
    val port: Int = 3389,
    val vnc: Boolean = false,
    val vncArea: VncArea = VncArea.FIRST,
    val vncRegion: VncRegion = VncRegion(0, 0, 1920, 1080),
    val vncWheel: Int = 3,
    val vncResize: Boolean = false,
    val vncLowColor: Boolean = false,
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
    val remoteScales: Map<KeyboardViewport, Int> = emptyMap(),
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
    val layoutResolutions: Map<KeyboardViewport, LiveResolution> = emptyMap(),
) {
    /** 副本保留默认配置，独立记录各屏幕的会话设置。 */
    internal fun duplicateProfile() = copy(
        id = UUID.randomUUID().toString(),
        name = "$name 副本",
        keyboardFraction = null,
        keyboardHeights = emptyMap(),
        mouseLayouts = emptySet(),
        keyboardModes = emptyMap(),
        zoomByLayout = emptyMap(),
        remoteScales = emptyMap(),
        layoutResolutions = emptyMap(),
    )

    internal fun resolutionFor(layout: KeyboardViewport) = layoutResolutions[layout] ?: liveSize()

    /** 会话设置优先，未设置时使用电脑的默认分辨率。 */
    internal fun forViewport(layout: KeyboardViewport): Computer =
        layoutResolutions[layout]?.update(this) ?: this

    internal fun rememberResolution(layout: KeyboardViewport, choice: LiveResolution) =
        copy(layoutResolutions = layoutResolutions + (layout to choice))

    /** 仅在保存电脑配置时比较，编辑后取消或改回原值不会清空记忆。 */
    internal fun resetResolutionsIfChanged(previous: Computer): Computer {
        val changed = liveSize() != previous.liveSize() || customResolution != previous.customResolution ||
            adaptiveFill != previous.adaptiveFill ||
            vncResize != previous.vncResize || vnc != previous.vnc
        return if (changed) copy(layoutResolutions = emptyMap()) else this
    }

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
        if (vnc && vncArea == VncArea.CUSTOM && !vncRegion.fits(65535, 65535))
            return "请检查显示区域的起点、宽度和高度"
        if (vnc && !vncResize) return null
        sizeError(width, height)?.let { return it }
        if (colorDepth != null && colorDepth !in setOf(16, 24, 32)) return "色深无效"
        return null
    }

    private fun sizeError(width: Int?, height: Int?): String? {
        if (width != null && height != null) {
            if (vnc) return manualSizeError(width, height, adaptiveFill)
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

    fun arguments(viewWidth: Int, viewHeight: Int, micAllowed: Boolean, remoteScale: Int? = null) =
        buildList {
                require(error() == null)
                val h = host.trim().removePrefix("[").removeSuffix("]")
                val endpoint = if (h.contains(':')) "[$h]:$port" else "$h:$port"
                add("sremote")
                add("/v:$endpoint")
                // 凭据仅通过认证回调传递，不能写入启动参数。
                val size = desktopSize(viewWidth, viewHeight)
                add("/size:${size.first}x${size.second}")
                if (!vnc && remoteScale != null && remoteScale in remoteScaleLevels) {
                    add("/scale-desktop:$remoteScale")
                    add("/scale-device:100")
                    add("/pwidth:${remoteMillimeters(size.first, remoteScale)}")
                    add("/pheight:${remoteMillimeters(size.second, remoteScale)}")
                }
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

internal val localZoomRange = .5f..4f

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
    DesktopTransform.scaled(w, h, remoteW, remoteH, zoom, panX, panY, showEntireAtBase)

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
        // 整个缩放区间沿用同一个基准，避免刚超过 1× 时画面突然跳到铺满。
        fun scaled(
            w: Int, h: Int, sourceW: Int, sourceH: Int,
            zoom: Float, panX: Float, panY: Float, showEntire: Boolean,
        ): DesktopTransform {
            require(w > 0 && h > 0 && sourceW > 0 && sourceH > 0)
            val sx = w.toFloat() / sourceW
            val sy = h.toFloat() / sourceH
            val base = if (showEntire) minOf(sx, sy) else max(sx, sy)
            val scale = base * zoom.coerceIn(localZoomRange)
            fun position(space: Float, pan: Float): Float =
                if (space >= 0f) space / 2 else (space / 2 + pan).coerceIn(space, 0f)
            return DesktopTransform(
                scale, position(w - sourceW * scale, panX), position(h - sourceH * scale, panY),
                sourceW, sourceH,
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
