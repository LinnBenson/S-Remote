package io.todu.sremote

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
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
    initialZoom: Float,
    adaptiveFill: AdaptiveFill,
    layout: KeyboardViewport,
    keyboardFraction: Float?,
    initialFn: Boolean,
    keyboardSettings: KeyboardSettings,
    saveZoom: (Float) -> Unit,
    saveKeyboardFraction: (Float) -> Unit,
    saveKeyboardFn: (Boolean) -> Unit,
    saveLiveResolution: (LiveResolution) -> Unit,
    start: (Int, Int) -> Unit,
    exit: () -> Unit,
    onCredentials: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val currentResolution by session.liveResolution.collectAsState()
    val visible by session.visibility.collectAsState()
    val resolving by session.liveResizeBusy.collectAsState()
    val fitting = adaptiveFill != AdaptiveFill.OFF
    val autoResize = fitting || currentResolution == LiveResolution.Automatic
    var stableViewport by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var resolutionNote by remember { mutableStateOf<String?>(null) }
    DisposableEffect(context) {
        val window = (context as? Activity)?.window
        val ctl = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        ctl?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { ctl?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    val imm = remember {
        context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    }
    val state by session.state.collectAsState()
    val inputEpoch by session.inputEpoch.collectAsState()
    val error by session.error.collectAsState()
    val negotiated by session.negotiated.collectAsState()
    val resolution by session.remoteResolution.collectAsState()

    var mouse by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    var showZooms by remember { mutableStateOf(false) }
    val toggleMenu: () -> Unit = {
        showZooms = false
        open = !open
    }
    var deck by remember { mutableStateOf(true) }
    var fn by remember { mutableStateOf(initialFn) }
    var resizingDivider by remember(layout) { mutableStateOf(false) }
    var dividerFraction by remember(layout) { mutableStateOf(keyboardFraction) }
    var desktop by remember { mutableStateOf<DesktopView?>(null) }
    LaunchedEffect(layout, inputEpoch, desktop) {
        desktop?.resetInput()
    }
    var zoom by remember(layout) { mutableFloatStateOf(initialZoom) }
    LaunchedEffect(layout, desktop) { desktop?.resetZoom(zoom) }
    var started by remember { mutableStateOf(false) }
    var originY by remember { mutableFloatStateOf(0f) }
    var readyIme by remember { mutableStateOf(false) }
    var wasImeVisible by remember { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible
    val systemIme = imeVisible || readyIme

    fun hideSystemKeyboard() {
        readyIme = false
        desktop?.let { view ->
            // 保持编辑器有效直到窗口确认输入法已收起。
            val controller = (context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, view) }
            if (controller != null) controller.hide(WindowInsetsCompat.Type.ime())
            else imm.hideSoftInputFromWindow(view.windowToken, 0)
            if (!imeVisible) view.imeEnabled = false
        }
    }

    fun toggleSystemKeyboard() {
        open = false
        val showing = desktop?.let {
            ViewCompat.getRootWindowInsets(it)?.isVisible(WindowInsetsCompat.Type.ime())
        } == true
        if (showing || systemIme) {
            hideSystemKeyboard()
            return
        }
        deck = false
        readyIme = true
        session.releaseKeys()
        desktop?.let { v ->
            v.imeEnabled = true
            v.requestFocus()
            v.post {
                // 快速再次点击或离开会话时，丢弃尚未执行的弹出请求。
                if (!v.imeEnabled || !v.isAttachedToWindow) return@post
                imm.restartInput(v)
                val controller = (context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, v) }
                if (controller != null) controller.show(WindowInsetsCompat.Type.ime())
                else imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    BackHandler {
        if (open && showZooms) showZooms = false
        else if (open) open = false
        else if (systemIme) hideSystemKeyboard()
        else if (deck) {
            deck = false
            session.releaseKeys()
        } else exit()
    }
    LaunchedEffect(imeVisible) {
        if (imeVisible) wasImeVisible = true
        else if (wasImeVisible) {
            readyIme = false
            wasImeVisible = false
            desktop?.imeEnabled = false
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(dark)
            .imePadding()
            .onGloballyPositioned { originY = it.positionInWindow().y }
    ) {
        val h = maxHeight
        val foldHeight =
            fold?.let { with(density) { (it.top - originY).toDp() } }?.coerceIn(h * .25f, h * .73f)
        val actualFraction =
            dividerFraction
                ?: foldHeight?.let { (1 - it.value / h.value).coerceIn(.27f, .65f) }
                ?: .43f
        val showDeck = deck && !systemIme
        val panelHeight = if (showDeck) (h * actualFraction).coerceIn(h * .26f, h * .66f) else 0.dp
        val divider = if (showDeck) 14.dp else 0.dp
        val viewW = with(density) { maxWidth.roundToPx() }
        val totalPx = with(density) { h.roundToPx() }
        val dividerPx = with(density) { divider.roundToPx() }
        val viewH = totalPx - dividerPx - with(density) { panelHeight.roundToPx() }
        SideEffect { if ((fitting || !systemIme) && viewW > 0 && viewH > 0) stableViewport = viewW to viewH }
        val source = if (state == LinkState.CONNECTED) resolution else null
        LaunchedEffect(h, maxWidth, state) {
            if (!started && state == LinkState.CLOSED && h > 0.dp && maxWidth > 0.dp) {
                start(viewW, viewH)
                started = true
            }
        }
        LaunchedEffect(
            layout, viewW, viewH, visible, state, resizingDivider, systemIme, autoResize, resolving
        ) {
            if (
                visible && state == LinkState.CONNECTED &&
                    !resizingDivider &&
                    (fitting || !systemIme) &&
                    autoResize &&
                    !resolving &&
                    viewW > 0 &&
                    viewH > 0
            ) {
                // 连接成功后，显示控制通道可能仍在协商。
                delay(350)
                repeat(3) { attempt ->
                    if (session.resizeAutomaticDesktop(viewW, viewH)) return@LaunchedEffect
                    if (attempt < 2) delay(500L * (attempt + 1))
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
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
                        v.session = session
                        v.relativeMode = mouse
                        v.deckVisible = showDeck
                        v.keepScreenOn = keyboardSettings.keepAwake && visible && state == LinkState.CONNECTED
                        v.onZoom = {
                            zoom = it
                            saveZoom(it)
                        }
                        v.showEntireAtBase = fitting || (!showDeck && autoResize)
                        v.postInvalidateOnAnimation()
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                // 远端更新只刷新桌面，悬浮菜单和键盘不需要订阅帧序号。
                LaunchedEffect(session, desktop) {
                    val view = desktop ?: return@LaunchedEffect
                    session.drawVersion.collect { view.postInvalidateOnAnimation() }
                }
                // 桌面和触摸坐标共用完整视口，只有本地控件避让挖孔和系统栏。
                val controlInsets = if (showDeck) {
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
                } else {
                    WindowInsets.safeDrawing
                }
                BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(controlInsets)) {
                    SessionMenu(open, showDeck, systemIme, toggleMenu, ::toggleSystemKeyboard) {
                        if (showZooms) {
                            ZoomChoices(zoom, { showZooms = false }) { level ->
                                zoom = level
                                desktop?.resetZoom(level)
                                saveZoom(level)
                                showZooms = false
                                open = false
                            }
                        } else {
                            LiveResolutionPanel(
                                actual = source,
                                applied = currentResolution,
                                canEdit = state == LinkState.CONNECTED,
                                busy = resolving,
                                note = resolutionNote,
                            ) { choice ->
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                resolutionNote = null
                                scope.launch {
                                    when (session.changeResolution(choice, stableViewport)) {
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
                            InputModes(mouse) { mouse = it }
                            MenuItem(
                                if (showDeck) "收起自绘键盘" else "展开自绘键盘",
                                if (showDeck) "chevrondown" else "keyboard",
                            ) {
                                if (systemIme) hideSystemKeyboard()
                                deck = !showDeck
                                open = false
                                session.releaseKeys()
                            }
                            MenuItem(if (systemIme) "收起系统键盘" else "弹出系统键盘", "keyboard", ::toggleSystemKeyboard)
                            MenuItem("本地缩放  ${zoomLevelLabel((zoom*100).toInt()/100f)}", "expand") {
                                showZooms = true
                            }
                            MenuItem("断开连接", "x", exit)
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
                key(layout) {
                    SessionKeyboard(
                        session,
                        inputEpoch,
                        state == LinkState.CONNECTED,
                        panelHeight,
                        keyboardSettings,
                        fn,
                        {
                            fn = !fn
                            saveKeyboardFn(fn)
                        },
                        open,
                        toggleMenu,
                    )
                }
            }
        }
    }
}
