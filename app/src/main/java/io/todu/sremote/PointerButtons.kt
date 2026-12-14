package io.todu.sremote

/** 主线程维护已成功按下的鼠标键，断网期间未发出的抬起在恢复后补发。 */
internal class PointerButtons(private val send: (Boolean, Boolean) -> Boolean) {
    private val pressed = mutableSetOf<Boolean>()
    private val pending = mutableSetOf<Boolean>()

    fun event(right: Boolean, down: Boolean): Boolean {
        if (!flush()) return false
        if (down == (right in pressed)) return true
        val sent = send(right, down)
        if (down) {
            if (sent) pressed.add(right)
        } else {
            pressed.remove(right)
            if (!sent) pending.add(right)
        }
        return sent
    }

    fun release(sendNow: Boolean) {
        pending.addAll(pressed)
        pressed.clear()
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
        pending.clear()
    }
}
