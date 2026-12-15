package io.todu.sremote

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 新录音必须等前一次设备归还，避免快速重录时旧任务恢复共享。 */
internal class VoiceMicrophone(private val setDictating: (Boolean) -> Boolean) {
    private val lock = Mutex()

    suspend fun capture(pauseSharing: Boolean, record: suspend () -> Unit) = lock.withLock {
        if (!pauseSharing) return@withLock record()
        if (!setDictating(true)) throw VoiceProblem("无法暂停共享麦克风")
        try {
            record()
        } finally {
            // 部分设备释放 AudioRecord 后需要短暂等待，首次立即恢复，失败才重试。
            if (!setDictating(false)) withContext(NonCancellable) {
                delay(120)
                if (!setDictating(false)) throw VoiceProblem("共享麦克风恢复失败，请重新连接")
            }
        }
    }
}
