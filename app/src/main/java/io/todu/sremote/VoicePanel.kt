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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import kotlinx.coroutines.launch

/** 自绘和悬浮入口共用录音状态，编辑时只修改草稿，确认后再替换转写内容。 */
@Composable
internal fun VoicePanel(
    voice: VoiceInput, theme: KeyboardTheme, retry: () -> Unit, floating: Boolean = false,
) {
    val colors = remember(theme, floating) { VoiceColors(theme, floating) }
    BackHandler { voice.cancel() }
    if (floating) {
        FloatingVoicePanel(voice, colors, retry) { voice.editing = true }
    } else {
        DeckVoicePanel(voice, colors, retry) { voice.editing = true }
    }
}

@Composable
internal fun SessionTextEditor(
    theme: KeyboardTheme,
    title: String,
    initial: String,
    dismiss: () -> Unit,
    submit: suspend (String) -> String?,
) {
    var sending by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = { if (!sending) dismiss() }) {
        val dialogColors = remember(theme) { VoiceColors(theme, false) }
        var draft by remember { mutableStateOf(initial) }
        var error by remember { mutableStateOf<String?>(null) }
        val focus = remember { FocusRequester() }
        val scope = rememberCoroutineScope()
        LaunchedEffect(focus) { focus.requestFocus() }
        Column(Modifier.background(theme.letter, RoundedCornerShape(16.dp)).padding(16.dp)) {
            Text(title, color = theme.text, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(12.dp))
            BasicTextField(draft, { draft = it; error = null },
                Modifier.focusRequester(focus).fillMaxWidth().weight(1f, fill = false).heightIn(72.dp, 230.dp),
                readOnly = sending, textStyle = TextStyle(color = theme.text, fontSize = 17.sp), cursorBrush = SolidColor(theme.accent))
            error?.let { Text(it, color = dialogColors.danger, fontSize = 13.sp) }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VoiceButton("取消", dialogColors, Modifier.weight(1f)) { if (!sending) dismiss() }
                VoiceButton("完成", dialogColors, Modifier.weight(1f), primary = true) {
                    if (!sending && draft.isNotBlank()) {
                        // 剪贴板回退需要等待远端处理，期间避免重复提交。
                        sending = true
                        scope.launch {
                            error = submit(draft)
                            if (error == null) dismiss() else sending = false
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeckVoicePanel(voice: VoiceInput, colors: VoiceColors, retry: () -> Unit, edit: () -> Unit) {
    val recording = voice.stage == VoiceStage.CAPTURE
    val held = recording && (voice.held || voice.sliding)
    val cancelling = recording && voice.sliding
    val shape = RoundedCornerShape(14.dp)
    val bg = if (cancelling) lerp(colors.surface, colors.danger, .08f) else colors.surface
    val edge = if (cancelling) colors.danger.copy(alpha = .26f) else colors.edge
    BoxWithConstraints(Modifier.fillMaxSize().clip(shape).background(bg).border(1.dp, edge, shape)) {
        val compact = maxHeight < 126.dp
        val tiny = maxHeight < 92.dp
        val header = !tiny || held
        Column(Modifier.fillMaxSize().padding(horizontal = if (compact) 8.dp else 12.dp,
            vertical = if (compact) 3.dp else 8.dp)) {
            if (header) {
                VoiceHeader(voice, colors, compact, edit)
            }
            VoiceText(voice, colors, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 3.dp),
                compact, edit, showStatus = !header)
            // 按住时保留完整的文字区，抬手和取消仍由麦克风的手势处理。
            if (!held) VoiceActions(voice, colors, retry, compact)
        }
    }
}

@Composable
private fun VoiceHeader(voice: VoiceInput, colors: VoiceColors, compact: Boolean, edit: () -> Unit) {
    val danger = voice.sliding
    val accent = if (danger) colors.danger else colors.emphasis
    Row(Modifier.fillMaxWidth().height(if (compact) 26.dp else 34.dp).padding(horizontal = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        when (voice.stage) {
            VoiceStage.CAPTURE -> {
                VoiceWave(voice, accent, Modifier.width(if (compact) 54.dp else 76.dp).height(22.dp))
                Spacer(Modifier.width(9.dp))
                VoiceTime(voice, colors.hint)
                Spacer(Modifier.weight(1f))
                if (voice.held || danger) {
                    SIcon(if (danger) "arrowdown" else "arrowup", null, accent, 14)
                    Spacer(Modifier.width(4.dp))
                    Text(if (danger) "移回继续录音" else "上滑取消", color = accent,
                        fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            VoiceStage.REVIEW -> {
                SIcon("check", null, accent, 17)
                Spacer(Modifier.width(6.dp))
                Text("确认文字", Modifier.weight(1f), color = colors.text, fontSize = 15.sp, maxLines = 1)
                EditVoiceText(colors, edit)
            }
            VoiceStage.WAIT -> Text(voice.message.ifBlank { "正在识别…" }, color = colors.hint, fontSize = 14.sp)
            else -> Text("语音输入", color = colors.text, fontSize = 15.sp)
        }
    }
}

@Composable
internal fun VoiceText(
    voice: VoiceInput, colors: VoiceColors, modifier: Modifier, compact: Boolean,
    edit: () -> Unit, showStatus: Boolean = false,
) {
    val recording = voice.stage == VoiceStage.CAPTURE
    val review = voice.stage == VoiceStage.REVIEW
    val scroll = rememberScrollState()
    LaunchedEffect(recording, scroll.maxValue) {
        if (recording) scroll.scrollTo(scroll.maxValue) else scroll.scrollTo(0)
    }
    Column(modifier.verticalScroll(scroll)) {
        val status = when (voice.stage) {
            VoiceStage.WAIT -> if (showStatus) voice.message.ifBlank { "正在识别…" } else ""
            VoiceStage.CAPTURE -> if (voice.batch || voice.transcript.isEmpty()) {
                if (voice.batch) "正在听取..." else "正在聆听…"
            } else ""
            else -> voice.message
        }
        if (status.isNotBlank()) Text(status, color = colors.hint,
            fontSize = if (recording && !compact) 17.sp else 14.sp, lineHeight = if (compact) 20.sp else 24.sp)
        if (voice.transcript.isNotEmpty() && !(recording && voice.batch)) {
            Text(voice.transcript, Modifier.clickable(enabled = review, onClickLabel = "编辑文字", onClick = edit),
                color = if (recording && voice.sliding) colors.hint else colors.text,
                fontSize = if (compact) 15.sp else 17.sp, lineHeight = if (compact) 21.sp else 24.sp)
        }
    }
}
