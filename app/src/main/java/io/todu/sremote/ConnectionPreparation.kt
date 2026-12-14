package io.todu.sremote

import android.content.Context
import com.freerdp.freerdpcore.services.LibFreeRDP

/** 工作线程仅准备未连接的句柄。注册监听和启动连接仍由主线程串行处理。 */
internal data class ConnectionPreparation(val handle: Long = 0, val error: String = "") {
    companion object {
        fun prepare(context: Context, encoder: Encoder, arguments: Array<String>): ConnectionPreparation {
            var handle = 0L
            try {
                if (encoder == Encoder.AVC420 && !LibFreeRDP.hasH264Support()) {
                    return ConnectionPreparation(error = "此设备不支持 H.264，请改为自动协商或兼容模式。")
                }
                handle = LibFreeRDP.newInstance(context)
                if (handle == 0L) return ConnectionPreparation(error = "无法初始化远程连接。")
                if (!LibFreeRDP.setArguments(handle, arguments)) {
                    return ConnectionPreparation(error = "请检查连接参数。")
                }
                return ConnectionPreparation(handle).also { handle = 0 }
            } catch (_: LinkageError) {
                return ConnectionPreparation(error = "此安装包未包含兼容的 RDP 运行库。")
            } catch (_: Exception) {
                return ConnectionPreparation(error = "无法初始化远程连接。")
            } finally {
                if (handle != 0L) LibFreeRDP.freeInstance(handle)
            }
        }
    }
}

internal fun connectionError(native: String?): String {
    val detail = native.orEmpty().uppercase()
    return when {
        "AUTHENTICATION_FAILED" in detail || "LOGON_FAILURE" in detail -> "登录失败，请检查用户名和密码。"
        "ACCOUNT_LOCKED" in detail -> "远端账户已锁定。"
        "PASSWORD_EXPIRED" in detail -> "远端账户密码已过期。"
        "DNS" in detail -> "无法解析主机名，请检查电脑地址和网络。"
        "TIMEOUT" in detail || "TIMED OUT" in detail -> "连接超时，请检查网络和远端电脑。"
        "TRANSPORT_FAILED" in detail -> "连接中断，请检查网络和远端桌面服务。"
        else -> native?.takeIf { it.isNotBlank() } ?: "无法连接，请检查地址、网络和远端服务。"
    }
}

internal fun isTransportFailure(native: String?): Boolean {
    val detail = native.orEmpty().uppercase()
    return "TRANSPORT_FAILED" in detail || "TIMEOUT" in detail || "DNS" in detail
}
