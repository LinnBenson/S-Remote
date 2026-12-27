package io.todu.sremote

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun KeyboardDeckFrame(
    modifier: Modifier,
    spacingDp: Int = KeyboardSettings().spacingDp,
    theme: KeyboardTheme = KeyboardTheme.CLOUD,
    content: @Composable BoxWithConstraintsScope.() -> Unit,
) {
    BoxWithConstraints(
        modifier.fillMaxWidth().background(theme.base).padding(spacingDp.dp),
        content = content,
    )
}

/** 触摸路由只更新发生变化的键帽。两层键盘共用的修饰键在切换 Fn 后保留高亮。 */
private class DeckHighlights {
    private val states = mutableMapOf<DeckKey, MutableState<Boolean>>()
    private var previous = emptySet<DeckKey>()

    fun state(key: DeckKey): State<Boolean> = states.getOrPut(key) { mutableStateOf(key in previous) }

    fun update(keys: Set<DeckKey>) {
        if (keys == previous) return
        for (key in previous) if (key !in keys) states[key]?.value = false
        for (key in keys) if (key !in previous) states[key]?.value = true
        previous = keys
    }
}

@Composable
internal fun RemoteDeck(
    fn: Boolean,
    active: Boolean,
    modifier: Modifier,
    output: DeckInput.Output,
    padAction: (PadAction) -> Unit,
    settings: KeyboardSettings = KeyboardSettings(),
    menuOpen: Boolean = false,
    capsLocked: Boolean = false,
    voice: VoiceInput? = null,
    startVoice: () -> Unit = {},
    vnc: Boolean = false,
) {
    val beginVoice by rememberUpdatedState(startVoice)
    val haptics by rememberUpdatedState(settings.haptics)
    val currentPadAction by rememberUpdatedState(padAction)
    val currentOutput by rememberUpdatedState(output)
    val rows = remember(fn, vnc) {
        val base = DeckLayout.rows(fn)
        if (!vnc) base else base.map { row ->
            row.map { key ->
                when (key.code) {
                    0x5B -> key.copy(label = "Cmd")
                    0xA4 -> key.copy(label = "Opt")
                    else -> key
                }
            }
        }
    }
    val keys = remember(rows) { rows.flatten() }
    val liveRows by rememberUpdatedState(rows)
    val highlights = remember { DeckHighlights() }
    val pressedPad = remember { mutableStateOf<Boolean?>(null) }
    var selectionHeld by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val hapticView = LocalView.current
    val config = LocalViewConfiguration.current
    val doubleTap = config.doubleTapTimeoutMillis
    val hold = config.longPressTimeoutMillis
    val wheelStep = with(density) { 12.dp.toPx() * 100f / settings.scrollSpeed }
    val inset = with(density) { settings.spacingDp.dp.roundToPx() }
    val maxKeyHeightPx = with(density) { settings.maxKeyHeightDp.dp.roundToPx() }

    val geometry = remember(inset, maxKeyHeightPx) { DeckLayout.Geometry(inset, maxKeyHeightPx) }
    val acceleration = remember(density.density) { PointerAcceleration(density.density) }
    val router =
        remember(config.touchSlop, wheelStep, doubleTap, hold, hapticView, acceleration, settings.instant, settings.pointerSpeed) {
            DeckInput(
                config.touchSlop,
                wheelStep,
                doubleTap,
                object : DeckInput.Output {
                    override fun key(vk: Int, down: Boolean) = currentOutput.key(vk, down)

                    override fun relative(dx: Float, dy: Float) {
                        // 框选保持一比一移动，避免拖动终点越过目标。
                        val gain = if (selectionHeld) 1f else acceleration.gain(dx, dy)
                        val scale = gain * settings.pointerSpeed / 100f
                        currentOutput.relative(dx * scale, dy * scale)
                    }

                    override fun button(right: Boolean, down: Boolean) =
                        currentOutput.button(right, down)

                    override fun dragButton(right: Boolean, down: Boolean) =
                        currentOutput.dragButton(right, down)

                    override fun highlightSelection(active: Boolean) {
                        selectionHeld = active
                        currentOutput.highlightSelection(active)
                    }

                    override fun scroll(direction: DeckScroll) = currentOutput.scroll(direction)

                    override fun fn() = currentOutput.fn()

                    override fun toggleMenu() = currentOutput.toggleMenu()

                    override fun keyFeedback() {
                        val effect = haptics.effect ?: return
                        hapticView.performHapticFeedback(effect)
                        currentOutput.keyFeedback()
                    }

                    override fun highlight(keys: Set<DeckKey>) {
                        highlights.update(keys)
                    }

                    override fun highlightPadButton(right: Boolean?) {
                        pressedPad.value = right
                    }
                },
                hold,
                instant = settings.instant,
                padAction = { currentPadAction(it) },
            )
        }

    val input =
        Modifier.pointerInput(active, router, inset, maxKeyHeightPx) {
            if (!active) return@pointerInput
            val handler = Handler(Looper.getMainLooper())
            val points = ArrayList<DeckInput.Point>(2)
            var scheduledAt: Long? = null
            lateinit var timer: Runnable
            fun schedule() {
                val deadline = router.nextWake(SystemClock.uptimeMillis())
                if (scheduledAt == deadline) return
                if (scheduledAt != null) handler.removeCallbacks(timer)
                scheduledAt = deadline
                if (deadline != null) handler.postAtTime(timer, deadline)
            }
            timer = Runnable {
                scheduledAt = null
                router.expire(SystemClock.uptimeMillis())
                schedule()
            }
            fun PointerInputChange.point() = DeckInput.Point(id.value, position.x, position.y)
            fun keyAt(p: DeckInput.Point): DeckKey? {
                val w = size.width - 2 * inset
                val h = size.height - 2 * inset
                // 外边距与行列间隙一样属于可操作的空白区。
                if (p.x < inset || p.y < inset || p.x >= inset + w || p.y >= inset + h)
                    return DeckLayout.gap
                return geometry.hit(liveRows, w, h, p.x - inset, p.y - inset)
            }
            fun register(c: PointerInputChange) {
                val p = c.point()
                val key = keyAt(p)
                router.down(p, key, c.uptimeMillis, key?.mouseButton)
            }
            try {
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false)
                    if (first.isConsumed) return@awaitEachGesture
                    if (voice != null && voice.stage != VoiceStage.IDLE) return@awaitEachGesture
                    if (voice != null && keyAt(first.point())?.action == DeckAction.VOICE) {
                        if (voice.autoProcessing) {
                            first.consume()
                            return@awaitEachGesture
                        }
                        router.cancel()
                        schedule()
                        voiceGesture(first, voice, beginVoice) {
                            haptics.effect?.let { hapticView.performHapticFeedback(it) }
                        }
                        return@awaitEachGesture
                    }
                    acceleration.reset(first.uptimeMillis)
                    register(first)
                    first.consume()
                    schedule()
                    var finished = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.any { it.isConsumed }) break
                            points.clear()
                            for (change in event.changes) {
                                if (change.previousPressed) points.add(change.point())
                                else if (change.pressed) register(change)
                            }
                            acceleration.eventTime = event.changes.first().uptimeMillis
                            router.motion(points)
                            for (change in event.changes) {
                                if (!change.pressed && change.previousPressed)
                                    router.up(change.id.value, change.uptimeMillis)
                                change.consume()
                            }
                            finished = event.changes.none { it.pressed }
                            if (finished) router.finishGesture()
                            schedule()
                            if (finished) break
                        }
                    } finally {
                        if (!finished) {
                            router.cancel()
                            schedule()
                        }
                    }
                }
            } finally {
                handler.removeCallbacks(timer)
                router.cancel()
            }
        }

    KeyboardDeckFrame(modifier.then(input), settings.spacingDp, settings.theme) {
        val tight = maxWidth < 520.dp
        // 数字行最矮，统一按它的可用高度排版，切换 Fn 时符号间距不跳动。
        val cells = geometry.layout(rows, constraints.maxWidth, constraints.maxHeight)
        val speaking = voice != null && voice.stage != VoiceStage.IDLE
        // 用实际键帽的下边界定位面板，Fn、键距和触控板高度都不会挪动麦克风。
        val panelHeight = if (speaking) {
            val minimum = with(density) {
                54.dp.roundToPx() + 44.sp.roundToPx()
            }
            val thirdRow = rows[0].size + rows[1].size + rows[2].size - 1
            val target = maxOf(minimum, cells.getOrNull(thirdRow)?.bottom ?: 0)
            cells.firstOrNull { it.bottom >= target }?.bottom ?: constraints.maxHeight
        } else 0
        val hidden = if (speaking) cells.indexOfLast { it.bottom <= panelHeight } + 1 else 0
        val symbolScale = with(density) {
            val height = cells.firstOrNull()?.height ?: 0
            val required = (if (tight) 22.sp else 30.sp).toPx() + 5.dp.toPx()
            (height / required).coerceIn(.1f, 1f)
        }
        Layout(
            modifier = if (speaking) Modifier.fillMaxSize().clearAndSetSemantics { } else Modifier.fillMaxSize(),
            content = {
                for (index in hidden until cells.size) {
                    val key = keys[index]
                    val recording = key.action == DeckAction.VOICE && voice?.stage == VoiceStage.CAPTURE
                    val pressed = highlights.state(key)
                    val selected = recording || (key.code == VK_CAPITAL && capsLocked)
                    if (key.action == DeckAction.PAD)
                        PadFace(
                            key,
                            settings.theme,
                            pressed, pressedPad,
                            active,
                        ) { router.accessibilityTap(key) }
                    else {
                        val menu = key.action == DeckAction.MENU
                        val face = if (menu && menuOpen) key.copy(label = "关闭会话菜单", icon = "deck_close") else key
                        KeyFace(
                            face, settings.theme, pressed, selected || (menu && menuOpen),
                            active, tight, selectionHeld, symbolScale,
                            processing = key.action == DeckAction.VOICE && voice?.autoProcessing == true,
                            cancelling = recording && voice?.sliding == true,
                            fnLit = key.action == DeckAction.FN && !fn,
                        ) {
                            if (key.action == DeckAction.VOICE) beginVoice() else router.accessibilityTap(key)
                        }
                    }
                }
            },
        ) { children, limits ->
            val w = limits.maxWidth
            val h = limits.maxHeight
            val placed =
                children.mapIndexed { index, child ->
                    val cell = cells[index + hidden]
                    child.measure(Constraints.fixed(cell.width, cell.height)) to cell
                }
            layout(w, h) { placed.forEach { (child, cell) -> child.place(cell.left, cell.top) } }
        }
        if (speaking) {
            Box(Modifier.fillMaxWidth().height(with(density) { panelHeight.toDp() })) {
                VoicePanel(voice, settings.theme, startVoice)
            }
        }
    }
}

