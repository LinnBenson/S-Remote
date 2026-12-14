package io.todu.sremote

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun KeyboardThemePicker(current: KeyboardTheme, select: (KeyboardTheme) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val columns = when {
            maxWidth >= 600.dp -> 3
            maxWidth >= 260.dp -> 2
            else -> 1
        }
        val rows = remember(columns) { KeyboardTheme.entries.chunked(columns) }
        Column(
            Modifier.widthIn(max = 900.dp).fillMaxWidth().selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            rows.forEach { themes ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    themes.forEach { theme ->
                        ThemeCard(theme, theme == current, Modifier.weight(1f)) {
                            if (current != theme) select(theme)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeCard(theme: KeyboardTheme, selected: Boolean, modifier: Modifier, choose: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.clip(shape)
            .background(Color.White)
            .border(if (selected) 2.dp else 1.dp, if (selected) blue else line, shape)
            .selectable(selected, role = Role.RadioButton, onClick = choose)
            .padding(9.dp)
    ) {
        KeyboardPreview(theme)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(start = 4.dp, top = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(theme.title, Modifier.weight(1f), color = if (selected) blue else ink, fontSize = 14.sp)
            if (selected) SIcon("check", null, blue, 18)
        }
    }
}

/** 所有缩略图共享同一份键位坐标，不创建实际键盘和手势处理器。 */
private val previewCells by lazy { DeckLayout.cells(DeckLayout.rows(false), 720, 360, 6, 50) }

@Composable
private fun KeyboardPreview(theme: KeyboardTheme) {
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(2f)
            .background(theme.base, RoundedCornerShape(9.dp))
            .padding(6.dp)
    ) {
        val sx = size.width / 720f
        val sy = size.height / 360f
        for (cell in previewCells) {
            val key = cell.key
            val color = when {
                key.mouseButton != null -> theme.button
                key.action == DeckAction.PAD -> theme.pad
                else -> theme.face(key, key.action == DeckAction.FN || key.label == "K")
            }
            val origin = Offset(cell.left * sx, cell.top * sy)
            val bounds = Size(cell.width * sx, cell.height * sy)
            drawRoundRect(color, origin, bounds, CornerRadius(7f * sx))
            if (key.action == DeckAction.PAD && key.mouseButton == null) {
                drawRoundRect(theme.padEdge, origin, bounds, CornerRadius(7f * sx),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
            }
        }
    }
}
