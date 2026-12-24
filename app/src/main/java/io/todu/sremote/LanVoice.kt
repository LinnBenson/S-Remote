package io.todu.sremote

/** 只传递按键动作，录音、识别、编辑与输入都由手机的语音面板负责。 */
internal class LanVoice(private val voice: VoiceInput, private val begin: () -> Unit) {
    private var recording = -1L
    private var ending = false
    var pressed = false
        private set

    private val ownsCapture get() = recording == voice.recordingId && voice.stage == VoiceStage.CAPTURE
    val panelOpen get() = voice.stage != VoiceStage.IDLE
    val state get() = when {
        voice.autoProcessing -> "processing"
        ownsCapture -> if (pressed) "recording" else "listening"
        panelOpen -> "panel"
        else -> "idle"
    }

    /** 长按时长由浏览器判断，避免网络延迟把轻点变成长按。 */
    fun handle(event: Int) {
        if (event == 0 || event == 6) {
            if (pressed || voice.autoProcessing) return
            // 快速连点时，第二次按下可能早于网页收到录音状态，以手机为准。
            ending = ownsCapture
            if (!ending) {
                // 已显示停止图标的按键不能在手机取消后重新开启录音。
                if (event == 6 || panelOpen) return
                begin()
                if (voice.stage != VoiceStage.CAPTURE) return
                recording = voice.recordingId
            }
            pressed = true
            return
        }
        if (!pressed) return
        if (event == 4 || event == 5) pressed = false
        if (!ownsCapture) return
        when (event) {
            1 -> voice.held = true
            2 -> voice.sliding = true
            3 -> voice.sliding = false
            4 -> when {
                voice.sliding -> voice.cancel()
                ending -> voice.finish(true)
                else -> Unit // 第一次轻点松手后继续录音。
            }
            5 -> voice.finish(true)
        }
    }

    fun cancelPress() {
        if (pressed && ownsCapture) voice.cancel()
        pressed = false
    }

    fun disconnect() {
        if (ownsCapture) voice.cancel()
        pressed = false
    }
}
