package io.todu.sremote

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val panelLight = Color(0xffeff5ff)
private val panelMuted = Color(0xffbac9dd)
private val panelBed = Color(0xff1c2b41)

@Composable
internal fun LiveResolutionPanel(
    actual: Pair<Int, Int>?,
    applied: LiveResolution,
    canEdit: Boolean,
    busy: Boolean,
    note: String?,
    modifier: Modifier = Modifier,
    fill: AdaptiveFill = AdaptiveFill.OFF,
    onApply: (LiveResolution) -> Unit,
) {
    val manual = applied as? LiveResolution.Manual
    var auto by remember(applied) { mutableStateOf(manual == null) }
    var w by
        remember(applied) { mutableStateOf((manual?.width ?: actual?.first)?.toString().orEmpty()) }
    var h by
        remember(applied) {
            mutableStateOf((manual?.height ?: actual?.second)?.toString().orEmpty())
        }
    var ratio by remember(applied) { mutableStateOf(manual?.ratio) }
    var hasManualDraft by remember(applied) { mutableStateOf(manual != null) }
    var editedSinceResult by remember(applied, note, busy) { mutableStateOf(false) }
    val allowed = canEdit && !busy
    val wInt = w.toIntOrNull()
    val hInt = h.toIntOrNull()
    val invalid = if (auto) null else manualSizeError(wInt, hInt, fill)
    val apply: () -> Unit = {
        if (allowed && invalid == null) {
            val draft =
                if (auto) LiveResolution.Automatic else LiveResolution.Manual(wInt ?: 1600, hInt ?: 900, ratio)
            onApply(draft)
        }
    }

    val locked = ratio != null && !auto
    val shape = RoundedCornerShape(10.dp)
    val fontExpansion = LocalDensity.current.fontScale.coerceIn(1f, 1.8f)
    Column(modifier.fillMaxWidth().padding(horizontal = 3.dp)) {
        Row(
            Modifier.fillMaxWidth().height(21.dp * fontExpansion),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SIcon("monitor", null, panelMuted, 14)
            Spacer(Modifier.width(6.dp))
            Text(
                "远端分辨率",
                color = panelMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                actual?.let { "${it.first} × ${it.second}" } ?: "—",
                color = panelLight,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
        Row(
            Modifier.fillMaxWidth()
                .padding(top = 3.dp)
                .height(34.dp * fontExpansion)
                .clip(shape)
                .background(panelBed)
                .border(.7.dp, Color(0xff344a64), shape)
                .padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (fill != AdaptiveFill.HEIGHT) ResolutionInput(
                "宽度",
                if (auto) actual?.first?.toString().orEmpty() else w,
                allowed && !auto,
                Modifier.weight(1f),
                apply,
            ) { text ->
                editedSinceResult = true
                w = text
                if (fill == AdaptiveFill.OFF) ratio?.let { original ->
                    h =
                        w.toIntOrNull()
                            ?.takeIf { it > 0 }
                            ?.let(original::heightAt)
                            ?.toString()
                            .orEmpty()
                }
            }
            val lockEnabled = allowed && !auto && (locked || (wInt ?: 0) > 0 && (hInt ?: 0) > 0)
            if (fill == AdaptiveFill.OFF) Box(
                Modifier.size(28.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (locked) Color(0xff2c4c72) else Color(0xff25384f))
                    .clickable(
                        enabled = lockEnabled,
                        role = Role.Button,
                        onClick = {
                            editedSinceResult = true
                            ratio =
                                if (locked) null
                                else if (wInt != null && hInt != null && wInt > 0 && hInt > 0)
                                    ResolutionRatio(wInt, hInt)
                                else null
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                SIcon(
                    if (locked) "lock" else "lockopen",
                    if (locked) "解锁宽高比" else "锁定宽高比",
                    if (locked) Color(0xffd7e9ff)
                    else if (lockEnabled) panelMuted else panelMuted.copy(alpha = .52f),
                    15,
                )
            }
            if (fill != AdaptiveFill.WIDTH) ResolutionInput(
                "高度",
                if (auto) actual?.second?.toString().orEmpty() else h,
                allowed && !auto && (!locked || fill == AdaptiveFill.HEIGHT),
                Modifier.weight(1f),
                apply,
            ) {
                editedSinceResult = true
                h = it
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp).height(28.dp * fontExpansion),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val pill = RoundedCornerShape(7.dp)
            Row(
                Modifier.clip(pill)
                    .background(Color(0xff101a2b))
                    .border(.75.dp, Color(0xff263a53), pill)
                    .selectableGroup()
                    .padding(2.dp)
            ) {
                listOf(true, false).forEach { isAuto ->
                    Box(
                        Modifier.width(44.dp)
                            .height(23.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(
                                if (auto == isAuto) Color(0xff294260) else Color.Transparent
                            )
                            .selectable(
                                selected = auto == isAuto,
                                enabled = allowed,
                                role = Role.Tab,
                                onClick = {
                                    if (!isAuto && !hasManualDraft) {
                                        w = (actual?.first ?: w.toIntOrNull())?.toString().orEmpty()
                                        h =
                                            (actual?.second ?: h.toIntOrNull())
                                                ?.toString()
                                                .orEmpty()
                                        hasManualDraft = true
                                    }
                                    if (auto != isAuto) editedSinceResult = true
                                    auto = isAuto
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (isAuto) "自动" else "手动",
                            color = if (auto == isAuto) panelLight else panelMuted,
                            fontSize = 10.sp,
                            lineHeight = 13.sp,
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            val ready = allowed && invalid == null
            Box(
                Modifier.size(width = 50.dp, height = 27.dp)
                    .clip(pill)
                    .background(if (ready) Color(0xff28466a) else panelBed)
                    .clickable(enabled = ready, role = Role.Button, onClick = apply),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "应用",
                    color = if (ready) Color(0xffd7e9ff) else panelMuted.copy(alpha = .55f),
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        val message =
            when {
                busy -> "等待远端确认…"
                !auto && invalid != null -> invalid
                editedSinceResult -> null
                else -> note
            }
        if (!message.isNullOrBlank())
            Text(
                message,
                modifier = Modifier.padding(top = 4.dp),
                fontSize = 10.sp,
                lineHeight = 13.sp,
                color = panelMuted,
            )
    }
}

@Composable
private fun ResolutionInput(
    label: String,
    value: String,
    editable: Boolean,
    modifier: Modifier,
    done: () -> Unit,
    change: (String) -> Unit,
) {
    BasicTextField(
        value,
        { change(it.filter { c -> c in '0'..'9' }.take(6)) },
        modifier.semantics { contentDescription = label },
        readOnly = !editable,
        singleLine = true,
        textStyle =
            TextStyle(
                color = if (editable) panelLight else panelMuted,
                fontSize = 15.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            ),
        cursorBrush = SolidColor(Color(0xffb8d8ff)),
        keyboardOptions =
            KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { done() }),
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (value.isEmpty())
                    Text("—", color = panelMuted, fontSize = 14.sp, lineHeight = 18.sp)
                inner()
            }
        },
    )
}
