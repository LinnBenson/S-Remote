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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun SRemote(session: RdpSession, fold: android.graphics.Rect?, requestMic: () -> Unit) {
    val context = LocalContext.current

    val state = remember(session) { ComputerState(context, session.retainedProfile()) }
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
    SessionScreen(
        session,
        fold,
        candidate?.initialZoom ?: 1f,
        candidate?.adaptiveFill ?: AdaptiveFill.OFF,
        layout,
        device?.keyboardHeights?.get(layout) ?: device?.keyboardFraction,
        initialFn = candidate?.keyboardFn ?: false,
        keyboardSettings = keyboardSettings,
        saveKeyboardFraction = { fraction ->
            storeSessionPreference {
                it.copy(keyboardHeights = it.keyboardHeights + (layout to fraction))
            }
        },
        saveKeyboardFn = { enabled -> storeSessionPreference { it.copy(keyboardFn = enabled) } },
        saveLiveResolution = { choice -> storeSessionPreference(choice::update) },
        start = { w, h ->
            val p = candidate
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
    val back: () -> Unit = {
        screen =
            when (screen) {
                "resolution",
                "quality",
                "clipboard",
                "sound" -> "edit"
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
        if (screen == "home") {
            ComputerList(devices, ::edit, ::selectComputer, ::saveOrder)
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
                        keyboardSettings,
                        ::updateKeyboard,
                        chooseTheme = { screen = "keyboardTheme" },
                        about = { screen = "about" },
                    )
                "keyboardTheme" -> KeyboardThemePicker(keyboardSettings.theme) { theme ->
                    updateKeyboard(keyboardSettings.copy(theme = theme))
                }
                "sound" -> AudioSettings(editing, { editing = it })
                else -> AboutPage()
            }
        }
    }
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
private fun ColumnScope.AboutPage() {
    var license by remember { mutableStateOf<String?>(null) }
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
        Setting("协议", "RDP", "monitor")
        DividerLine()
        Setting("开源许可", null, "info") {
            license = "FreeRDP：Apache-2.0；JNI Java 适配：MPL-2.0；Lucide：ISC。许可全文随项目源代码发布。"
        }
    }
    license?.let { Note(it) }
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
        Credentials(candidate!!.username, onCancel = { candidate = null }) { u, p ->
            auth = u to p
            screen = "session"
        }
    }
    if (screen == "session" && reenterAuth)
        Credentials(candidate?.username.orEmpty(), onCancel = { reenterAuth = false }) { u, p ->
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
