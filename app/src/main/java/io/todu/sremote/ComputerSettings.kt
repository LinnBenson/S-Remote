package io.todu.sremote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun ComputerState.ComputerForm(requestMic: () -> Unit) {
    // 按窗口可用宽度分栏，展开屏与分屏共用同一份编辑草稿。
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 640.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1f)) { ConnectionFields() }
                Column(Modifier.weight(1f)) { DesktopOptions(requestMic) }
            }
        } else {
            Column {
                ConnectionFields()
                DesktopOptions(requestMic)
            }
        }
    }
    devices.firstOrNull { it.id == editing.id }?.let { saved ->
        Spacer(Modifier.height(16.dp))
        Group {
            Setting("添加到手机桌面", icon = "plus") { shortcuts.pin(saved) }
        }
        Spacer(Modifier.height(20.dp))
        TextButton(onClick = { confirmRemove = true }, modifier = Modifier.fillMaxWidth()) {
            Text("删除电脑", color = Color(0xffad342d))
        }
    }
}

@Composable
private fun ComputerState.ConnectionFields() {
    GroupName("电脑")
    Group {
        Choice("协议", if (editing.vnc) "VNC" else "RDP", "monitor",
            listOf("RDP", "VNC"), listOf(false, true)) { vnc ->
            if (editing.vnc != vnc) {
                passwordDraft = ""
                rememberPassword = false
                editing = editing.copy(
                    vnc = vnc, vncResize = false, username = "", port = if (vnc) 5900 else 3389,
                    clipboard = ClipboardMode.OFF, mic = false, audio = AudioMode.OFF,
                )
            }
        }
        DividerLine()
        AppearanceRow(editing) { editing = it }
        DividerLine()
        Field("名称", editing.name) { editing = editing.copy(name = it) }
        DividerLine()
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.weight(1f)) {
                Field("主机地址", editing.host) { editing = editing.copy(host = it) }
            }
            Box(Modifier.width(96.dp)) {
                val port = editing.port.takeIf { it > 0 }?.toString().orEmpty()
                Field("端口", port, KeyboardType.Number) {
                    editing = editing.copy(port = it.toIntOrNull() ?: 0)
                }
            }
        }
    }
    if (editing.vnc) Note("VNC 画面和输入未加密，仅在可信局域网或 VPN 中使用。")
    GroupName("登录")
    Group {
        if (!editing.vnc) {
            Field("用户名", editing.username) { editing = editing.copy(username = it) }
            DividerLine()
        }
        ToggleRow("保存密码", rememberPassword, null) { enabled ->
            rememberPassword = enabled
            if (!enabled) passwordDraft = ""
        }
        if (rememberPassword) {
            DividerLine()
            TextField(
                passwordDraft,
                { passwordDraft = it },
                Modifier.fillMaxWidth(),
                label = { Text(if (editing.vnc) "VNC 密码" else "密码") },
                placeholder = {
                    Text(
                        if (originalCredential == editing.credentialIdentity()) "已保存，留空保留"
                        else "输入密码"
                    )
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                colors =
                    TextFieldDefaults.colors(
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White,
                    ),
            )
        }
    }
}

@Composable
private fun ComputerState.DesktopOptions(requestMic: () -> Unit) {
    GroupName("显示")
    if (editing.vnc) {
        VncDisplayOptions()
        Group {
            Choice("画面刷新", editing.frameRefresh.label, "monitor",
                FrameRefresh.entries.map { it.label }, FrameRefresh.entries) {
                editing = editing.copy(frameRefresh = it)
            }
        }
        GroupName("设备共享")
        Group {
            Setting("剪贴板", clipName(editing.clipboard), "clipboard") { screen = "clipboard" }
        }
        return
    }
    Group {
        Setting("远端分辨率", editing.resolution(), "monitor") { screen = "resolution" }
        DividerLine()
        Setting("画面与性能", icon = "sliders") { screen = "quality" }
    }
    GroupName("设备共享")
    Group {
        Setting("剪贴板", clipName(editing.clipboard), "clipboard") { screen = "clipboard" }
        DividerLine()
        Setting("声音播放", audioName(editing.audio), "volume") { screen = "sound" }
        DividerLine()
        ToggleRow("共享麦克风", editing.mic, "mic") { v ->
            editing = editing.copy(mic = v)
            if (v) requestMic()
        }
    }
}

