package io.todu.sremote

import androidx.activity.compose.LocalActivity
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.delay

internal data class SessionImeState(val insets: WindowInsets, val visible: Boolean)

/** 编辑框使用独立窗口，桌面保留打开前的键盘占位，直到输入法切换动画结束。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberSessionIme(voice: VoiceInput, editing: Boolean): SessionImeState {
    val density = LocalDensity.current
    val live = WindowInsets.ime
    val visible = WindowInsets.isImeVisible
    var saved by remember(voice) { mutableStateOf<SessionImeState?>(null) }
    val pinned = if (editing) remember(voice) {
        saved ?: SessionImeState(WindowInsets(bottom = live.getBottom(density)), visible)
    } else saved
    LaunchedEffect(voice, editing) {
        if (editing) {
            saved = pinned
        } else if (pinned != null) {
            // 输入法切换、旋转等情况可能改变最终高度，避免一直锁住视口。
            withTimeoutOrNull(900) {
                withFrameNanos { }
                snapshotFlow { live.getBottom(density) }.first { it == pinned.insets.getBottom(density) }
            }
            saved = null
        }
    }
    return pinned ?: remember(live, visible) { SessionImeState(live, visible) }
}

/** 输入法只绑定到可见且已连接的远程桌面。退出、断线和切换布局时不改写用户偏好。 */
@Composable
internal fun SessionIme(
    session: RdpSession,
    desktop: DesktopView?,
    layout: KeyboardViewport,
    mode: KeyboardMode,
    state: LinkState,
    visible: Boolean,
    imeVisible: Boolean,
    setMode: (KeyboardMode) -> Unit,
) {
    val view = desktop ?: return
    val window = LocalActivity.current?.window ?: return
    if (!visible || state != LinkState.CONNECTED || mode != KeyboardMode.SYSTEM) return

    DisposableEffect(view, window, session) {
        val controller = WindowCompat.getInsetsController(window, view)
        val imm = view.context.getSystemService(InputMethodManager::class.java)
        view.imeEnabled = true
        view.requestFocus()
        val show = Runnable {
            if (view.isAttachedToWindow && view.imeEnabled && session.state.value == LinkState.CONNECTED) {
                imm.restartInput(view)
                controller.show(WindowInsetsCompat.Type.ime())
            }
        }
        view.post(show)
        onDispose {
            view.removeCallbacks(show)
            // 桌面可能已被移除，使用仍附着在窗口上的根视图收起输入法。
            WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
            view.imeEnabled = false
            view.clearFocus()
        }
    }

    // 只记录本布局真正弹出后的手动收起，过滤旋转和折叠过程中的短暂消失。
    var appeared by remember(layout, view) { mutableStateOf(false) }
    LaunchedEffect(layout, view, imeVisible) {
        if (imeVisible) appeared = true
        else if (appeared) {
            delay(250)
            if (view.hasWindowFocus() && session.state.value == LinkState.CONNECTED &&
                session.visibility.value && view.imeEnabled
            ) setMode(KeyboardMode.HIDDEN)
        }
    }
}
