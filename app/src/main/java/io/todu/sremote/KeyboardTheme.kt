package io.todu.sremote

import androidx.compose.ui.graphics.Color

/** 配色只作用于自绘键盘和触控板，按下与锁定状态共用强调色。 */
internal enum class KeyboardTheme(
    val title: String,
    val base: Color,
    val letter: Color,
    val symbol: Color,
    val function: Color,
    val modifier: Color,
    val pad: Color,
    val button: Color,
    val text: Color,
    val hint: Color,
    val accent: Color,
    val onAccent: Color,
) {
    CLOUD(
        "云雾蓝", paper, Color.White, Color(0xffedf2fa), Color(0xffd4e0ef),
        Color(0xffc3d3ea), Color(0xffe1e9f3), Color(0xffe9eef6), ink,
        Color(0xff435878), blue, Color.White,
    ),
    SAND(
        "燕麦拿铁", Color(0xffebe3d6), Color(0xfffffbf3), Color(0xfff6efdf), Color(0xffdfcdb6),
        Color(0xffd1b697), Color(0xffe2d5c4), Color(0xfff5ebdb), Color(0xff38271e),
        Color(0xff694c37), Color(0xff974b24), Color.White,
    ),
    MINT(
        "薄荷绿", Color(0xffdfefea), Color(0xfff8fffc), Color(0xffedf9f3), Color(0xffc0e3d9),
        Color(0xff9ed3c4), Color(0xffcce5dc), Color(0xffe9f6f1), Color(0xff113a35),
        Color(0xff315e54), Color(0xff007463), Color.White,
    ),
    MIDNIGHT(
        "深海蓝", Color(0xff10192b), Color(0xff2c405e), Color(0xff263751), Color(0xff1d2c45),
        Color(0xff374e74), Color(0xff19263d), Color(0xff263b58), Color(0xfff0f6ff),
        Color(0xffb8cfeb), Color(0xff72c8ff), Color(0xff082746),
    ),
    IRIS(
        "暮光紫", Color(0xff211c30), Color(0xff443958), Color(0xff392f4c), Color(0xff30263f),
        Color(0xff57436f), Color(0xff2e253e), Color(0xff413452), Color(0xfffcf4ff),
        Color(0xffdec8ef), Color(0xffdbafff), Color(0xff37174c),
    ),
    OLED(
        "纯黑", Color.Black, Color(0xff252525), Color(0xff1d1d1d), Color(0xff141414),
        Color(0xff383838), Color.Black, Color(0xff1c1c1c), Color.White,
        Color(0xffcecece), Color.White, Color.Black,
    );

    val edge get() = if (this == CLOUD) Color(0x16173560) else text.copy(alpha = .11f)
    val padEdge get() = if (this == CLOUD) Color(0xffc6d4e4) else text.copy(alpha = .22f)

    fun face(key: DeckKey, selected: Boolean): Color =
        when {
            selected -> accent
            key.letter || key.label == "Space" -> letter
            key.shifted != null -> symbol
            // 退格、Tab、回车和方向键与修饰键共用底色。
            key.code == 0x08 || key.code == 0x09 || key.code == 0x0D ||
                key.code == VK_CAPITAL || key.code in 0x25..0x28 ||
                key.action == DeckAction.MODIFIER ||
                key.action == DeckAction.FN || key.action == DeckAction.VOICE ||
                key.action == DeckAction.MENU -> modifier
            else -> function
        }
}
