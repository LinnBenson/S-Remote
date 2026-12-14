package io.todu.sremote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/** 悬浮按钮按可移动范围保存相对位置，折叠或旋转后仍留在视口内。 */
@Composable
internal fun BoxWithConstraintsScope.SessionMenu(
    open: Boolean,
    showDeck: Boolean,
    systemIme: Boolean,
    toggle: () -> Unit,
    toggleSystemKeyboard: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    var floatAnchor by remember { mutableStateOf(Offset(1f, 1f)) }
    val edge = 4.dp
    val buttonHit = 44.dp
    val roomX = (maxWidth - buttonHit * 2 - edge * 2).coerceAtLeast(0.dp)
    val roomY = (maxHeight - buttonHit - edge * 2).coerceAtLeast(0.dp)
    val floatX = edge + buttonHit + roomX * floatAnchor.x
    val floatY = edge + roomY * floatAnchor.y
    if (!showDeck) {
        // 两个按钮共用拖动锚点，菜单展开时让出左侧空间。
        val dragPair: (Offset) -> Unit = { drag ->
            floatAnchor = Offset(
                shiftAnchor(floatAnchor.x, drag.x, with(density) { roomX.toPx() }),
                shiftAnchor(floatAnchor.y, drag.y, with(density) { roomY.toPx() }),
            )
        }
        // 视觉上收紧两枚图标，仍为每个按钮保留完整的触摸范围。
        val start = if (open) floatX else floatX - buttonHit
        Box(
            Modifier.offset(start, floatY).size(if (open) buttonHit else buttonHit * 2, buttonHit),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(if (open) 32.dp else 72.dp, 32.dp)
                    .background(dark.copy(alpha = .72f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (!open) Spacer(Modifier.size(1.dp, 16.dp).background(Color.White.copy(alpha = .32f)))
            }
            if (!open) {
                FloatingControl(
                    "keyboard", if (systemIme) "收起系统键盘" else "弹出系统键盘",
                    Modifier.align(Alignment.CenterStart).size(buttonHit),
                    toggleSystemKeyboard, onDrag = dragPair,
                    iconOffset = 4.dp, active = systemIme,
                )
            }
            FloatingControl(
                if (open) "x" else "sliders",
                if (open) "关闭悬浮菜单" else "打开悬浮菜单",
                Modifier.align(Alignment.CenterEnd).size(buttonHit),
                toggle, onDrag = dragPair,
                iconOffset = if (open) 0.dp else (-4).dp,
            )
        }
    }
    if (!open) return
    val menuW = (maxWidth - edge * 2).coerceIn(1.dp, 237.dp)
    val menuMaxH = (maxHeight - edge * 2).coerceAtLeast(1.dp)
    var measuredMenuH by remember { mutableStateOf(196.dp) }
    val menuH = measuredMenuH.coerceAtMost(menuMaxH)
    val leftSpace = floatX - edge
    val rightSpace = maxWidth - (floatX + buttonHit) - edge
    val gap = 2.dp
    val menuX =
        when {
            showDeck -> (maxWidth - menuW - edge).coerceAtLeast(edge)
            leftSpace >= menuW + gap -> floatX - menuW - gap
            rightSpace >= menuW + gap -> floatX + buttonHit + gap
            else ->
                (floatX + buttonHit - menuW).coerceIn(
                    edge,
                    (maxWidth - menuW - edge).coerceAtLeast(edge),
                )
        }
    val menuY =
        if (showDeck) (maxHeight - menuH - edge).coerceAtLeast(edge)
        else if (leftSpace >= menuW + gap || rightSpace >= menuW + gap)
            (floatY + buttonHit - menuH).coerceIn(
                edge,
                (maxHeight - menuH - edge).coerceAtLeast(edge),
            )
        else if (floatY >= menuH + gap) floatY - menuH - gap
        else (floatY + buttonHit + gap).coerceAtMost((maxHeight - menuH - edge).coerceAtLeast(edge))
    Surface(
        Modifier.offset(menuX, menuY).width(menuW).heightIn(max = menuMaxH).onSizeChanged {
            measuredMenuH = with(density) { it.height.toDp() }
        },
        shape = RoundedCornerShape(14.dp),
        color = dark.copy(alpha = .95f),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(9.dp), content = content)
    }
}
