package io.todu.sremote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.sp

@Composable
internal fun CertificateDialog(certificate: CertificatePrompt?, session: RdpSession) {
    certificate?.let { c ->
        AlertDialog(
            onDismissRequest = { session.answerCertificate(CertificateTrust.REJECT) },
            title = { Text("核对远端证书") },
            text = {
                Text(
                    "${c.host}\n主体：${c.subject}\n签发者：${c.issuer}\n指纹：${c.fingerprint}\n\n请通过可信渠道核对指纹。「始终信任」会在本机记住本次证书例外，不会关闭常规证书校验。"
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { session.answerCertificate(CertificateTrust.ONCE) }) {
                        Text("本次信任")
                    }
                    TextButton(onClick = { session.answerCertificate(CertificateTrust.ALWAYS) }) {
                        Text("始终信任")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { session.answerCertificate(CertificateTrust.REJECT) }) {
                    Text("拒绝")
                }
            },
        )
    }
}

@Composable
internal fun Credentials(
    prefill: String,
    vnc: Boolean = false,
    onCancel: () -> Unit,
    onAccept: (String, String) -> Unit,
) {
    var u by remember(prefill) { mutableStateOf(prefill) }
    var p by remember(prefill) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("登录远端电脑") },
        text = {
            Column {
                if (!vnc) OutlinedTextField(u, { u = it }, label = { Text("用户名") }, singleLine = true)
                OutlinedTextField(
                    p,
                    { p = it },
                    label = { Text(if (vnc) "VNC 密码" else "密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                Text(if (vnc) vncPasswordHint else "输入的密码仅在本次连接中使用。", fontSize = 12.sp, color = muted)
            }
        },
        confirmButton = {
            TextButton(enabled = if (vnc) validVncPassword(p) else u.isNotBlank(), onClick = { onAccept(u.trim(), p) }) { Text("连接") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("取消") } },
    )
}
