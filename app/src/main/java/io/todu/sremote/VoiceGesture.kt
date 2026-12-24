package io.todu.sremote

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

/** 两个入口共用按住说话手势，面板出现后仍由原按钮处理抬手。 */
internal suspend fun AwaitPointerEventScope.voiceGesture(
    first: PointerInputChange,
    voice: VoiceInput,
    beginVoice: () -> Unit,
    vibrate: () -> Unit,
) {
    first.consume()
    if (voice.autoProcessing) return
    val handler = Handler(Looper.getMainLooper())
    beginVoice()
    if (voice.stage != VoiceStage.CAPTURE) return
    vibrate()
    val threshold = 48.dp.toPx()
    val markHeld = Runnable { if (voice.stage == VoiceStage.CAPTURE) voice.held = true }
    handler.postDelayed(markHeld, 250)
    var released = false
    var upward = 0f
    try {
        while (true) {
            val changes = awaitPointerEvent().changes
            val change = changes.singleOrNull { it.id == first.id } ?: break
            if (change.isConsumed || changes.size != 1) break
            change.consume()
            // 按钮会随输入法动画移动，前后坐标须在同一局部坐标系内比较。
            upward += change.previousPosition.y - change.position.y
            voice.sliding = upward >= threshold
            if (!change.pressed) {
                released = true
                if (voice.sliding) voice.cancel()
                else if (voice.held || change.uptimeMillis - first.uptimeMillis >= 250) {
                    vibrate()
                    voice.finish(true)
                }
                break
            }
        }
    } finally {
        handler.removeCallbacks(markHeld)
        if (!released) voice.cancel()
    }
}

@Composable
internal fun FloatingVoiceKey(
    modifier: Modifier,
    voice: VoiceInput,
    haptics: KeyboardHaptics,
    start: () -> Unit,
) {
    val processing = voice.autoProcessing
    val view = LocalView.current
    val begin by rememberUpdatedState(start)
    Box(
        modifier.semantics(mergeDescendants = true) {
            role = Role.Button
            if (processing) disabled() else onClick {
                begin()
                true
            }
        }.pointerInput(voice, haptics) {
            awaitEachGesture {
                val down = awaitFirstDown()
                if (voice.stage == VoiceStage.IDLE) voiceGesture(down, voice, begin) {
                    haptics.effect?.let { view.performHapticFeedback(it) }
                }
            }
        }.padding(start = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (processing) VoiceProgress(Color.White, 16)
        else SIcon("mic", "语音输入", Color.White, 16)
    }
}

/** 沿用麦克风的尺寸，避免切换时改变按键布局。 */
@Composable
internal fun VoiceProgress(color: Color, size: Int) {
    CircularProgressIndicator(
        modifier = Modifier.size(size.dp).semantics { contentDescription = "正在识别" },
        color = color,
        strokeWidth = 2.dp,
    )
}
