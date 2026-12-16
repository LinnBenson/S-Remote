package io.todu.sremote

internal enum class VirtualKey(val label: String, val code: Int, val modifier: Boolean = true) {
    CTRL("Ctrl", 0xA2), WIN("Win", 0x5B), ALT("Alt", 0xA4), SHIFT("Shift", 0xA0),
    TAB("Tab", 9, false), ESC("Esc", 27, false),
}

/** 修饰键仅在本地排队。Tab 和 Esc 单独使用时，短暂等待第二次输入以支持转义。 */
internal class VirtualKeys(
    private val mapping: Map<String, VirtualKey>,
    private val display: (String) -> Unit,
    private val literal: (String) -> Unit,
    private val send: (List<Int>, Int) -> Unit,
    private val schedule: (Runnable) -> Unit,
    private val cancel: (Runnable) -> Unit,
) {
    private val pending = mutableListOf<VirtualKey>()
    private val delayed = Runnable { flushAction() }

    private fun update() = display(pending.joinToString(" + ") { it.label })

    fun clear() {
        if (pending.isEmpty()) return
        if (!pending.last().modifier) cancel(delayed)
        pending.clear()
        update()
    }

    private fun flushAction() {
        val action = pending.lastOrNull() ?: return
        if (!action.modifier) sendSingle(action)
    }

    private fun sendSingle(key: VirtualKey) {
        clear()
        send(emptyList(), key.code)
    }

    /** 返回 false 时走原有文字输入路径，整段粘贴不解析为快捷键。 */
    fun text(value: String): Boolean {
        if (value.isEmpty()) return false
        // 有些输入法直接提交控制字符，回车也可能是两个字符。
        when (value) {
            "\r", "\n", "\r\n" -> return press(13)
            "\b" -> return press(8)
            "\u001b" -> return press(27)
        }
        val key = mapping[value]
        if (key != null && pending.lastOrNull() == key) {
            clear()
            literal(value)
            return true
        }
        flushAction()
        if (key != null) {
            if (!key.modifier && pending.isNotEmpty()) return press(key.code)
            if (key !in pending) {
                pending.add(key)
                update()
                if (!key.modifier) schedule(delayed)
            }
            return true
        }
        if (pending.isEmpty()) return false
        val c = value.singleOrNull()
        if (c == null || !canTypeAsKeys(value)) {
            clear()
            return false
        }
        if (needsSymbolShift(c) && VirtualKey.SHIFT !in pending) pending.add(VirtualKey.SHIFT)
        return press(asciiKey(c))
    }

    /** 退格优先撤销最后一个缓存键，其余按键结束本次组合。 */
    fun press(code: Int): Boolean {
        if (pending.isEmpty()) return false
        // 单键时回车仅作确认，先取消 Tab、Esc 的延迟任务，避免重复发送。
        if (code == 13 && pending.size == 1) {
            sendSingle(pending.first())
            return true
        }
        if (code == 8) {
            if (!pending.removeAt(pending.lastIndex).modifier) cancel(delayed)
            update()
            return true
        }
        flushAction()
        if (pending.isEmpty()) return false
        val modifiers = pending.map { it.code }
        clear()
        send(modifiers, code)
        return true
    }
}
