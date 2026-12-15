package io.todu.sremote

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 手势进行中读取最新吸附点，结束时才持久化键盘高度。 */
@Composable
internal fun KeyboardDivider(
    layout: KeyboardViewport,
    divider: Dp,
    totalPx: Int,
    viewW: Int,
    dividerPx: Int,
    fraction: Float,
    fit: Float?,
    onResize: (Boolean) -> Unit,
    onHeight: (Float) -> Unit,
) {
    val currentFraction by rememberUpdatedState(fraction)
    val snapPoint by rememberUpdatedState(fit)
    val hapticView = LocalView.current
    Box(
        Modifier.fillMaxWidth().height(divider).pointerInput(
            layout,
            totalPx,
            viewW,
            dividerPx,
            hapticView,
        ) {
            if (totalPx <= 0) return@pointerInput
            var gesture: KeyboardHeightDrag? = null
            fun finishDrag() {
                onResize(false)
                gesture = null
            }
            try {
                detectDragGestures(
                    onDragStart = {
                        onResize(true)
                        gesture =
                            KeyboardHeightDrag(
                                currentFraction * totalPx,
                                (keyboardHeightRange.start * totalPx)..(keyboardHeightRange
                                        .endInclusive * totalPx),
                                capturePx = 6.dp.toPx(),
                                holdPx = 18.dp.toPx(),
                            )
                    },
                    onDragEnd = ::finishDrag,
                    onDragCancel = ::finishDrag,
                ) { change, drag ->
                    change.consume()
                    val next = gesture?.move(-drag.y, snapPoint)
                    if (next != null) {
                        onHeight(next.heightPx / totalPx)
                        if (next.tick) hapticView.tickDetent()
                    }
                }
            } finally {
                // 折叠或旋转会取消手势协程，不能让调高状态阻塞后续尺寸协商。
                if (gesture != null) finishDrag()
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(34.dp, 3.dp).background(Color(0xff98a6bb), RoundedCornerShape(3.dp)))
    }
}

/** 分界线和缩放滑杆使用同一种系统刻度触感，遵循设备的振动设置。 */
internal fun View.tickDetent() {
    performHapticFeedback(
        if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK
        else HapticFeedbackConstants.CLOCK_TICK
    )
}
