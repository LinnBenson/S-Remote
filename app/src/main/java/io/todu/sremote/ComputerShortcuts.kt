package io.todu.sremote

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Icon
import android.widget.Toast

/** 快捷方式只引用本机电脑标识，地址和凭据由正常登录流程读取。 */
internal class ComputerShortcuts(private val context: Context) {
    private val manager by lazy { context.getSystemService(ShortcutManager::class.java) }

    fun pin(device: Computer) {
        val sent = runCatching {
            manager.isRequestPinShortcutSupported && manager.requestPinShortcut(info(device), null)
        }.getOrDefault(false)
        if (!sent) Toast.makeText(context, "当前桌面无法添加快捷方式", Toast.LENGTH_SHORT).show()
    }

    fun refresh(device: Computer) {
        runCatching {
            if (manager.pinnedShortcuts.any { it.id == device.id }) {
                manager.updateShortcuts(listOf(info(device)))
            }
        }
    }

    fun disable(id: String) {
        runCatching { manager.disableShortcuts(listOf(id), "这台电脑的配置已删除") }
    }

    internal fun info(device: Computer): ShortcutInfo {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(ACTION)
            .putExtra(EXTRA, device.id)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return ShortcutInfo.Builder(context, device.id)
            .setShortLabel(device.name)
            .setIntent(intent)
            .setIcon(icon(device))
            .build()
    }

    private fun icon(device: Computer): Icon {
        val side = manager.iconMaxWidth.coerceIn(96, 432)
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(device.tint.end.toInt())
        val id = context.resources.getIdentifier("sr_" + device.symbol.icon, "drawable", context.packageName)
        context.getDrawable(id)?.mutate()?.apply {
            setTint(Color.WHITE)
            val padding = side / 4
            setBounds(padding, padding, side - padding, side - padding)
            draw(canvas)
        }
        return Icon.createWithAdaptiveBitmap(bitmap)
    }

    companion object {
        private const val ACTION = "io.todu.sremote.CONNECT"
        private const val EXTRA = "computer_id"

        fun target(intent: Intent): String? =
            if (intent.action == ACTION) intent.getStringExtra(EXTRA) else null
    }
}
