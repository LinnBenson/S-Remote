package io.todu.sremote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal fun Computer.credentialIdentity(): String =
    listOf(
            if (vnc) "vnc:$id" else id,
            host.trim().removePrefix("[").removeSuffix("]").lowercase(Locale.ROOT),
            port.toString(),
            username.trim(),
        )
        .joinToString("|") { "${it.length}:$it" }

/** 凭据独立加密保存，避免进入设备配置、界面状态、启动参数或备份。 */
internal class PasswordStore(
    context: Context,
    private val getKey: (create: Boolean) -> SecretKey? = ::deviceKey,
) {
    private val prefs =
        context.getSharedPreferences("credentials-encrypted-v1", Context.MODE_PRIVATE)

    fun read(profile: Computer) = read(profile.id, profile.credentialIdentity())

    // 已有密码无法解密时不能自动降级为免密服务。
    fun readLanPassword(): String? =
        if (prefs.contains("lan-keyboard")) read("lan-keyboard", "lan-keyboard") else ""

    fun saveLanPassword(value: String) =
        if (value.isEmpty()) remove("lan-keyboard") else save("lan-keyboard", "lan-keyboard", value)

    fun readVoiceKey() = read(VOICE_ID, VOICE_ID)

    fun saveVoiceKey(value: String) =
        if (value.isEmpty()) remove(VOICE_ID) else save(VOICE_ID, VOICE_ID, value)

    private fun read(id: String, identity: String): String? =
        runCatching {
                val encoded = prefs.getString(id, null) ?: return null
                val key = getKey(false) ?: return null
                check(encoded.startsWith("v1:"))
                val packed = Base64.decode(encoded.substring(3), Base64.NO_WRAP)
                check(packed.size >= 28)
                val cipher = Cipher.getInstance(TRANSFORM)
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    key,
                    GCMParameterSpec(128, packed.copyOfRange(0, 12)),
                )
                cipher.updateAAD(identity.toByteArray(Charsets.UTF_8))
                val clear = cipher.doFinal(packed, 12, packed.size - 12)
                try {
                    clear.toString(Charsets.UTF_8)
                } finally {
                    clear.fill(0)
                }
            }
            .getOrNull()

    fun save(profile: Computer, password: String) =
        save(profile.id, profile.credentialIdentity(), password)

    private fun save(id: String, identity: String, password: String): Boolean =
        runCatching {
                val key = getKey(true) ?: return false
                val cipher = Cipher.getInstance(TRANSFORM)
                cipher.init(Cipher.ENCRYPT_MODE, key)
                check(cipher.iv.size == 12)
                cipher.updateAAD(identity.toByteArray(Charsets.UTF_8))
                val clear = password.toByteArray(Charsets.UTF_8)
                val encrypted =
                    try {
                        cipher.doFinal(clear)
                    } finally {
                        clear.fill(0)
                    }
                val encoded = Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
                prefs.edit().putString(id, "v1:$encoded").commit()
            }
            .getOrDefault(false)

    fun remove(profileId: String): Boolean =
        runCatching { !prefs.contains(profileId) || prefs.edit().remove(profileId).commit() }
            .getOrDefault(false)

    private companion object {
        const val VOICE_ID = "voice-xai-v1"
        const val ALIAS = "io.todu.sremote.profile-password.v1"
        const val TRANSFORM = "AES/GCM/NoPadding"

        @Synchronized
        fun deviceKey(create: Boolean): SecretKey? {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = store.getKey(ALIAS, null) as? SecretKey
            if (existing != null || !create) return existing
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                .run {
                    init(
                        KeyGenParameterSpec.Builder(
                                ALIAS,
                                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                            )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setKeySize(256)
                            .setRandomizedEncryptionRequired(true)
                            .build()
                    )
                    generateKey()
                }
        }
    }
}

/** 只有用户名有效且密码可解密时才跳过首次登录提示。 */
internal fun savedLogin(profile: Computer, password: String?): Pair<String, String>? {
    val user = profile.username.trim()
    return if ((profile.vnc || user.isNotEmpty()) && !password.isNullOrEmpty()) user to password else null
}
