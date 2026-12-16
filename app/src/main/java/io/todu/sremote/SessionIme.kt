package io.todu.sremote

import androidx.activity.compose.LocalActivity
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.delay

internal data class SessionImeState(
    val insets: WindowInsets,
    val visible: Boolean,
    val pinned: Boolean = false,
)

/** 悬浮输入法也会带出导航栏。只过滤这段占位，停靠键盘仍使用完整高度。 */
private class DesktopImeInsets(
    private val ime: WindowInsets,
    private val navigation: WindowInsets,
) : WindowInsets by ime {
    override fun getBottom(density: Density): Int = with(density) {
        // 全屏切换时导航栏可能暂时上报 0，部分输入法还会保留底部工具条。
        val bar = maxOf(64.dp.roundToPx(), navigation.getBottom(this) + 8.dp.roundToPx())
        val height = ime.getBottom(this)
        if (height <= bar) 0 else height
    }
}

/** 编辑条跟随实时键盘高度，桌面保留打开前的键盘占位，直到输入法切换动画结束。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberSessionIme(voice: VoiceInput, editing: Boolean): SessionImeState {
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val bars = WindowInsets.navigationBars
    val stableBars = WindowInsets.navigationBarsIgnoringVisibility
    val live = remember(ime, bars, stableBars) {
        DesktopImeInsets(ime.only(WindowInsetsSides.Bottom), bars.union(stableBars))
    }
    val visible = WindowInsets.isImeVisible
    val currentVisible by rememberUpdatedState(visible)
    var saved by remember(voice) { mutableStateOf<SessionImeState?>(null) }
    val pinned = if (editing) remember(voice) {
        saved ?: SessionImeState(WindowInsets(bottom = live.getBottom(density)), visible, pinned = true)
    } else saved
    LaunchedEffect(voice, editing) {
        if (editing) {
            saved = pinned
        } else if (pinned != null) {
            // 输入法切换、旋转等情况可能改变最终高度，避免一直锁住视口。
            withTimeoutOrNull(900) {
                withFrameNanos { }
                // 悬浮键盘和隐藏状态的占位都是零，还需等待可见状态恢复。
                snapshotFlow {
                    currentVisible == pinned.visible && live.getBottom(density) == pinned.insets.getBottom(density)
                }.first { it }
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
            if (view.isAttachedToWindow && view.isFocused && view.imeEnabled && session.state.value == LinkState.CONNECTED) {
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
