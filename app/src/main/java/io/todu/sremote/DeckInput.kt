package io.todu.sremote

import kotlin.math.abs
import kotlin.math.hypot

internal const val POINTER_HOLD_MS = 400L

internal enum class DeckScroll {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

/** 将手指位移换算成滚轮事件，保留不足一格的余量供下次移动继续累积。 */
internal inline fun scrollByDistance(
    distance: Float, step: Float, horizontal: Boolean, send: (DeckScroll) -> Unit,
): Float {
    var remaining = distance
    while (abs(remaining) >= step) {
        val negative = remaining < 0f
        val direction = if (horizontal) {
            if (negative) DeckScroll.RIGHT else DeckScroll.LEFT
        } else if (negative) DeckScroll.DOWN else DeckScroll.UP
        send(direction)
        remaining += if (negative) step else -step
    }
    return remaining
}

/** 统一处理按键、触控板点击和跨区域手势，避免同一次触摸触发两种操作。 */
internal class DeckInput(
    private val slop: Float,
    private val wheelStep: Float,
    private val doubleTapMs: Long,
    private val output: Output,
    private val holdMs: Long = 500,
    private val instant: Boolean = false,
    private val separatePad: Boolean = false,
    padAction: ((PadAction) -> Unit)? = null,
) {
    interface Output {
        fun key(vk: Int, down: Boolean)

        fun relative(dx: Float, dy: Float)

        fun button(right: Boolean, down: Boolean)

        fun dragButton(right: Boolean, down: Boolean): Boolean {
            button(right, down)
            return true
        }

        fun highlightSelection(active: Boolean) {}

        fun scroll(direction: DeckScroll)

        fun fn()

        fun toggleMenu()

        fun keyFeedback() {}

        fun highlight(keys: Set<DeckKey>) {}

        fun highlightPadButton(right: Boolean?) {}
    }

    data class Point(val id: Long, val x: Float, val y: Float)

    private enum class Mode {
        CANDIDATE,
        KEYS,
        MOVE,
        SCROLL,
        PINCH,
        SWIPE,
        IGNORE,
        DRAG,
        LONG_PRESS,
        REPEAT,
    }

    private enum class Axis {
        HORIZONTAL,
        VERTICAL,
    }

    private data class Center(val x: Float, val y: Float)

    private data class Finger(
        val start: Point,
        val key: DeckKey?,
        val downAt: Long,
        val modifiers: List<Finger>,
        val zoneRight: Boolean?,
        val feedbackOnDown: Boolean,
        var last: Point = start,
        var previous: Point = start,
        var moved: Boolean = false,
        var used: Boolean = false,
        var upAt: Long? = null,
    )

    private data class Tap(
        val key: DeckKey?,
        val at: Point,
        val until: Long,
        val deferred: Boolean,
    ) {
        val pointerAnchor
            get() = deferred && key?.isTapDragArea() == true
    }

    private val active = linkedMapOf<Long, Finger>()
    private val cycle = mutableListOf<Finger>()
    // 选中状态仅保存在本地，等目标键确定后一起发出，避免远端残留按下状态。
    private val latched = linkedSetOf<DeckKey>()
    private var repeatCount = 0
    private val heldModifiers = linkedSetOf<Int>()
    private var mode = Mode.CANDIDATE
    private var pending: Tap? = null
    private var armed: Tap? = null
    private var holdAt: Long? = null
    private var dragOwner: Long? = null
    private var dragRight = false
    private val pad = padAction?.let { PadGesture(slop, it) }
    private var wheel = 0f
    private var scrollAxis: Axis? = null
    private var lastCenter: Center? = null
    private var scrollAnchor: Center? = null
    private var waitingForPair = false
    private var scrollPair: Pair<Long, Long>? = null

    /** 系统已结束整组触摸时，丢失抬起事件的触点不能带到下一轮。
     * 正常结束时保留待确认的轻点，供同位置二次按压和拖动使用。
     */
    fun finishGesture() {
        if (active.isNotEmpty()) cancel()
    }

    private fun holdDelay(key: DeckKey) =
        if (key.action == DeckAction.PAD) POINTER_HOLD_MS else holdMs

    fun down(p: Point, key: DeckKey?, now: Long, zoneRight: Boolean? = null) {
        // 先反馈再处理可能涉及远端发送的旧点击。双指手势的第二指不重复振动。
        val feedbackOnDown = key != null && key.action != DeckAction.PAD &&
            key.action != DeckAction.GAP && (active.isEmpty() ||
                (key.action in CHORD_KEYS && active.values.any { it.key?.action == DeckAction.MODIFIER }))
        if (feedbackOnDown) output.keyFeedback()
        if (active.isEmpty()) {
            repeatCount = 0
            cycle.clear()
            mode = Mode.CANDIDATE
            wheel = 0f
            scrollAxis = null
            lastCenter = null
            scrollAnchor = null
            scrollPair = null
            val t = pending
            pending = null
            // 轻触触控板或按键间隙后都允许再次按下拖动。
            // 第二次落点允许少量偏移，即使落在相邻按键上也能继续拖动。
            val pointerAnchor = t?.pointerAnchor == true && (!separatePad || key?.action == DeckAction.PAD)
            val sameOrigin =
                zoneRight != true &&
                    (key == t?.key ||
                        (pointerAnchor &&
                            (key?.isTapDragArea() == true || key?.action == DeckAction.KEY)))
            val tolerance = slop * (if (pointerAnchor) 4f else 2f)
            armed =
                if (
                    t != null &&
                        now <= t.until &&
                        sameOrigin &&
                        hypot(p.x - t.at.x, p.y - t.at.y) <= tolerance
                )
                    t
                else null
            if (armed != t) emit(t)
            // 网页按键区只处理按键，长按修饰键、退格和方向键仍沿用原行为。
            val timed = !separatePad || key?.action == DeckAction.PAD ||
                key?.action == DeckAction.MODIFIER || key?.code == 0x08 || (key?.code ?: 0) in 0x25..0x28
            holdAt = if (key != null && timed) now + holdDelay(key) else null
        } else {
            // 第二根手指按下后，转入组合键、滚动或右键判断。
            flushArmed()
            holdAt = null
        }
        val mods = if (active.isEmpty()) emptyList() else
            active.values.filter { it.key?.action == DeckAction.MODIFIER && !it.moved }
        val f = Finger(p, key, now, mods, zoneRight, feedbackOnDown)
        active[p.id] = f
        // 独立鼠标键落指即按下，后续触点只负责移动，不接管松键。
        if (active.size == 1 && zoneRight != null) {
            cycle.add(f)
            holdAt = null
            flushArmed()
            startDrag(f, zoneRight)
            updateHighlight()
            return
        }
        // 连续打字最常见的是独立键帽。沿用 tap 处理锁定的修饰键和连发计时，
        // 不为无组合的单键创建临时修饰键列表。
        if (separatePad && active.size == 1 && key?.action == DeckAction.KEY) {
            cycle.add(f)
            tap(key, feedback = !feedbackOnDown)
            f.used = true
            updateHighlight()
            return
        }
        if (key?.action == DeckAction.MODIFIER && (mode == Mode.CANDIDATE || mode == Mode.KEYS)) {
            // 后按下的修饰键也要应用到仍在按住且尚未发送的按键。
            active.values
                .filter { it !== f && !it.moved && !it.used && it.key?.action == DeckAction.KEY }
                .forEach { prior ->
                    val amended = prior.copy(modifiers = prior.modifiers + f)
                    active[prior.start.id] = amended
                    cycle[cycle.indexOf(prior)] = amended
                }
        }
        cycle.add(f)
        val chordKeys = active.values.filter { !it.moved && it.key?.action in CHORD_KEYS }
        if (
            mode == Mode.CANDIDATE &&
                chordKeys.size >= 2 &&
                chordKeys.any { it.key?.action == DeckAction.MODIFIER }
        ) {
            // 组合键一旦确定，手指微小移动就不再触发滚动。
            mode = Mode.KEYS
        }
        if (
            mode == Mode.KEYS &&
                chordKeys.size >= 2 &&
                chordKeys.all { it.key?.action == DeckAction.MODIFIER }
        ) {
            chordKeys.forEach { modifier ->
                val vk = modifier.key!!.code
                modifier.used = true
                if (heldModifiers.add(vk)) output.key(vk, true)
            }
        }
        // 网页键帽不参与鼠标手势。按落指顺序提交，避免快速交替输入时后按先松导致乱序。
        if (separatePad && key?.action == DeckAction.KEY) commitKey(f)
        if (pad != null && cycle.all { it.key?.action == DeckAction.PAD }) {
            // 只接受同一轮落下的三指。已锁定滚动或缩放时，第三指只终止当前手势。
            if (active.size >= 3 && mode != Mode.DRAG && mode != Mode.LONG_PRESS) {
                mode = if (cycle.size == 3 && mode == Mode.CANDIDATE &&
                    now - cycle.first().downAt <= 200L) Mode.SWIPE else Mode.IGNORE
            } else if (mode == Mode.PINCH && cycle.size > 2) mode = Mode.IGNORE
        }
        if (active.size == 2) setScrollBaseline()
        updateHighlight()
    }

    fun motion(points: List<Point>) {
        if (separatePad && cycle.firstOrNull()?.key?.action != DeckAction.PAD) return
        if (mode == Mode.KEYS || mode == Mode.LONG_PRESS) return
        // 第一指离开时三指共同滑动已结束，余下两指的位移不能补成关闭手势。
        if (mode == Mode.IGNORE || mode == Mode.SWIPE && active.size < 3) return
        val previousMode = mode
        for (finger in active.values) finger.previous = finger.last
        points.forEach { p ->
            val f = active[p.id] ?: return@forEach
            f.last = p
            if (f.moved) return@forEach
            // 键帽单指点按允许指腹滚动和抬手漂移，触控板及多指手势保留原灵敏度。
            val movementSlop = when {
                cycle.size != 1 -> slop
                armed?.pointerAnchor == true -> slop * .5f
                f.key != null && f.key.action != DeckAction.PAD && f.key.action != DeckAction.GAP -> slop * 2f
                else -> slop
            }
            if (hypot(p.x - f.start.x, p.y - f.start.y) > movementSlop) f.moved = true
        }
        val first = active.values.firstOrNull() ?: return
        if (mode == Mode.SWIPE) return
        if (mode == Mode.REPEAT) {
            if (first.moved) {
                holdAt = null
                mode = Mode.LONG_PRESS
                updateHighlight()
            }
            return
        }
        if (mode == Mode.DRAG) {
            // 按住边缘按钮拖动时，另一根手指仍可移动指针。
            val moving = active.values.firstOrNull { it.start.id != dragOwner } ?: first
            if (!moving.moved) return
            move(moving.last.x - moving.previous.x, moving.last.y - moving.previous.y)
        } else if (active.size >= 2) {
            handleTwoFingerMotion(points.size)
        } else if (mode == Mode.CANDIDATE && cycle.size == 1 && first.moved) {
            holdAt = null
            if (armed != null) {
                armed = null // 拖动前取消暂存的点击，避免误发按键。
                startDrag(first, right = false)
            } else mode = Mode.MOVE
            move(first.last.x - first.start.x, first.last.y - first.start.y)
        } else if (mode == Mode.MOVE && cycle.size == 1) {
            move(first.last.x - first.previous.x, first.last.y - first.previous.y)
        }
        if (previousMode != mode) updateHighlight()
    }

    private fun setScrollBaseline(): Center? {
        val fingers = active.values.iterator()
        if (!fingers.hasNext()) return null
        val a = fingers.next().last
        if (!fingers.hasNext()) return null
        val b = fingers.next().last
        val center = Center((a.x + b.x) / 2f, (a.y + b.y) / 2f)
        if (scrollPair?.first != a.id || scrollPair?.second != b.id) {
            waitingForPair = separatePad
            pad?.begin(a, b)
            scrollPair = a.id to b.id
            scrollAnchor = center
            lastCenter = null
            wheel = 0f
        }
        return center
    }

    private fun handleTwoFingerMotion(updated: Int) {
        val center = setScrollBaseline() ?: return
        val anchor = scrollAnchor ?: center
        val before = lastCenter ?: anchor
        val x = center.x - anchor.x
        val y = center.y - anchor.y
        val travel = maxOf(abs(x), abs(y))
        if (pad != null && scrollAxis == null && cycle.size == 2 &&
            cycle.all { it.key?.action == DeckAction.PAD }) {
            val a = cycle[0]
            val b = cycle[1]
            // 网页按指上报。首次只有一指移动时先等下一包，避免把快速平移当成缩放。
            if (waitingForPair && (a.moved || b.moved)) {
                waitingForPair = false
                if (updated == 1 && a.moved != b.moved) {
                    mode = Mode.SCROLL
                    return
                }
            }
            if (pad.pinch(a.last, b.last, travel, mode == Mode.PINCH)) {
                mode = Mode.PINCH
                return
            }
            // 一指比另一指先越过阈值时，中心位移不足以确定滚动方向。
            if ((!a.moved || !b.moved) && travel < slop) {
                if (a.moved || b.moved) mode = Mode.SCROLL
                return
            }
        }
        // 即使位移不足一个滚轮刻度，也不能把滚动判成右键。
        if (travel >= wheelStep || active.values.any { it.moved }) mode = Mode.SCROLL
        if (mode == Mode.SCROLL && scrollAxis == null && travel >= minOf(wheelStep, slop)) {
            scrollAxis = if (abs(x) > abs(y)) Axis.HORIZONTAL else Axis.VERTICAL
            wheel = if (scrollAxis == Axis.HORIZONTAL) x else y
        } else if (mode == Mode.SCROLL && scrollAxis != null) {
            wheel += if (scrollAxis == Axis.HORIZONTAL) center.x - before.x else center.y - before.y
        }
        lastCenter = center
        if (mode == Mode.SCROLL && scrollAxis != null) {
            wheel = scrollByDistance(wheel, wheelStep, scrollAxis == Axis.HORIZONTAL, output::scroll)
        }
    }

    fun up(id: Long, now: Long) {
        val f = active.remove(id) ?: return
        f.upAt = now
        if (mode == Mode.SWIPE && active.isEmpty() && cycle.size == 3 &&
            now - cycle.first().downAt <= 1000L && cycle.all { (it.upAt ?: return@all false) >= now - 200L }) {
            pad?.swipe(cycle.map { it.start }, cycle.map { it.last })
        }
        holdAt = null
        if (mode == Mode.DRAG && id == dragOwner) {
            releaseDrag()
            mode = Mode.SCROLL
        }
        if (separatePad && f.used && f.key?.action == DeckAction.KEY) {
            // 已在落指时发送，松手只做清理。持续按住修饰键时不累积已结束的普通键。
            cycle.remove(f)
            if (active.isEmpty()) releaseModifiers()
            updateHighlight()
            return
        }
        if (mode == Mode.CANDIDATE && cycle.size == 1) {
            when {
                f.moved -> flushArmed()
                f.key?.action == DeckAction.MODIFIER && now - f.downAt >= holdMs -> {
                    toggleModifier(f.key)
                }
                f.key != null && now - f.downAt >= holdDelay(f.key) &&
                    (!separatePad || f.key.action == DeckAction.PAD || f.key.code == 0x08 || f.key.code in 0x25..0x28) ->
                    // 主线程忙时，松手可能早于定时回调到达。
                    if (f.key.action == DeckAction.PAD) {
                        armed = null
                        confirmedPadTap(false)
                    } else handleHold(f.key, now, false)
                else -> solo(f, now)
            }
        } else if (mode == Mode.CANDIDATE && possiblePair()) {
            if (active.isEmpty()) {
                val releases = cycle.mapNotNull { it.upAt }
                if (
                    releases.size == 2 &&
                        releases.max() - releases.min() <= PAIR_UP_MS &&
                        now - cycle.first().downAt <= PAIR_HOLD_MS
                ) {
                    if (cycle.any { it.feedbackOnDown }) click(true) else confirmedPadTap(true)
                } else commitLifted()
            }
        } else if (mode == Mode.CANDIDATE || mode == Mode.KEYS) {
            mode = Mode.KEYS
            commitLifted()
            if (f.key?.action == DeckAction.MODIFIER && heldModifiers.remove(f.key.code))
                output.key(f.key.code, false)
        }
        if (active.isEmpty()) releaseModifiers()
        if (separatePad && mode == Mode.KEYS) cycle.remove(f)
        updateHighlight()
    }

    private fun solo(f: Finger, now: Long) {
        val prior = armed
        armed = null
        if (prior != null) {
            emit(prior)
            tap(f.key, feedback = !f.feedbackOnDown)
            return
        }
        when (f.key?.action) {
            DeckAction.PAD -> {
                if (f.zoneRight != null || f.key.mouseButton != null)
                    confirmedPadTap(f.zoneRight ?: (f.key.mouseButton == true))
                else {
                    rememberPointerClick(f, now)
                }
            }
            DeckAction.GAP -> rememberPointerClick(f, now)
            DeckAction.FN,
            DeckAction.MENU -> tap(f.key, feedback = !f.feedbackOnDown)
            else -> {
                if (instant || separatePad || latched.isNotEmpty()) {
                    tap(f.key, feedback = false)
                    return
                }
                // 键帽落指时已振动，只暂存远端按键，保留二次按压拖动。
                pending = Tap(f.key, f.start, now + minOf(doubleTapMs, KEY_RETAP_MS), f.key != null)
            }
        }
    }

    private fun rememberPointerClick(f: Finger, now: Long) {
        output.keyFeedback()
        pending = Tap(f.key, f.start, now + maxOf(doubleTapMs, POINTER_RETAP_MS), true)
    }

    fun expire(now: Long) {
        pending
            ?.takeIf { now >= it.until }
            ?.let {
                pending = null
                emit(it)
            }
        val hold = holdAt
        if (hold != null && now >= hold) {
            holdAt = null
            val f = active.values.singleOrNull()
            if (f?.key != null && !f.moved && (mode == Mode.CANDIDATE || mode == Mode.REPEAT)) {
                // 长按修饰键后仍允许另一指直接组合，单独松手才保留一次选择。
                when (f.key.action) {
                    DeckAction.MODIFIER -> output.keyFeedback()
                    DeckAction.PAD -> {
                        armed = null
                        startDrag(f, right = false)
                    }
                    else -> handleHold(f.key, now, true)
                }
                updateHighlight()
            }
        }
    }

    /** 每次连发都配对按下和释放。主线程延迟时不补发积压的按键。 */
    private fun handleHold(key: DeckKey, now: Long, stillDown: Boolean) {
        if (key.code == 0x08 || key.code in 0x25..0x28) {
            flushArmed()
            mode = Mode.REPEAT
            tap(key, feedback = false)
            if (stillDown) {
                val interval = if (key.code == 0x08) (REPEAT_MS - repeatCount * 2L).coerceAtLeast(30L)
                    else REPEAT_MS
                repeatCount = (repeatCount + 1).coerceAtMost(18)
                holdAt = now + interval
            }
        } else {
            armed = null
            mode = Mode.LONG_PRESS
            confirmedPadTap(true)
        }
    }

    fun nextWake(now: Long): Long? {
        val deadline = pending?.until ?: holdAt ?: return null
        return deadline.coerceAtLeast(now + 1)
    }

    fun accessibilityTap(key: DeckKey) {
        val p = pending
        pending = null
        emit(p)
        flushArmed()
        tap(key)
        updateHighlight()
    }

    fun cancel() {
        releaseDrag()
        releaseModifiers()
        pending = null
        armed = null
        holdAt = null
        latched.clear()
        active.clear()
        cycle.clear()
        mode = Mode.CANDIDATE
        updateHighlight()
    }

    private fun possiblePair() =
        cycle.size == 2 && (!separatePad || cycle.first().key?.action == DeckAction.PAD) &&
            cycle[1].downAt - cycle[0].downAt <= PAIR_DOWN_MS &&
            cycle.none { it.moved } &&
            (cycle.any { it.key?.action == DeckAction.GAP } ||
                cycle.none { it.key?.action in PAIR_RESERVED })

    private fun commitLifted() {
        cycle
            .filter { it.upAt != null && !it.used && !it.moved }
            .sortedBy { it.upAt }
            .forEach(::commitKey)
    }

    private fun commitKey(f: Finger) {
        val k = f.key ?: return
        when (k.action) {
            DeckAction.MODIFIER -> {
                if (heldModifiers.remove(k.code)) output.key(k.code, false)
                else if (!f.used && active.values.none { f in it.modifiers }) tap(k, feedback = !f.feedbackOnDown)
            }
            DeckAction.KEY -> {
                val supplied =
                    (f.modifiers +
                            active.values.filter {
                                it.key?.action == DeckAction.MODIFIER && !it.moved
                            })
                        .filter { !it.moved }
                        .distinctBy { it.key!!.code }
                val temporary = mutableListOf<Int>()
                supplied.forEach { m ->
                    val vk = m.key!!.code
                    m.used = true
                    if (heldModifiers.add(vk)) output.key(vk, true)
                    if (active[m.start.id] !== m) temporary.add(vk)
                }
                tap(k, feedback = !f.feedbackOnDown)
                temporary.asReversed().forEach {
                    if (heldModifiers.remove(it)) output.key(it, false)
                }
            }
            DeckAction.PAD,
            DeckAction.GAP -> Unit
            else -> tap(k, feedback = !f.feedbackOnDown)
        }
        f.used = true
    }

    private fun startDrag(f: Finger, right: Boolean) {
        if (!output.dragButton(right, true)) {
            mode = Mode.MOVE
            return
        }
        mode = Mode.DRAG
        dragOwner = f.start.id
        dragRight = right
        if (!f.feedbackOnDown) output.keyFeedback()
        if (!right) output.highlightSelection(true)
    }

    private fun releaseDrag() {
        if (dragOwner != null) {
            output.dragButton(dragRight, false)
            if (!dragRight) output.highlightSelection(false)
        }
        dragOwner = null
    }

    private fun releaseModifiers() {
        heldModifiers.toList().asReversed().forEach { output.key(it, false) }
        heldModifiers.clear()
    }

    private fun emit(t: Tap?) {
        if (t?.deferred == true) tap(t.key, feedback = false)
    }

    private fun flushArmed() {
        val t = armed
        armed = null
        emit(t)
    }

    private fun toggleModifier(key: DeckKey) {
        if (!latched.add(key)) latched.remove(key)
    }

    private fun tap(key: DeckKey?, feedback: Boolean = true) {
        val k = key ?: return
        when (k.action) {
            DeckAction.KEY,
            DeckAction.MODIFIER -> {
                if (feedback) output.keyFeedback()
                // 首个修饰键需要长按，之后轻点即可增减组合，直到按下普通键。
                if (latched.isNotEmpty() && k.action == DeckAction.MODIFIER) {
                    toggleModifier(k)
                    return
                }
                if (latched.isEmpty()) {
                    output.key(k.code, true)
                    output.key(k.code, false)
                } else {
                    val modifiers = latched.filterNot { it.code in heldModifiers }
                    latched.clear()
                    modifiers.forEach { output.key(it.code, true) }
                    output.key(k.code, true)
                    output.key(k.code, false)
                    modifiers.asReversed().forEach { output.key(it.code, false) }
                }
            }
            DeckAction.PAD ->
                if (feedback) confirmedPadTap(k.mouseButton == true)
                else click(k.mouseButton == true)
            DeckAction.GAP -> if (feedback) confirmedPadTap(false) else click(false)
            DeckAction.FN -> {
                if (feedback) output.keyFeedback()
                output.fn()
            }
            DeckAction.VOICE -> Unit // 录音手势由键盘容器独立处理。
            DeckAction.MENU -> {
                if (feedback) output.keyFeedback()
                output.toggleMenu()
            }
        }
    }

    private fun confirmedPadTap(right: Boolean) {
        output.keyFeedback()
        click(right)
    }

    private fun click(right: Boolean) {
        output.button(right, true)
        output.button(right, false)
    }

    private fun move(dx: Float, dy: Float) {
        if (dx != 0f || dy != 0f) output.relative(dx, dy)
    }

    private fun updateHighlight() {
        // 只高亮手指实际按住的独立按键，触控区长按和拖选也会发送左键按下。
        output.highlightPadButton(dragOwner?.let { active[it]?.zoneRight })
        // 网页就地显示按压反馈，仅同步需要跨手势保留的选中状态。
        if (separatePad) {
            output.highlight(latched.toSet())
            return
        }
        val visible = if (mode == Mode.CANDIDATE || mode == Mode.KEYS || mode == Mode.REPEAT) {
            buildSet {
                addAll(latched)
                for (finger in active.values) if (!finger.moved) finger.key?.let { add(it) }
            }
        } else latched.toSet()
        output.highlight(visible)
    }

    private companion object {
        // 字母只短暂等待同键拖动，空白区保留更宽松的二次按压窗口。
        const val KEY_RETAP_MS = 80L
        const val REPEAT_MS = 65L
        const val POINTER_RETAP_MS = 300L
        const val PAIR_DOWN_MS = 105L
        const val PAIR_UP_MS = 110L
        const val PAIR_HOLD_MS = 325L
        val PAIR_RESERVED = setOf(DeckAction.MODIFIER, DeckAction.FN, DeckAction.MENU)
        val CHORD_KEYS = setOf(DeckAction.MODIFIER, DeckAction.KEY)
    }
}

private fun DeckKey.isTapDragArea() =
    action == DeckAction.GAP || action == DeckAction.PAD && mouseButton == null
