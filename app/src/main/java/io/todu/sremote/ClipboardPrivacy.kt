package io.todu.sremote

import android.content.ClipData
import android.os.PersistableBundle

internal const val SENSITIVE_CLIP_KEY = "android.content.extra.IS_SENSITIVE"
internal const val MAX_CLIPBOARD_CHARS = 262144

internal fun canSendClipboard(mode: ClipboardMode?) =
    mode == ClipboardMode.BOTH || mode == ClipboardMode.TO_REMOTE

internal fun canReceiveClipboard(mode: ClipboardMode?) =
    mode == ClipboardMode.BOTH || mode == ClipboardMode.FROM_REMOTE

internal fun remoteTextClip(data: String): ClipData =
    ClipData.newPlainText("S Remote", data).apply {
        description.extras = PersistableBundle().apply { putBoolean(SENSITIVE_CLIP_KEY, true) }
    }
