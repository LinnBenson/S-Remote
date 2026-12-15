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
        "杏桃白", Color(0xfff5f1ee), Color(0xfffffefd), Color(0xfffbeee7),
        Color(0xfff1dcd1), Color(0xffebc6b7), Color(0xffefe2da), Color(0xfffbf3ed),
        Color(0xff402c2a), Color(0xff745044), Color(0xffb53e27), Color.White,
    ),
    MINT(
        "雨后青", Color(0xffeff4f3), Color.White, Color(0xffe8f4f2),
        Color(0xffcde5e1), Color(0xffafd6d2), Color(0xffdcebe9), Color(0xffeaf3f1),
        Color(0xff183539), Color(0xff386161), Color(0xff006c67), Color.White,
    ),
    MIDNIGHT(
        "极夜蓝", Color(0xff101722), Color(0xff253348), Color(0xff202c3e),
        Color(0xff304461), Color(0xff3b5476), Color(0xff182333), Color(0xff23354d),
        Color(0xfff1f6ff), Color(0xffb9cfe8), Color(0xff65e5dc), Color(0xff09292d),
    ),
    IRIS(
        "星芋紫", Color(0xff191822), Color(0xff322f43), Color(0xff292739),
        Color(0xff403a56), Color(0xff534869), Color(0xff242132), Color(0xff373148),
        Color(0xfff9f5ff), Color(0xffd6cbe9), Color(0xffffb7cf), Color(0xff391b2d),
    ),
    OLED(
        "曜石黑", Color.Black, Color(0xff212225), Color(0xff191a1c),
        Color(0xff2c2e32), Color(0xff414348), Color.Black, Color(0xff17181a),
        Color(0xfffafafa), Color(0xffc8c9ce), Color(0xffffd071), Color(0xff281b04),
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