@Composable
private fun PadFace(
    key: DeckKey,
    theme: KeyboardTheme,
    pressed: State<Boolean>,
    pressedPad: State<Boolean?>,
    active: Boolean,
    tap: () -> Unit,
) {
    val right = key.mouseButton
    val selected = right != null && (pressed.value || pressedPad.value == right)
    val shape = RoundedCornerShape(9.dp)
    val face =
        when {
            right == null -> theme.pad
            selected -> theme.accent
            else -> theme.button
        }
    Box(
        Modifier.fillMaxSize()
            .clip(shape)
            .background(face.copy(alpha = if (active) 1f else .57f))
            .border(
                .65.dp,
                if (selected) theme.accent else theme.padEdge,
                shape,
            )
            .semantics {
                role = Role.Button
                contentDescription = if (right == null) "触控板" else key.label
                if (!active) disabled()
                onClick {
                    if (active) {
                        tap()
                        true
                    } else false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (right != null)
            Canvas(Modifier.size(18.dp, 21.dp)) {
                val pen = if (selected) theme.onAccent else theme.hint
                val line = 1.2.dp.toPx()
                val margin = line * .7f
                val w = size.width - 2 * margin
                val h = size.height - 2 * margin
                val split = size.height * .43f
                drawRoundRect(
                    pen,
                    Offset(if (right) size.width * .53f else size.width * .18f, size.height * .14f),
                    Size(size.width * .29f, size.height * .25f),
                    CornerRadius(1.3.dp.toPx()),
                )
                drawRoundRect(
                    pen,
                    Offset(margin, margin),
                    Size(w, h),
                    CornerRadius(size.width * .40f),
                    style = Stroke(line),
                )
                drawLine(pen, Offset(margin, split), Offset(size.width - margin, split), line)
                drawLine(pen, Offset(size.width / 2, margin), Offset(size.width / 2, split), line)
            }
    }
}

@Composable
private fun KeyFace(
    key: DeckKey,
    theme: KeyboardTheme,
    pressed: State<Boolean>,
    lit: Boolean,
    active: Boolean,
    tight: Boolean,
    dragging: Boolean,
    symbolScale: Float,
    processing: Boolean,
    cancelling: Boolean,
    fnLit: Boolean,
    tap: () -> Unit,
) {
    // 直接调整绘制颜色，避免拖动时为每个键帽创建离屏图层。
    val selected = lit || pressed.value
    val opacity = if (dragging) .48f else 1f
    // 连接中远端输入已停用，本地菜单仍需响应点击。
    val localMenu = !active && key.action == DeckAction.MENU
    val shape = RoundedCornerShape(7.dp)
    val face = if (cancelling) theme.voiceDanger else theme.face(key, selected)
    val edge = if (selected) face else theme.edge
    val labelColor = (if (selected) theme.onAccent else theme.text).copy(alpha = opacity)
    Box(
        Modifier.fillMaxSize()
            .clip(shape)
            .then(if (localMenu) Modifier.clickable(onClick = tap) else Modifier)
            .background(face.copy(alpha = if (active || localMenu) opacity else .57f))
            .border(.5.dp, edge.copy(alpha = edge.alpha * opacity), shape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                if (key.code == VK_CAPITAL) stateDescription = if (selected) "已开启" else "已关闭"
                if (key.action == DeckAction.FN) stateDescription = if (fnLit) "已开启" else "已关闭"
                if (processing) {
                    disabled()
                    return@semantics
                }
                if (!active && !localMenu) disabled()
                onClick {
                    if (active || localMenu) {
                        tap()
                        true
                    } else false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (processing) {
            VoiceProgress(labelColor, if (tight) 13 else 17)
        } else if (key.icon != null) {
            SIcon(key.icon, key.label, labelColor, if (tight) 13 else 17)
        } else if (key.shifted != null) {
            val hint = (if (selected) theme.onAccent else theme.hint).copy(alpha = opacity)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                KeyLegend(key.shifted, hint, (if (tight) 8.sp else 11.sp) * symbolScale)
                Spacer(Modifier.height(2.dp * symbolScale))
                KeyLegend(key.label, labelColor, (if (tight) 10.sp else 14.sp) * symbolScale)
            }
        } else {
            val size = if (key.letter) {
                if (tight) 13.sp else 17.sp
            } else {
                if (tight) 10.sp else 14.sp
            }
            KeyLegend(key.label, labelColor, size)
        }
        // 指示灯独立于按压反馈，不参与键帽文字的定位。
        if (fnLit) {
            Canvas(Modifier.matchParentSize()) {
                val radius = minOf(2.5.dp.toPx(), size.minDimension * .09f)
                val inset = minOf(radius + 4.dp.toPx(), size.minDimension * .3f)
                drawCircle(
                    color = if (selected) theme.onAccent else theme.accent,
                    radius = radius,
                    center = Offset(size.width - inset, inset),
                    alpha = 1f,
                )
            }
        }
    }
}

/** 键帽使用常规字重，行高跟随字号，避免正文行距影响符号位置。 */
@Composable
private fun KeyLegend(label: String, color: Color, size: TextUnit) {
    Text(
        label,
        fontSize = size,
        lineHeight = size * 1.2f,
        letterSpacing = 0.sp,
        color = color,
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        maxLines = 1,
    )
}