@Composable
internal fun ResolutionSettings(editing: Computer, update: (Computer) -> Unit) {

    GroupName(if (editing.innerResolution.enabled) "外屏分辨率" else "分辨率")
    ResolutionFields(editing, update)
    Spacer(Modifier.height(12.dp))
    val inner = editing.innerResolution
    Group {
        ToggleRow("单独设置折叠屏分辨率", inner.enabled, "monitor") {
            update(editing.copy(innerResolution = inner.copy(enabled = it)))
        }
    }
    if (inner.enabled) {
        GroupName("内屏分辨率")
        ResolutionFields(editing.forScreen(true)) { update(editing.withInnerSize(it)) }
    }
    Spacer(Modifier.height(12.dp))
    Group {
        Choice(
            "自适应铺满全屏",
            editing.adaptiveFill.label,
            "expand",
            AdaptiveFill.entries.map { it.label },
            AdaptiveFill.entries,
        ) { update(editing.copy(adaptiveFill = it)) }
    }
}

@Composable
private fun ResolutionFields(editing: Computer, update: (Computer) -> Unit) {
    val custom = editing.resolutionIsCustom()
    Group {
        (listOf(null) + resolutionPresets).forEach { pair ->
            RadioRow(
                editing.resolutionPreset(pair).resolution(),
                !custom && editing.width == pair?.first && editing.height == pair?.second,
            ) {
                update(editing.resolutionPreset(pair))
            }
            DividerLine()
        }
        RadioRow("自定义", custom) { update(editing.editCustomResolution()) }
    }
    if (custom) {
        Spacer(Modifier.height(12.dp))
        Group {
            val locked = editing.ratioLock != null
            val fill = editing.adaptiveFill
            Row(
                Modifier.fillMaxWidth().padding(end = if (fill == AdaptiveFill.OFF) 12.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    if (fill != AdaptiveFill.HEIGHT) {
                        Field(
                            "宽度",
                            editing.width?.takeIf { it > 0 }?.toString().orEmpty(),
                            KeyboardType.Number,
                        ) { update(editing.editResolutionWidth(it.toIntOrNull() ?: 0)) }
                    }
                    if (fill == AdaptiveFill.OFF) DividerLine()
                    if (fill != AdaptiveFill.WIDTH) {
                        Field(
                            "高度",
                            editing.height?.takeIf { it > 0 }?.toString().orEmpty(),
                            KeyboardType.Number,
                            readOnly = locked && fill == AdaptiveFill.OFF,
                        ) { update(editing.editResolutionHeight(it.toIntOrNull() ?: 0)) }
                    }
                }
                if (fill == AdaptiveFill.OFF) FilledIconButton(
                    onClick = { update(editing.toggleRatio()) },
                    enabled = locked || (editing.width ?: 0) > 0 && (editing.height ?: 0) > 0,
                    modifier = Modifier.size(42.dp),
                    shape = RoundedCornerShape(11.dp),
                    colors =
                        IconButtonDefaults.filledIconButtonColors(
                            containerColor = if (locked) tint else paper
                        ),
                ) {
                    SIcon(
                        if (locked) "lock" else "lockopen",
                        if (locked) "解锁宽高比" else "锁定宽高比",
                        if (locked) blue else muted,
                    )
                }
            }
        }
    }
}

@Composable
internal fun QualitySettings(editing: Computer, update: (Computer) -> Unit, avc: Boolean) {

    GroupName("网络与效果")
    Group {
        Choice(
            "网络配置",
            when (editing.network) {
                Network.AUTO -> "自动"
                Network.LOW -> "低带宽"
                Network.LAN -> "局域网"
            },
            "network",
            listOf("自动", "低带宽", "局域网"),
            Network.entries,
            description = "自动模式会参考当前带宽。",
        ) {
            update(editing.copy(network = it))
        }
        DividerLine()
        ToggleRow("远端视觉效果", editing.effects, "monitor", "关闭可隐藏壁纸、减少动画。") {
            update(editing.copy(effects = it))
        }
    }
    GroupName("色深")
    Group {
        listOf(null, 16, 24, 32).forEachIndexed { i, d ->
            if (i > 0) DividerLine()
            RadioRow(d?.let { "$it 位" } ?: "自动协商", editing.colorDepth == d) {
                update(editing.copy(colorDepth = d))
            }
        }
    }
    GroupName("画面传输")
    Group {
        Choice(
            "图形编码",
            when (editing.encoder) {
                Encoder.AUTO -> "自动协商"
                Encoder.AVC420 -> "H.264 / AVC420"
                Encoder.COMPATIBILITY -> "兼容模式"
            },
            "monitor",
            if (avc) listOf("自动协商", "H.264 / AVC420", "兼容模式") else listOf("自动协商", "兼容模式"),
            if (avc) Encoder.entries else listOf(Encoder.AUTO, Encoder.COMPATIBILITY),
        ) {
            update(editing.copy(encoder = it))
        }
        DividerLine()
        ToggleRow("位图缓存", editing.bitmapCache, "sliders") { update(editing.copy(bitmapCache = it)) }
        DividerLine()
        Choice(
            "本地画面刷新",
            editing.frameRefresh.label,
            "monitor",
            FrameRefresh.entries.map { it.label },
            FrameRefresh.entries,
            description = "降低刷新频率可省电，不省流量。",
        ) {
            update(editing.copy(frameRefresh = it))
        }
    }
}

