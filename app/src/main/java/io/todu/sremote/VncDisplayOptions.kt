package io.todu.sremote

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
internal fun ComputerState.VncDisplayOptions() {
    Group {
        Choice(
            "显示区域", editing.vncArea.label, "monitor",
            VncArea.entries.map { it.label }, VncArea.entries,
            description = "选择单屏或自定义区域。",
        ) {
            editing = editing.copy(vncArea = it, vncResize = it.allowsResize && editing.vncResize)
        }
        if (editing.vncArea == VncArea.CUSTOM) {
            val area = editing.vncRegion
            Row {
                RegionNumber("左侧起点", area.x) { editing = editing.copy(vncRegion = area.copy(x = it)) }
                RegionNumber("顶部起点", area.y) { editing = editing.copy(vncRegion = area.copy(y = it)) }
            }
            Row {
                RegionNumber("宽度", area.width) { editing = editing.copy(vncRegion = area.copy(width = it)) }
                RegionNumber("高度", area.height) { editing = editing.copy(vncRegion = area.copy(height = it)) }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Group {
        SliderSetting("滚动倍率", editing.vncWheel, 1..8, "×") { editing = editing.copy(vncWheel = it) }
        DividerLine()
        ToggleRow("低带宽模式（16 位色）", editing.vncLowColor, "sliders") {
            editing = editing.copy(vncLowColor = it)
        }
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun RowScope.RegionNumber(label: String, value: Int, update: (Int) -> Unit) {
    Box(Modifier.weight(1f)) {
        Field(label, value.takeIf { it >= 0 }?.toString().orEmpty(), KeyboardType.Number) {
            if (it.length <= 5 && it.all(Char::isDigit)) update(it.toIntOrNull() ?: -1)
        }
    }
}
