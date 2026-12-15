package io.todu.sremote

import java.io.DataInputStream
import java.io.DataOutputStream

enum class VncArea(val label: String) {
    FIRST("第一屏（自动）"), SECOND("第二屏"), ALL("整个桌面"),
    LEFT("左半屏"), RIGHT("右半屏"), TOP("上半屏"), BOTTOM("下半屏"), CUSTOM("自定义区域");

    val allowsResize get() = this == FIRST || this == ALL
}

data class VncRegion(val x: Int, val y: Int, val width: Int, val height: Int) {
    fun fits(w: Int, h: Int) = x >= 0 && y >= 0 && width in 1..w && height in 1..h &&
        x <= w - width && y <= h - height
}

internal data class VncMonitor(val id: Int, val region: VncRegion, val flags: Int)

/** 只有服务端知道各屏边界。没有布局信息时保留整屏，避免误裁超宽屏。 */
internal fun Computer.visibleRegion(w: Int, h: Int, monitors: List<VncMonitor>): VncRegion {
    val full = VncRegion(0, 0, w, h)
    return when (vncArea) {
        VncArea.FIRST -> monitors.firstOrNull()?.region ?: full
        VncArea.SECOND -> monitors.getOrNull(1)?.region ?: full
        VncArea.ALL -> full
        VncArea.LEFT -> full.copy(width = w / 2)
        VncArea.RIGHT -> full.copy(x = w / 2, width = w - w / 2)
        VncArea.TOP -> full.copy(height = h / 2)
        VncArea.BOTTOM -> full.copy(y = h / 2, height = h - h / 2)
        VncArea.CUSTOM -> vncRegion
    }.takeIf { it.fits(w, h) } ?: full
}

internal fun DataInputStream.readMonitors(): List<VncMonitor> {
    val count = readUnsignedByte()
    readUnsignedByte()
    readUnsignedShort()
    return List(count) {
        val id = readInt()
        val region = VncRegion(readUnsignedShort(), readUnsignedShort(), readUnsignedShort(), readUnsignedShort())
        VncMonitor(id, region, readInt())
    }
}

/** 保留服务器分配的显示器标识和标志，不通过删除副屏来改变桌面大小。 */
internal fun DataOutputStream.setDesktopSize(screen: VncMonitor, w: Int, h: Int) {
    writeByte(251)
    writeByte(0)
    writeShort(w)
    writeShort(h)
    writeByte(1)
    writeByte(0)
    writeInt(screen.id)
    writeInt(0)
    writeShort(w)
    writeShort(h)
    writeInt(screen.flags)
}
