package io.todu.sremote

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal val paper = Color(0xfff4f5f7)
internal val ink = Color(0xff182335)
internal val muted = Color(0xff596880)
internal val blue = Color(0xff215bd4)
internal val tint = Color(0xffe7eefc)
internal val line = Color(0xffe4e8ef)

@Composable
internal fun SIcon(name: String, desc: String? = null, color: Color = muted, size: Int = 19) {
    val context = LocalContext.current
    val id =
        remember(name) {
            context.resources.getIdentifier("sr_$name", "drawable", context.packageName)
        }
    if (id != 0) Icon(painterResource(id), desc, Modifier.size(size.dp), tint = color)
    else
        Text(
            if (name == "plus") "+"
            else if (name == "back") "‹" else if (name == "check") "✓" else "·",
            color = color,
            fontSize = size.sp,
        )
}

@Composable
internal fun IconTile(icon: String, title: String, action: () -> Unit) {
    FilledIconButton(
        onClick = action,
        modifier = Modifier.size(46.dp),
        shape = RoundedCornerShape(12.dp),
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White),
    ) {
        SIcon(icon, title, blue)
    }
}

@Composable
internal fun Group(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = Color.White,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

@Composable
internal fun GroupName(s: String) {
    Text(
        s,
        color = muted,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 5.dp, top = 15.dp, bottom = 9.dp),
    )
}

@Composable
internal fun Note(s: String, error: Boolean = false) {
    Text(
        s,
        color = if (error) Color(0xffad342d) else muted,
        fontSize = 12.sp,
        modifier = Modifier.padding(horizontal = 5.dp, vertical = 14.dp),
    )
}

@Composable
internal fun DividerLine() {
    HorizontalDivider(color = line, modifier = Modifier.padding(horizontal = 14.dp))
}

@Composable
internal fun Field(
    label: String,
    value: String,
    type: KeyboardType = KeyboardType.Text,
    readOnly: Boolean = false,
    change: (String) -> Unit,
) {
    TextField(
        value,
        change,
        Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        readOnly = readOnly,
        keyboardOptions = KeyboardOptions(keyboardType = type),
        colors =
            TextFieldDefaults.colors(
                focusedContainerColor = Color.White,
                unfocusedContainerColor = Color.White,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
    )
}

@Composable
private fun RowScope.SettingLabel(label: String, description: String?) {
    if (description == null) {
        Text(label, Modifier.weight(1f), fontSize = 14.sp, color = ink)
        return
    }
    Column(Modifier.weight(1f).padding(vertical = 9.dp).padding(end = 8.dp)) {
        Text(label, fontSize = 14.sp, color = ink)
        Spacer(Modifier.height(2.dp))
        Text(description, fontSize = 12.sp, lineHeight = 17.sp, color = muted)
    }
}

@Composable
internal fun Setting(
    label: String,
    value: String? = null,
    icon: String? = null,
    description: String? = null,
    action: (() -> Unit)? = null,
) {
    Row(
        (if (action == null) Modifier else Modifier.clickable(onClick = action))
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SIcon(icon)
            Spacer(Modifier.width(10.dp))
        }
        SettingLabel(label, description)
        if (value != null) Text(value, fontSize = 12.sp, color = muted)
        if (action != null) {
            Spacer(Modifier.width(6.dp))
            SIcon("right", null, muted, 13)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SliderSetting(label: String, value: Int, range: IntRange, unit: String = " dp", commit: (Int) -> Unit) {
    var draft by remember(value) { mutableIntStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), fontSize = 14.sp, color = ink)
            Text("$draft$unit", fontSize = 13.sp, color = muted)
        }
        Slider(
            value = draft.toFloat(),
            onValueChange = { draft = it.roundToInt() },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            onValueChangeFinished = { if (draft != value) commit(draft) },
            thumb = {
                Box(
                    Modifier.size(22.dp)
                        .background(blue, CircleShape)
                        .border(2.dp, Color.White, CircleShape)
                )
            },
            track = {
                val fraction = (draft - range.first).toFloat() / (range.last - range.first)
                Box(Modifier.fillMaxWidth().height(5.dp).background(line, CircleShape)) {
                    Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(blue, CircleShape))
                }
            },
        )
    }
}

@Composable
internal fun ToggleRow(
    label: String,
    state: Boolean,
    icon: String?,
    description: String? = null,
    change: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SIcon(icon)
            Spacer(Modifier.width(10.dp))
        }
        SettingLabel(label, description)
        Switch(checked = state, onCheckedChange = change)
    }
}

@Composable
internal fun RadioRow(label: String, state: Boolean, select: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(onClick = select)
            .padding(horizontal = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), fontSize = 14.sp, color = ink)
        RadioButton(state, onClick = null)
    }
}

@Composable
internal fun <T> Choice(
    label: String,
    value: String,
    icon: String,
    labels: List<String>,
    values: List<T>,
    description: String? = null,
    change: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Setting(label, value, icon, description) { open = true }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            labels.zip(values).forEach { (k, v) ->
                DropdownMenuItem(
                    text = { Text(k) },
                    onClick = {
                        change(v)
                        open = false
                    },
                )
            }
        }
    }
}

internal fun audioName(v: AudioMode) =
    when (v) {
        AudioMode.OFF -> "关闭"
        AudioMode.DEVICE -> "在此设备播放"
        AudioMode.REMOTE -> "在远端电脑播放"
    }

internal fun clipName(v: ClipboardMode) =
    when (v) {
        ClipboardMode.OFF -> "关闭"
        ClipboardMode.BOTH -> "双向"
        ClipboardMode.TO_REMOTE -> "仅发送到远端"
        ClipboardMode.FROM_REMOTE -> "仅从远端接收"
    }
