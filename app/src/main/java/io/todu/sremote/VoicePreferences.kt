package io.todu.sremote

import android.content.Context
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.*

internal class VoiceOptions(context: Context) {
    val prefs = context.getSharedPreferences("voice", Context.MODE_PRIVATE)
    val secrets = PasswordStore(context)
    val enabled get() = prefs.getBoolean("enabled", false)
    val confirm get() = prefs.getBoolean("confirm", true)
    val batch get() = prefs.getBoolean("batch", false)
    val language get() = prefs.getString("language", "").orEmpty()
    val cleanup get() = prefs.getBoolean("cleanup", false)
}

@Composable
internal fun VoicePreferences() {
    val context = LocalContext.current
    val options = remember { VoiceOptions(context) }
    val prefs = options.prefs
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(options.enabled) }
    var confirm by remember { mutableStateOf(options.confirm) }
    var cleanup by remember { mutableStateOf(options.cleanup) }
    var batch by remember { mutableStateOf(options.batch) }
    var language by remember { mutableStateOf(options.language) }
    var configured by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    LaunchedEffect(options) {
        configured = withContext(Dispatchers.IO) { !options.secrets.readVoiceKey().isNullOrBlank() }
    }
    GroupName("语音输入")
    Group {
        ToggleRow("语音输入", enabled, "mic") {
            if (it && !configured) edit = true
            else {
                enabled = it
                prefs.edit().putBoolean("enabled", it).apply()
            }
        }
        DividerLine()
        Setting("xAI API Key", if (configured) "已设置" else "未设置", "lock") { edit = true }
        if (enabled) {
            DividerLine()
            val modes = listOf("流式识别", "结束识别")
            Choice("识别方式", if (batch) modes.last() else modes.first(), "mic", modes, listOf(false, true)) {
                batch = it
                prefs.edit().putBoolean("batch", it).apply()
            }
            val languages = mapOf("" to "自动", "zh" to "中文", "en" to "英语", "ja" to "日语")
            DividerLine()
            Choice("识别语言", languages[language] ?: "自动", "globe", languages.values.toList(), languages.keys.toList()) {
                language = it
                prefs.edit().putString("language", it).apply()
            }
            DividerLine()
            ToggleRow("智能整理", cleanup, "sliders") {
                cleanup = it
                prefs.edit().putBoolean("cleanup", it).apply()
            }
            DividerLine()
            ToggleRow("单击录音后确认", confirm, "check") {
                confirm = it
                prefs.edit().putBoolean("confirm", it).apply()
            }
        }
    }
    if (edit) {
        var value by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        fun save(key: String) {
            busy = true
            scope.launch {
                val ok = withContext(Dispatchers.IO) { options.secrets.saveVoiceKey(key) }
                busy = false
                failed = !ok
                if (ok) {
                    configured = key.isNotEmpty()
                    enabled = configured
                    prefs.edit().putBoolean("enabled", enabled).apply()
                    edit = false
                }
            }
        }
        AlertDialog(
            onDismissRequest = { if (!busy) edit = false },
            title = { Text("xAI API Key") },
            text = {
                androidx.compose.foundation.layout.Column {
                    OutlinedTextField(value, { value = it }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), isError = failed)
                    if (failed) Text("密钥保存失败")
                    Text("录音将按所选方式发送至 xAI 转写，可能产生费用。")
                    if (configured) TextButton({ save("") }, enabled = !busy) { Text("移除密钥") }
                }
            },
            confirmButton = {
                TextButton({ save(value.trim()) }, enabled = !busy && value.isNotBlank()) { Text("保存并启用") }
            },
            dismissButton = { TextButton({ edit = false }, enabled = !busy) { Text("取消") } },
        )
    }
}
