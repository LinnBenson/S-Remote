package io.todu.sremote

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val zoomRows = zoomLevels.chunked(3)

@Composable
internal fun ZoomChoices(zoom: Float, back: () -> Unit, onZoom: (Float) -> Unit) {
    MenuItem("本地缩放", "back") { back() }
    for (row in zoomRows) Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        row.forEach { level ->
            Box(
                Modifier.weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(
                        if (kotlin.math.abs(zoom - level) < .005f) Color(0xff33455d)
                        else Color(0xff1b2739)
                    )
                    .clickable { onZoom(level) },
                contentAlignment = Alignment.Center,
            ) {
                Text(zoomLevelLabel(level), color = Color.White, fontSize = 12.sp)
            }
        }
    }
}

@Composable
internal fun InputModes(mouse: Boolean, select: (Boolean) -> Unit) {
    HorizontalDivider(
        Modifier.padding(horizontal = 5.dp, vertical = 3.dp),
        color = Color(0xff2b3a50),
    )
    Text("输入模式", color = Color(0xffbac9dd), fontSize = 12.sp, modifier = Modifier.padding(4.dp))
    val switchShape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth()
            .selectableGroup()
            .clip(switchShape)
            .background(Color(0xff101a2b))
            .border(.75.dp, Color(0xff263a53), switchShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Mode("触摸模式", "hand", !mouse, Modifier.weight(1f)) { if (mouse) select(false) }
        Mode("鼠标模式", "mouse", mouse, Modifier.weight(1f)) { if (!mouse) select(true) }
    }
    Spacer(Modifier.height(4.dp))
}
