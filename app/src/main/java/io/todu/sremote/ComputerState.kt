package io.todu.sremote

import android.content.Context
import androidx.compose.runtime.*

/** 仅在当前界面生命周期内保留编辑草稿和临时凭据，避免密码进入保存状态。 */
internal class ComputerState(context: Context, resumedProfile: Computer?) {
    private val store = ComputerStore(context)
    private val passwords = PasswordStore(context)
    private val keyboardStore = KeyboardSettingsStore(context)
    var keyboardSettings by mutableStateOf(keyboardStore.read())

    fun updateKeyboard(settings: KeyboardSettings) {
        val updated = settings.bounded()
        keyboardStore.save(updated)
        keyboardSettings = updated
    }

    var devices by mutableStateOf(store.read())
    var screen by mutableStateOf(if (resumedProfile == null) "home" else "session")
    var editing by mutableStateOf(Computer())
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
            if (editing.username.isBlank()) {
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
        devices = if (i < 0) devices + editing else devices.toMutableList().also { it[i] = editing }
        store.save(devices)
        screen = "home"
    }

    fun removeComputer() {
        if (passwords.remove(editing.id)) {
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

    fun storeSessionPreference(transform: (Computer) -> Computer) {
        val id = candidate?.id
        val updated = devices.map { if (it.id == id) transform(it) else it }
        if (updated != devices) {
            devices = updated
            store.save(updated)
        }
    }
}
