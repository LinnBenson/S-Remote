package io.todu.sremote

/** 使用窗口短边区分手机和展开的大屏，软键盘弹出不改变分组。 */
enum class KeyboardViewport {
    COMPACT_PORTRAIT, COMPACT_LANDSCAPE, LARGE_PORTRAIT, LARGE_LANDSCAPE;

    companion object {
        fun from(shortSideDp: Int, landscape: Boolean) = when {
            shortSideDp >= 600 -> if (landscape) LARGE_LANDSCAPE else LARGE_PORTRAIT
            landscape -> COMPACT_LANDSCAPE
            else -> COMPACT_PORTRAIT
        }
    }
}

/** 每个窗口布局只恢复一种键盘状态。 */
enum class KeyboardMode { DECK, SYSTEM, HIDDEN }
