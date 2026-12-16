package io.todu.sremote

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit

/** 每次进入会话只读取一次，未设置时沿用系统键盘的直接输入路径。 */
internal fun virtualKeyBindings(context: Context): Map<String, VirtualKey> {
    val prefs = context.getSharedPreferences("virtual_keys", Context.MODE_PRIVATE)
    return buildMap {
        for (key in VirtualKey.entries) {
            val value = prefs.getString(key.name, null)
            if (!value.isNullOrEmpty()) put(value, key)
        }
    }
}

private val singleSymbol = Regex("[\\p{P}\\p{S}]")

@Composable
internal fun VirtualKeySetting() {
    val context = LocalContext.current
    var saved by remember { mutableStateOf(virtualKeyBindings(context)) }
    var open by remember { mutableStateOf(false) }
    Setting(
        "虚拟功能键映射",
        if (saved.isEmpty()) "未设置" else "已设置 ${saved.size} 项",
        "keyboard_system",
        description = "用符号代替 Ctrl、Alt 等键。",
    ) {
        open = true
    }
    if (!open) return
    val fields = remember {
        VirtualKey.entries.map { key -> saved.entries.find { it.value == key }?.key.orEmpty() }
            .toMutableStateList()
    }
    val values = fields.filter { it.isNotEmpty() }
    val error = when {
        values.any { !singleSymbol.matches(it) } -> "每项只能填写一个标点或符号"
        values.distinct().size != values.size -> "不同按键不能使用相同符号"
        else -> null
    }
    SettingsDialog(
        title = "虚拟功能键映射", icon = "keyboard_system", confirm = "保存",
        enabled = error == null, dismiss = { open = false },
        save = {
            context.getSharedPreferences("virtual_keys", Context.MODE_PRIVATE).edit {
                for (key in VirtualKey.entries) {
                    putString(key.name, fields[key.ordinal].ifEmpty { null })
                }
            }
            saved = virtualKeyBindings(context)
            open = false
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            VirtualKey.entries.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (key in pair) {
                        val value = fields[key.ordinal]
                        SettingsInput(
                            value, { fields[key.ordinal] = it }, Modifier.weight(1f),
                            label = key.label,
                            error = value.isNotEmpty() &&
                                (!singleSymbol.matches(value) || values.count { it == value } > 1),
                        )
                    }
                }
            }
        }
        Text(error ?: "仅用于系统键盘直接输入。留空解除绑定，连输两次可输入符号本身。",
            color = if (error == null) muted else MaterialTheme.colorScheme.error,
            fontSize = 13.sp, lineHeight = 20.sp)
    }
}

/** 在桌面左下角显示本地缓存，不参与远程尺寸计算。 */
@Composable
internal fun BoxScope.VirtualKeyBadge(desktop: DesktopView?) {
    val label = desktop?.pendingKeys.orEmpty()
    if (label.isEmpty()) return
    Surface(
        modifier = Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 10.dp),
        shape = RoundedCornerShape(11.dp), color = dark.copy(alpha = .86f),
    ) {
        Text(label, Modifier.padding(horizontal = 12.dp, vertical = 7.dp), color = Color.White, fontSize = 14.sp)
    }
}
