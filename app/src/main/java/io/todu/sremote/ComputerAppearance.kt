package io.todu.sremote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

enum class ComputerSymbol(val icon: String, val title: String) {
    DESKTOP("monitor", "显示器"), NETWORK("network", "网络"), KEYBOARD("keyboard", "键盘"),
    CURSOR("cursor", "指针"), LOCK("lock", "锁"), MOUSE("mouse", "鼠标"),
}

enum class ComputerTint(val title: String, val start: Long, val end: Long) {
    BLUE("蓝色", 0xff548aff, 0xff215bd4),
    TEAL("青色", 0xff21bfa9, 0xff00746b),
    PURPLE("紫色", 0xffa283ff, 0xff6543c2),
    ORANGE("橙色", 0xffffa34e, 0xffcc5409),
    PINK("玫红", 0xfff7719c, 0xffbc315f),
    GRAPHITE("石墨", 0xff737f95, 0xff253045);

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
    var draft by remember { mutableStateOf(device) }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("图标与颜色") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                ComputerBadge(draft)
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth()) {
                    ComputerSymbol.entries.forEach { symbol ->
                        val selected = draft.symbol == symbol
                        Box(
                            Modifier.weight(1f).height(48.dp).selectable(selected) {
                                draft = draft.copy(symbol = symbol)
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            SIcon(symbol.icon, symbol.title, if (selected) Color(draft.tint.end) else muted, 22)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    ComputerTint.entries.forEach { tint ->
                        val selected = draft.tint == tint
                        Box(
                            Modifier.weight(1f).height(48.dp).semantics { contentDescription = tint.title }
                                .selectable(selected) { draft = draft.copy(tint = tint) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.size(28.dp).background(tint.brush, CircleShape), contentAlignment = Alignment.Center) {
                                if (selected) SIcon("check", color = Color.White, size = 16)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { update(draft); open = false }) { Text("完成") } },
        dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } },
    )
}
