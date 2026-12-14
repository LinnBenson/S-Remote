package io.todu.sremote

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

enum class ComputerSymbol(val icon: String, val title: String) {
    DESKTOP("monitor", "显示器"), LAPTOP("laptop", "笔记本"), SERVER("server", "服务器"),
    DATABASE("database", "数据库"), CLOUD("cloud", "云端"), NETWORK("network", "网络"),
    HOME("home", "家庭"), OFFICE("office", "办公楼"), BRIEFCASE("briefcase", "公文包"),
    TERMINAL("terminal", "终端"), GLOBE("globe", "地球"), GAMEPAD("gamepad", "游戏手柄"),
    KEYBOARD("keyboard", "键盘"), MOUSE("mouse", "鼠标"), CURSOR("cursor", "指针"),
    LOCK("lock", "锁"), ZAP("zap", "闪电"), STAR("star", "星标"),
}

enum class ComputerTint(val title: String, val start: Long, val end: Long) {
    BLUE("蓝色", 0xff548aff, 0xff215bd4),
    SKY("天蓝", 0xff45c4f7, 0xff007dbd),
    CYAN("湖蓝", 0xff29cddd, 0xff007e95),
    TEAL("青色", 0xff21bfa9, 0xff00746b),
    EMERALD("翡翠", 0xff4ad58e, 0xff087745),
    LIME("青柠", 0xffa6cf46, 0xff4d800f),
    INDIGO("靛蓝", 0xff838bff, 0xff3e41ba),
    PURPLE("紫色", 0xffa283ff, 0xff6543c2),
    ORCHID("兰紫", 0xffd375f5, 0xff8e32c2),
    PINK("玫红", 0xfff7719c, 0xffbc315f),
    RED("红色", 0xffff696e, 0xffbb1e34),
    CORAL("珊瑚", 0xffff9070, 0xffd44127),
    GOLD("琥珀", 0xffffc342, 0xffae6a00),
    ORANGE("橙色", 0xffffa34e, 0xffcc5409),
    COCOA("可可", 0xffbd8969, 0xff754634),
    SLATE("岩灰", 0xff8ca4b9, 0xff46637e),
    GRAPHITE("石墨", 0xff737f95, 0xff253045),
    BLACK("墨黑", 0xff484b53, 0xff101216);

    val brush by lazy { Brush.linearGradient(listOf(Color(start), Color(end))) }
}

@Composable
internal fun ComputerBadge(device: Computer) {
    Box(
        Modifier.size(44.dp).background(device.tint.brush, RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) {
        SIcon(device.symbol.icon, color = Color.White, size = 24)
    }
}

@Composable
internal fun AppearanceRow(device: Computer, update: (Computer) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Setting("图标与颜色", device.tint.title, device.symbol.icon) { open = true }
    if (!open) return
    var draft by remember(device) { mutableStateOf(device) }
    val dismiss = { open = false }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(16.dp).widthIn(max = 420.dp).fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = Color.White,
        ) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text("图标与颜色", color = ink, fontWeight = FontWeight.Bold, fontSize = 20.sp,
                    modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 14.dp))
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    AppearancePreview(draft)
                    ChoiceGrid("图标", ComputerSymbol.entries) { item ->
                        val selected = draft.symbol == item
                        val accent = Color(draft.tint.end)
                        val shape = RoundedCornerShape(12.dp)
                        Choice(selected, item.title, { draft = draft.copy(symbol = item) }) {
                            Box(
                                Modifier.size(40.dp)
                                    .background(if (selected) accent.copy(alpha = .11f) else paper, shape)
                                    .then(if (selected) Modifier.border(1.5.dp, accent, shape) else Modifier),
                                contentAlignment = Alignment.Center,
                            ) {
                                SIcon(item.icon, color = if (selected) accent else muted, size = 22)
                            }
                        }
                    }
                    ChoiceGrid("颜色", ComputerTint.entries) { item ->
                        val selected = draft.tint == item
                        Choice(selected, item.title, { draft = draft.copy(tint = item) }) {
                            val ring = if (selected) Modifier.border(2.dp, Color(item.end), CircleShape) else Modifier
                            Box(Modifier.size(40.dp).then(ring).padding(4.dp).background(item.brush, CircleShape),
                                contentAlignment = Alignment.Center) {
                                if (selected) SIcon("check", color = Color.White, size = 18)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val shape = RoundedCornerShape(14.dp)
                    Button(onClick = dismiss, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = shape, colors = ButtonDefaults.buttonColors(containerColor = paper, contentColor = ink)) {
                        Text("取消")
                    }
                    Button(onClick = { update(draft); dismiss() }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = shape, colors = ButtonDefaults.buttonColors(containerColor = blue, contentColor = Color.White)) {
                        Text("完成")
                    }
                }
            }
        }
    }
}

@Composable
private fun AppearancePreview(device: Computer) {
    Row(
        Modifier.fillMaxWidth().background(Color(device.tint.end).copy(alpha = .07f), RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ComputerBadge(device)
        Column(Modifier.weight(1f)) {
            Text(device.name.ifBlank { device.host }.ifBlank { "新电脑" }, fontSize = 16.sp,
                fontWeight = FontWeight.Medium, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${device.symbol.title} · ${device.tint.title}", fontSize = 12.sp, color = muted)
        }
    }
}

/** 按可用宽度排布，窄窗口优先保留点击面积，最后一排和上方对齐。 */
@Composable
private fun <T> ChoiceGrid(title: String, items: List<T>, cell: @Composable (T) -> Unit) {
    GroupName(title)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth / 48.dp).toInt().coerceIn(1, 6)
        Column(Modifier.selectableGroup()) {
            for (start in items.indices step columns) {
                Row(Modifier.fillMaxWidth()) {
                    repeat(columns) { column ->
                        Box(Modifier.weight(1f)) {
                            if (start + column < items.size) cell(items[start + column])
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Choice(selected: Boolean, title: String, select: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp))
            .semantics { contentDescription = title }
            .selectable(selected, role = Role.RadioButton, onClick = select),
        contentAlignment = Alignment.Center,
    ) { content() }
}
