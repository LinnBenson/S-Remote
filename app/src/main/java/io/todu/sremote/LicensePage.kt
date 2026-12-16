package io.todu.sremote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

internal data class LicenseEntry(
    val name: String,
    val license: String,
    val file: String,
    val attribution: String? = null,
)

private const val apache = "Apache-2.0"
private const val apacheFile = "FreeRDP-LICENSE.txt"

internal val licenseGroups = listOf(
    "远程连接" to listOf(
        LicenseEntry("FreeRDP · WinPR", apache, apacheFile),
        LicenseEntry("FreeRDP Android JNI", "MPL-2.0", "MPL-2.0.txt",
            "Copyright 2013 Thincast Technologies GmbH, Author: Martin Fleisz\nS Remote 修改了会话回调和界面依赖。"),
        LicenseEntry("OpenSSL", apache, "OpenSSL.txt"),
        LicenseEntry("OpenH264", "BSD-2-Clause", "OpenH264.txt"),
        LicenseEntry("uriparser", "BSD-3-Clause", "uriparser.txt"),
    ),
    "界面与图标" to listOf(
        LicenseEntry("AndroidX · Jetpack Compose", apache, apacheFile),
        LicenseEntry("Lucide · Feather", "ISC · MIT", "Lucide-LICENSE.txt"),
    ),
    "运行库" to listOf(
        LicenseEntry("ZXing Core", apache, apacheFile, "Copyright ZXing authors"),
        LicenseEntry("OkHttp · Okio", apache, apacheFile, "Copyright Square, Inc."),
        LicenseEntry("Kotlin · kotlinx.coroutines", apache, apacheFile),
    ),
)

/** 列表和正文分别保留滚动位置，返回列表时不跳到顶部。 */
@Composable
internal fun LicensePage(selected: LicenseEntry?, select: (LicenseEntry) -> Unit) {
    val listScroll = rememberScrollState()
    if (selected != null) {
        LicenseDetail(selected)
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(listScroll).padding(bottom = 24.dp)) {
        licenseGroups.forEach { (title, entries) ->
            GroupName(title)
            Group {
                entries.forEachIndexed { index, entry ->
                    if (index > 0) DividerLine()
                    Setting(entry.name, entry.license) { select(entry) }
                }
            }
        }
    }
}

@Composable
private fun LicenseDetail(entry: LicenseEntry) {
    val assets = LocalContext.current.assets
    // 仅在打开组件时读取原文，避免在启动或打开设置时加载整套许可。
    val body by produceState("", entry.file) {
        value = withContext(Dispatchers.IO) {
            try {
                assets.open("licenses/${entry.file}").bufferedReader().use { it.readText().trim() }
            } catch (_: IOException) {
                "许可文件读取失败"
            }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Group {
            Column(Modifier.padding(16.dp)) {
                Text(entry.name, color = ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(entry.license, color = muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                entry.attribution?.let { Text(it, color = muted, fontSize = 13.sp, lineHeight = 20.sp) }
                Spacer(Modifier.height(8.dp))
                SelectionContainer {
                    Text(body, color = ink, fontSize = 14.sp, lineHeight = 22.sp)
                }
            }
        }
    }
}
