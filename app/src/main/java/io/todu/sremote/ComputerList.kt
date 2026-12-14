package io.todu.sremote

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val monitorBackground = Brush.linearGradient(listOf(Color(0xff548aff), blue))

/** 名称已经包含地址时，第二行改为连接信息，保留区分同一主机不同端口的能力。 */
internal fun Computer.connectionSummary(): String {
    val address = host.trim().removeSurrounding("[", "]")
    val title = name.trim().removeSurrounding("[", "]")
    if (title.equals(address, ignoreCase = true)) return "RDP  ·  端口 $port"
    if (port == 3389) return address
    return if (':' in address) "[$address]:$port" else "$address:$port"
}

@Composable
internal fun ComputerList(
    devices: List<Computer>,
    edit: (Computer) -> Unit,
    selectComputer: (Computer) -> Unit,
) {
    if (devices.isEmpty()) {
        Group { Setting("添加电脑", icon = "plus") { edit(Computer()) } }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(300.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(devices, key = { it.id }) { device ->
            ComputerCard(device, { selectComputer(device) }, { edit(device) })
        }
    }
}

@Composable
private fun ComputerCard(device: Computer, connect: () -> Unit, edit: () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = Color.White) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = "连接", onClick = connect)
                .heightIn(min = 82.dp).padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(44.dp).background(monitorBackground, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                SIcon("monitor", color = Color.White, size = 24)
            }
            Column(
                Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    device.name, color = ink, fontSize = 16.sp, lineHeight = 21.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    device.connectionSummary(), color = muted, fontSize = 12.sp,
                    lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = edit) {
                Box(
                    Modifier.size(34.dp).background(paper, RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    SIcon("sliders", "编辑 ${device.name}", size = 17)
                }
            }
        }
    }
}
