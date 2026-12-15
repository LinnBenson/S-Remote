package io.todu.sremote

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

internal const val vncPasswordHint = "请输入 1–8 位 VNC 密码（英文、数字或符号）"
internal fun validVncPassword(value: String) = value.length in 1..8 && value.all { it in ' '..'~' }
internal class VncFailure(message: String) : IOException(message)

/** 只协商传统密码认证。Apple 的 003.889 横幅按标准 3.8 应答。 */
internal fun authenticateVnc(input: DataInputStream, output: DataOutputStream, password: String) {
    if (!validVncPassword(password)) throw VncFailure(vncPasswordHint)
    val banner = ByteArray(12).also(input::readFully).decodeToString()
    if (!banner.matches(Regex("RFB 003[.][0-9]{3}\\n"))) throw VncFailure("请确认地址和端口指向 VNC 服务。")
    val version = when (banner.substring(8, 11).toInt()) {
        in 8..999 -> 8
        7 -> 7
        3 -> 3
        else -> throw VncFailure("不支持该 VNC 版本。")
    }
    output.writeBytes("RFB 003.00$version\n")
    output.flush()
    val supported = if (version == 3) input.readInt() == 2 else {
        val types = ByteArray(input.readUnsignedByte()).also(input::readFully)
        types.contains(2.toByte())
    }
    if (!supported) throw VncFailure("请在远端启用 VNC 密码访问。")
    if (version != 3) {
        output.writeByte(2)
        output.flush()
    }
    // RFB 的 DES 密钥按字节反转位序，短密码补零。
    val challenge = ByteArray(16).also(input::readFully)
    val key = ByteArray(8)
    password.forEachIndexed { index, c -> key[index] = (Integer.reverse(c.code) ushr 24).toByte() }
    val cipher = Cipher.getInstance("DES/ECB/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "DES"))
    key.fill(0)
    output.write(cipher.doFinal(challenge))
    output.flush()
    if (input.readInt() != 0) throw VncFailure("验证失败，请检查 VNC 密码。")
    output.writeByte(1)
    output.flush()
}

/** 统一请求小端像素，低带宽模式用 RGB565 代替每像素四字节的 BGRX。 */
internal fun DataOutputStream.configureVnc(lowColor: Boolean) {
    writeInt(0)
    if (lowColor) write(byteArrayOf(16, 16, 0, 1, 0, 31, 0, 63, 0, 31, 11, 5, 0, 0, 0, 0))
    else write(byteArrayOf(32, 24, 0, 1, 0, -1, 0, -1, 0, -1, 16, 8, 0, 0, 0, 0))
    writeShort(0x0200)
    writeShort(4)
    writeInt(6) // Zlib
    writeInt(0) // Raw
    writeInt(-308) // ExtendedDesktopSize
    writeInt(-223) // DesktopSize
    flush()
}

/** 忽略 RDP 扩展位，将共用键盘的虚拟键转换为 X11 键符。 */
internal fun vncKey(code: Int): Int = when (val vk = code and 255) {
    in 0x41..0x5A -> vk + 32
    in 0x30..0x39, 0x20 -> vk
    in 0x70..0x7B -> 0xffbe + vk - 0x70
    8 -> 0xff08
    9 -> 0xff09
    13 -> 0xff0d
    20 -> 0xffe5
    27 -> 0xff1b
    0x21 -> 0xff55
    0x22 -> 0xff56
    0x23 -> 0xff57
    0x24 -> 0xff50
    in 0x25..0x28 -> 0xff51 + vk - 0x25
    0x2d -> 0xff63
    0x2e -> 0xffff
    0x5b, 0x5c -> 0xffeb + vk - 0x5b
    0x10, 0xa0 -> 0xffe1
    0xa1 -> 0xffe2
    0x11, 0xa2 -> 0xffe3
    0xa3 -> 0xffe4
    0x12, 0xa4 -> 0xffe9
    0xa5 -> 0xffea
    in 0xba..0xc0 -> ";=,-./`"[vk - 0xba].code
    in 0xdb..0xde -> "[\\]'"[vk - 0xdb].code
    else -> 0
}
