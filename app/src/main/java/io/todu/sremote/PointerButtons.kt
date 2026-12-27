package io.todu.sremote

/** 主线程维护已成功按下的鼠标键，断网期间未发出的抬起在恢复后补发。 */
internal class PointerButtons(private val send: (Boolean, Boolean) -> Boolean) {
    private val pressed = mutableSetOf<Boolean>()
    private val web = mutableSetOf<Boolean>()
    private val pending = mutableSetOf<Boolean>()

    val held get() = pressed.isNotEmpty() || web.isNotEmpty()

    fun event(right: Boolean, down: Boolean, fromWeb: Boolean = false): Boolean {
        if (!flush() && down) return false
        val mine = if (fromWeb) web else pressed
        val other = if (fromWeb) pressed else web
        if (down == (right in mine)) return true
        val sent = right in other || send(right, down)
        if (down) {
            if (sent) mine.add(right)
        } else {
            mine.remove(right)
            if (!sent) pending.add(right)
        }
        return sent
    }

    fun release(sendNow: Boolean) {
        pending.addAll(pressed)
        pending.addAll(web)
        pressed.clear()
        web.clear()
        if (sendNow) flush()
    }

    fun flush(): Boolean {
        val iterator = pending.iterator()
        while (iterator.hasNext()) {
            if (!send(iterator.next(), false)) return false
            iterator.remove()
        }
        return true
    }

    fun clear() {
        pressed.clear()
        web.clear()
        pending.clear()
    }
}