@Composable
internal fun KeyboardPreferences(
    lan: LanKeyboard,
    keyboardSettings: KeyboardSettings,
    updateKeyboard: (KeyboardSettings) -> Unit,
    chooseTheme: () -> Unit,
    about: () -> Unit,
) {

    GroupName("键盘与触控板")
    Group {
        Setting("键盘主题", keyboardSettings.theme.title, "keyboard_deck", action = chooseTheme)
        DividerLine()
        Choice(
            "按键振动",
            keyboardSettings.haptics.title,
            "sliders",
            KeyboardHaptics.entries.map { it.title },
            KeyboardHaptics.entries,
        ) { updateKeyboard(keyboardSettings.copy(haptics = it)) }
        DividerLine()
        ToggleRow("极速输入", keyboardSettings.instant, "zap", "普通按键松手即发送。") {
            updateKeyboard(keyboardSettings.copy(instant = it))
        }
        DividerLine()
        SliderSetting("按键最大高度", keyboardSettings.maxKeyHeightDp, KeyboardSettings.keyHeightRange) {
            updateKeyboard(keyboardSettings.copy(maxKeyHeightDp = it))
        }
        DividerLine()
        SliderSetting("按键间距", keyboardSettings.spacingDp, KeyboardSettings.spacingRange) {
            updateKeyboard(keyboardSettings.copy(spacingDp = it))
        }
    }
    GroupName("触控板速度")
    Group {
        SliderSetting("指针", keyboardSettings.pointerSpeed, KeyboardSettings.speedRange, "%") {
            updateKeyboard(keyboardSettings.copy(pointerSpeed = it))
        }
        DividerLine()
        SliderSetting("滚动", keyboardSettings.scrollSpeed, KeyboardSettings.speedRange, "%") {
            updateKeyboard(keyboardSettings.copy(scrollSpeed = it))
        }
    }
    VoicePreferences()
    LanSettings(lan)
    GroupName("会话")
    Group {
        ToggleRow("连接时保持屏幕常亮", keyboardSettings.keepAwake, "monitor") {
            updateKeyboard(keyboardSettings.copy(keepAwake = it))
        }
        DividerLine()
        VirtualKeySetting()
    }
    GroupName("应用")
    Group { Setting("关于 S Remote", BuildConfig.VERSION_NAME, "info") { about() } }
}

@Composable
internal fun ClipboardSettings(editing: Computer, update: (Computer) -> Unit) {
    GroupName("文本剪贴板")
    Group {
        ClipboardMode.entries.forEachIndexed { i, c ->
            if (i > 0) DividerLine()
            RadioRow(clipName(c), editing.clipboard == c) { update(editing.copy(clipboard = c)) }
        }
    }
    if (editing.vnc) Note("传统 VNC 剪贴板仅支持 Latin-1 文本，无法同步中文。")
    Note("默认关闭。仅在应用前台共享文本，不传输文件；标记为敏感的本地剪贴板不会发送。远端策略也可以限制共享。")
}

@Composable
internal fun AudioSettings(editing: Computer, update: (Computer) -> Unit) {
    GroupName("远端音频")
    Group {
        AudioMode.entries.forEachIndexed { i, a ->
            if (i > 0) DividerLine()
            RadioRow(audioName(a), editing.audio == a) { update(editing.copy(audio = a)) }
        }
    }
    Note("音频播放与共享麦克风是独立设置。")
}
