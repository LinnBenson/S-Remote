package io.todu.sremote

internal const val VK_CAPITAL = 0x14

/** 独立功能键需要设置扩展位，才能映射到正确的扫描码。 */
internal fun rdpVirtualKey(vk: Int): Int =
    when (vk) {
        in 0x21..0x28,
        0x2D,
        0x2E,
        0x5B,
        0x5C,
        0xA3,
        0xA5 -> vk or 0x100
        else -> vk
    }

/** 任一键盘仍按住时保持远端按键按下，Fn 仅在本地切换。 */
internal class RemoteKeys(private val send: (Int, Boolean) -> Boolean) {
    private val deck = linkedSetOf<Int>()
    private val physical = linkedSetOf<Int>()
    private val pendingReleases = linkedSetOf<Int>()

    val idle get() = deck.isEmpty() && physical.isEmpty()

    fun isDeckDown(vk: Int) = vk in deck

    fun event(vk: Int, down: Boolean, fromDeck: Boolean): Boolean {
        if (!flushPendingReleases()) return false
        val mine = if (fromDeck) deck else physical
        val other = if (fromDeck) physical else deck
        if ((vk in mine) == down) return true
        if (down) {
            if (vk !in other && !send(rdpVirtualKey(vk), true)) return false
            mine.add(vk)
        } else {
            mine.remove(vk)
            if (vk !in other) {
                if (send(rdpVirtualKey(vk), false)) return true
                pendingReleases.add(vk)
                return false
            }
        }
        return true
    }

    /** 整组按键一次发送。中途失败也需按相反顺序释放已按下的键。 */
    fun chord(modifiers: List<Int>, code: Int): Boolean {
        if (!idle) return false
        val sequence = modifiers + code
        var pressed = 0
        for (key in sequence) {
            if (!event(key, true, true)) break
            pressed++
        }
        var ok = pressed == sequence.size
        for (index in pressed - 1 downTo 0) {
            if (!event(sequence[index], false, true)) ok = false
        }
        if (!ok) releaseAll(notifyRemote = true)
        return ok
    }

    fun flushPendingReleases(): Boolean {
        val it = pendingReleases.iterator()
        while (it.hasNext()) {
            if (!send(rdpVirtualKey(it.next()), false)) return false
            it.remove()
        }
        return true
    }

    fun retainReleasesForReconnect() {
        pendingReleases.addAll((deck + physical).reversed())
        deck.clear()
        physical.clear()
    }

    fun releaseAll(notifyRemote: Boolean) {
        retainReleasesForReconnect()
        if (notifyRemote) flushPendingReleases() else pendingReleases.clear()
    }
}
