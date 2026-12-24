package io.todu.sremote

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun SRemote(
    session: RdpSession,
    fold: android.graphics.Rect?,
    shortcut: String?,
    consumeShortcut: () -> Unit,
    requestMic: () -> Unit,
) {
    val context = LocalContext.current

    val state = remember(session) { ComputerState(context, session.retainedProfile()) }
    LaunchedEffect(shortcut) {
        val id = shortcut ?: return@LaunchedEffect
        consumeShortcut()
        val device = state.devices.firstOrNull { it.id == id }
        val message = when {
            device == null -> "这台电脑的配置已删除"
            state.screen == "session" && state.candidate?.id == id -> null
            state.screen == "session" -> "请先断开当前连接"
            state.screen != "home" || state.confirmRemove || state.candidate != null -> "请先返回电脑列表"
            else -> {
                state.selectComputer(device)
                null
            }
        }
        if (message != null) android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
    }
    if (state.screen == "session") state.ActiveSession(session, fold)
    else state.SettingsPages(session, requestMic)
    state.Dialogs(session)
}

@Composable
private fun ComputerState.ActiveSession(session: RdpSession, fold: android.graphics.Rect?) {
    val context = LocalContext.current
    val link by session.state.collectAsState()
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val layout = KeyboardViewport.from(
        config.smallestScreenWidthDp,
        config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE,
    )
    val device = devices.firstOrNull { it.id == candidate?.id } ?: candidate
    val vnc = device?.vnc == true
    val remoteScale = device?.remoteScales?.get(layout).takeUnless { vnc }
    val resize = !vnc || device?.vncResize == true
    val client = session.lan.peer
    var temporaryMode by remember(client, layout) { mutableStateOf(KeyboardMode.HIDDEN) }
    SessionScreen(
        session,
        fold,
        vnc,
        resize,
        device?.zoomByLayout?.get(layout)
            ?: if (device != null && (vnc || device.adaptiveFill == AdaptiveFill.OFF)) device.initialZoom else 1f,
        if (resize) device?.adaptiveFill ?: AdaptiveFill.OFF else AdaptiveFill.OFF,
        device?.takeIf { resize }?.resolutionFor(layout) ?: LiveResolution.Automatic,
        resize && !device?.layoutResolutions.isNullOrEmpty(),
        layout,
        device?.keyboardHeights?.get(layout) ?: device?.keyboardFraction,
        mouse = device?.mouseLayouts?.contains(layout) == true,
        onMouseModeChange = { enabled -> setMouseMode(layout, enabled) },
        keyboardMode = if (client != null) temporaryMode else device?.keyboardModes?.get(layout) ?: KeyboardMode.DECK,
        setKeyboardMode = { mode ->
            if (client != null) temporaryMode = mode
            else storeSessionPreference { it.copy(keyboardModes = it.keyboardModes + (layout to mode)) }
        },
        initialFn = candidate?.keyboardFn ?: false,
        keyboardSettings = keyboardSettings,
        remoteScale = remoteScale,
        saveRemoteScale = { scale ->
            storeSessionPreference {
                val scales = if (scale == null) it.remoteScales - layout else it.remoteScales + (layout to scale)
                it.copy(remoteScales = scales)
            }
        },
        saveZoom = { value ->
            storeSessionPreference { it.copy(zoomByLayout = it.zoomByLayout + (layout to value)) }
        },
        saveKeyboardFraction = { fraction ->
            storeSessionPreference {
                it.copy(keyboardHeights = it.keyboardHeights + (layout to fraction))
            }
        },
        saveKeyboardFn = { enabled -> storeSessionPreference { it.copy(keyboardFn = enabled) } },
        saveLiveResolution = { choice ->
            storeSessionPreference {
                val updated = it.rememberResolution(layout, choice)
                if (vnc) updated.copy(vncResize = true, adaptiveFill = if (resize) it.adaptiveFill else AdaptiveFill.OFF) else updated
            }
        },
        start = { w, h ->
            val p = device
            val key = auth
            if (p != null && key != null && link == LinkState.CLOSED) {
                session.start(
                    p,
                    key.first,
                    key.second,
                    w,
                    h,
                    context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED,
                    layout = layout,
                    remoteScale = remoteScale,
                )
                auth = null
            }
        },
        exit = {
            session.close()
            auth = null
            candidate = null
            reenterAuth = false
            screen = "home"
        },
        onCredentials = {
            session.cancelRecovery()
            reenterAuth = true
        },
    )
}

