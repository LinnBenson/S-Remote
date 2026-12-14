package io.todu.sremote

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 只在横向滑动超过系统阈值后接管，长按排序和纵向滚动仍由网格处理。 */
@Composable
internal fun ComputerSwipe(
    modifier: Modifier,
    open: Boolean,
    reveal: (Boolean) -> Unit,
    edit: () -> Unit,
    copy: () -> Unit,
    delete: () -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    val width = with(LocalDensity.current) { 168.dp.toPx() }
    var offset by remember(width) { mutableFloatStateOf(if (open) -width else 0f) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(open, dragging, width) {
        if (!dragging) {
            val target = if (open) -width else 0f
            if (offset != target) animate(offset, target, animationSpec = tween(150)) { value, _ ->
                offset = value
            }
        }
    }
    val visible by remember(width) { derivedStateOf { offset < 0f } }
    Box(
        modifier.clip(RoundedCornerShape(18.dp)).draggable(
            state = rememberDraggableState { offset = (offset + it).coerceIn(-width, 0f) },
            orientation = Orientation.Horizontal,
            onDragStarted = { dragging = true },
            onDragStopped = { velocity ->
                reveal(offset + velocity * .08f < -width * .45f)
                dragging = false
            },
        )
    ) {
        if (visible) {
            Row(Modifier.matchParentSize(), horizontalArrangement = Arrangement.End) {
                SwipeAction("编辑", muted, edit)
                SwipeAction("复制", blue, copy)
                SwipeAction("删除", Color(0xffc53532), delete)
            }
        }
        content(Modifier.graphicsLayer { translationX = offset })
    }
}

@Composable
private fun SwipeAction(label: String, color: Color, action: () -> Unit) {
    Box(
        Modifier.width(56.dp).fillMaxHeight().background(color).clickable(onClick = action),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Color.White, fontSize = 14.sp) }
}
