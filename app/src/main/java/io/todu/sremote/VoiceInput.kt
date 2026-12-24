package io.todu.sremote

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

internal fun Computer.voiceTransport(enabled: Boolean): Computer {
    if (!enabled || canSendClipboard(clipboard)) return this
    return copy(clipboard = if (clipboard == ClipboardMode.OFF) ClipboardMode.TO_REMOTE else ClipboardMode.BOTH)
}

/** 整理失败时退回原文，但取消任务时不允许继续输入。 */
internal suspend fun tidyOrOriginal(
    original: String,
    tidy: suspend (String) -> String,
    onFailure: () -> Unit,
): String = try {
    tidy(original).also { check(it.isNotBlank()) }
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    currentCoroutineContext().ensureActive()
    onFailure()
    original
}

internal enum class VoiceStage { IDLE, CAPTURE, WAIT, REVIEW, ERROR }

/** 录音和回调只属于当前输入代次，切换会话后即使收到结果也不能发送。 */
internal class VoiceInput(
    private val scope: CoroutineScope,
    private val options: VoiceOptions,
    private val notify: (String) -> Unit = {},
    private val vnc: () -> Boolean,
    private val send: suspend (String) -> String?,
) {
    val enabled = options.enabled
    var stage by mutableStateOf(VoiceStage.IDLE)
    var transcript by mutableStateOf("")
    var message by mutableStateOf("")
    var sliding by mutableStateOf(false)
    var editing by mutableStateOf(false)
    var held by mutableStateOf(false)
    var batch by mutableStateOf(false)
        private set
    var seconds by mutableIntStateOf(0)
    var levels by mutableStateOf(FloatArray(48))
    private var job: Job? = null
    private var delivery: Job? = null
    private var stream: VoiceStream? = null
    // 网页松手可能晚于手机取消或重录，只允许它结束自己启动的那次录音。
    var recordingId = 0L
        private set
    // 长按松手后面板已收起，两个语音键仍需显示识别进度。
    var autoProcessing by mutableStateOf(false)
        private set

    fun cancel() {
        job?.cancel()
        delivery?.cancel()
        stream = null
        transcript = ""
        message = ""
        editing = false
        held = false
        sliding = false
        autoProcessing = false
        stage = VoiceStage.IDLE
    }

    fun error(reason: String) {
        cancel()
        stage = VoiceStage.ERROR
        message = reason
    }

    fun start() {
        if (autoProcessing) {
            notify("上一段语音正在输入")
            return
        }
        cancel()
        val batchMode = options.batch
        batch = batchMode
        seconds = 0
        levels = FloatArray(48)
        recordingId++
        stage = VoiceStage.CAPTURE
        val recording = VoiceStream(vnc())
        stream = recording
        job = scope.launch {
            val timer = launch {
                while (stage == VoiceStage.CAPTURE) {
                    delay(1000)
                    if (stage != VoiceStage.CAPTURE) break
                    seconds++
                    // 达到时限不代替用户确认。
                    if (seconds >= 120) finish(false)
                }
            }
            try {
                val key = withContext(Dispatchers.IO) { options.secrets.readVoiceKey() }
                    ?: throw VoiceProblem("请在设置中重新填写 xAI API Key")
                val result = withContext(Dispatchers.IO) {
                    recording.transcribe(key, options.language, batchMode, { draft ->
                        launch(Dispatchers.Main) {
                            if (stream === recording) transcript = draft
                        }
                    }, { volume ->
                        launch(Dispatchers.Main) {
                            if (stream === recording) levels = levels.copyOf().apply {
                                copyInto(this, 0, 1)
                                this[lastIndex] = volume
                            }
                        }
                    })
                }
                stream = null
                transcript = result.ifBlank { transcript }
                if (transcript.isBlank()) throw VoiceProblem("没有听清，请重录")
                message = ""
                if (options.cleanup) {
                    message = "正在整理…"
                    var warning = ""
                    transcript = tidyOrOriginal(transcript, { recording.tidy(key, it) }) {
                        if (autoProcessing) notify("整理失败，已使用原文")
                        else warning = "整理失败，已保留原文"
                    }
                    message = warning
                }
                if (autoProcessing) deliver() else stage = VoiceStage.REVIEW
            } catch (_: TimeoutCancellationException) {
                ensureActive()
                failed("识别超时")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                failed((e as? VoiceProblem)?.reason ?: "录音或识别失败")
            } finally {
                timer.cancel()
            }
        }
    }

    private fun failed(reason: String) {
        stream = null
        if (autoProcessing) {
            autoProcessing = false
            transcript = ""
            notify(reason)
            return
        }
        message = reason
        stage = if (transcript.isBlank()) VoiceStage.ERROR else VoiceStage.REVIEW
    }

    fun finish(auto: Boolean = !options.confirm) {
        if (stage != VoiceStage.CAPTURE) return
        if (sliding) return cancel()
        autoProcessing = auto
        stage = if (auto) VoiceStage.IDLE else VoiceStage.WAIT
        stream?.finished = true
    }

    fun submit() {
        if (stage != VoiceStage.REVIEW || transcript.isBlank()) return
        deliver()
    }

    // 确认即收起，快照只发送一次。网络错误只显示会话提示，不重新打开面板。
    private fun deliver() {
        val value = transcript
        transcript = ""
        // 不支持 Unicode 的远端还要等待剪贴板就绪，粘贴结束前不能提前开放录音。
        autoProcessing = true
        stage = VoiceStage.IDLE
        delivery = scope.launch {
            try {
                send(value)?.let(notify)
            } finally {
                // 取消时由 cancel 重置，旧任务不能清除新录音的状态。
                if (isActive) autoProcessing = false
            }
        }
    }
}

@Composable
internal fun rememberVoiceInput(session: RdpSession, epoch: Long, connected: Boolean): Pair<VoiceInput, () -> Unit> {
    val context = LocalContext.current
    val options = remember(context) { VoiceOptions(context) }
    val scope = rememberCoroutineScope()
    val voice = remember(session, epoch) {
        VoiceInput(scope, options, session::voiceNotice, { session.profile?.vnc == true }) { session.inputMessage(it.trim(), epoch) }
    }
    DisposableEffect(voice, connected) { onDispose { voice.cancel() } }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        android.widget.Toast.makeText(context, if (it) "已授权，请重新点按语音键" else "请允许使用麦克风",
            android.widget.Toast.LENGTH_SHORT).show()
    }
    return voice to {
        when {
            !connected || session.inputEpoch.value != epoch -> voice.cancel()
            !voice.enabled -> voice.error("请在设置中启用语音输入并填写 xAI API Key")
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                permission.launch(Manifest.permission.RECORD_AUDIO)
            else -> voice.start()
        }
    }
}
