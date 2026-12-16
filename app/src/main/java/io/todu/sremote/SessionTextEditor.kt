package io.todu.sremote

import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged
import kotlinx.coroutines.launch

/** 输入条和桌面共用窗口。提交失败返回提示，保留原文供用户修改。 */
@Composable
internal fun SessionTextEditor(
    theme: KeyboardTheme,
    initial: String,
    desktop: DesktopView?,
    keepKeyboard: Boolean,
    dismiss: () -> Unit,
    submit: suspend (String) -> String?,
) {
    val colors = remember(theme) { VoiceColors(theme, false) }
    val scope = rememberCoroutineScope()
    var field by remember { mutableStateOf<EditText?>(null) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun close() {
        // 先交还焦点再移除输入框，已展开的键盘无需经历隐藏和重开。
        if (keepKeyboard && desktop?.imeEnabled == true) {
            desktop.requestFocus()
        } else {
            field?.let { it.context.getSystemService(InputMethodManager::class.java)
                .hideSoftInputFromWindow(it.windowToken, 0) }
        }
        dismiss()
    }

    fun send() {
        if (sending) return
        val text = field?.text?.toString() ?: return
        if (text.isBlank()) return
        sending = true
        scope.launch {
            error = submit(text)
            sending = false
            if (error != null) return@launch
            // 等待远端粘贴时用户可能继续输入，只移除已提交的前缀。
            val draft = field?.text
            when {
                draft == null || draft.toString() == text -> close()
                draft.startsWith(text) -> draft.delete(0, text.length)
                else -> error = "已发送之前的内容，请核对当前文字"
            }
        }
    }

    BackHandler { if (!sending) close() }
    Box(Modifier.fillMaxSize()) {
        // 拦住桌面点击，避免编辑时改变电脑上的插入位置。
        Box(Modifier.matchParentSize().clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null, onClickLabel = "取消输入",
        ) { if (!sending) close() })
        BoxWithConstraints(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 10.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val gap = if (maxHeight >= 180.dp) 54.dp else 6.dp
            Surface(
                modifier = Modifier.padding(bottom = gap).widthIn(max = 620.dp).fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = theme.letter,
                border = BorderStroke(1.dp, theme.edge),
                shadowElevation = 6.dp,
            ) {
                Column(Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VoiceRoundButton("x", "取消", colors) { if (!sending) close() }
                        AndroidView(
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp, max = 132.dp),
                            factory = { context ->
                                EditText(context).apply {
                                    background = null
                                    setPadding(0, 0, 0, 0)
                                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                                    imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                                        EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                                    textSize = 17f
                                    hint = "输入文字…"
                                    setText(initial)
                                    setSelection(length())
                                    doAfterTextChanged { error = null }
                                    field = this
                                    post {
                                        if (isAttachedToWindow && requestFocus() && !keepKeyboard) {
                                            context.getSystemService(InputMethodManager::class.java)
                                                .showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
                                        }
                                    }
                                }
                            },
                            update = {
                                it.setTextColor(theme.text.toArgb())
                                it.setHintTextColor(theme.hint.toArgb())
                            },
                        )
                        VoiceRoundButton("check", "完成", colors) { send() }
                    }
                    error?.let { Text(it, Modifier.padding(horizontal = 8.dp),
                        color = colors.danger, fontSize = 13.sp) }
                }
            }
        }
    }
}
