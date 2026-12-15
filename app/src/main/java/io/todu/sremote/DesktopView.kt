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
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import kotlin.math.abs

internal fun pointerScale(w: Int, h: Int, density: Float): Float =
    density * minOf(1f, 15f / maxOf(w, h))

/** 绘制远端桌面和光标，并将本地输入映射到远端坐标。 */
class DesktopView(context: Context) : View(context) {
    var session: RdpSession? = null
    var relativeMode = false
    var deckVisible = false
    var zoom = 1f
    var imeEnabled = false
    var showEntireAtBase = false
    private val fitting
        get() = showEntireAtBase && zoom <= 1.001f

    private var ignoreOutside = false
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val ui = Handler(Looper.getMainLooper())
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
    private var lastSpan = 0f
    private var wheel = 0f
    private var externalButtons = 0
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val desktopRect = RectF()
    private val cursorRect = RectF()
    private val cursorPath = Path()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val grab = Runnable {
        if (!two && !moved) {
            session?.button(down = true)
            held = true
        }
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
            slop.toFloat(), 12f * resources.displayMetrics.density * 100f / mouseSettings.scrollSpeed,
            mouseOutput,
        ).also { mouseGestures = it }
        gestures.handle(event)
    }

    init {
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
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(16, 24, 39))
        val s = session ?: return
        s.beginDraw()
        synchronized(s.frameLock) {
            val f = s.frame ?: return
            var g = geometry() ?: return
            val cursor = s.cursor()
            if ((deckVisible || relativeMode) && !fitting && s.pointerFollowsViewport && cursor != lastCursor) {
                val offset =
                    g.panToReveal(cursor.first, cursor.second, width, height, slop.toFloat())
                if (panX != offset.first || panY != offset.second) {
                    panX = offset.first
                    panY = offset.second
                    g = geometry() ?: return
                }
            }
            lastCursor = cursor
            s.scheduler.displayedFrame(f)?.let { visible ->
                desktopRect.set(
                    g.left,
                    g.top,
                    g.left + f.width * g.scale,
                    g.top + f.height * g.scale,
                )
                canvas.drawBitmap(visible, null, desktopRect, paint)
            }
            val pointer = s.remotePointer
            if (
                (deckVisible || relativeMode) &&
                    (!pointer.hidden || relativeMode || s.pointerFollowsViewport) &&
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
        if (e.actionMasked == MotionEvent.ACTION_DOWN)
            ignoreOutside = fitting && !relativeMode && !g.contains(e.x, e.y)
        if (ignoreOutside) return true
        if (relativeMode) {
            handleMouseGesture(e, g.scale)
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                requestFocus()
                firstX = e.x
                firstY = e.y
                oldX = e.x
                oldY = e.y
                moved = false
                two = false
                held = false
                lastSpan = 0f
                s.move(g.x(e.x), g.y(e.y))
                ui.postDelayed(grab, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                ui.removeCallbacks(grab)
                if (held) {
                    s.button(down = false)
                    held = false
                }
                two = true
                if (e.pointerCount > 1) {
                    oldX = (e.getX(0) + e.getX(1)) / 2
                    oldY = (e.getY(0) + e.getY(1)) / 2
                    lastSpan = span(e)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount > 1) {
                    val x = (e.getX(0) + e.getX(1)) / 2
                    val y = (e.getY(0) + e.getY(1)) / 2
                    val current = span(e)
                    if (abs(current - lastSpan) < 4f) {
                        val dx =
                            (g.left + x - oldX).coerceIn(
                                (width - g.srcW * g.scale).coerceAtMost(0f),
                                0f,
                            )
                        val dy =
                            (g.top + y - oldY).coerceIn(
                                (height - g.srcH * g.scale).coerceAtMost(0f),
                                0f,
                            )
                        panX = dx + (g.srcW * g.scale - width) / 2
                        panY = dy + (g.srcH * g.scale - height) / 2
                        invalidate()
                    }
                    oldX = x
                    oldY = y
                    lastSpan = current
                } else if (!two) {
                    if (abs(e.x - firstX) + abs(e.y - firstY) > slop) {
                        if (!moved) {
                            ui.removeCallbacks(grab)
                            if (!held) {
                                s.button(down = true)
                                held = true
                            }
                        }
                        moved = true
                    }
                    s.move(g.x(e.x), g.y(e.y))
                }
            }
            MotionEvent.ACTION_UP -> {
                ui.removeCallbacks(grab)
                if (held) s.button(down = false)
                else if (!moved && !two) {
                    s.button(down = true)
                    s.button(down = false)
                    performClick()
                }
                held = false
            }
        }
        return true
    }

    private fun span(e: MotionEvent) = abs(e.getX(0) - e.getX(1)) + abs(e.getY(0) - e.getY(1))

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

    override fun onCheckIsTextEditor() = imeEnabled

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (!imeEnabled) return null
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions =
            EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                text?.let { session?.text(it.toString()) }
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                repeat(beforeLength.coerceIn(0, 256)) { session?.tapKey(0x08) }
                repeat(afterLength.coerceIn(0, 256)) { session?.tapKey(0x2E) }
                return true
            }

            override fun performEditorAction(editorAction: Int): Boolean {
                session?.tapKey(0x0D)
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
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
            if (session?.tryImeCharacter(character) == true) return true
        }
        // 已按文本发送的键没有按下记录，RemoteKeys 会忽略对应的抬起事件。
        return physical(event)
    }

    private fun physical(event: KeyEvent): Boolean {
        val k = event.keyCode
        val vk =
            when (k) {
                in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 0x41 + k - KeyEvent.KEYCODE_A
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> 0x30 + k - KeyEvent.KEYCODE_0
                in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> 0x70 + k - KeyEvent.KEYCODE_F1
                KeyEvent.KEYCODE_ENTER -> 0x0D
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
        mouseGestures?.cancel()
        ui.removeCallbacks(grab)
        if (held || (externalButtons and MotionEvent.BUTTON_PRIMARY) != 0)
            session?.button(down = false)
        if ((externalButtons and MotionEvent.BUTTON_SECONDARY) != 0)
            session?.button(right = true, down = false)
        externalButtons = 0
        held = false
        two = false
        ignoreOutside = true
        wheel = 0f
    }

    override fun onDetachedFromWindow() {
        resetInput()
        super.onDetachedFromWindow()
    }
}
