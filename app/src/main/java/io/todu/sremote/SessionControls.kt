package io.todu.sremote

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val dark = Color(0xff101827)

internal fun shiftAnchor(position: Float, pixels: Float, available: Float): Float =
    if (available <= 0f) position else (position + pixels / available).coerceIn(0f, 1f)

@Composable
internal fun FloatingControl(
    @androidx.annotation.DrawableRes icon: Int,
    desc: String,
    modifier: Modifier,
    onToggle: () -> Unit,
    onDragStarted: () -> Unit = {},
    iconOffset: Dp = 0.dp,
    active: Boolean = false,
    onDrag: (Offset) -> Unit,
) {
    val toggle by rememberUpdatedState(onToggle)
    val drag by rememberUpdatedState(onDrag)
    val dragStarted by rememberUpdatedState(onDragStarted)
    val hapticView = LocalView.current
    var dragging by remember { mutableStateOf(false) }
    Box(
        modifier
            .semantics(mergeDescendants = true) {
                role = Role.Button
                onClick {
                    toggle()
                    true
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    // 按触摸事件的时间判断长按，避免界面卡顿把轻触误判成拖动。
                    var movedTooSoon = false
                    try {
                        while (true) {
                            val c =
                                awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                    ?: break
                            if (c.isConsumed) break
                            val heldLongEnough =
                                c.uptimeMillis - down.uptimeMillis >=
                                    viewConfiguration.longPressTimeoutMillis
                            if (!c.pressed) {
                                c.consume()
                                if (!movedTooSoon && !dragging && !heldLongEnough) toggle()
                                break
                            }
                            if (!heldLongEnough) {
                                if (
                                    (c.position - down.position).getDistance() >
                                        viewConfiguration.touchSlop
                                )
                                    movedTooSoon = true
                                continue
                            }
                            if (movedTooSoon) continue
                            val delta = c.position - c.previousPosition
                            if (delta != Offset.Zero) {
                                if (!dragging) {
                                    dragging = true
                                    hapticView.performHapticFeedback(
                                        HapticFeedbackConstants.LONG_PRESS
                                    )
                                    dragStarted()
                                }
                                c.consume()
                                drag(delta)
                            }
                        }
                    } finally {
                        dragging = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.offset(x = iconOffset).size(26.dp)
                .background(if (dragging) Color.White.copy(alpha = .18f) else Color.Transparent, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), desc, Modifier.size(16.dp),
                tint = if (active) Color(0xffa8d4ff) else Color.White)
        }
    }
}

@Composable
internal fun Mode(s: String, icon: String, on: Boolean, m: Modifier, action: () -> Unit) {
    val shape = RoundedCornerShape(9.dp)
    val color = if (on) Color(0xfff2f7ff) else Color(0xffafbed3)
    Row(
        m.height(35.dp)
            .clip(shape)
            .background(if (on) Color(0xff294260) else Color.Transparent)
            .selectable(selected = on, role = Role.Tab, onClick = action)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        SIcon(icon, null, color, 14)
        Spacer(Modifier.width(5.dp))
        Text(
            s,
            color = color,
            fontSize = 11.sp,
            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
internal fun MenuItem(s: String, icon: String, action: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = action)
            .heightIn(min = 34.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SIcon(icon, null, Color(0xffe8effb), 16)
        Spacer(Modifier.width(8.dp))
        Text(s, color = Color.White, fontSize = 12.sp)
    }
}

@Composable
internal fun BoxScope.ConnectionNotice(
    state: LinkState,
    error: String,
    onRetry: () -> Unit,
    onExit: () -> Unit,
    onCredentials: () -> Unit,
) {
    Box(Modifier.matchParentSize().background(dark.copy(alpha = .55f)))
    Surface(
        Modifier.align(Alignment.Center).padding(horizontal = 12.dp).widthIn(max = 370.dp),
        color = Color.White,
        shape = RoundedCornerShape(22.dp),
        shadowElevation = 14.dp,
    ) {
        Column(
            Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(38.dp)
                    .background(
                        if (state == LinkState.FAILED) Color(0xfffff1e4) else tint,
                        RoundedCornerShape(12.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (state != LinkState.FAILED)
                    CircularProgressIndicator(Modifier.size(19.dp), strokeWidth = 2.dp)
                else SIcon("network", "网络", Color(0xff9c461b))
            }
            Spacer(Modifier.height(7.dp))
            Text(
                when (state) {
                    LinkState.FAILED -> "连接未恢复"
                    LinkState.RECONNECTING -> "正在重连"
                    else -> "正在连接"
                },
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = ink,
            )
            Text(
                if (state == LinkState.FAILED) error.ifBlank { "检查网络后重试。" }
                else if (state == LinkState.RECONNECTING) "连接恢复前，已暂停远端输入。" else "正在等待远端电脑响应。",
                fontSize = 12.sp,
                color = muted,
                modifier = Modifier.padding(top = 5.dp),
            )
            if (state == LinkState.FAILED) {
                Row(
                    Modifier.padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(onClick = onExit) { Text("返回电脑列表") }
                    Button(onClick = onRetry) { Text("重试") }
                }
                TextButton(onClick = onCredentials) { Text("重新输入登录信息") }
            } else TextButton(onClick = onExit) { Text("取消连接") }
        }
    }
}

/** 优先显示需要处理的错误，避免和服务端协商结果重叠。 */
@Composable
internal fun BoxScope.SessionMessage(negotiated: String, error: String, notice: RdpSession.InputNotice? = null) {
    val hasError = error.isNotBlank()
    val action = if (hasError) null else notice?.action
    val message = if (hasError) error else notice?.message ?: negotiated
    if (message.isBlank()) return
    Text(
        message,
        color = Color.White,
        fontSize = if (hasError) 12.sp else 11.sp,
        modifier =
            Modifier.align(Alignment.TopCenter)
                .padding(7.dp)
                .background(
                    if (hasError) dark else dark.copy(alpha = .65f),
                    RoundedCornerShape(7.dp),
                )
                .then(if (action != null) Modifier.clickable(onClick = action) else Modifier)
                .padding(if (action != null) 12.dp else 6.dp),
    )
}
