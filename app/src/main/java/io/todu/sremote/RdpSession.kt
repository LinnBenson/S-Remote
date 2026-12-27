package io.todu.sremote

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.freerdp.freerdpcore.services.LibFreeRDP
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

// 取消必须排在同一实例的释放之前，退出 Activity 后也要完成回收。
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private val disposal = CoroutineScope(Dispatchers.IO.limitedParallelism(1))

private val messageBreaks = Regex("[\r\n\t]+")

internal fun rdpPointerButtonFlags(right: Boolean, down: Boolean): Int =
    (if (right) 0x2000 else 0x1000) or (if (down) 0x8000 else 0)

internal fun rdpWheelFlags(direction: DeckScroll): Int {
    val horizontal = direction == DeckScroll.LEFT || direction == DeckScroll.RIGHT
    val negative = direction == DeckScroll.DOWN || direction == DeckScroll.LEFT
    return (if (horizontal) 0x0400 else 0x0200) or ((if (negative) -120 else 120) and 0x01ff)
}

data class CertificatePrompt(
    val host: String,
    val subject: String,
    val issuer: String,
    val fingerprint: String,
    val flags: Long,
)

internal data class RemotePointer(
    val bitmap: Bitmap?,
    val hotX: Int = 0,
    val hotY: Int = 0,
    val hidden: Boolean = false,
)

internal enum class CertificateTrust(val native: Int) {
    REJECT(0),
    ALWAYS(1),
    ONCE(2),
}

enum class LinkState {
    CLOSED,
    CLOSING,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    FAILED,
}

