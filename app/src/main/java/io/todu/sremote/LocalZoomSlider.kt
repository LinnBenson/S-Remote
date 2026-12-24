package io.todu.sremote

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

private fun zoomLabel(level: Float): String {
    val hundredths = (level * 100).roundToInt()
    val digits = (hundredths % 100).toString().padStart(2, '0').trimEnd('0')
    return if (digits.isEmpty()) "${hundredths / 100}×" else "${hundredths / 100}.$digits×"
}

/** 吸附后稍微多拖一段才释放，避免手指在刻度附近抖动时连续振动。 */
private class ZoomDetent(initial: Float) {
    private var held = initial == 1f
    private var lastDrag: Float? = null

    fun finish() {
        lastDrag = null
    }

    fun adjust(raw: Float, tick: () -> Unit): Float {
        val previous = lastDrag
        lastDrag = raw
        val distance = abs(raw - 1f)
        if (held && distance <= .10f) return 1f
        if (!held && distance <= .065f) {
            held = true
            tick()
            return 1f
        }
        // 快速拖过刻度时可能没有采样点落在吸附区，仍给出一次反馈。
        if (!held && previous != null && (previous - 1f) * (raw - 1f) < 0f) tick()
        held = false
        return raw
    }
}

/** 会话菜单中拖动时只预览，松手才更新电脑配置。 */
@Composable
internal fun LocalZoomSlider(
    value: Float,
    preview: (Float) -> Unit,
    commit: (Float) -> Unit,
) {
    val view = LocalView.current
    var level by remember(value) { mutableFloatStateOf(value) }
    val detent = remember(value) { ZoomDetent(value) }
    ZoomSlider(
        title = "本地缩放", text = zoomLabel(level), level = level, range = localZoomRange,
        resetLabel = "恢复 1 倍",
        reset = {
            if (level != 1f) {
                level = detent.adjust(1f, view::tickDetent)
                preview(level)
                commit(level)
            }
        },
        change = { raw ->
            val next = detent.adjust(raw, view::tickDetent)
            if (next != level) {
                level = next
                preview(next)
            }
        },
        finish = {
            detent.finish()
            commit(level)
        },
    )
}

/** 远程倍率按档位预览，松手后只提交最终值。 */
@Composable
internal fun RemoteScaleSlider(value: Int?, unavailable: Boolean, select: (Int?) -> Unit) {
    var scale by remember(value) { mutableStateOf(value) }
    // 索引 0 保留给默认档，避免与明确指定的 100% 共用一个位置。
    val levels = remoteScaleLevels
    ZoomSlider(
        title = "远程缩放", text = scale?.let { "$it%" } ?: "默认",
        level = scale?.let { levels.indexOf(it) + 1 }?.toFloat() ?: 0f,
        range = 0f..levels.size.toFloat(),
        steps = levels.size - 1,
        resetLabel = "恢复默认缩放",
        reset = {
            scale = null
            if (value != null) select(null)
        },
        change = { scale = levels.getOrNull(it.roundToInt() - 1) },
        finish = { if (scale != value) select(scale) },
    )
    if (unavailable) Text("无法动态调整，请重新连接", color = Color(0xffe8effb), fontSize = 12.sp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ZoomSlider(
    title: String,
    text: String,
    level: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    resetLabel: String,
    reset: () -> Unit,
    change: (Float) -> Unit,
    finish: () -> Unit,
) {
    val accent = Color(0xff8bb9ff)
    val label = Color(0xffe8effb)
    val secondary = Color(0xffbac9dd)
    val track = Color(0xff384961)
    val badge = Color(0xff213b60)
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SIcon("expand", null, secondary, 16)
            Spacer(Modifier.width(8.dp))
            Text(title, Modifier.weight(1f), color = label, fontSize = 13.sp)
            Box(
                Modifier.clip(RoundedCornerShape(9.dp)).background(badge)
                    .clickable(onClickLabel = resetLabel, onClick = reset)
                    .widthIn(min = 58.dp).padding(horizontal = 8.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text, color = accent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }
        }
        Slider(
            value = level,
            valueRange = range,
            steps = steps,
            onValueChange = change,
            onValueChangeFinished = finish,
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = title
                stateDescription = text
            },
            thumb = {
                Box(Modifier.size(22.dp).shadow(3.dp, CircleShape)
                    .background(Color.White, CircleShape).border(3.dp, accent, CircleShape))
            },
            track = {
                val fraction = (level - range.start) / (range.endInclusive - range.start)
                Box(Modifier.fillMaxWidth().height(14.dp), contentAlignment = Alignment.CenterStart) {
                    Box(Modifier.fillMaxWidth().height(6.dp).background(track, CircleShape))
                    Box(Modifier.fillMaxWidth(fraction).height(6.dp).background(accent, CircleShape))
                    if (steps == 0) Box(Modifier.fillMaxWidth(1f / 7f), contentAlignment = Alignment.CenterEnd) {
                        Box(Modifier.offset(x = 1.dp).width(2.dp).height(14.dp).background(accent, CircleShape))
                    }
                }
            },
        )
    }
}
