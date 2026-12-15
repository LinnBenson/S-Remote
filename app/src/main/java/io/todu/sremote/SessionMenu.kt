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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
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
    voice: VoiceInput,
    startVoice: () -> Unit,
    settings: KeyboardSettings,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    var floatAnchor by remember { mutableStateOf(Offset(1f, 1f)) }
    val edge = 4.dp
    val buttonHit = 44.dp
    val roomX = (maxWidth - buttonHit * 3 - edge * 2).coerceAtLeast(0.dp)
    val roomY = (maxHeight - buttonHit - edge * 2).coerceAtLeast(0.dp)
    val floatX = edge + buttonHit * 2 + roomX * floatAnchor.x
    val floatY = edge + roomY * floatAnchor.y
    if (!showDeck) {
        // 三个按钮共用拖动锚点，菜单展开时让出左侧空间。
        val dragControls: (Offset) -> Unit = { drag ->
            floatAnchor = Offset(
                shiftAnchor(floatAnchor.x, drag.x, with(density) { roomX.toPx() }),
                shiftAnchor(floatAnchor.y, drag.y, with(density) { roomY.toPx() }),
            )
        }
        // 保留按下的节点，避免浮窗刚出现就取消长按手势。
        val listening = voice.stage != VoiceStage.IDLE
        val start = if (open) floatX else floatX - buttonHit * 2
        Box(
            Modifier.offset(start, floatY).size(if (open) buttonHit else buttonHit * 3, buttonHit)
                .graphicsLayer { alpha = if (listening) 0f else 1f },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(if (open) 32.dp else 116.dp, 32.dp)
                    .background(dark.copy(alpha = .72f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (!open) for (offset in listOf(-20, 20)) {
                    Spacer(Modifier.offset(x = offset.dp).size(1.dp, 16.dp).background(Color.White.copy(alpha = .32f)))
                }
            }
            if (!open) {
                FloatingVoiceKey(Modifier.size(buttonHit), voice, settings.haptics, startVoice)
                FloatingControl(
                    "keyboard", if (systemIme) "收起系统键盘" else "弹出系统键盘",
                    Modifier.align(Alignment.CenterStart).size(buttonHit),
                    toggleSystemKeyboard, onDrag = dragControls,
                    iconOffset = 4.dp, active = systemIme,
                )
            }
            FloatingControl(
                if (open) "x" else "sliders",
                if (open) "关闭悬浮菜单" else "打开悬浮菜单",
                Modifier.align(Alignment.CenterEnd).size(buttonHit),
                toggle, onDrag = dragControls,
                iconOffset = if (open) 0.dp else (-4).dp,
            )
        }
        if (listening) {
            val voiceHeight = (maxHeight * .57f).coerceIn(158.dp, 320.dp)
            // 复用已扣除输入法和安全区的视口，浮窗不参与桌面尺寸计算。
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .14f))
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
                contentAlignment = Alignment.BottomCenter) {
                Surface(
                    modifier = Modifier.padding(8.dp).widthIn(max = 520.dp).fillMaxWidth()
                        .height(voiceHeight),
                    shape = RoundedCornerShape(16.dp),
                    color = settings.theme.letter,
                    shadowElevation = 8.dp,
                ) {
                    VoicePanel(voice, settings.theme, startVoice)
                }
            }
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