@Composable
private fun ComputerState.SettingsPages(session: RdpSession, requestMic: () -> Unit) {
    var license by remember { mutableStateOf<LicenseEntry?>(null) }
    val back: () -> Unit = back@{
        if (screen == "licenses" && license != null) {
            license = null
            return@back
        }
        screen =
            when (screen) {
                "resolution",
                "quality",
                "clipboard",
                "sound" -> "edit"
                "licenses" -> "about"
                "about", "keyboardTheme" -> "settings"
                else -> "home"
            }
        if (screen == "home") passwordDraft = ""
        formError = null
    }
    BackHandler(enabled = screen != "home", onBack = back)
    Column(
        Modifier.fillMaxSize().background(paper).safeDrawingPadding().padding(horizontal = 20.dp)
    ) {
        PageHeader(back)
        if (screen == "licenses") {
            LicensePage(license) { license = it }
            return@Column
        }
        if (screen == "home") {
            ComputerSearch()
            formError?.let { Note(it, error = true) }
            val query = search.trim()
            val results = remember(devices, query) {
                if (query.isEmpty()) devices else devices.filter { it.matches(query) }
            }
            ComputerList(
                results, ::edit, ::selectComputer, ::saveOrder, ::duplicate,
                {
                    editing = it
                    confirmRemove = true
                },
                filtered = query.isNotEmpty(),
            )
            return@Column
        }
        if (screen == "edit") formError?.let { Note(it, error = true) }
        // 从子页返回时保留表单位置，新打开的子页从顶部开始。
        val formScroll = key(editing.id) { rememberScrollState() }
        val scroll = if (screen == "edit") formScroll else key(screen) { rememberScrollState() }
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = 24.dp)) {
            when (screen) {
                "edit" -> ComputerForm(requestMic)
                "resolution" -> ResolutionSettings(editing, { editing = it })
                "quality" ->
                    QualitySettings(
                        editing,
                        { editing = it },
                        remember(session) { session.avcAvailable() },
                    )
                "clipboard" -> ClipboardSettings(editing, { editing = it })
                "settings" ->
                    KeyboardPreferences(
                        session.lan,
                        keyboardSettings,
                        ::updateKeyboard,
                        chooseTheme = { screen = "keyboardTheme" },
                        about = { screen = "about" },
                    )
                "keyboardTheme" -> KeyboardThemePicker(keyboardSettings.theme) { theme ->
                    updateKeyboard(keyboardSettings.copy(theme = theme))
                }
                "sound" -> AudioSettings(editing, { editing = it })
                "about" -> AboutPage { screen = "licenses" }
            }
        }
    }
}

@Composable
private fun ComputerState.ComputerSearch() {
    val focus = LocalFocusManager.current
    BackHandler(enabled = search.isNotEmpty()) {
        closeSearch()
        focus.clearFocus()
    }
    OutlinedTextField(
        value = search,
        onValueChange = { search = it },
        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
        shape = RoundedCornerShape(18.dp),
        placeholder = { Text("搜索名称、地址或端口", fontSize = 15.sp) },
        leadingIcon = { SIcon("search", "搜索电脑") },
        trailingIcon = if (search.isEmpty()) null else {
            { IconButton(onClick = ::closeSearch) { SIcon("x", "清空搜索", size = 17) } }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Color.White,
            unfocusedContainerColor = Color.White,
            focusedBorderColor = blue,
            unfocusedBorderColor = Color.Transparent,
            focusedTextColor = ink,
            unfocusedTextColor = ink,
            focusedPlaceholderColor = muted,
            unfocusedPlaceholderColor = muted,
            cursorColor = blue,
        ),
    )
}

