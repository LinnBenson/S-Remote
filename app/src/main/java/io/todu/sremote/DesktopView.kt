package io.todu.sremote

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.hypot

internal fun pointerScale(w: Int, h: Int, density: Float): Float =
    density * minOf(1f, 15f / maxOf(w, h))

/** 绘制远端桌面和光标，并将本地输入映射到远端坐标。 */
class DesktopView(context: Context) : FrameLayout(context) {
    // 光标单独记录绘图指令。移动时只更新这一层，不占用桌面像素锁。
    private val cursorLayer = object : View(context) {
        override fun onDraw(canvas: Canvas) = drawCursor(canvas)
    }

    var session: RdpSession? = null
    var relativeMode = false
    var deckVisible = false
    var webKeyboardConnected = false
    var zoom = 1f
    var imeEnabled = false
        set(value) {
            if (!value) {
                connectionId++
                virtualKeys?.clear()
            }
            field = value
        }
    var showEntireAtBase = false
    private val fitting
        get() = showEntireAtBase && zoom <= 1.001f

    private var ignoreOutside = false
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val ui = Handler(Looper.getMainLooper())
    internal var pendingKeys by mutableStateOf("")
        private set
    // 延迟发送的 Tab、Esc 也必须属于创建它们的输入连接。
    private var imeEpoch = -1L
    private var connectionId = 0L
    private val virtualKeys = virtualKeyBindings(context).takeIf { it.isNotEmpty() }?.let { bindings ->
        VirtualKeys(
            bindings,
            display = { pendingKeys = it },
            literal = { session?.text(it) },
            send = { modifiers, key -> session?.shortcut(modifiers, key, imeEpoch) },
            schedule = { ui.postDelayed(it, 300) },
            cancel = { ui.removeCallbacks(it) },
        )
    }

    private var panX = 0f
    private var panY = 0f
    private var lastCursor: Pair<Float, Float>? = null
    private var oldX = 0f
    private var oldY = 0f
    private var firstX = 0f
    private var firstY = 0f
    private var two = false
    private var moved = false
    private var held = false
    private var wheel = 0f
    private var externalButtons = 0
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val desktopRect = RectF()
    private val cursorRect = RectF()
    private val cursorPath = Path()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var lastTapUp = -1L
    private var tapTransform: DesktopTransform? = null
    private var tapX = 0
    private var tapY = 0
    private var dragCandidate = false
    private var horizontalScroll = false
    private var touchWheel = 0f
    private val wheelStep get() = 12f * resources.displayMetrics.density * 100f / mouseSettings.scrollSpeed
    private var pairTap = false
    private var secondX = 0f
    private var secondY = 0f
    private var secondId = -1
    private var longPressed = false
    private val touchHold = Runnable {
        val s = session ?: return@Runnable
        if (relativeMode || ignoreOutside || two || moved || longPressed) return@Runnable
        val g = geometry() ?: return@Runnable
        if (!g.contains(firstX, firstY)) return@Runnable
        s.move(g.x(firstX), g.y(firstY))
        held = s.tryPointerButton(right = false, down = true)
        longPressed = true
        if (held) mouseOutput.keyFeedback()
    }
    private var mouseGestures: DesktopMouseGestures? = null
    private var mouseScale = 1f
    private val mouseOutput = object : DeckInput.Output {
        override fun relative(dx: Float, dy: Float) {
            session?.relative(dx * mouseScale, dy * mouseScale)
        }

        override fun button(right: Boolean, down: Boolean) {
            session?.button(right, down)
        }

        override fun dragButton(right: Boolean, down: Boolean) =
            session?.tryPointerButton(right, down) == true

        override fun scroll(direction: DeckScroll) {
            session?.scrollDeck(direction)
        }

        override fun keyFeedback() {
            mouseSettings.haptics.effect?.let { performHapticFeedback(it) }
        }

        override fun key(vk: Int, down: Boolean) = Unit
        override fun fn() = Unit
        override fun toggleMenu() = Unit
    }

