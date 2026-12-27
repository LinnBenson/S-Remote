package io.todu.sremote

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import com.freerdp.freerdpcore.services.LibFreeRDP

/** 只在远端实际播放时申请焦点，静音的桌面不长期压低其他应用的音量。 */
internal class RemoteAudio(context: Context, private val main: Handler) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private var active = true
    private var denied = false
    private var request: AudioFocusRequest? = null
    private val idleTimeout = 1800L
    private val idle = object : Runnable {
        override fun run() {
            if (!active) return
            val elapsed = LibFreeRDP.playbackIdle(idleTimeout)
            if (elapsed >= idleTimeout) abandon()
            else main.postDelayed(this, maxOf(500L, idleTimeout - elapsed))
        }
    }

    init {
        // 原生通知来自音频写线程，所有焦点变更和会话退出均在主线程排序。
        LibFreeRDP.watchPlayback { main.post { playing() } }
    }

    private fun playing() {
        if (!active) return
        main.removeCallbacks(idle)
        main.postDelayed(idle, idleTimeout)
        if (request != null) return
        lateinit var next: AudioFocusRequest
        next = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setOnAudioFocusChangeListener({ change ->
                if (request === next) {
                    if (change == AudioManager.AUDIOFOCUS_LOSS) {
                        abandon()
                    }
                    LibFreeRDP.mutePlayback(change < 0)
                }
            }, main)
            .build()
        val granted = manager.requestAudioFocus(next) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        denied = !granted
        if (granted) request = next
        LibFreeRDP.mutePlayback(!granted)
    }

    /** 后台首次出声时系统可能拒绝焦点，回到前台后仅为仍在播放的会话重试。 */
    fun foreground() {
        if (active && denied && LibFreeRDP.playbackIdle(idleTimeout) < idleTimeout) playing()
    }

    private fun abandon() {
        val old = request ?: return
        request = null
        manager.abandonAudioFocusRequest(old)
    }

    fun close() {
        active = false
        main.removeCallbacks(idle)
        LibFreeRDP.mutePlayback(true)
        LibFreeRDP.watchPlayback(null)
        abandon()
    }
}
