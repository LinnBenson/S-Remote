package io.todu.sremote

import java.io.DataOutputStream
import kotlinx.coroutines.channels.Channel

/** 只有队尾尚未开始写出的纯移动可以替换。其他包都是顺序边界。 */
internal class VncWrites {
    private class Packet(var write: DataOutputStream.() -> Unit)

    private val queue = Channel<Packet>(512)
    private var tailMove: Packet? = null

    @Synchronized
    fun offer(move: Boolean, write: DataOutputStream.() -> Unit): Boolean {
        val tail = tailMove
        if (move && tail != null) {
            tail.write = write
            return true
        }
        val packet = Packet(write)
        tailMove = if (move) packet else null
        if (queue.trySend(packet).isSuccess) return true
        tailMove = null
        return false
    }

    suspend fun drain(output: DataOutputStream) {
        for (packet in queue) {
            // 网络写入可能阻塞，取出后立即释放锁，避免阻塞输入线程。
            val write = synchronized(this) {
                if (tailMove === packet) tailMove = null
                packet.write
            }
            write(output)
            output.flush()
        }
    }

    @Synchronized
    fun cancel() {
        tailMove = null
        queue.cancel()
    }
}