/** 管理单个原生连接，屏幕尺寸变化和界面重组时复用当前会话。 */
class RdpSession(app: Application) :
    AndroidViewModel(app), LibFreeRDP.UIEventListener {
    private val appContext = app.applicationContext
    internal val lan by lazy { LanKeyboard(appContext, viewModelScope) }
    private val main = Handler(Looper.getMainLooper())
    private var audio: RemoteAudio? = null
    private val _state = MutableStateFlow(LinkState.CLOSED)
    val state = _state.asStateFlow()
    private val _inputEpoch = MutableStateFlow(0L)
    internal val inputEpoch = _inputEpoch.asStateFlow()
    val error = MutableStateFlow("")
    val negotiated = MutableStateFlow("")
    val needsAuth = MutableStateFlow(false)
    val certificate = MutableStateFlow<CertificatePrompt?>(null)
    private val graphicsPending = java.util.concurrent.atomic.AtomicBoolean()
    private val _visible = MutableStateFlow(true)
    internal val visibility = _visible.asStateFlow()
    private val visible get() = _visible.value

    internal fun beginDraw() = graphicsPending.set(false)

    fun setVisible(value: Boolean) {
        if (visible == value) return
        _visible.value = value
        if (instance != 0L && !intentional) LibFreeRDP.setVisible(instance, value)
        synchronized(frameLock) { scheduler.setVisibleLocked(value) }
        if (value) {
            beginDraw()
            repaint()
        }
    }

    val drawVersion = MutableStateFlow(0L)
    internal val cursorVersion = MutableStateFlow(0L)
    private val _remoteResolution = MutableStateFlow<Pair<Int, Int>?>(null)
    val remoteResolution = _remoteResolution.asStateFlow()
    val frameLock = Any()
    @Volatile
    var frame: Bitmap? = null
        private set

    internal val scheduler =
        FrameScheduler(
            main,
            frameLock,
            { if (instance == 0L || intentional) null else frame },
            ::repaint,
        )
    @Volatile private var vnc: VncClient? = null
    @Volatile private var instance = 0L
    @Volatile private var intentional = false
    @Volatile private var reconnectingHandle = 0L
    @Volatile private var certAnswer: CompletableFuture<Int>? = null
    @Volatile private var authAnswer: CompletableFuture<Pair<String, String>?>? = null
    var profile: Computer? = null
        private set

    internal fun retainedProfile(): Computer? =
        profile?.takeIf { !intentional && _state.value != LinkState.CLOSED }

    @Volatile private var savedCredentials: Pair<String, String>? = null
    private var dims = 1280 to 720
    @Volatile private var lastResizeRequest: Pair<Int, Int>? = null
    @Volatile private var activeLayout = KeyboardViewport.COMPACT_PORTRAIT
    internal var requestedScale: Int? = null
    private var sentScale: Int? = null
    internal fun needsRemoteScale(scale: Int?) = sentScale != scale
    private var screenResizePending = false
    private var pendingDesktopSize: Pair<Int, Int>? = null
    private val _vncResizable = MutableStateFlow(false)
    val vncResizable = _vncResizable.asStateFlow()
    private val _liveResizeBusy = MutableStateFlow(false)
    val liveResizeBusy = _liveResizeBusy.asStateFlow()

    // 显示控制通道只回报像素尺寸，倍率单独去重，避免等待不会到来的尺寸回调。
    internal fun applyRemoteScale(): Boolean {
        if (!needsRemoteScale(requestedScale)) return true
        if (!active() || _liveResizeBusy.value || vnc != null) return false
        // 切屏请求尚未回报时，倍率更新也要带上新尺寸，避免把画面改回旧尺寸。
        return sendRdpLayout(instance, pendingDesktopSize ?: remoteResolution.value ?: return false)
    }

    private fun sendRdpLayout(id: Long, size: Pair<Int, Int>): Boolean {
        val scale = requestedScale
        val (width, height) = size
        if (id == 0L) return false
        val sent = LibFreeRDP.sendMonitorLayout(
            id, width, height, scale ?: 100,
            remoteMillimeters(width, scale), remoteMillimeters(height, scale),
        )
        if (!sent) return false
        sentScale = scale
        return true
    }

    /** 窗口变化会取消上一次等待。发送成功不代表远端已经切换尺寸。 */
    suspend fun resizeDesktop(w: Int, h: Int, layout: KeyboardViewport): Boolean {
        val base = profile ?: return true
        val computer = base.forViewport(layout)
        if (computer.vnc && (!computer.vncResize || !_vncResizable.value)) return true
        if (_liveResizeBusy.value || !active() || w <= 0 || h <= 0) return true
        // 换屏后以稳定的新视口为固定轴基准，手动尺寸只在换屏时重新请求。
        if (activeLayout != layout) {
            activeLayout = layout
            // 自动固定轴以进入该布局时的视口为准，不受其他布局是否保存过分辨率影响。
            dims = w to h
            screenResizePending = base.layoutResolutions.isNotEmpty()
        }
        if (!computer.vnc && !screenResizePending && computer.width != null && computer.adaptiveFill == AdaptiveFill.OFF) return true
        val target = computer.desktopSize(w, h, dims)
        val id = instance
        val client = vnc
        pendingDesktopSize = target
        val result = try {
            requestDesktopSize(target, id, client, timeoutMs = 2400)
        } finally {
            if (pendingDesktopSize === target) pendingDesktopSize = null
        }
        if (result == LiveResizeResult.APPLIED && id == instance) screenResizePending = false
        // 不重复向拒绝调节尺寸的 VNC 服务端发送同一请求。
        if (client != null) {
            if (client === vnc && result != LiveResizeResult.APPLIED) lastResizeRequest = null
            return true
        }
        return result == LiveResizeResult.APPLIED || id != instance || !active()
    }

    /** 切屏和手动应用共用发送与确认逻辑，防止旧连接的请求写入新会话。 */
    private suspend fun requestDesktopSize(
        target: Pair<Int, Int>,
        id: Long,
        client: VncClient?,
        timeoutMs: Long,
    ) = applyMonitoredSize(
        target,
        remoteResolution,
        send = { size ->
            val sent = id == instance && client === vnc && active() &&
                (client?.requestSize(size.first, size.second) ?: sendRdpLayout(id, size))
            if (sent) lastResizeRequest = size
            sent
        },
        timeoutMs = timeoutMs,
        previousRequest = lastResizeRequest,
    )

    internal suspend fun changeResolution(
        choice: LiveResolution,
        viewport: Pair<Int, Int>?,
        layout: KeyboardViewport,
    ): LiveResizeResult {
        val id = instance
        val client = vnc
        if (client != null && !_vncResizable.value) return LiveResizeResult.UNAVAILABLE
        if (!active() || _liveResizeBusy.value) return LiveResizeResult.UNAVAILABLE
        val current = profile ?: return LiveResizeResult.UNAVAILABLE
        val base = if (current.vnc && !current.vncResize) current.copy(adaptiveFill = AdaptiveFill.OFF) else current
        val updated = base.rememberResolution(layout, choice)
        val computer = updated.forViewport(layout)
        if (choice is LiveResolution.Manual && manualSizeError(choice.width, choice.height, computer.adaptiveFill) != null)
            return LiveResizeResult.INVALID
        if (viewport == null && (choice == LiveResolution.Automatic || computer.adaptiveFill != AdaptiveFill.OFF))
            return LiveResizeResult.INVALID
        val view = viewport ?: dims
        val requested = computer.desktopSize(view.first, view.second, if (layout != activeLayout) view else dims)
        _liveResizeBusy.value = true
        try {
            val result = requestDesktopSize(requested, id, client, timeoutMs = 4000)
            if (id != instance || client !== vnc || !active()) return LiveResizeResult.UNAVAILABLE
            if (result == LiveResizeResult.APPLIED) {
                profile = if (client == null) updated else updated.copy(vncResize = true)
                if (activeLayout != layout) dims = view
                activeLayout = layout
                screenResizePending = false
                lastResizeRequest = requested
                negotiated.value = ""
            } else lastResizeRequest = null
            return result
        } finally {
            _liveResizeBusy.value = false
        }
    }

    private var microphone = false
    @Volatile private var mouseX = 0f
    @Volatile private var mouseY = 0f
    @Volatile
    internal var remotePointer = RemotePointer(null)
        private set

    @Volatile
    internal var pointerFollowsViewport = false
        private set

    private val keyboardSendError = "远端按键未能发送。"
    // 当前接口没有远端锁定状态回调，仅跟踪本次连接成功发出的按键。
    private val _capsLocked = MutableStateFlow(false)
    internal val capsLocked = _capsLocked.asStateFlow()

    // 即使按下后已松开，也不能把等待中的语音粘贴到新选择的位置。
    private var inputRevision = 0L
    private val motion = PointerMotion { x, y ->
        val bitmap = frame
        if (active() && instance != 0L && bitmap != null) {
            // 等待下一帧时远端可能已经切换分辨率。
            LibFreeRDP.sendCursorEvent(instance, minOf(x, bitmap.width - 1), minOf(y, bitmap.height - 1), 0x0800)
        }
    }

    private fun prioritizeInput(moving: Boolean = false) {
        if (!moving) motion.flush()
        if (visible) vnc?.input() ?: scheduler.input()
    }

    private val keys = RemoteKeys { vk, down ->
        prioritizeInput()
        if (down) inputRevision++
        val id = instance
        val ok =
            _state.value == LinkState.CONNECTED &&
                (vnc?.key(vk, down) ?: (id != 0L && LibFreeRDP.sendKeyEvent(id, vk, down)))
        if (ok && down && vk == VK_CAPITAL) _capsLocked.update { !it }
        if (!ok && active()) notifyInput(keyboardSendError)
        ok
    }

    private val buttons = PointerButtons { right, down ->
        prioritizeInput()
        if (down) inputRevision++
        vnc?.button(mouseX.roundToInt(), mouseY.roundToInt(), right, down) ?: LibFreeRDP.sendCursorEvent(
            instance, mouseX.roundToInt(), mouseY.roundToInt(), rdpPointerButtonFlags(right, down)
        )
    }

    fun cursor() = mouseX to mouseY

    private fun repaintCursor() {
        if (visible) cursorVersion.update { it + 1 }
    }

    private fun repaint() {
        if (visible) drawVersion.update { it + 1 }
    }

    fun avcAvailable() = runCatching { LibFreeRDP.hasH264Support() }.getOrDefault(false)

    @Volatile private var clipboardForeground = false
    @Volatile private var foregroundEpoch = 0L
    private var lastClipboard: String? = null
    private var clipboardMounted = false
    private val cb by lazy {
        appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    }
    private val cbListener =
        ClipboardManager.OnPrimaryClipChangedListener {
            val id = instance
            if (!canSendClipboard(profile?.clipboard) || !clipboardForeground || !active())
                return@OnPrimaryClipChangedListener
            val clip =
                runCatching { cb.primaryClip }.getOrNull() ?: return@OnPrimaryClipChangedListener
            if (
                clip.description.extras?.getBoolean(SENSITIVE_CLIP_KEY) == true ||
                    clip.itemCount == 0
            )
                return@OnPrimaryClipChangedListener
            val text = clip.getItemAt(0).text?.toString() ?: return@OnPrimaryClipChangedListener
            if (
                id == instance &&
                    text != lastClipboard &&
                    text.length <= MAX_CLIPBOARD_CHARS &&
                    (vnc?.clipboard(text) ?: LibFreeRDP.sendClipboardData(id, text))
            )
                lastClipboard = text
        }

    private fun updateClipboardListener() {
        val mount = clipboardForeground && active() && canSendClipboard(profile?.clipboard)
        if (clipboardMounted == mount) return
        if (mount) cb.addPrimaryClipChangedListener(cbListener)
        else cb.removePrimaryClipChangedListener(cbListener)
        clipboardMounted = mount
    }

    fun start(
        p: Computer,
        username: String,
        password: String,
        width: Int,
        height: Int,
        micAllowed: Boolean,
        layout: KeyboardViewport,
        remoteScale: Int? = null,
    ) {
        if (instance != 0L || vnc != null) return
        profile = p
        requestedScale = remoteScale
        activeLayout = layout
        screenResizePending = false
        _remoteResolution.value = null
        savedCredentials = username to password
        dims = width to height
        microphone = micAllowed
        synchronized(frameLock) {
            frame = null
            scheduler.resetLocked(if (p.vnc) FrameRefresh.REALTIME else p.frameRefresh)
        }
        remotePointer = RemotePointer(null)
        pointerFollowsViewport = false
        repaint()
        connect()
    }

    private val timing = ConnectionTiming()
    @Volatile private var blockedRecovery = false
    private var generation = 0L
    private val recovery = NetworkRecovery(appContext, main) {
        if (!intentional && visible && _state.value == LinkState.FAILED) retry()
    }
    private val reconnectTimeout = Runnable {
        if (_state.value == LinkState.RECONNECTING && instance != 0L && !intentional) {
            error.value = "重连超时，请检查网络后重试。"
            LibFreeRDP.cancelConnection(instance)
        }
    }

    private fun connect() {
        val p = profile?.forViewport(activeLayout) ?: return
        if (instance != 0L || _state.value == LinkState.CONNECTING) return
        recovery.stop()
        error.value = ""
        negotiated.value = ""
        lastResizeRequest = null
        pendingDesktopSize = null
        intentional = false
        blockedRecovery = false
        _state.value = LinkState.CONNECTING
        timing.start()
        val attempt = ++generation
        if (p.vnc) {
            connectVnc(p)
            return
        }
        val size = dims
        val scale = requestedScale
        sentScale = scale
        val mic = microphone
        viewModelScope.launch(Dispatchers.IO) {
            val prepared = try {
                val networkProfile = p.forCurrentNetwork(appContext)
                // 只给底层协商文字通道，手机剪贴板监听和普通发送仍读取原电脑配置。
                val profile = networkProfile.voiceTransport(VoiceOptions(appContext).enabled)
                ConnectionPreparation.prepare(
                    appContext, p.encoder, profile.arguments(size.first, size.second, mic, scale)
                )
            } catch (_: IllegalArgumentException) {
                ConnectionPreparation(error = "请检查连接参数。")
            }
            // 用户可能已退出或改连另一台电脑。过期句柄从未启动，无需取消连接。
            main.post {
                if (attempt != generation || intentional) {
                    if (prepared.handle != 0L) disposal.launch { LibFreeRDP.freeInstance(prepared.handle) }
                } else startPrepared(prepared)
            }
        }
    }

    private fun connectVnc(p: Computer) {
        val client = VncClient()
        vnc = client
        _capsLocked.value = false
        val password = savedCredentials?.second.orEmpty()
        viewModelScope.launch(Dispatchers.IO) {
            val failure = runCatching {
                client.run(p, password, visibility,
                    resize = { area, supported, changed ->
                        synchronized(frameLock) {
                            if (vnc === client) {
                                if (changed) setFrameSize(area.width, area.height, false)
                                _vncResizable.value = supported
                            }
                        }
                    },
                    paint = { x, y, w, h, pixels ->
                        synchronized(frameLock) {
                            if (vnc === client) frame?.setPixels(pixels, 0, w, x, y, w, h)
                        }
                    },
                    clipboard = if (canReceiveClipboard(p.clipboard)) {
                        { data -> receiveClipboard(0L, client, data) }
                    } else null,
                    connected = {
                        main.post {
                            if (vnc === client) {
                                timing.connected()
                                recovery.watch()
                                _state.value = LinkState.CONNECTED
                                updateClipboardListener()
                            }
                        }
                    },
                    present = {
                        if (vnc === client) {
                            timing.firstFrame()
                            if (visible && graphicsPending.compareAndSet(false, true)) repaint()
                        }
                    },
                )
            }.exceptionOrNull()
            main.post {
                // 旧连接的读线程可能晚于下一次登录退出。
                if (vnc !== client) return@post
                error.value = when (failure) {
                    is VncFailure -> failure.message.orEmpty()
                    is java.net.SocketTimeoutException -> "VNC 连接超时。"
                    else -> "VNC 连接中断，请检查网络和远端屏幕共享设置。"
                }
                if (_state.value == LinkState.CONNECTED && failure !is VncFailure)
                    recovery.afterDisconnect()
                else recovery.stop()
                clearVnc(client, LinkState.FAILED)
            }
        }
    }

    private fun clearVnc(client: VncClient, state: LinkState) {
        synchronized(frameLock) {
            vnc = null
            _vncResizable.value = false
        }
        disposal.launch { client.close() }
        lastClipboard = null
        updateClipboardListener()
        keys.releaseAll(notifyRemote = false)
        buttons.clear()
        _inputEpoch.update { it + 1 }
        inputNotice.value = null
        synchronized(frameLock) {
            frame = null
            scheduler.resetLocked()
        }
        _remoteResolution.value = null
        beginDraw()
        _state.value = state
        repaint()
    }

    private fun startPrepared(prepared: ConnectionPreparation) {
        val handle = prepared.handle
        if (handle == 0L) {
            error.value = prepared.error
            _state.value = LinkState.FAILED
            return
        }
        _capsLocked.value = false
        instance = handle
        LibFreeRDP.register(handle, this)
        if (!visible) LibFreeRDP.setVisible(handle, false)
        if (profile?.audio == AudioMode.DEVICE) audio = RemoteAudio(appContext, main)
        if (!runCatching { LibFreeRDP.connect(handle) }.getOrDefault(false)) {
            error.value = "无法启动远程连接。"
            cleanup(handle, false)
        }
    }

    fun cancelRecovery() = recovery.stop()

    /** 断线期间也可能旋转或折叠，重试时使用当前布局发起协商。 */
    internal fun prepareRetry(layout: KeyboardViewport, width: Int, height: Int) {
        if (_state.value != LinkState.FAILED || width <= 0 || height <= 0) return
        activeLayout = layout
        dims = width to height
        screenResizePending = false
    }

    fun retry() {
        if (_state.value == LinkState.FAILED) connect()
    }

    fun retryWithCredentials(username: String, password: String) {
        if (_state.value != LinkState.FAILED || instance != 0L) return
        savedCredentials = username to password
        connect()
    }

    fun close() {
        if (intentional) return
        motion.reset()
        lan.stop()
        intentional = true
        generation++
        recovery.stop()
        main.removeCallbacks(reconnectTimeout)
        savedCredentials = null
        certAnswer?.complete(0)
        authAnswer?.complete(null)
        releaseKeys()
        vnc?.let {
            clearVnc(it, LinkState.CLOSED)
            return
        }
        val id = instance
        if (id == 0L) {
            _state.value = LinkState.CLOSED
            return
        }
        // 退出页面不等网络断开。终止回调到达前保留句柄，避免串用共享音频设备。
        audio?.close()
        audio = null
        certificate.value = null
        needsAuth.value = false
        updateClipboardListener()
        synchronized(frameLock) {
            frame = null
            scheduler.resetLocked()
        }
        _remoteResolution.value = null
        _state.value = LinkState.CLOSING
        val stopMic = microphone && profile?.mic == true
        disposal.launch {
            LibFreeRDP.cancelConnection(id)
            if (stopMic) LibFreeRDP.stopMicrophone(id)
        }
    }

    internal fun answerCertificate(trust: CertificateTrust) {
        if (trust == CertificateTrust.REJECT) blockedRecovery = true
        certAnswer?.complete(trust.native)
    }

    fun answerAuthentication(user: String?, pass: String) {
        if (user == null) blockedRecovery = true
        authAnswer?.complete(user?.let { it to pass })
    }

    fun foreground(v: Boolean) {
        if (v) audio?.foreground()
        if (clipboardForeground != v) {
            foregroundEpoch++
            clipboardForeground = v
        }
        if (!v) {
            motion.flush()
            motion.reset()
            inputNotice.value = null
            _inputEpoch.update { it + 1 }
            releaseKeys()
        }
        updateClipboardListener()
        if (instance != 0L) LibFreeRDP.setForeground(instance, v)
    }

    private fun cleanup(id: Long, closed: Boolean) {
        if (instance != id) return
        main.removeCallbacks(reconnectTimeout)
        val interrupted = !closed && _state.value == LinkState.RECONNECTING && !blockedRecovery
        if (interrupted) recovery.afterDisconnect() else recovery.stop()
        motion.reset()
        instance = 0
        reconnectingHandle = 0
        LibFreeRDP.unregister(id)
        audio?.close()
        audio = null
        disposal.launch { LibFreeRDP.freeInstance(id) }
        keys.releaseAll(notifyRemote = false)
        buttons.clear()
        lastClipboard = null
        inputNotice.value = null
        _inputEpoch.update { it + 1 }
        certAnswer?.complete(0)
        authAnswer?.complete(null)
        certificate.value = null
        needsAuth.value = false
        updateClipboardListener()
        synchronized(frameLock) {
            frame = null
            scheduler.resetLocked()
        }
        _remoteResolution.value = null
        remotePointer = RemotePointer(null)
        beginDraw()
        repaint()
        _state.value = if (closed) LinkState.CLOSED else LinkState.FAILED
    }

    override fun OnPreConnect(instance: Long) = Unit

    private fun resumeInput(id: Long, onlyAfterReconnect: Boolean = false) {
        if (
            instance != id ||
                intentional ||
                (onlyAfterReconnect && _state.value != LinkState.RECONNECTING)
        )
            return
        main.removeCallbacks(reconnectTimeout)
        if (!clipboardForeground) LibFreeRDP.setForeground(id, false)
        timing.connected()
        recovery.watch()
        reconnectingHandle = 0
        _state.value = LinkState.CONNECTED
        buttons.flush()
        keys.flushPendingReleases()
        updateClipboardListener()
    }

    override fun OnConnectionSuccess(instance: Long) {
        main.post { resumeInput(instance) }
    }

    override fun OnConnectionFailure(instance: Long) {
        // 释放句柄前读取错误码，日志中不记录参数和凭据。
        val native = runCatching { LibFreeRDP.lastError(instance) }.getOrNull()
        main.post {
            if (this.instance != instance) return@post
            if (!isTransportFailure(native)) blockedRecovery = true
            if (!intentional && error.value.isBlank()) error.value = connectionError(native)
            cleanup(instance, intentional)
        }
    }

    override fun OnDisconnecting(instance: Long) = Unit

    override fun OnDisconnected(instance: Long) {
        main.post {
            if (this.instance != instance) return@post
            if (!intentional && error.value.isBlank()) error.value = "远端已断开连接。"
            cleanup(instance, intentional)
        }
    }

    override fun OnSettingsChanged(width: Int, height: Int, bpp: Int) {
        // 首次连接时在此处获取画面尺寸，后续调整才会触发尺寸回调。
        setFrameSize(width, height, preserveSameSize = true)
        noteNegotiatedSize(width, height, bpp)
    }

    private fun noteNegotiatedSize(width: Int, height: Int, bpp: Int) {
        val p = profile ?: return
        val expected = lastResizeRequest ?: p.forViewport(activeLayout).desktopSize(dims.first, dims.second)
        negotiated.value =
            if (expected != (width to height) || (p.colorDepth != null && p.colorDepth != bpp))
                "远端实际使用 ${width} × ${height} · ${bpp} 位"
            else ""
    }

    override fun OnReconnecting(inst: Long) {
        if (instance != inst || intentional) return
        reconnectingHandle = inst
        main.post {
            if (instance != inst || intentional) return@post
            motion.reset()
            if (_state.value != LinkState.RECONNECTING) main.postDelayed(reconnectTimeout, 45_000)
            timing.reconnecting()
            sentScale = 0
            buttons.release(sendNow = false)
            keys.retainReleasesForReconnect()
            lastResizeRequest = null
            inputNotice.value = null
            _inputEpoch.update { it + 1 }
            _state.value = LinkState.RECONNECTING
            updateClipboardListener()
        }
    }

    override fun OnAuthenticate(
        user: StringBuilder,
        domain: StringBuilder,
        pass: StringBuilder,
    ): Boolean {
        val credentials =
            savedCredentials
                ?: run {
                    val pending = CompletableFuture<Pair<String, String>?>()
                    authAnswer = pending
                    try {
                        if (intentional) return false
                        needsAuth.value = true
                        pending.get(90, TimeUnit.SECONDS)
                    } catch (_: Exception) {
                        null
                    } finally {
                        authAnswer = null
                        needsAuth.value = false
                    }
                }
                ?: return false
        val (login, secret) = credentials
        val sep = login.indexOf('\\')
        user.setLength(0)
        user.append(if (sep >= 0) login.substring(sep + 1) else login)
        domain.setLength(0)
        if (sep >= 0) domain.append(login.substring(0, sep))
        pass.setLength(0)
        pass.append(secret)
        return !intentional
    }

    override fun OnGatewayAuthenticate(u: StringBuilder, d: StringBuilder, p: StringBuilder) = false

    override fun OnVerifiyCertificateEx(
        host: String,
        port: Long,
        commonName: String,
        subject: String,
        issuer: String,
        fingerprint: String,
        flags: Long,
    ): Int {
        val pending = CompletableFuture<Int>()
        certAnswer = pending
        if (intentional) {
            certAnswer = null
            return 0
        }
        certificate.value = CertificatePrompt("$host:$port", subject, issuer, fingerprint, flags)
        return try {
            pending.get(90, TimeUnit.SECONDS)
        } catch (_: Exception) {
            blockedRecovery = true
            0
        } finally {
            certAnswer = null
            certificate.value = null
        }
    }

    private val certificateChanged = "远端证书已变化，已阻止连接。请向设备管理员核实证书。"

    override fun OnVerifyChangedCertificateEx(
        host: String,
        port: Long,
        commonName: String,
        subject: String,
        issuer: String,
        fingerprint: String,
        oldSubject: String,
        oldIssuer: String,
        oldFingerprint: String,
        flags: Long,
    ): Int {
        blockedRecovery = true
        error.value = certificateChanged
        return 0
    }

    override fun OnExperimentalFeature(feature: Int) = false

    override fun OnGraphicsResize(width: Int, height: Int, bpp: Int) {
        setFrameSize(width, height, preserveSameSize = false)
        noteNegotiatedSize(width, height, bpp)
    }

    private fun setFrameSize(width: Int, height: Int, preserveSameSize: Boolean) {
        if (intentional || width <= 0 || height <= 0 || width.toLong() * height > 32_000_000L) return
        _remoteResolution.value = width to height
        synchronized(frameLock) {
            val old = frame
            if (old?.width == width && old.height == height) {
                if (preserveSameSize) return
                // 服务端可能重复通知相同尺寸，直接清空原位图。
                // 避免在切换时同时占用两份大尺寸帧缓冲。
                old.eraseColor(0)
            } else frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            scheduler.resetLocked()
            mouseX = if (old == null) width / 2f else mouseX.coerceIn(0f, (width - 1).toFloat())
            mouseY = if (old == null) height / 2f else mouseY.coerceIn(0f, (height - 1).toFloat())
        }
        repaint()
    }

    override fun OnGraphicsUpdate(x: Int, y: Int, width: Int, height: Int) {
        val id = instance
        if (id == 0L || intentional) return
        val drawNow =
            synchronized(frameLock) {
                val bitmap = frame ?: return
                val left = x.coerceIn(0, bitmap.width)
                val top = y.coerceIn(0, bitmap.height)
                val right =
                    (x.toLong() + width).coerceIn(left.toLong(), bitmap.width.toLong()).toInt()
                val bottom =
                    (y.toLong() + height).coerceIn(top.toLong(), bitmap.height.toLong()).toInt()
                val changed =
                    right > left &&
                        bottom > top &&
                        LibFreeRDP.updateGraphics(id, bitmap, left, top, right - left, bottom - top)
                if (changed) timing.firstFrame()
                changed && scheduler.changedLocked(left, top, right, bottom)
            }
        if (reconnectingHandle == id) {
            // 重连首帧可能被拆成许多更新块，只需通知主线程一次。
            reconnectingHandle = 0
            main.post { resumeInput(id, onlyAfterReconnect = true) }
        }
        // 同一显示帧内可能收到大量小块更新，只唤醒一次界面。
        if (drawNow && visible && graphicsPending.compareAndSet(false, true)) repaint()
    }

    override fun OnRemoteClipboardChanged(id: Long, data: String) =
        receiveClipboard(id, null, data)

    private fun receiveClipboard(id: Long, client: VncClient?, data: String) {
        val epoch = foregroundEpoch
        if (
            id != instance || client !== vnc ||
                !clipboardForeground ||
                !active() ||
                !canReceiveClipboard(profile?.clipboard) ||
                data.length > MAX_CLIPBOARD_CHARS
        )
            return
        main.post {
            if (
                !clipboardForeground ||
                    epoch != foregroundEpoch || client !== vnc ||
                    id != instance ||
                    !active() ||
                    !canReceiveClipboard(profile?.clipboard) ||
                    data == lastClipboard
            )
                return@post
            val previous = lastClipboard
            lastClipboard = data
            if (runCatching { cb.setPrimaryClip(remoteTextClip(data)) }.isFailure)
                lastClipboard = previous
        }
    }

    override fun OnRemoteClipboardImageChanged(data: ByteArray) = Unit

    override fun OnPointerSet(p: IntArray, w: Int, h: Int, x: Int, y: Int) {
        if (w !in 1..384 || h !in 1..384 || p.size != w * h) return
        remotePointer =
            RemotePointer(
                Bitmap.createBitmap(p, w, h, Bitmap.Config.ARGB_8888),
                x.coerceIn(0, w - 1),
                y.coerceIn(0, h - 1),
            )
        repaintCursor()
    }

    override fun OnPointerSetNull() {
        if (remotePointer.hidden) return
        remotePointer = RemotePointer(null, hidden = true)
        repaintCursor()
    }

    override fun OnPointerSetDefault() {
        val current = remotePointer
        if (current.bitmap == null && !current.hidden) return
        remotePointer = RemotePointer(null)
        repaintCursor()
    }

    override fun OnRailWindowUpdate(id: Long, w: Int, h: Int, p: IntArray) = Unit

    override fun OnRailWindowMove(id: Long, x: Int, y: Int, w: Int, h: Int) = Unit

    override fun OnRailWindowHide(id: Long) = Unit

    override fun OnRailWindowDestroy(id: Long) = Unit

    override fun OnRailSessionEnd() = Unit

    override fun OnRailMonitoredDesktop(ids: LongArray, id: Long) = Unit

    private fun active() = (instance != 0L || vnc != null) && !intentional && _state.value == LinkState.CONNECTED

    internal fun shortcut(modifiers: List<Int>, code: Int, epoch: Long) {
        if (!active() || !clipboardForeground || epoch != _inputEpoch.value) return
        if (!keys.chord(modifiers, code)) notifyInput(keyboardSendError)
    }

    /** RDP 使用 Windows 快捷键，VNC 沿用键盘的 Mac 映射。 */
    internal fun padAction(action: PadAction, epoch: Long) {
        if (!active() || !clipboardForeground || epoch != _inputEpoch.value || !keys.idle) return
        val mac = vnc != null
        val command = VirtualKey.WIN.code
        val alt = VirtualKey.ALT.code
        when (action) {
            PadAction.PREVIOUS -> shortcut(listOf(if (mac) command else alt), VirtualKey.TAB.code, epoch)
            PadAction.DESKTOP -> shortcut(listOf(command), if (mac) 0x72 else 'D'.code, epoch)
            PadAction.CLOSE -> shortcut(listOf(if (mac) command else alt), if (mac) 'Q'.code else 0x73, epoch)
            PadAction.ZOOM_IN, PadAction.ZOOM_OUT -> {
                val expand = action == PadAction.ZOOM_IN
                if (mac) {
                    shortcut(listOf(command), if (expand) 0xBB else 0xBD, epoch)
                } else {
                    // 每个滚轮刻度单独释放 Ctrl，触摸中断或网页断开不会卡键。
                    val ctrl = VirtualKey.CTRL.code
                    if (!keys.event(ctrl, true, fromDeck = true)) return
                    try {
                        scrollDeck(if (expand) DeckScroll.UP else DeckScroll.DOWN)
                    } finally {
                        keys.event(ctrl, false, fromDeck = true)
                    }
                }
            }
        }
    }

    internal fun acceptsWeb(epoch: Long) = active() && clipboardForeground && epoch == _inputEpoch.value

    internal fun webKey(code: Int, down: Boolean) =
        active() && keys.webEvent(code, down)

    internal fun webButton(right: Boolean, down: Boolean) =
        active() && buttons.event(right, down, fromWeb = true)

    fun tapKey(code: Int) {
        deckKey(code, true)
        deckKey(code, false)
    }

    fun deckKey(code: Int, down: Boolean) = deckKey(code, down, _inputEpoch.value)

    internal fun deckKey(code: Int, down: Boolean, epoch: Long) {
        if (active() && epoch == _inputEpoch.value) keys.event(code, down, fromDeck = true)
    }

    /** 输入法单独发送了修饰键时，继续走原始按键路径，避免重复按下 Shift。 */
    internal fun tryImeCharacter(character: Int): Boolean {
        if (character !in 0x20..0x7E || !keys.idle) return false
        text(character.toChar().toString())
        return true
    }

    fun key(code: Int, down: Boolean) {
        if (active()) keys.event(code, down, fromDeck = false)
    }

    fun releaseKeys() {
        buttons.release(sendNow = (instance != 0L || vnc != null) && _state.value == LinkState.CONNECTED)
        when (_state.value) {
            LinkState.CONNECTED -> keys.releaseAll(notifyRemote = true)
            LinkState.RECONNECTING -> keys.retainReleasesForReconnect()
            else -> keys.releaseAll(notifyRemote = false)
        }
    }

    internal class InputNotice(val message: String, val action: (() -> Unit)?)
    internal val inputNotice = MutableStateFlow<InputNotice?>(null)
    private val clearNotice = Runnable { inputNotice.value = null }

    private fun notifyInput(message: String, action: (() -> Unit)? = null) {
        main.removeCallbacks(clearNotice)
        inputNotice.value = InputNotice(message, action)
        main.postDelayed(clearNotice, if (action == null) 3000L else 8000L)
    }

    /** 输入法提交的文字可能包含密码，只有用户明确点击才写入远端剪贴板。 */
    private fun offerRemoteCopy(text: String) {
        if (!clipboardForeground || !canSendClipboard(profile?.clipboard)) {
            notifyInput("当前连接无法直接输入此文本，请开启向远端共享剪贴板")
            return
        }
        val epoch = _inputEpoch.value
        val id = instance
        notifyInput("无法直接输入，点此复制到远端剪贴板") {
            if (epoch == _inputEpoch.value && id == instance && active() &&
                clipboardForeground && canSendClipboard(profile?.clipboard)
            ) {
                if (LibFreeRDP.sendClipboardData(id, text)) {
                    lastClipboard = text
                    notifyInput("已发送，请在远端粘贴")
                } else notifyInput("远端剪贴板不可用")
            }
        }
    }

    internal fun voiceNotice(message: String) = notifyInput(message)

    internal suspend fun inputMessage(value: String, epoch: Long, fromEditor: Boolean = false): String? {
        if (!active() || !clipboardForeground || epoch != _inputEpoch.value) return "连接已变化，请重新输入"
        if (!keys.idle) return "请先松开其他按键"
        // 避免文字中的换行在终端或聊天窗口被当成回车。
        val line = value.replace(messageBreaks, " ")
        if (line.length > 4096) return "文字过长，请分段输入"
        if (vnc == null && !LibFreeRDP.isUnicodeInputSupported(instance)) {
            // 手动输入英文和符号时沿用直接键入路径，不依赖语音输入协商的剪贴板通道。
            if (fromEditor && canTypeAsKeys(line)) {
                return if (keys.typeAscii(line, _capsLocked.value)) null else "输入中断，请核对电脑上的文字"
            }
            val id = instance
            val revision = inputRevision
            return pasteVoice(line, keys, { LibFreeRDP.sendClipboardData(id, it) }, {
                id == instance && active() && clipboardForeground && epoch == _inputEpoch.value &&
                    revision == inputRevision && lastClipboard == line
            }) { lastClipboard = line }
        }
        return if (sendText(line)) null else "输入中断，请核对电脑上的文字"
    }

    fun text(text: String) {
        if (text.isNotEmpty()) inputRevision++
        sendText(text)
    }

    private fun sendText(text: String): Boolean {
        if (text.isEmpty() || !active()) return false
        inputNotice.value = null
        if (text.length > 4096) {
            notifyInput("文本过长，请分段输入")
            return false
        }
        prioritizeInput()
        vnc?.let { return it.text(text) }
        if (!LibFreeRDP.isUnicodeInputSupported(instance)) {
            if (!canTypeAsKeys(text)) offerRemoteCopy(text)
            else if (!keys.typeAscii(text, _capsLocked.value)) notifyInput(keyboardSendError)
            else return true
            return false
        }
        for (c in text) {
            if (!LibFreeRDP.sendUnicodeKeyEvent(instance, c.code, true) ||
                !LibFreeRDP.sendUnicodeKeyEvent(instance, c.code, false)
            ) {
                notifyInput(keyboardSendError)
                return false
            }
        }
        return true
    }

    fun move(x: Int, y: Int) = moveCursor(x.toFloat(), y.toFloat(), follow = false)

    fun relative(dx: Float, dy: Float) = moveCursor(mouseX + dx, mouseY + dy, follow = true)

    private fun moveCursor(x: Float, y: Float, follow: Boolean) {
        if (!active()) return
        // 只读已发布的位图尺寸，不等待像素复制。亚像素位移继续累积。
        val b = frame ?: return
        val oldX = mouseX.roundToInt()
        val oldY = mouseY.roundToInt()
        mouseX = x.coerceIn(0f, (b.width - 1).toFloat())
        mouseY = y.coerceIn(0f, (b.height - 1).toFloat())
        val px = mouseX.roundToInt()
        val py = mouseY.roundToInt()
        val changedMode = pointerFollowsViewport != follow
        pointerFollowsViewport = follow
        if (!changedMode && px == oldX && py == oldY) return
        prioritizeInput(moving = true)
        val client = vnc
        when {
            client != null -> client.pointer(px, py)
            // 保留按住鼠标时的完整路径，远端画笔和拖选依赖中间点。
            buttons.held -> LibFreeRDP.sendCursorEvent(instance, px, py, 0x0800)
            else -> motion.move(px, py)
        }
        repaintCursor()
    }

    fun button(right: Boolean = false, down: Boolean) {
        tryPointerButton(right, down)
    }

    internal fun tryPointerButton(right: Boolean, down: Boolean): Boolean {
        if (!active()) return false
        return buttons.event(right, down)
    }

    fun scroll(down: Boolean) = scrollDeck(if (down) DeckScroll.DOWN else DeckScroll.UP)

    internal fun scrollDeck(direction: DeckScroll) {
        if (!active()) return
        prioritizeInput()
        vnc?.let {
            val bit = when (direction) {
                DeckScroll.UP -> 8
                DeckScroll.DOWN -> 16
                DeckScroll.LEFT -> 32
                DeckScroll.RIGHT -> 64
            }
            it.pointer(mouseX.roundToInt(), mouseY.roundToInt(), bit)
            return
        }
        // 发送前由 FreeRDP 检查服务端是否支持横向滚动。
        LibFreeRDP.sendCursorEvent(instance, 0, 0, rdpWheelFlags(direction))
    }

    override fun onCleared() {
        close()
    }
}
