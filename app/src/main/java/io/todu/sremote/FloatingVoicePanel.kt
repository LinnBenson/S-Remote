package io.todu.sremote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 短句按内容收缩，只有听写文字可以换行和滚动，两侧按钮始终可达。 */
@Composable
internal fun FloatingVoicePanel(voice: VoiceInput, colors: VoiceColors, retry: () -> Unit, edit: () -> Unit) {
    val recording = voice.stage == VoiceStage.CAPTURE
    val cancelling = recording && voice.sliding
    Surface(
        modifier = Modifier.widthIn(max = 520.dp),
        color = colors.surface,
        shape = RoundedCornerShape(if (recording) 28.dp else 22.dp),
        border = BorderStroke(1.dp, if (cancelling) colors.danger else colors.edge),
        shadowElevation = 6.dp,
    ) {
        when (voice.stage) {
            VoiceStage.CAPTURE -> RecordingBar(voice, colors)
            VoiceStage.WAIT -> Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                VoiceRoundButton("x", "取消", colors) { voice.cancel() }
                Text(voice.message.ifBlank { "正在识别…" }, Modifier.padding(horizontal = 14.dp),
                    color = colors.text, fontSize = 15.sp)
            }
            else -> Column(Modifier.widthIn(max = 372.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 132.dp),
                    verticalAlignment = Alignment.Top) {
                    VoiceText(voice, colors, Modifier.weight(1f), compact = false, edit = edit)
                    if (voice.stage == VoiceStage.REVIEW) EditVoiceText(colors, edit)
                }
                VoiceActions(voice, colors, retry, compact = false)
            }
        }
    }
}

@Composable
private fun RecordingBar(voice: VoiceInput, colors: VoiceColors) {
    val held = voice.held || voice.sliding
    val accent = if (voice.sliding) colors.danger else colors.emphasis
    val transcript = if (voice.batch) "正在听取..." else voice.transcript
    val scroll = rememberScrollState()
    LaunchedEffect(scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.padding(8.dp)
        .heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // 手势判定后只替换两端内容，波形和文字不重新排版。
        if (held) {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                SIcon(if (voice.sliding) "arrowdown" else "arrowup", null, accent, 20)
            }
        } else VoiceRoundButton("x", "取消", colors) { voice.cancel() }
        VoiceWave(voice, accent, Modifier.width(if (transcript.isEmpty()) 56.dp else 22.dp).height(24.dp))
        Column(Modifier.weight(1f, fill = false)) {
            if (transcript.isEmpty()) VoiceTime(voice, colors.text)
            else Text(transcript, Modifier.weight(1f, fill = false).heightIn(max = 96.dp).verticalScroll(scroll),
                color = colors.text, fontSize = 16.sp, lineHeight = 24.sp)
        }
        if (held) {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                Text(if (voice.sliding) "移回\n继续" else "上滑\n取消", color = accent,
                    fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2)
            }
        } else VoiceRoundButton("check", "完成", colors) { voice.finish() }
    }
}
