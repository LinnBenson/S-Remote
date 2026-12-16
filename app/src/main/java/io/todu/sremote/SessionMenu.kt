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
    toggle: () -> Unit,
    systemIme: Boolean,
    toggleSystemKeyboard: () -> Unit,
    voice: VoiceInput,
    startVoice: () -> Unit,
    settings: KeyboardSettings,
    onDisconnect: () -> Unit,
    onType: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    var floatAnchor by remember { mutableStateOf(Offset(1f, 1f)) }
    val edge = 4.dp
    val buttonHit = 44.dp
    // 菜单始终在最右侧，拖动范围和按钮占位按实际显示数量计算。
    val count = if (voice.enabled) 4 else 3
    val barWidth = buttonHit * count
    val inset = 2.dp * (count - 1)
    val roomX = (maxWidth - barWidth - edge * 2).coerceAtLeast(0.dp)
    val roomY = (maxHeight - buttonHit - edge * 2).coerceAtLeast(0.dp)
    val floatX = edge + barWidth - buttonHit + roomX * floatAnchor.x
    val floatY = edge + roomY * floatAnchor.y
    if (!showDeck) {
        val dragControls: (Offset) -> Unit = { drag ->
            floatAnchor = Offset(
                shiftAnchor(floatAnchor.x, drag.x, with(density) { roomX.toPx() }),
                shiftAnchor(floatAnchor.y, drag.y, with(density) { roomY.toPx() }),
            )
        }
        // 保留按下的节点，避免浮窗刚出现就取消长按手势。
        val listening = voice.stage != VoiceStage.IDLE
        val start = if (open) floatX else floatX - (barWidth - buttonHit)
        Box(
            Modifier.offset(start, floatY).size(if (open) buttonHit else barWidth, buttonHit)
                .graphicsLayer { alpha = if (listening) 0f else 1f },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(if (open) 32.dp else 40.dp * count, 32.dp)
                    .background(dark.copy(alpha = .72f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (!open) for (index in 1 until count) {
                    val offset = 40 * index - 20 * count
                    Spacer(Modifier.offset(x = offset.dp).size(1.dp, 16.dp).background(Color.White.copy(alpha = .32f)))
                }
            }
            Row {
                if (!open) {
                    FloatingControl(
                        R.drawable.sr_keyboard_system, if (systemIme) "收起系统键盘" else "弹出系统键盘",
                        Modifier.size(buttonHit), toggleSystemKeyboard,
                        iconOffset = inset, active = systemIme, onDrag = dragControls,
                    )
                    if (voice.enabled) FloatingVoiceKey(
                        Modifier.size(buttonHit), voice, settings.haptics, startVoice,
                    )
                    FloatingControl(
                        R.drawable.sr_type, "输入文字", Modifier.size(buttonHit), onType,
                        iconOffset = if (voice.enabled) (-2).dp else 0.dp, onDrag = dragControls,
                    )
                }
                FloatingControl(
                    if (open) R.drawable.sr_x else R.drawable.sr_sliders,
                    if (open) "关闭悬浮菜单" else "打开悬浮菜单",
                    Modifier.size(buttonHit), toggle, onDrag = dragControls,
                    iconOffset = if (open) 0.dp else -inset,
                )
            }
        }
        if (listening) {
            // 保持原按钮接收长按的抬手事件。浮条不占桌面布局，也不压暗整个远端画面。
            val lift = if (floatY > maxHeight - 120.dp && maxHeight > 180.dp)
                (maxHeight - floatY + 8.dp).coerceAtMost(maxHeight - 100.dp) else 0.dp
            Box(Modifier.fillMaxSize()
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                .padding(horizontal = 10.dp, vertical = 8.dp).padding(bottom = lift),
                contentAlignment = Alignment.BottomCenter) {
                VoicePanel(voice, settings.theme, startVoice, floating = true)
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
        Column(Modifier.padding(9.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), content = content)
            SessionMenuDivider()
            MenuItem("断开连接", "x", onDisconnect)
        }
    }
}
