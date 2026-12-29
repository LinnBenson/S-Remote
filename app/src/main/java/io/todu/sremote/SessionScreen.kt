package io.todu.sremote

import androidx.activity.compose.LocalActivity
import android.graphics.Rect
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SessionScreen(
    session: RdpSession,
    fold: Rect?,
    vnc: Boolean,
    resizeEnabled: Boolean,
    initialZoom: Float,
    adaptiveFill: AdaptiveFill,
    currentResolution: LiveResolution,
    layoutSpecific: Boolean,
    layout: KeyboardViewport,
    keyboardFraction: Float?,
    mouse: Boolean,
    onMouseModeChange: (Boolean) -> Unit,
    keyboardMode: KeyboardMode,
    setKeyboardMode: (KeyboardMode) -> Unit,
    initialFn: Boolean,
    keyboardSettings: KeyboardSettings,
    remoteScale: Int?,
    saveRemoteScale: (Int?) -> Unit,
    saveZoom: (Float) -> Unit,
    saveKeyboardFraction: (Float) -> Unit,
    saveKeyboardFn: (Boolean) -> Unit,
    saveLiveResolution: (LiveResolution) -> Unit,
    start: (Int, Int) -> Unit,
    exit: () -> Unit,
    onCredentials: () -> Unit,
) {
    val window = LocalActivity.current?.window
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val visible by session.visibility.collectAsState()
    val resolving by session.liveResizeBusy.collectAsState()
    val vncResizable by session.vncResizable.collectAsState()
    val fitting = resizeEnabled && adaptiveFill != AdaptiveFill.OFF
    val autoResize = resizeEnabled && (fitting || currentResolution == LiveResolution.Automatic)
    var resolutionNote by remember(layout) { mutableStateOf<String?>(null) }
    DisposableEffect(window) {
        val ctl = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        ctl?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { ctl?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    val state by session.state.collectAsState()
    val inputEpoch by session.inputEpoch.collectAsState()
    val (voice, startVoice) = rememberVoiceInput(session, inputEpoch, state == LinkState.CONNECTED)
    val error by session.error.collectAsState()
    val negotiated by session.negotiated.collectAsState()
    val resolution by session.remoteResolution.collectAsState()

    var open by remember { mutableStateOf(false) }
    val toggleMenu: () -> Unit = {
        open = !open
    }
    var fn by remember { mutableStateOf(initialFn) }
    var resizingDivider by remember(layout) { mutableStateOf(false) }
    var dividerFraction by remember(layout) { mutableStateOf(keyboardFraction) }
    var desktop by remember { mutableStateOf<DesktopView?>(null) }
    LaunchedEffect(layout, mouse, inputEpoch, desktop, visible) {
        desktop?.resetInput()
    }
    var zoom by remember(layout) { mutableFloatStateOf(initialZoom) }
    LaunchedEffect(layout, desktop) { desktop?.resetZoom(zoom) }
    var started by remember { mutableStateOf(false) }
    var originY by remember { mutableFloatStateOf(0f) }
    val deckExpanded = keyboardMode == KeyboardMode.DECK
    var typing by remember(session, inputEpoch, state) { mutableStateOf(false) }
    val lan = session.lan
    val client = lan.peer
    if (client != null && visible && state == LinkState.CONNECTED && !typing) {
        // 手机显示录音浮条时仍要接收网页的松手和取消。
        val beginVoice by rememberUpdatedState(startVoice)
        DisposableEffect(client, inputEpoch, keyboardSettings, layout, mouse) {
            val remoteVoice = LanVoice(voice) {
                open = false
                beginVoice()
            }
            val deck = LanDeck(session, client, keyboardSettings, inputEpoch, fn, vnc, remoteVoice, toggleMenu)
            lan.attach(client, deck)
            onDispose { if (lan.deck === deck) lan.detach() }
        }
        LaunchedEffect(client, inputEpoch, keyboardSettings, layout, voice.stage, voice.autoProcessing) {
            lan.deck?.syncVoice()
        }
        val caps by session.capsLocked.collectAsState()
        LaunchedEffect(client, caps) { client.offer("caps " + if (caps) "1" else "0") }
    }
    val ime = rememberSessionIme(voice, typing || voice.editing)
    val imeVisible = ime.visible
    val systemSelected = keyboardMode == KeyboardMode.SYSTEM
    val systemIme = systemSelected || imeVisible
    key(inputEpoch) {
        SessionIme(session, desktop, layout, keyboardMode, state, visible, imeVisible, setKeyboardMode)
    }

    fun selectKeyboard(mode: KeyboardMode) {
        open = false
        lan.deck?.cancel()
        session.releaseKeys()
        setKeyboardMode(mode)
    }

    // 显式捕获目标模式。局部函数引用可能判等，导致悬浮按钮一直执行第一次的操作。
    val targetMode = if (systemSelected) KeyboardMode.HIDDEN else KeyboardMode.SYSTEM
    val toggleSystemKeyboard: () -> Unit = { selectKeyboard(targetMode) }

    BackHandler {
        if (open) open = false
        else if (systemIme || deckExpanded) selectKeyboard(KeyboardMode.HIDDEN)
        else exit()
    }
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(dark)
            .windowInsetsPadding(ime.insets)
            .onGloballyPositioned { originY = it.positionInWindow().y }
    ) {
        val h = maxHeight
        val foldHeight =
            fold?.let { with(density) { (it.top - originY).toDp() } }?.coerceIn(h * .25f, h * .73f)
        val actualFraction =
            dividerFraction
                ?: foldHeight?.let { (1 - it.value / h.value).coerceIn(.27f, .65f) }
                ?: .43f
        // 临时遮挡不写入偏好，只保存用户主动切换的状态。
        val showDeck = deckExpanded && !systemIme
        val panelHeight = if (showDeck) (h * actualFraction).coerceIn(h * .26f, h * .66f) else 0.dp
        val divider = if (showDeck) 14.dp else 0.dp
        val viewW = with(density) { maxWidth.roundToPx() }
        val totalPx = with(density) { h.roundToPx() }
        val dividerPx = with(density) { divider.roundToPx() }
        val viewH = totalPx - dividerPx - with(density) { panelHeight.roundToPx() }
        // 输入焦点和桌面占位分开判断。悬浮键盘仍可输入，但不改变远端尺寸。
        val keyboardHeight = ime.insets.getBottom(density)
        val dockedIme = keyboardHeight > 0
        // 关闭自适应时还原系统键盘占用的高度。首次在横屏打开菜单也能切回自动。
        val resizeH = if (!fitting && dockedIme && foldHeight == null) viewH + keyboardHeight else viewH
        val source = if (state == LinkState.CONNECTED) resolution else null
        var scaleUnavailable by remember(layout, remoteScale, state) { mutableStateOf(false) }
        if (!vnc) {
            // 倍率按布局恢复，与是否动态调整分辨率无关。
            SideEffect { session.requestedScale = remoteScale }
            LaunchedEffect(layout, remoteScale, visible, state, resolving, viewW, resizeH, resizingDivider) {
                // 折叠动画和分隔条拖动结束后再校验倍率，避免用过渡尺寸申请第二次切屏。
                if (!visible || state != LinkState.CONNECTED || resolving || resizingDivider ||
                    viewW <= 0 || resizeH <= 0 || !session.needsRemoteScale(remoteScale)) return@LaunchedEffect
                // 同时换屏时优先由尺寸请求携带倍率。
                delay(450)
                repeat(3) { attempt ->
                    if (session.applyRemoteScale()) {
                        scaleUnavailable = false
                        return@LaunchedEffect
                    }
                    if (attempt < 2) delay(500L * (attempt + 1))
                }
                scaleUnavailable = true
            }
        }
        LaunchedEffect(viewW, resizeH, state, layout) {
            if (state == LinkState.FAILED) session.prepareRetry(layout, viewW, resizeH)
            if (!started && state == LinkState.CLOSED && h > 0.dp && maxWidth > 0.dp) {
                start(viewW, resizeH)
                started = true
            }
        }
        LaunchedEffect(
            layout, viewW, resizeH, visible, state, resizingDivider, dockedIme, autoResize,
            resolving, vncResizable, resizeEnabled, layoutSpecific, currentResolution,
        ) {
            if (
                visible && state == LinkState.CONNECTED &&
                    !resizingDivider &&
                    (if (vnc) vncResizable && resizeEnabled && !dockedIme
                     else layoutSpecific || autoResize && (fitting || !dockedIme)) &&
                    !resolving &&
                    viewW > 0 &&
                    resizeH > 0
            ) {
                // 连接成功后，显示控制通道可能仍在协商。
                delay(350)
                repeat(3) { attempt ->
                    if (session.resizeDesktop(viewW, resizeH, layout)) return@LaunchedEffect
                    if (attempt < 2) delay(500L * (attempt + 1))
                }
            }
        }
        // 编辑时隔离临时键盘；其余时间让本地控件继续避让真实导航栏。
        val content = if (ime.pinned) Modifier.consumeWindowInsets(WindowInsets.ime) else Modifier
        Column(Modifier.fillMaxSize().then(content)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    factory = {
                        DesktopView(it).also { v ->
                            v.session = session
                            desktop = v
                            v.resetZoom(zoom)
                        }
                    },
                    update = { v ->
                        val fit = vnc || fitting || (!showDeck && autoResize)
                        val redraw = v.session !== session || v.showEntireAtBase != fit ||
                            v.relativeMode != mouse || v.deckVisible != showDeck ||
                            v.webKeyboardConnected != (client != null)
                        v.session = session
                        v.relativeMode = mouse
                        v.deckVisible = showDeck
                        v.webKeyboardConnected = client != null
                        v.keepScreenOn = keyboardSettings.keepAwake && visible && state == LinkState.CONNECTED
                        v.mouseSettings = keyboardSettings
                        v.showEntireAtBase = fit
                        if (redraw) v.refreshDesktop()
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                LaunchedEffect(desktop, state, resolution) { desktop?.refreshDesktop() }
                // 远端更新只刷新桌面，悬浮菜单和键盘不需要订阅帧序号。
                LaunchedEffect(session, desktop) {
                    val view = desktop ?: return@LaunchedEffect
                    launch { session.cursorVersion.collect { view.refreshCursor() } }
                    session.drawVersion.collect { view.invalidate() }
                }
                // 桌面和触摸坐标共用完整视口，只有本地控件避让挖孔和系统栏。
                val controlInsets = if (showDeck) {
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
                } else {
                    WindowInsets.safeDrawing
                }
                BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(controlInsets)) {
                    if (systemIme && !open) VirtualKeyBadge(desktop)
                    SessionMenu(open, showDeck, toggleMenu, systemSelected, toggleSystemKeyboard,
                        voice, startVoice, keyboardSettings, onDisconnect = exit, onType = { typing = state == LinkState.CONNECTED }) {
                        // 即使两块屏的已保存尺寸相同，也不能沿用另一块屏未提交的输入。
                        if (vnc && !vncResizable) {
                            source?.let { (w, h) ->
                                Text("显示区域  $w × $h", color = androidx.compose.ui.graphics.Color.White)
                            }
                        } else key(layout) {
                            LiveResolutionPanel(
                                actual = source,
                                applied = currentResolution,
                                fill = adaptiveFill,
                                canEdit = state == LinkState.CONNECTED,
                                busy = resolving,
                                note = resolutionNote,
                            ) { choice ->
                                focusManager.clearFocus()
                                if (systemIme) setKeyboardMode(KeyboardMode.HIDDEN)
                                resolutionNote = null
                                val viewport = if (viewW > 0 && resizeH > 0) viewW to resizeH else null
                                scope.launch {
                                    when (session.changeResolution(choice, viewport, layout)) {
                                        LiveResizeResult.APPLIED -> {
                                            saveLiveResolution(choice)
                                            resolutionNote = "已应用"
                                        }
                                        LiveResizeResult.UNAVAILABLE -> resolutionNote = "远端未开放动态调整"
                                        LiveResizeResult.UNCONFIRMED -> resolutionNote = "远端未确认新尺寸"
                                        LiveResizeResult.INVALID -> resolutionNote = "当前尺寸无法应用"
                                    }
                                }
                            }
                        }
                        InputModes(mouse, onMouseModeChange)
                        MenuItem(
                            if (showDeck) "收起自绘键盘" else "展开自绘键盘",
                            "keyboard_deck",
                        ) {
                            selectKeyboard(if (showDeck) KeyboardMode.HIDDEN else KeyboardMode.DECK)
                        }
                        MenuItem(if (systemSelected) "收起系统键盘" else "弹出系统键盘", "keyboard_system", toggleSystemKeyboard)
                        val lanActive = lan.running || lan.starting
                        MenuItem(if (lanActive) "停止局域网键盘" else "运行局域网键盘", "network", lan::toggle)
                        if (lan.error.isNotEmpty()) Text(lan.error, color = androidx.compose.ui.graphics.Color.White)
                        if (state == LinkState.CONNECTED) key(layout) {
                            if (!vnc) RemoteScaleSlider(remoteScale, scaleUnavailable, saveRemoteScale)
                            LocalZoomSlider(zoom, preview = { desktop?.resetZoom(it) }) {
                                zoom = it
                                saveZoom(it)
                            }
                        }
                    }
                    // 小窗口里菜单可能占满视口，关闭菜单后再显示远端提示。
                    if (!open && state == LinkState.CONNECTED) {
                        val notice by session.inputNotice.collectAsState()
                        SessionMessage(negotiated, error, notice)
                    }
                    if (state != LinkState.CONNECTED && !open)
                        ConnectionNotice(
                            state,
                            error,
                            onRetry = { session.retry() },
                            onExit = exit,
                            onCredentials = onCredentials,
                        )
                }
            }
            if (showDeck) {
                KeyboardDivider(
                    layout,
                    divider,
                    totalPx,
                    viewW,
                    dividerPx,
                    actualFraction,
                    fitKeyboardHeightPx(viewW, totalPx, dividerPx, source, zoom, autoResize),
                    { dragging ->
                        resizingDivider = dragging
                        if (!dragging) dividerFraction?.let(saveKeyboardFraction)
                    },
                    { dividerFraction = it },
                )
                key(layout, mouse) {
                    SessionKeyboard(
                        session,
                        inputEpoch,
                        visible && state == LinkState.CONNECTED,
                        panelHeight,
                        keyboardSettings,
                        fn,
                        {
                            fn = !fn
                            saveKeyboardFn(fn)
                        },
                        open,
                        toggleMenu,
                        voice,
                        startVoice,
                    )
                }
            }
        }
        if (typing || voice.editing) {
            SessionTextEditor(
                theme = keyboardSettings.theme,
                initial = if (typing) "" else voice.transcript,
                desktop = desktop,
                keepKeyboard = imeVisible && keyboardMode == KeyboardMode.SYSTEM,
                dismiss = {
                    typing = false
                    voice.editing = false
                },
            ) { text ->
                if (typing) session.inputMessage(text, inputEpoch, fromEditor = true)
                else {
                    voice.transcript = text
                    null
                }
            }
        }
    }
}
