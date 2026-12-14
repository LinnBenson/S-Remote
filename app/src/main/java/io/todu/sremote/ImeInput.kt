package io.todu.sremote

/** 按美式键位映射。整段先检查，避免混合文本发出前半段后又被重复粘贴。 */
private const val plain = "0123456789;=,-./`[\\]'"
private const val shifted = ")!@#$%^&*(:+<_>?~{|}\""
private val punctuation = intArrayOf(0xBA, 0xBB, 0xBC, 0xBD, 0xBE, 0xBF, 0xC0, 0xDB, 0xDC, 0xDD, 0xDE)

internal fun canTypeAsKeys(text: String) =
    text.all { it in ' '..'~' || it == '\t' || it == '\n' || it == '\r' }

/** 只在按键空闲时发送，避免释放用户按住的修饰键。 */
internal fun RemoteKeys.typeAscii(text: String): Boolean {
    if (!idle || !canTypeAsKeys(text)) return false
    for ((index, c) in text.withIndex()) {
        if (c == '\n' && index > 0 && text[index - 1] == '\r') continue
        val shift = c in 'A'..'Z' || c in shifted
        val code = when (c) {
            in 'a'..'z', in 'A'..'Z' -> c.uppercaseChar().code
            '\r', '\n' -> 0x0D
            '\t', ' ' -> c.code
            else -> {
                val position = (if (shift) shifted else plain).indexOf(c)
                if (position < 10) 0x30 + position else punctuation[position - 10]
            }
        }
        if (shift && !event(0x10, true, true)) return false
        val sent = event(code, true, true) && event(code, false, true)
        if (shift && !event(0x10, false, true)) return false
        if (!sent) return false
    }
    return true
}
