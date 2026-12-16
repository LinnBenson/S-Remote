package io.todu.sremote

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** 输入法展开或横屏时，表单可以滚动，底部操作始终可见。 */
@Composable
internal fun SettingsDialog(
    title: String,
    icon: String,
    confirm: String,
    enabled: Boolean,
    dismiss: () -> Unit,
    save: () -> Unit,
    busy: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = { if (!busy) dismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(18.dp).widthIn(max = 440.dp).fillMaxWidth(),
            shape = RoundedCornerShape(24.dp), color = Color.White,
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(38.dp).background(tint, RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center) {
                            SIcon(icon, color = blue, size = 20)
                        }
                        Text(title, color = ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    }
                    content()
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = dismiss, enabled = !busy,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = paper, contentColor = ink),
                        contentPadding = PaddingValues(8.dp),
                    ) { Text("取消") }
                    Button(
                        onClick = save, enabled = enabled && !busy,
                        modifier = Modifier.weight(1.4f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = blue, contentColor = Color.White,
                            disabledContainerColor = tint, disabledContentColor = muted),
                        contentPadding = PaddingValues(8.dp),
                    ) { Text(confirm) }
                }
            }
        }
    }
}

/** 映射项始终保留键名，密钥项只展示掩码。 */
@Composable
internal fun SettingsInput(
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    error: Boolean = false,
    enabled: Boolean = true,
    fieldWidth: androidx.compose.ui.unit.Dp = 38.dp,
    hint: String = "粘贴或输入密钥",
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(13.dp)
    val secret = label == null
    val edge = when {
        error -> MaterialTheme.colorScheme.error
        focused -> blue
        else -> Color.Transparent
    }
    BasicTextField(
        value, onChange, modifier.fillMaxWidth(), singleLine = true, enabled = enabled,
        interactionSource = source, cursorBrush = SolidColor(blue),
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        textStyle = TextStyle(
            color = if (secret) ink else blue, fontSize = if (secret) 16.sp else 19.sp,
            textAlign = if (secret) TextAlign.Start else TextAlign.Center,
            fontWeight = FontWeight.Medium,
        ),
        decorationBox = { input ->
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                .background(if (focused) tint else paper, shape).border(1.dp, edge, shape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (label != null) Text(label, Modifier.weight(1f), color = ink,
                    fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Box(if (secret) Modifier.fillMaxWidth() else Modifier.width(fieldWidth),
                    contentAlignment = if (secret) Alignment.CenterStart else Alignment.Center) {
                    if (value.isEmpty() && !focused)
                        Text(if (secret) hint else "—", color = muted, fontSize = 14.sp)
                    input()
                }
            }
        },
    )
}
