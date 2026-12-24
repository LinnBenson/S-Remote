package io.todu.sremote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

/** 重连时更换输入代次，旧手势不能向新会话发送按键。 */
@Composable
internal fun SessionKeyboard(
    session: RdpSession,
    epoch: Long,
    connected: Boolean,
    panelHeight: Dp,
    keyboardSettings: KeyboardSettings,
    fn: Boolean,
    toggleFn: () -> Unit,
    menuOpen: Boolean,
    onMenuToggle: () -> Unit,
    voice: VoiceInput,
    startVoice: () -> Unit,
) {

    key(epoch) {
        fun current() = epoch == session.inputEpoch.value
        val capsLocked by session.capsLocked.collectAsState()
        RemoteDeck(
            fn,
            connected,
            // 在面板内部留出侧边挖孔和底部导航区，不改变远端分辨率计算。
            Modifier.height(panelHeight)
                .background(keyboardSettings.theme.base)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
                ),
            object : DeckInput.Output {
                override fun key(vk: Int, down: Boolean) = session.deckKey(vk, down, epoch)

                override fun relative(dx: Float, dy: Float) {
                    if (current()) session.relative(dx, dy)
                }

                override fun button(right: Boolean, down: Boolean) {
                    if (current()) session.button(right, down)
                }

                override fun dragButton(right: Boolean, down: Boolean) =
                    current() && session.tryPointerButton(right, down)

                override fun scroll(direction: DeckScroll) {
                    if (current()) session.scrollDeck(direction)
                }

                override fun fn() {
                    toggleFn()
                }

                override fun toggleMenu() = onMenuToggle()
            },
            { session.padAction(it, epoch) },
            keyboardSettings,
            menuOpen,
            capsLocked,
            voice,
            startVoice,
            vnc = session.profile?.vnc == true,
        )
    }
}
