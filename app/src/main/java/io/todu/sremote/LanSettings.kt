package io.todu.sremote

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun LanSettings(lan: LanKeyboard) {
    var edit by remember { mutableStateOf(false) }
    val running = lan.running
    GroupName("局域网虚拟键盘")
    Group {
        ToggleRow("键盘服务", running || lan.starting, "keyboard") { lan.toggle() }
        if (!running && !lan.starting) {
            DividerLine()
            val protocol = if (lan.secure) "HTTPS" else "HTTP"
            Setting("端口与密码", "$protocol · ${lan.port}", "lock") { edit = true }
        } else if (running) {
            var urls by remember { mutableStateOf(emptyList<String>()) }
            var selected by remember { mutableStateOf<String?>(null) }
            var refresh by remember { mutableIntStateOf(0) }
            LaunchedEffect(refresh) { urls = lan.addresses() }
            val url = selected?.takeIf { it in urls } ?: urls.firstOrNull()
            if (url != null) key(url) {
                val bitmap by produceState<Bitmap?>(null, url) {
                    value = withContext(Dispatchers.Default) {
                        val qr = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 420, 420)
                        val pixels = IntArray(420 * 420) { if (qr[it % 420, it / 420]) 0xff192439.toInt() else -1 }
                        Bitmap.createBitmap(pixels, 420, 420, Bitmap.Config.ARGB_8888)
                    }
                }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    bitmap?.let { Image(it.asImageBitmap(), "键盘地址", Modifier.size(172.dp)) }
                }
            }
            val address = lan.peer?.address
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                if (url != null) {
                    SelectionContainer { Text(url, color = blue, fontSize = 16.sp, fontWeight = FontWeight.Medium) }
                } else Text("已监听端口 ${lan.port}", color = blue, fontSize = 16.sp)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.background(if (address == null) paper else Color(0xffe5f7ee), CircleShape)
                    .padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val status = if (address == null) muted else Color(0xff197449)
                    Box(Modifier.size(7.dp).background(status, CircleShape))
                    Spacer(Modifier.width(7.dp))
                    Text(address?.let { "已连接 · $it" } ?: "等待连接", fontSize = 12.sp, color = status)
                }
                Spacer(Modifier.height(16.dp))
            }
            DividerLine()
            if (urls.size > 1) {
                Setting("切换地址", "${urls.indexOf(url) + 1} / ${urls.size}") {
                    selected = urls[(urls.indexOf(url) + 1) % urls.size]
                }
                DividerLine()
            }
            Setting("刷新地址", "端口 ${lan.port}") { refresh++ }
            if (lan.secure) {
                DividerLine()
                var expanded by remember(url) { mutableStateOf(false) }
                Setting("证书指纹", if (expanded) "收起" else "SHA-256", "lock") { expanded = !expanded }
                if (expanded) {
                    SelectionContainer {
                        Text(lan.fingerprint, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp)
                            .fillMaxWidth().background(paper, RoundedCornerShape(10.dp)).padding(12.dp),
                            color = ink, fontSize = 12.sp, lineHeight = 19.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
    if (running) {
        Note("同一局域网扫码连接。切到后台或退出远程会话后服务停止。")
        LaunchedEffect(running) { edit = false }
    } else if (edit) {
        var port by remember { mutableStateOf(lan.port.toString()) }
        var password by remember { mutableStateOf("") }
        var useTls by remember { mutableStateOf(lan.secure) }
        var loaded by remember { mutableStateOf(false) }
        LaunchedEffect(lan) {
            password = lan.savedPassword()
            loaded = true
        }
        SettingsDialog("局域网虚拟键盘", "keyboard", "保存",
            port.toIntOrNull() in 1024..65535 && loaded && password.length <= 16,
            { edit = false }, { lan.save(port.toInt(), password, useTls) { edit = false } }, busy = lan.saving) {
            SettingsInput(port, { port = it.filter(Char::isDigit).take(5) }, label = "端口",
                fieldWidth = 84.dp, enabled = !lan.saving)
            SettingsInput(password, { password = it }, hint = "连接密码（可选）",
                error = password.length > 16, enabled = loaded && !lan.saving)
            ToggleRow("使用 HTTPS", useTls, "lock") { if (!lan.saving) useTls = it }
            if (password.length > 16) Note("密码最多 16 位，请修改后启动。", true)
            if (lan.error.isNotEmpty()) Note(lan.error, true)
        }
    } else if (lan.error.isNotEmpty()) Note(lan.error, true)
}
