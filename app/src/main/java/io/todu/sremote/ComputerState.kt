package io.todu.sremote

import android.content.Context
import androidx.compose.runtime.*

/** 仅在当前界面生命周期内保留编辑草稿和临时凭据，避免密码进入保存状态。 */
internal class ComputerState(context: Context, resumedProfile: Computer?) {
    private val app = context.applicationContext
    val shortcuts by lazy(LazyThreadSafetyMode.NONE) { ComputerShortcuts(app) }
    private val store = ComputerStore(context)
    // 首页只读取电脑列表，凭据和键盘偏好在首次进入相关功能时加载。
    private val passwords by lazy(LazyThreadSafetyMode.NONE) { PasswordStore(app) }
    private val keyboardStore by lazy(LazyThreadSafetyMode.NONE) { KeyboardSettingsStore(app) }
    private val keyboardState by lazy(LazyThreadSafetyMode.NONE) { mutableStateOf(keyboardStore.read()) }
    val keyboardSettings get() = keyboardState.value

    fun updateKeyboard(settings: KeyboardSettings) {
        val updated = settings.bounded()
        keyboardStore.save(updated)
        keyboardState.value = updated
    }

    var search by mutableStateOf("")

    fun closeSearch() {
        search = ""
    }

    fun duplicate(device: Computer) {
        edit(device.duplicateProfile())
    }

    var devices by mutableStateOf(store.read())
    var screen by mutableStateOf(if (resumedProfile == null) "home" else "session")
    private val draft by lazy(LazyThreadSafetyMode.NONE) { mutableStateOf(Computer()) }
    var editing: Computer
        get() = draft.value
        set(value) { draft.value = value }
    var passwordDraft by mutableStateOf("")
    var rememberPassword by mutableStateOf(false)
    var originalCredential by mutableStateOf<String?>(null)

    var candidate by
        mutableStateOf(
            resumedProfile?.let { profile ->
                devices.firstOrNull { it.id == profile.id } ?: profile
            }
        )
    var auth by mutableStateOf<Pair<String, String>?>(null)
    var reenterAuth by mutableStateOf(false)
    var confirmRemove by mutableStateOf(false)
    var formError by mutableStateOf<String?>(null)

    fun selectComputer(p: Computer) {
        candidate = p
        val saved = savedLogin(p, passwords.read(p))
        if (saved != null) {
            auth = saved
            screen = "session"
        }
    }

    fun edit(p: Computer) {
        editing = p
        passwordDraft = ""
        originalCredential = p.credentialIdentity().takeIf { passwords.read(p) != null }
        rememberPassword = originalCredential != null
        formError = null
        screen = "edit"
    }

    fun save() {
        val error = editing.error()
        formError = error
        if (error != null) return
        val keepsExisting = originalCredential == editing.credentialIdentity()
        if (rememberPassword) {
            if (editing.vnc && passwordDraft.isNotEmpty() && !validVncPassword(passwordDraft)) {
                formError = vncPasswordHint
                return
            }
            if (!editing.vnc && editing.username.isBlank()) {
                formError = "保存密码前请填写用户名。"
                return
            }
            if (passwordDraft.isEmpty() && !keepsExisting) {
                formError = "请输入要保存的密码。"
                return
            }
            if (passwordDraft.isNotEmpty() && !passwords.save(editing, passwordDraft)) {
                formError = "无法加密保存密码。可关闭保存，连接时再输入。"
                return
            }
        } else if (!passwords.remove(editing.id)) {
            formError = "无法从本机删除已保存的密码，请重试。"
            return
        }
        passwordDraft = ""
        val i = devices.indexOfFirst { it.id == editing.id }
        val old = devices.getOrNull(i)
        if (old != null) editing = editing.resetResolutionsIfChanged(old)
        devices = if (i < 0) devices + editing else devices.toMutableList().also { it[i] = editing }
        store.save(devices)
        if (old != null && (old.name != editing.name || old.symbol != editing.symbol || old.tint != editing.tint)) {
            shortcuts.refresh(editing)
        }
        closeSearch()
        screen = "home"
    }

    fun removeComputer() {
        if (passwords.remove(editing.id)) {
            shortcuts.disable(editing.id)
            devices = devices.filterNot { it.id == editing.id }
            store.save(devices)
            confirmRemove = false
            screen = "home"
            passwordDraft = ""
        } else {
            confirmRemove = false
            formError = "无法从本机删除已保存的密码，请重试。"
        }
    }

    fun saveOrder(order: List<Computer>) {
        if (order == devices) return
        devices = order
        store.save(order)
    }

    /** 只保存启用鼠标模式的布局，未设置的布局沿用触摸模式。 */
    fun setMouseMode(layout: KeyboardViewport, enabled: Boolean) {
        storeSessionPreference { device ->
            val layouts = device.mouseLayouts
            if ((layout in layouts) == enabled) return@storeSessionPreference device
            device.copy(mouseLayouts = if (enabled) layouts + layout else layouts - layout)
        }
    }

    fun storeSessionPreference(transform: (Computer) -> Computer) {
        val current = candidate ?: return
        val index = devices.indexOfFirst { it.id == current.id }
        val previous = devices.getOrNull(index) ?: current
        val updated = transform(previous)
        if (updated == previous) return
        // 恢复的会话可能已不在列表中，只更新本次会话，避免重新创建配置。
        if (index < 0) {
            candidate = updated
            return
        }
        devices = devices.toMutableList().also { it[index] = updated }
        store.save(devices)
    }
}
