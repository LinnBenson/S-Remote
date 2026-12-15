package io.todu.sremote

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun Computer.matches(query: String) = name.contains(query, ignoreCase = true) ||
    host.contains(query, ignoreCase = true) || port.toString().contains(query)

/** 名称已经包含地址时，第二行改为连接信息，保留区分同一主机不同端口的能力。 */
internal fun Computer.connectionSummary(): String {
    val address = host.trim().removeSurrounding("[", "]")
    val title = name.trim().removeSurrounding("[", "]")
    val endpoint = if (':' in address) "[$address]:$port" else "$address:$port"
    if (vnc) return if (title.equals(address, true)) "VNC  ·  端口 $port" else "VNC  ·  $endpoint"
    if (title.equals(address, ignoreCase = true)) return "RDP  ·  端口 $port"
    return if (port == 3389) address else endpoint
}

@Composable
internal fun ComputerList(
    devices: List<Computer>,
    edit: (Computer) -> Unit,
    selectComputer: (Computer) -> Unit,
    saveOrder: (List<Computer>) -> Unit,
    copyDevice: (Computer) -> Unit,
    deleteDevice: (Computer) -> Unit,
    filtered: Boolean,
) {
    if (devices.isEmpty()) {
        if (filtered) Note("没有匹配的电脑")
        else Group { Setting("添加电脑", icon = "plus") { edit(Computer()) } }
        return
    }
    val grid = rememberLazyGridState()
    val view = LocalView.current
    val density = LocalDensity.current
    val currentDevices by rememberUpdatedState(devices)
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var drag by remember { mutableStateOf<ComputerDrag?>(null) }
    var revealed by remember(devices) { mutableStateOf<String?>(null) }
    val active = drag
    LaunchedEffect(active, active?.released) {
        if (active == null) return@LaunchedEffect
        if (!active.released) {
            with(density) { active.scrollAtEdge(60.dp.toPx(), 720.dp.toPx()) }
        } else {
            val from = active.position
            val to = active.destination()
            if (to != null) animate(0f, 1f, animationSpec = tween(145)) { progress, _ ->
                active.position = lerp(from, to, progress)
            }
            drag = null
        }
    }

    // 在网格外层接管长按，卡片滚出屏幕或被复用时也不会中断手势。
    val input = Modifier.pointerInput(viewport, grid, density, filtered, revealed) {
        try {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (filtered || revealed != null || drag != null || grid.isScrollInProgress) return@awaitEachGesture
                val list = currentDevices
                val info = grid.layoutInfo
                val point = down.position - Offset(0f, info.beforeContentPadding.toFloat())
                val item = info.visibleItemsInfo.firstOrNull {
                    val local = point - it.offset.toOffset()
                    local.x >= 0 && local.x < it.size.width && local.y >= 0 && local.y < it.size.height
                } ?: return@awaitEachGesture
                val device = list.getOrNull(item.index) ?: return@awaitEachGesture
                if (device.id != item.key) return@awaitEachGesture
                val origin = item.offset.toOffset() + Offset(0f, info.beforeContentPadding.toFloat())
                val moving = ComputerDrag(device, item.size, down.position - origin, origin, list, grid)
                val accepted = trackLongPress(down, view, moving) { drag = moving }
                if (accepted) {
                    moving.released = true
                    if (moving.order != list) saveOrder(moving.order)
                } else drag = null
            }
        } finally {
            drag = null
        }
    }
    Box(Modifier.fillMaxSize().onSizeChanged { viewport = it }.then(input)) {
        LazyVerticalGrid(
            state = grid,
            columns = GridCells.Adaptive(300.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(active?.order ?: devices, key = { it.id }) { device ->
                val placement = if (active?.device?.id == device.id) {
                    Modifier.graphicsLayer { alpha = 0f }
                } else Modifier.animateItem(
                    fadeInSpec = null, placementSpec = tween(165), fadeOutSpec = null
                )
                ComputerSwipe(
                    modifier = placement,
                    open = revealed == device.id,
                    reveal = { revealed = if (it) device.id else null },
                    edit = { edit(device) },
                    copy = { copyDevice(device) },
                    delete = {
                        revealed = null
                        deleteDevice(device)
                    },
                ) { modifier ->
                    ComputerCard(
                        device,
                        { if (revealed != null) revealed = null else selectComputer(device) },
                        { edit(device) },
                        modifier,
                    )
                }
            }
        }
        if (active != null) {
            val width = with(density) { active.size.width.toDp() }
            val overlay = Modifier.width(width).clearAndSetSemantics {}.graphicsLayer {
                translationX = active.position.x
                translationY = active.position.y
                shadowElevation = 8.dp.toPx()
                shape = cardShape
            }
            ComputerCard(active.device, {}, {}, overlay)
        }
    }
}

private val cardShape = RoundedCornerShape(18.dp)

@Composable
private fun ComputerCard(
    device: Computer,
    connect: () -> Unit,
    edit: () -> Unit,
    modifier: Modifier,
) {
    Surface(modifier = modifier, shape = cardShape, color = Color.White) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = "连接", onClick = connect)
                .heightIn(min = 82.dp).padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ComputerBadge(device)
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
