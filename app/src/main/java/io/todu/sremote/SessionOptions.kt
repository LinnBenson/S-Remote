package io.todu.sremote

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun SessionMenuDivider() {
    HorizontalDivider(
        Modifier.padding(horizontal = 5.dp, vertical = 3.dp),
        color = Color(0xff2b3a50),
    )
}

@Composable
internal fun InputModes(mouse: Boolean, select: (Boolean) -> Unit) {
    SessionMenuDivider()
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
