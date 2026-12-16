package io.todu.sremote

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.net.Socket
import java.security.*
import java.security.cert.X509Certificate
import javax.net.ssl.*
import javax.security.auth.x500.X500Principal

/** 私钥始终留在 Android 密钥库中，重启服务后仍能核对同一个证书。 */
internal object LanTls {
    private const val alias = "sremote-lan-tls-v2"

    @Synchronized
    fun identity(): Pair<SSLContext, String> {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(alias)) {
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                // Android TLS 会把已计算的摘要交给密钥库签名。
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                .setCertificateSubject(X500Principal("CN=S Remote"))
                .build()
            KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply {
                initialize(spec)
                generateKeyPair()
            }
        }
        val cert = store.getCertificate(alias) as X509Certificate
        val key = store.getKey(alias, null) as PrivateKey
        val manager = object : X509ExtendedKeyManager() {
            override fun getPrivateKey(name: String?) = key
            override fun getCertificateChain(name: String?) = arrayOf(cert)
            override fun getServerAliases(type: String?, issuers: Array<out Principal>?) =
                if (type == "EC") arrayOf(alias) else null
            override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?) =
                if (type == "EC") alias else null
            override fun chooseEngineServerAlias(type: String?, issuers: Array<out Principal>?, engine: SSLEngine?) =
                if (type == "EC") alias else null
            override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = null
            override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = null
        }
        val tls = SSLContext.getInstance("TLS").apply { init(arrayOf(manager), null, null) }
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            .joinToString(":") { "%02X".format(it) }
        return tls to fingerprint
    }
}
