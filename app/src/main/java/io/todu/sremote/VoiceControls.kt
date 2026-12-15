package io.todu.sremote

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val KeyboardTheme.voiceDanger
    get() = if (letter.luminance() < .4f) Color(0xffff858b) else Color(0xffcf3548)

/** 悬浮条保持深色以适应明暗不定的远端画面，按钮沿用用户的键盘强调色。 */
internal class VoiceColors(theme: KeyboardTheme, val floating: Boolean) {
    val surface = if (floating) dark.copy(alpha = .86f) else theme.letter
    val edge = if (floating) Color.White.copy(alpha = .22f) else theme.edge
    val text = if (floating) Color.White else theme.text
    val hint = if (floating) Color(0xffd0dced) else theme.hint
    val danger = if (floating) Color(0xffff9095) else theme.voiceDanger
    val pad = if (floating) Color.White.copy(alpha = .14f) else lerp(theme.letter, theme.pad, .68f)
    val primary = if (floating && theme.accent.luminance() < .2f)
        lerp(theme.accent, Color.White, .12f) else theme.accent
    val onPrimary = theme.onAccent
    val emphasis = if (floating && primary.luminance() < .45f)
        lerp(primary, Color.White, .52f) else primary
}

@Composable
internal fun VoiceTime(voice: VoiceInput, color: Color) {
    val seconds = voice.seconds
    Text("%02d:%02d".format(seconds / 60, seconds % 60), color = color, fontSize = 13.sp, maxLines = 1)
}

/** 只在绘制阶段读取音量，避免录音期间让键盘和文字区跟着波形重排。 */
@Composable
internal fun VoiceWave(voice: VoiceInput, color: Color, modifier: Modifier) {
    val end = lerp(color, Color(0xff9375ff), .46f)
    Canvas(modifier) {
        val levels = voice.levels
        val count = if (size.width < 32.dp.toPx()) 5 else 16
        val pitch = size.width / count
        val stroke = minOf(pitch * .65f, 3.dp.toPx())
        for (i in 0 until count) {
            val index = levels.size - count + i
            val level = (levels[index] * 2 + levels[index - 1]) / 3
            val x = (i + .5f) * pitch
            val half = (size.height - stroke) * (.06f + .44f * level.coerceIn(0f, 1f))
            val tint = if (voice.sliding) color else lerp(color, end, i.toFloat() / count)
            drawLine(tint, Offset(x, center.y - half), Offset(x, center.y + half), stroke, StrokeCap.Round)
        }
    }
}

@Composable
internal fun EditVoiceText(colors: VoiceColors, edit: () -> Unit) {
    Box(Modifier.widthIn(min = 48.dp).height(36.dp).clickable(onClick = edit),
        contentAlignment = Alignment.CenterEnd) {
        Text("编辑", color = colors.emphasis, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun VoiceActions(voice: VoiceInput, colors: VoiceColors, retry: () -> Unit, compact: Boolean) {
    val review = voice.stage == VoiceStage.REVIEW
    val error = voice.stage == VoiceStage.ERROR
    val height = if (compact) 36.dp else 42.dp
    Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (colors.floating) VoiceRoundButton("x", "取消", colors) { voice.cancel() }
        else VoiceButton("取消", colors, Modifier.weight(1f)) { voice.cancel() }
        if (review || error) {
            VoiceButton("重录", colors, Modifier.weight(1f), primary = error,
                icon = if (colors.floating) "deck_mic" else null, action = retry)
        }
        if (voice.stage == VoiceStage.CAPTURE)
            VoiceButton("完成", colors, Modifier.weight(2f), true, "check") { voice.finish() }
        if (review)
            VoiceButton("输入到电脑", colors, Modifier.weight(2f), true, "monitor") { voice.submit() }
    }
}

@Composable
internal fun VoiceButton(
    label: String, colors: VoiceColors, modifier: Modifier, primary: Boolean = false,
    icon: String? = null, action: () -> Unit,
) {
    val fg = if (primary) colors.onPrimary else colors.text
    val shape = RoundedCornerShape(if (colors.floating) 24.dp else 11.dp)
    BoxWithConstraints(modifier.height(42.dp).clip(shape)
        .background(if (primary) colors.primary else colors.pad).clickable(onClick = action),
        contentAlignment = Alignment.Center) {
        val available = maxWidth
        val needed = with(LocalDensity.current) { (label.length * 14).sp.toDp() }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null && available >= needed + 32.dp) {
                SIcon(icon, null, fg, 16)
                Spacer(Modifier.width(6.dp))
            }
            Text(if (available < needed && label == "输入到电脑") "输入" else label,
                color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
internal fun VoiceRoundButton(icon: String, label: String, colors: VoiceColors, action: () -> Unit) {
    val primary = icon == "check"
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(50))
        .background(if (primary) colors.primary else colors.pad).clickable(onClick = action),
        contentAlignment = Alignment.Center) {
        SIcon(icon, label, if (primary) colors.onPrimary else colors.text, 19)
    }
}
