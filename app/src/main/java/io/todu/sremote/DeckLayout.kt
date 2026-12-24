package io.todu.sremote

import kotlin.math.roundToInt

internal enum class DeckAction {
    KEY,
    MODIFIER,
    FN,
    VOICE,
    MENU,
    PAD,
    GAP,
}

internal data class DeckKey(
    val label: String,
    val units: Float,
    val code: Int = 0,
    val action: DeckAction = DeckAction.KEY,
    val shifted: String? = null,
    val icon: String? = null,
    val letter: Boolean = false,
    val mouseButton: Boolean? = null,
)

internal object DeckLayout {
    val gap = DeckKey("", 0f, action = DeckAction.GAP)
    val pad = DeckKey("", 11.4f, action = DeckAction.PAD)
    private val left = DeckKey("鼠标左键", 1.8f, action = DeckAction.PAD, mouseButton = false)
    private val right = DeckKey("鼠标右键", 1.8f, action = DeckAction.PAD, mouseButton = true)

    private fun key(
        label: String,
        units: Float,
        code: Int,
        shifted: String? = null,
        icon: String? = null,
    ) = DeckKey(label, units, code, shifted = shifted, icon = icon)

    private fun mod(label: String, units: Float, code: Int) =
        DeckKey(label, units, code, DeckAction.MODIFIER)

    private fun letters(s: String) = s.map { DeckKey(it.toString(), 1.05f, it.code, letter = true) }

    // 每行字母或空格两侧的权重之和相等，换屏和调整间距时保持居中。
    private val lowerRows =
        listOf(
            listOf(key("Tab", 1.35f, 0x09), key("`", 1f, 0xC0, "~")) +
                letters("QWERTYUIOP") +
                listOf(
                    key("\\", 1f, 0xDC, "|"),
                    key("退格", 1.35f, 0x08, icon = "delete"),
                ),
            listOf(
                key("大写锁定", .9f, VK_CAPITAL, icon = "capslock"),
                key("[", .9f, 0xDB, "{"),
                key("]", .9f, 0xDD, "}"),
            ) +
                letters("ASDFGHJKL") +
                listOf(
                    key(";", 1f, 0xBA, ":"),
                    key("回车", 1.7f, 0x0D, icon = "cornerdownleft"),
                ),
            listOf(
                mod("Shift", 2f, 0xA0),
                DeckKey("语音输入", 1f, action = DeckAction.VOICE, icon = "deck_mic"),
                DeckKey("Fn", 1f, action = DeckAction.FN),
            ) +
                letters("ZXCVBNM") +
                listOf(
                    key(",", 1f, 0xBC, "<"),
                    key(".", 1f, 0xBE, ">"),
                    key("'", 1f, 0xDE, "\""),
                    key("/", 1f, 0xBF, "?"),
                ),
            listOf(
                mod("Ctrl", 1.25f, 0xA2),
                mod("Win", 1.25f, 0x5B),
                mod("Alt", 1.25f, 0xA4),
                DeckKey("会话菜单", 1.25f, action = DeckAction.MENU, icon = "deck_menu"),
                key("Space", 5.35f, 0x20),
                key("左", 1.25f, 0x25, icon = "arrowleft"),
                key("上", 1.25f, 0x26, icon = "arrowup"),
                key("下", 1.25f, 0x28, icon = "arrowdown"),
                key("右", 1.25f, 0x27, icon = "arrowright"),
            ),
            listOf(left, pad, right),
        )
    private val functionRow =
        listOf(key("Esc", 1.25f, 0x1B)) +
            Keyboard.function.map { key(it.label, 13.75f / 12, it.vk, it.shift) }
    private val numberRow =
        listOf(key("Esc", 1.25f, 0x1B)) +
            Keyboard.numbers.map { key(it.label, 13.75f / 12, it.vk, it.shift) }

    fun topRow(fn: Boolean) = if (fn) numberRow else functionRow

    fun rows(fn: Boolean) = listOf(topRow(fn)) + lowerRows

    data class Cell(
        val key: DeckKey,
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
    ) {
        val bottom get() = top + height

        fun contains(x: Float, y: Float) =
            x >= left && x < left + width && y >= top && y < top + height
    }

    /** 测量和命中测试共享坐标，尺寸或键层变化才重新排布。 */
    class Geometry(private val gapPx: Int, private val maxKeyHeightPx: Int) {
        private var rows: List<List<DeckKey>>? = null
        private var width = 0
        private var height = 0
        private var cached = emptyList<Cell>()

        fun layout(keys: List<List<DeckKey>>, w: Int, h: Int): List<Cell> {
            if (rows !== keys || width != w || height != h) {
                cached = cells(keys, w, h, gapPx, maxKeyHeightPx)
                rows = keys
                width = w
                height = h
            }
            return cached
        }

        fun hit(keys: List<List<DeckKey>>, w: Int, h: Int, x: Float, y: Float): DeckKey? {
            if (x < 0f || y < 0f || x >= w || y >= h) return null
            return layout(keys, w, h).firstOrNull { it.contains(x, y) }?.key ?: gap
        }
    }

    fun cells(
        rows: List<List<DeckKey>>,
        w: Int,
        h: Int,
        prefGap: Int,
        maxKeyHeightPx: Int,
    ): List<Cell> {
        if (w <= 0 || h <= 0 || rows.isEmpty()) return emptyList()
        val gap = prefGap.coerceIn(0, minOf(w / 32, h / 12))
        val contentHeight = h - gap * rows.lastIndex
        val keyHeight = minOf(contentHeight / rows.size, maxKeyHeightPx.coerceAtLeast(1))
        // 两个键层共用相同的顶行高度。空间紧张时优先保留可点击面积。
        val topHeight = minOf(keyHeight, (maxKeyHeightPx * .8f).roundToInt().coerceAtLeast(1))
        val savedHeight = keyHeight - topHeight
        val padHeight = contentHeight - keyHeight * rows.lastIndex + savedHeight
        return rows.flatMapIndexed { row, keys ->
            var units = 0f
            // 逐行按权重分配宽度，避免末键承担整行的宽度差。
            val pitch = (w + gap) / keys.sumOf { it.units.toDouble() }.toFloat()
            val y = if (row == 0) 0 else (keyHeight + gap) * row - savedHeight
            val height = when (row) {
                0 -> topHeight
                rows.lastIndex -> padHeight
                else -> keyHeight
            }
            // 大写锁定与方括号等宽，余下的像素分给键间隙，保持 A 键的位置。
            val prefixEnd = if (keys.first().code == VK_CAPITAL) (3 * keys.first().units * pitch).roundToInt() else 0
            keys.mapIndexed { ix, key ->
                val l = (units * pitch).roundToInt()
                units += key.units
                val r = if (ix == keys.lastIndex) w else (units * pitch).roundToInt() - gap
                if (prefixEnd > 0 && ix < 3) {
                    val step = prefixEnd / 3
                    val left = ix * step + minOf(ix, prefixEnd % 3)
                    Cell(key, left, y, (step - gap).coerceAtLeast(0), height)
                } else if (keys.first().code == 0xA0 && ix > 0 && !key.letter) {
                    // 取整余量分配给键距，保证语音、Fn 和右侧标点像素等宽。
                    Cell(key, l, y, (pitch.roundToInt() - gap).coerceAtLeast(0), height)
                } else Cell(key, l, y, (r - l).coerceAtLeast(0), height)
            }
        }
    }
}
