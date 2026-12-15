package io.todu.sremote

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/** 复用键盘容器，不改变远程桌面的可用高度。 */
@Composable
internal fun VoicePanel(voice: VoiceInput, theme: KeyboardTheme, retry: () -> Unit) {
    val recording = voice.stage == VoiceStage.CAPTURE
    val reviewing = voice.stage == VoiceStage.REVIEW
    var editing by remember { mutableStateOf(false) }
    BackHandler { voice.cancel() }
    BoxWithConstraints(Modifier.fillMaxSize().background(theme.letter, RoundedCornerShape(14.dp))) {
        val compact = maxHeight < 190.dp
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = if (compact) 2.dp else 12.dp)) {
            VoiceHeader(voice, theme, compact) { editing = true }
            if (recording && !compact) VoiceWave(voice, theme)
            val scroll = rememberScrollState()
            LaunchedEffect(voice.transcript, scroll.maxValue) {
                if (recording) scroll.scrollTo(scroll.maxValue)
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
                if (voice.message.isNotBlank() && voice.stage != VoiceStage.WAIT)
                    Text(voice.message, color = theme.hint, fontSize = 14.sp)
                Text(voice.transcript, Modifier.fillMaxWidth().clickable(enabled = reviewing) { editing = true },
                    color = theme.text, fontSize = 18.sp, lineHeight = 28.sp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                if (recording && voice.held) {
                    Text(if (voice.sliding) "移回继续录音" else "松开输入 · 上滑取消",
                        Modifier.padding(vertical = 8.dp), color = theme.hint)
                } else {
                    VoiceButton("取消", theme, Modifier.weight(1f)) { voice.cancel() }
                    if (reviewing || voice.stage == VoiceStage.ERROR)
                        VoiceButton("重录", theme, Modifier.weight(1f), !reviewing, retry)
                    if (recording) VoiceButton("完成", theme, Modifier.weight(2f), true) { voice.finish() }
                    if (reviewing) VoiceButton("输入到电脑", theme, Modifier.weight(2f), true) { voice.submit() }
                }
            }
        }
    }
    if (editing) Dialog(onDismissRequest = { editing = false }) {
        var draft by remember { mutableStateOf(voice.transcript) }
        Column(Modifier.background(theme.letter, RoundedCornerShape(16.dp)).padding(16.dp)) {
            Text("编辑文字", color = theme.text, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(12.dp))
            BasicTextField(draft, { draft = it }, Modifier.fillMaxWidth().heightIn(96.dp, 230.dp),
                textStyle = TextStyle(color = theme.text, fontSize = 17.sp), cursorBrush = SolidColor(theme.accent))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VoiceButton("取消", theme, Modifier.weight(1f)) { editing = false }
                VoiceButton("完成", theme, Modifier.weight(1f), true) {
                    if (draft.isNotBlank()) {
                        voice.transcript = draft
                        editing = false
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceButton(label: String, theme: KeyboardTheme, modifier: Modifier, primary: Boolean = false, action: () -> Unit) {
    Box(modifier.height(44.dp).background(if (primary) theme.accent else theme.pad, RoundedCornerShape(12.dp))
        .clickable(onClick = action), contentAlignment = Alignment.Center) {
        Text(label, color = if (primary) theme.onAccent else theme.text, fontSize = 14.sp)
    }
}

@Composable
private fun VoiceHeader(voice: VoiceInput, theme: KeyboardTheme, compact: Boolean, edit: () -> Unit) {
    val review = voice.stage == VoiceStage.REVIEW
    val title = when (voice.stage) {
        VoiceStage.CAPTURE -> when {
            voice.sliding -> "松开取消"
            voice.batch -> "正在录音"
            else -> "正在聆听"
        }
        VoiceStage.REVIEW -> "确认文字"
        VoiceStage.WAIT -> voice.message.ifEmpty { "正在识别…" }
        else -> "语音输入"
    }
    Row(Modifier.height(if (compact) 32.dp else 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(if (compact) 24.dp else 30.dp)
            .background(theme.accent.copy(alpha = .12f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center) {
            SIcon(if (review) "check" else "deck_mic", null, if (review) theme.accent else theme.text, 17)
        }
        Spacer(Modifier.width(9.dp))
        Text(title, color = theme.text, fontWeight = FontWeight.Medium, fontSize = 16.sp, modifier = Modifier.weight(1f))
        if (review) {
            Text("编辑", Modifier.clickable(onClick = edit)
                .background(theme.pad, RoundedCornerShape(15.dp)).padding(horizontal = 14.dp, vertical = 5.dp),
                color = theme.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        } else Text("%02d:%02d".format(voice.seconds / 60, voice.seconds % 60), color = theme.hint, fontSize = 14.sp)
    }
    if (review && !compact) {
        Spacer(Modifier.height(8.dp))
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.edge))
        Spacer(Modifier.height(12.dp))
    }
}

/** 波形紧跟录音标题，最近的音量从中间向两侧展开，长文本单独滚动。 */
@Composable
private fun VoiceWave(voice: VoiceInput, theme: KeyboardTheme) {
    Canvas(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp)) {
        val levels = voice.levels
        val color = if (voice.sliding) theme.hint else theme.accent
        val step = size.width / 49
        val stroke = minOf(step * .54f, 3.dp.toPx())
        for (index in -24..24) {
            val distance = kotlin.math.abs(index)
            val sample = levels.lastIndex - distance
            val amplitude = (levels[sample] * 2 + levels[sample - 1]) / 3
            val fade = 1f - distance / 28f
            val x = center.x + step * index
            val h = 1.dp.toPx() + amplitude * size.height * .35f * fade
            drawLine(color, Offset(x, center.y - h), Offset(x, center.y + h),
                stroke, StrokeCap.Round, alpha = .32f + .68f * fade)
        }
    }
}
