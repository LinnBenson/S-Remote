package io.todu.sremote

import kotlinx.coroutines.delay

/** 当前 JNI 只返回提交结果，没有远端写入回执。给剪贴板通道留出处理时间，不重发快捷键。 */
internal suspend fun pasteVoice(
    text: String,
    keys: RemoteKeys,
    copy: (String) -> Boolean,
    stillCurrent: () -> Boolean,
    copied: () -> Unit,
): String? {
    if (!keys.idle) return "请先松开其他按键"
    if (!copy(text)) return "远程剪贴板不可用，请重新连接"
    copied()
    delay(220)
    if (!stillCurrent() || !keys.idle) return "输入状态已变化，已取消粘贴"
    return if (keys.chord(listOf(0xA2), 0x56)) null else "粘贴中断，请核对电脑上的文字"
}
