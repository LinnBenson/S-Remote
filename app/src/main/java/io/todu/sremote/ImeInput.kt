package io.todu.sremote

/** 按美式键位映射。整段先检查，避免混合文本发出前半段后又被重复粘贴。 */
// 与自绘键盘一致，明确发送左 Shift，避免通用 Shift 无法映射到扫描码。
private const val LEFT_SHIFT = 0xA0

private const val plain = "0123456789;=,-./`[\\]'"
private const val shifted = ")!@#$%^&*(:+<_>?~{|}\""
private val punctuation = intArrayOf(0xBA, 0xBB, 0xBC, 0xBD, 0xBE, 0xBF, 0xC0, 0xDB, 0xDC, 0xDD, 0xDE)

internal fun canTypeAsKeys(text: String) =
    text.all { it in ' '..'~' || it == '\t' || it == '\n' || it == '\r' }

/** 只在按键空闲时发送，避免释放用户按住的修饰键。 */
internal fun RemoteKeys.typeAscii(text: String, capsLocked: Boolean = false): Boolean {
    if (!idle || !canTypeAsKeys(text)) return false
    for ((index, c) in text.withIndex()) {
        if (c == '\n' && index > 0 && text[index - 1] == '\r') continue
        // 大写锁定只反转字母的 Shift 需求，不影响数字和符号。
        val shift = when (c) {
            in 'A'..'Z' -> !capsLocked
            in 'a'..'z' -> capsLocked
            else -> needsSymbolShift(c)
        }
        val code = asciiKey(c)
        if (shift && !event(LEFT_SHIFT, true, true)) return false
        val sent = event(code, true, true) && event(code, false, true)
        val released = !shift || event(LEFT_SHIFT, false, true)
        if (!sent || !released) {
            // 抬键失败时仍需清理 Shift，避免后续输入持续带着修饰键。
            releaseAll(notifyRemote = true)
            return false
        }
    }
    return true
}

internal fun needsSymbolShift(c: Char) = c in shifted

/** 调用方先用 canTypeAsKeys 校验。字母大小写不隐式改变快捷键。 */
internal fun asciiKey(c: Char): Int = when (c) {
    in 'a'..'z', in 'A'..'Z' -> c.uppercaseChar().code
    '\r', '\n' -> 0x0D
    '\t', ' ' -> c.code
    else -> {
        val position = (if (needsSymbolShift(c)) shifted else plain).indexOf(c)
        if (position < 10) 0x30 + position else punctuation[position - 10]
    }
}