    internal var mouseSettings = KeyboardSettings()
        set(value) {
            if (field.scrollSpeed != value.scrollSpeed) {
                mouseGestures?.cancel()
                mouseGestures = null
            }
            field = value
        }

    private fun handleMouseGesture(event: MotionEvent, scale: Float) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) requestFocus()
        mouseScale = mouseSettings.pointerSpeed / (100f * scale)
        val gestures = mouseGestures ?: DesktopMouseGestures(
            slop.toFloat(), wheelStep,
            mouseOutput,
        ).also { mouseGestures = it }
        gestures.handle(event)
    }

    init {
        setWillNotDraw(false)
        addView(cursorLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = "远程桌面画面"
    }

    private val transforms = DesktopTransformCache()

    private fun geometry(): DesktopTransform? {
        val f = session?.frame ?: return null
        if (width <= 0 || height <= 0) return null
        return transforms.get(
            width,
            height,
            f.width,
            f.height,
            zoom,
            panX,
            panY,
            showEntireAtBase,
        )
    }

    fun resetZoom(v: Float) {
        zoom = v
        panX = 0f
        panY = 0f
        refreshDesktop()
    }

    internal fun refreshDesktop() {
        cursorLayer.invalidate()
        invalidate()
    }

    /** 仅当跟随鼠标需要平移视口时才连同桌面一起重绘。 */
    internal fun refreshCursor() {
        val s = session ?: return
        if (!deckVisible && !relativeMode && !webKeyboardConnected) return
        if (!fitting && s.pointerFollowsViewport) {
            val cursor = s.cursor()
            val g = geometry()
            if (g != null && cursor != lastCursor) {
                lastCursor = cursor
                val offset = g.panToReveal(cursor.first, cursor.second, width, height, slop.toFloat())
                if (panX != offset.first || panY != offset.second) {
                    panX = offset.first
                    panY = offset.second
                    invalidate()
                }
            }
        }
        cursorLayer.invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(16, 24, 39))
        val s = session ?: return
        s.beginDraw()
        synchronized(s.frameLock) {
            val f = s.frame ?: return
            val g = geometry() ?: return
            s.scheduler.displayedFrame(f)?.let { visible ->
                desktopRect.set(
                    g.left,
                    g.top,
                    g.left + f.width * g.scale,
                    g.top + f.height * g.scale,
                )
                canvas.drawBitmap(visible, null, desktopRect, paint)
            }
        }
    }

    private fun drawCursor(canvas: Canvas) {
        val s = session ?: return
        val g = geometry() ?: return
        val cursor = s.cursor()
        val pointer = s.remotePointer
        if (
            (deckVisible || relativeMode || webKeyboardConnected) &&
                (!pointer.hidden || webKeyboardConnected || relativeMode || s.pointerFollowsViewport) &&
                s.state.value == LinkState.CONNECTED
        ) {
            val x = g.left + cursor.first * g.scale
            val y = g.top + cursor.second * g.scale
            val dp = resources.displayMetrics.density
            val image = pointer.bitmap
            if (image != null) {
                val scale = pointerScale(image.width, image.height, dp)
                val left = x - pointer.hotX * scale
                val top = y - pointer.hotY * scale
                cursorRect.set(
                    left,
                    top,
                    left + image.width * scale,
                    top + image.height * scale,
                )
                canvas.drawBitmap(image, null, cursorRect, paint)
            } else {
                cursorPath.rewind()
                cursorPath.apply {
                    moveTo(x, y)
                    lineTo(x + 3.5f * dp, y + 13 * dp)
                    lineTo(x + 6.5f * dp, y + 8 * dp)
                    lineTo(x + 11f * dp, y + 5.5f * dp)
                    close()
                }
                cursorPaint.style = Paint.Style.FILL
                cursorPaint.color = Color.WHITE
                canvas.drawPath(cursorPath, cursorPaint)
                cursorPaint.style = Paint.Style.STROKE
                cursorPaint.strokeWidth = 1.1f * dp
                cursorPaint.color = Color.BLACK
                canvas.drawPath(cursorPath, cursorPaint)
            }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val s = session ?: return false
        if (e.actionMasked == MotionEvent.ACTION_CANCEL) {
            resetInput()
            return true
        }
        val g = geometry() ?: run {
            resetInput()
            return true
        }
        if (e.isFromSource(InputDevice.SOURCE_MOUSE)) {
            updateExternalMouse(s, g, e, cursorOnly = false)
            return true
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            ignoreOutside = !relativeMode && !g.contains(e.x, e.y)
            if (ignoreOutside || relativeMode) lastTapUp = -1L
        }
        if (ignoreOutside) return true
        if (relativeMode) {
            handleMouseGesture(e, g.scale)
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                requestFocus()
                pairTap = false
                longPressed = false
                // 第二次落指先不移动远端指针，避免细微偏差被放大成两次异地点击。
                dragCandidate = tapTransform === g && lastTapUp >= 0 &&
                    e.eventTime - lastTapUp in 0L..ViewConfiguration.getDoubleTapTimeout().toLong() &&
                    abs(e.x - firstX) <= slop * 2 && abs(e.y - firstY) <= slop * 2
                lastTapUp = -1L
                touchWheel = 0f
                firstX = e.x
                firstY = e.y
                oldX = e.x
                oldY = e.y
                moved = false
                two = false
                held = false
                multiTouch.end()
                tapTransform = g
                if (!dragCandidate) {
                    tapX = g.x(firstX)
                    tapY = g.y(firstY)
                    s.move(tapX, tapY)
                }
                ui.postAtTime(touchHold, e.downTime + POINTER_HOLD_MS)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                ui.removeCallbacks(touchHold)
                pairTap = !two && !moved && !longPressed && e.pointerCount == 2 &&
                    e.eventTime - e.downTime <= 105L
                if (pairTap) {
                    secondId = e.getPointerId(e.actionIndex)
                    secondX = e.getX(e.actionIndex)
                    secondY = e.getY(e.actionIndex)
                }
                if (held) {
                    s.button(down = false)
                    held = false
                }
                two = true
                updateMultiTouch(e, begin = true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount > 1) updateMultiTouch(e, begin = false)
                else if (!two) moveTouch(e, s, g)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                updateMultiTouch(e, begin = false)
                multiTouch.end()
            }
            MotionEvent.ACTION_UP -> {
                ui.removeCallbacks(touchHold)
                // 快速划动的最后一段位移有时只随抬起事件送达。
                if (!two) moveTouch(e, s, g)
                if (pairTap && isPairTap(e) && g.contains(firstX, firstY)) {
                    // 以第一指为准，另一指只用来区分左右键。
                    s.move(g.x(firstX), g.y(firstY))
                    if (s.tryPointerButton(right = true, down = true)) {
                        s.button(right = true, down = false)
                        mouseOutput.keyFeedback()
                    }
                } else if (held) s.button(down = false)
                else if (!moved && !two && !longPressed) {
                    if (clickTouch(s, g, e.eventTime)) performClick()
                }
                held = false
            }
        }
        return true
    }

    private fun clickTouch(s: RdpSession, g: DesktopTransform, time: Long): Boolean {
        // 换屏或缩放后，旧坐标已经不对应当前落点。
        val paired = dragCandidate && tapTransform === g
        if (tapTransform !== g) {
            if (!g.contains(firstX, firstY)) return false
            tapX = g.x(firstX)
            tapY = g.y(firstY)
            tapTransform = g
        }
        s.move(tapX, tapY)
        if (!s.tryPointerButton(right = false, down = true)) return false
        if (!s.tryPointerButton(right = false, down = false)) return false
        if (!paired) lastTapUp = time
        return true
    }

    private fun moveTouch(e: MotionEvent, s: RdpSession, g: DesktopTransform) {
        if (!moved) {
            val dx = e.x - firstX
            val dy = e.y - firstY
            if (dx * dx + dy * dy <= slop * slop) return
            ui.removeCallbacks(touchHold)
            moved = true
            horizontalScroll = abs(dx) > abs(dy)
            if (dragCandidate && !longPressed) {
                // 拖动仍从第二次实际按下的位置开始。
                s.move(g.x(firstX), g.y(firstY))
                held = s.tryPointerButton(right = false, down = true)
            }
        }
        if (dragCandidate || longPressed) {
            if (held) s.move(g.x(e.x), g.y(e.y))
            return
        }
        // 滚动期间让远端指针留在落点，避免跨过窗口边界后滚动目标改变。
        val delta = if (horizontalScroll) e.x - oldX else e.y - oldY
        oldX = e.x
        oldY = e.y
        touchWheel = scrollByDistance(touchWheel + delta, wheelStep, horizontalScroll, s::scrollDeck)
    }

    private val multiTouch = DesktopTouchGesture(
        slop.toFloat(),
        zoomContent = { action -> session?.let { it.padAction(action, it.inputEpoch.value) } },
        scroll = { session?.scrollDeck(it) },
        pan = ::panDesktop,
    )

    /** 两指分别检查，避免捏合时中心不动被误判为右键。 */
    private fun isPairTap(event: MotionEvent): Boolean {
        if (event.eventTime - event.downTime > 325L) return false
        for (i in 0 until event.pointerCount) {
            val second = event.getPointerId(i) == secondId
            val dx = event.getX(i) - (if (second) secondX else firstX)
            val dy = event.getY(i) - (if (second) secondY else firstY)
            if (dx * dx + dy * dy > slop * slop) return false
        }
        return true
    }

    private fun updateMultiTouch(event: MotionEvent, begin: Boolean) {
        if (pairTap && !isPairTap(event)) pairTap = false
        val count = event.pointerCount
        if (count !in 2..3 || longPressed) {
            multiTouch.end()
            return
        }
        var x = 0f
        var y = 0f
        for (i in 0 until count) {
            x += event.getX(i)
            y += event.getY(i)
        }
        val span = if (count == 2) hypot(event.x - event.getX(1), event.y - event.getY(1)) else 0f
        if (begin) multiTouch.begin(count, x / count, y / count, span, zoom)
        else multiTouch.move(count, x / count, y / count, span, wheelStep)
    }

    /** 只在超出视口的方向平移，抵达边缘后不再触发重绘。 */
    private fun panDesktop(dx: Float, dy: Float) {
        val g = geometry() ?: return
        val overflowX = (g.srcW * g.scale - width).coerceAtLeast(0f)
        val overflowY = (g.srcH * g.scale - height).coerceAtLeast(0f)
        val left = (g.left + dx).coerceIn(-overflowX, 0f)
        val top = (g.top + dy).coerceIn(-overflowY, 0f)
        val nextX = left + overflowX / 2
        val nextY = top + overflowY / 2
        if (nextX == panX && nextY == panY) return
        panX = nextX
        panY = nextY
        refreshDesktop()
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun updateExternalMouse(
        s: RdpSession,
        g: DesktopTransform,
        event: MotionEvent,
        cursorOnly: Boolean,
    ) {
        if (externalButtons == 0 && !g.contains(event.x, event.y)) return
        s.move(g.x(event.x), g.y(event.y))
        if (cursorOnly) return
        val buttons =
            if (
                event.actionMasked == MotionEvent.ACTION_CANCEL ||
                    event.actionMasked == MotionEvent.ACTION_UP
            )
                0
            else event.buttonState
        val changed = externalButtons xor buttons
        if ((changed and MotionEvent.BUTTON_PRIMARY) != 0)
            s.button(down = (buttons and MotionEvent.BUTTON_PRIMARY) != 0)
        if ((changed and MotionEvent.BUTTON_SECONDARY) != 0)
            s.button(right = true, down = (buttons and MotionEvent.BUTTON_SECONDARY) != 0)
        externalButtons = buttons
    }

    override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): PointerIcon? {
        return if (
            session?.state?.value == LinkState.CONNECTED &&
                event.isFromSource(InputDevice.SOURCE_MOUSE)
        )
            PointerIcon.getSystemIcon(context, PointerIcon.TYPE_NULL)
        else super.onResolvePointerIcon(event, pointerIndex)
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (
            event.isFromSource(InputDevice.SOURCE_MOUSE) &&
                event.actionMasked != MotionEvent.ACTION_HOVER_EXIT
        ) {
            val s = session
            val g = geometry()
            if (s != null && g != null) {
                updateExternalMouse(s, g, event, cursorOnly = true)
                return true
            }
        }
        return super.onHoverEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_MOUSE)) {
            val s = session
            val g = geometry()
            if (s != null && g != null)
                when (event.actionMasked) {
                    MotionEvent.ACTION_BUTTON_PRESS,
                    MotionEvent.ACTION_BUTTON_RELEASE -> {
                        updateExternalMouse(s, g, event, cursorOnly = false)
                        return true
                    }
                    MotionEvent.ACTION_SCROLL -> {
                        if (!g.contains(event.x, event.y)) return true
                        updateExternalMouse(s, g, event, cursorOnly = true)
                        wheel += event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                        while (abs(wheel) >= 1f) {
                            s.scroll(wheel < 0)
                            wheel += if (wheel < 0) 1 else -1
                        }
                        return true
                    }
                }
        }
        return super.onGenericMotionEvent(event)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (!gainFocus) {
            connectionId++
            virtualKeys?.clear()
        }
    }

    private fun imeTap(code: Int) {
        if (virtualKeys?.press(code) != true) session?.tapKey(code)
    }

    override fun onCheckIsTextEditor() = imeEnabled

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (!imeEnabled) return null
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions =
            EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        // 输入法在焦点切换后仍可能回调旧连接，不能将旧组合键带到新会话。
        val target = session ?: return null
        val epoch = target.inputEpoch.value
        if (imeEpoch != epoch) virtualKeys?.clear()
        imeEpoch = epoch
        val generation = ++connectionId
        return object : BaseInputConnection(this, false) {
            private fun current() = generation == connectionId && imeEnabled && isFocused &&
                session === target && target.inputEpoch.value == epoch

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (!current()) return false
                val value = text?.toString() ?: return true
                if (virtualKeys?.text(value) != true) session?.text(value)
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (!current()) return false
                repeat(beforeLength.coerceIn(0, 256)) { imeTap(0x08) }
                repeat(afterLength.coerceIn(0, 256)) { imeTap(0x2E) }
                return true
            }

            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) =
                deleteSurroundingText(beforeLength, afterLength)

            override fun performEditorAction(editorAction: Int): Boolean {
                if (!current()) return false
                imeTap(0x0D)
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (!current()) return false
                return imeEvent(event) || super.sendKeyEvent(event)
            }
        }
    }

    private fun imeEvent(event: KeyEvent): Boolean {
        val plus = event.keyCode == KeyEvent.KEYCODE_PLUS || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ADD
        // 部分输入法只在事件中附带 Shift 标记，例如加号对应的键码仍是等号。
        if (event.action == KeyEvent.ACTION_DOWN && !event.isCtrlPressed &&
            !event.isAltPressed && !event.isMetaPressed
        ) {
            val character = if (plus) '+'.code else event.unicodeChar
            if (virtualKeys != null && character >= 32 && character != 127 &&
                Character.isValidCodePoint(character) && virtualKeys.text(String(Character.toChars(character)))
            ) return true
            if (session?.tryImeCharacter(character) == true) return true
        }
        // 已按文本发送的键没有按下记录，RemoteKeys 会忽略对应的抬起事件。
        return physical(event, fromIme = true)
    }

    private fun physical(event: KeyEvent, fromIme: Boolean = false): Boolean {
        val k = event.keyCode
        val vk =
            when (k) {
                in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 0x41 + k - KeyEvent.KEYCODE_A
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> 0x30 + k - KeyEvent.KEYCODE_0
                in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> 0x70 + k - KeyEvent.KEYCODE_F1
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> 0x0D
                KeyEvent.KEYCODE_TAB -> 0x09
                KeyEvent.KEYCODE_SPACE -> 0x20
                KeyEvent.KEYCODE_DEL -> 0x08
                KeyEvent.KEYCODE_ESCAPE -> 0x1B
                KeyEvent.KEYCODE_DPAD_UP -> 0x26
                KeyEvent.KEYCODE_DPAD_DOWN -> 0x28
                KeyEvent.KEYCODE_DPAD_LEFT -> 0x25
                KeyEvent.KEYCODE_DPAD_RIGHT -> 0x27
                KeyEvent.KEYCODE_FORWARD_DEL -> 0x2E
                KeyEvent.KEYCODE_CAPS_LOCK -> VK_CAPITAL
                KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_NUMPAD_ADD -> 0x6B
                KeyEvent.KEYCODE_SHIFT_LEFT -> 0xA0
                KeyEvent.KEYCODE_SHIFT_RIGHT -> 0xA1
                KeyEvent.KEYCODE_CTRL_LEFT -> 0xA2
                KeyEvent.KEYCODE_CTRL_RIGHT -> 0xA3
                KeyEvent.KEYCODE_ALT_LEFT -> 0xA4
                KeyEvent.KEYCODE_ALT_RIGHT -> 0xA5
                KeyEvent.KEYCODE_META_LEFT -> 0x5B
                KeyEvent.KEYCODE_META_RIGHT -> 0x5C
                KeyEvent.KEYCODE_MINUS -> 0xBD
                KeyEvent.KEYCODE_EQUALS -> 0xBB
                KeyEvent.KEYCODE_COMMA -> 0xBC
                KeyEvent.KEYCODE_PERIOD -> 0xBE
                KeyEvent.KEYCODE_SLASH -> 0xBF
                KeyEvent.KEYCODE_GRAVE -> 0xC0
                KeyEvent.KEYCODE_LEFT_BRACKET -> 0xDB
                KeyEvent.KEYCODE_BACKSLASH -> 0xDC
                KeyEvent.KEYCODE_RIGHT_BRACKET -> 0xDD
                KeyEvent.KEYCODE_APOSTROPHE -> 0xDE
                KeyEvent.KEYCODE_SEMICOLON -> 0xBA
                else -> return false
            }
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return false
        if (fromIme && event.action == KeyEvent.ACTION_DOWN && !KeyEvent.isModifierKey(k) &&
            virtualKeys?.press(vk) == true
        ) return true
        session?.key(vk, event.action == KeyEvent.ACTION_DOWN)
        return true
    }

    private fun keyboardEvent(event: KeyEvent) =
        if (event.flags and KeyEvent.FLAG_SOFT_KEYBOARD != 0) imeEvent(event) else physical(event)

    override fun onKeyDown(keyCode: Int, event: KeyEvent) =
        keyboardEvent(event) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent) =
        keyboardEvent(event) || super.onKeyUp(keyCode, event)

    internal fun resetInput() {
        virtualKeys?.clear()
        mouseGestures?.cancel()
        multiTouch.end()
        ui.removeCallbacks(touchHold)
        if (held || (externalButtons and MotionEvent.BUTTON_PRIMARY) != 0)
            session?.button(down = false)
        if ((externalButtons and MotionEvent.BUTTON_SECONDARY) != 0)
            session?.button(right = true, down = false)
        externalButtons = 0
        lastTapUp = -1L
        tapTransform = null
        dragCandidate = false
        held = false
        two = false
        pairTap = false
        longPressed = false
        ignoreOutside = true
        wheel = 0f
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        // 弹窗或切到后台时取消待触发的长按，并清除双击落点。
        if (!hasWindowFocus) resetInput()
    }

    override fun onDetachedFromWindow() {
        resetInput()
        super.onDetachedFromWindow()
    }
}