@Composable
private fun ComputerState.PageHeader(back: () -> Unit) {
    val title =
        when (screen) {
            "home" -> "S Remote"
            "settings" -> "设置"
            "keyboardTheme" -> "键盘主题"
            "edit" -> if (devices.any { it.id == editing.id }) "编辑电脑" else "添加电脑"
            "resolution" -> "远端分辨率"
            "quality" -> "画面与性能"
            "clipboard" -> "剪贴板"
            "sound" -> "声音播放"
            "licenses" -> "开源许可"
            else -> "关于"
        }
    Row(Modifier.fillMaxWidth().height(68.dp), verticalAlignment = Alignment.CenterVertically) {
        if (screen != "home") {
            IconButton(onClick = back) { SIcon("back", "返回", ink) }
            Spacer(Modifier.width(3.dp))
        }
        Text(
            title,
            fontSize = 25.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
            color = ink,
        )
        when (screen) {
            "home" -> {
                IconTile("settings", "设置") { screen = "settings" }
                Spacer(Modifier.width(8.dp))
                IconTile("plus", "添加电脑") { edit(Computer()) }
            }
            "edit" -> IconTile("check", "保存") { save() }
            "resolution",
            "quality",
            "clipboard",
            "sound" -> IconTile("check", "完成") { back() }
        }
    }
}

@Composable
private fun ColumnScope.AboutPage(onLicenses: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    Spacer(Modifier.height(46.dp))
    Box(
        Modifier.align(Alignment.CenterHorizontally)
            .size(64.dp)
            .background(Color.White, RoundedCornerShape(18.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_app_foreground),
            contentDescription = null,
            modifier = Modifier.requiredSize(96.dp),
        )
    }
    Text(
        "S Remote",
        fontSize = 25.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp),
        color = ink,
    )
    Text(
        "Android 远程桌面",
        fontSize = 13.sp,
        color = muted,
        modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp, bottom = 36.dp),
    )
    Group {
        Setting("版本", BuildConfig.VERSION_NAME, "info")
        DividerLine()
        Setting("源码仓库", icon = "code") {
            try {
                uriHandler.openUri("https://github.com/LinnBenson/S-Remote")
            } catch (_: IllegalArgumentException) {
                android.widget.Toast.makeText(context, "无法打开仓库链接", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        DividerLine()
        Setting("开源许可", null, "info", action = onLicenses)
    }
    Spacer(Modifier.height(14.dp))
    OpenSourceSupport()
}

/** 独立展示开源支持方，和上方的许可入口分开。 */
@Composable
private fun OpenSourceSupport() {
    Group {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_todu),
                contentDescription = null,
                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)),
            )
            Text(
                "Todu.io",
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                color = ink,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Text("开源支持", color = muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun ComputerState.Dialogs(session: RdpSession) {
    val certificate by session.certificate.collectAsState()
    val needsAuth by session.needsAuth.collectAsState()
    if (confirmRemove)
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("删除这台电脑？") },
            text = { Text("只会删除本地保存的配置。") },
            confirmButton = { TextButton(onClick = ::removeComputer) { Text("删除") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("取消") } },
        )
    if (candidate != null && screen != "session") {
        Credentials(candidate!!.username, vnc = candidate!!.vnc, onCancel = { candidate = null }) { u, p ->
            auth = u to p
            screen = "session"
        }
    }
    if (screen == "session" && reenterAuth)
        Credentials(candidate?.username.orEmpty(), vnc = candidate?.vnc == true, onCancel = { reenterAuth = false }) { u, p ->
            reenterAuth = false
            session.retryWithCredentials(u, p)
        }
    else if (needsAuth && screen == "session")
        Credentials(
            candidate?.username.orEmpty(),
            onCancel = { session.answerAuthentication(null, "") },
        ) { u, p ->
            session.answerAuthentication(u, p)
        }
    if (screen == "session") CertificateDialog(certificate, session)
}
