package com.rm.acidulous.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.rm.acidulous.model.Clip
import com.rm.acidulous.model.DrumVoice
import com.rm.acidulous.model.Note
import com.rm.acidulous.ui.theme.Acid
import com.rm.acidulous.res.*

/**
 * A drum machine's step grid, a row per voice and a column per grid step. Tap
 * toggles a hit, long-press toggles its accent, and in draw mode a drag along a
 * row paints hits or clears them. In select mode a drag chooses the hits in a
 * rectangle. Tapping a row's name plays its sound. It edits the same clip as
 * the piano roll.
 *
 * It shows the same window of the clip as the roll (a first tick and a span),
 * so both editors scroll and zoom together from one set of state in the Edit
 * screen.
 */
@Composable
fun DrumGrid(
    clip: Clip,
    ticksPerBar: Int,
    voices: List<DrumVoice>,
    playheadTick: () -> Long?,
    /** The window this shows, in ticks from the start of the clip. */
    firstTick: Int,
    visibleTicks: Int,
    onSetHit: (tick: Int, note: Int, hit: Note?) -> Unit, // null clears
    /** Two-finger sideways drag moves the window by this many ticks. */
    onScrollTime: (ticks: Float) -> Unit = {},
    /** A pinch. Sideways changes the span, the other way the row height. */
    onZoomTime: (scale: Float) -> Unit = {},
    /** The fingers lifted after a sideways pinch. */
    onZoomEnd: () -> Unit = {},
    /** Lock mode: a tap on a hit selects its step instead of taking the hit away. */
    lockMode: Boolean = false,
    selectedTicks: Set<Int> = emptySet(),
    /** Steps with a parameter lock, marked in the corner. */
    lockedTicks: Set<Int> = emptySet(),
    onSelectStep: (Int) -> Unit = {},
    /** The bar next to the chosen steps. Null has none. */
    actions: SelectionActions? = null,
    /** Select mode: taps and drags choose hits, as (tick, note) pairs. */
    selectMode: Boolean = false,
    pickedHits: Set<Pair<Int, Int>> = emptySet(),
    onPickHits: (Set<Pair<Int, Int>>) -> Unit = {},
    /** With accent on, new hits and taps on hits are accented. */
    accentOn: Boolean = false,
    /**
     * A paint drag: [onPaintBegin], then the whole set of ticks so far on the
     * row, then [onPaintEnd]. Each row passes its own hold, so two rows can be
     * painted at once.
     */
    onPaintBegin: (com.rm.acidulous.model.GestureHold) -> Unit = {},
    onPaint: (com.rm.acidulous.model.GestureHold, note: Int, ticks: Set<Int>, set: Boolean) -> Unit = { _, _, _, _ -> },
    onPaintEnd: (com.rm.acidulous.model.GestureHold) -> Unit = {},
    /** The note of the voice picked, shared with the pads, lit in the gutter. */
    selectedNote: Int = -1,
    /** A tap on a row's name. */
    onVoice: (note: Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val choosing = lockMode || selectMode
    val zoomEnd by androidx.compose.runtime.rememberUpdatedState(onZoomEnd)
    val grid = clip.grid.coerceAtLeast(1)
    val steps = (visibleTicks / grid).coerceIn(1, 64)
    val scroll = rememberScrollState()
    // Row height per voice. 0 means nobody has pinched yet, so the rows are
    // sized to fill the height this is given. After a pinch the pinched height
    // is used, and it survives a rotation.
    var pinched by rememberSaveable { mutableStateOf(0f) }
    // Where a tap in lock mode chose to paste: tick, voice note and step.
    var spot by remember { mutableStateOf<Triple<Int, Int, Int>?>(null) }
    LaunchedEffect(lockMode, selectMode) { if (!lockMode && !selectMode) spot = null }

    // The height available, from the constraints as the first frame is laid
    // out. Measured afterwards instead, the first frame drew rows at a
    // placeholder height and they stretched to fit a frame later, which on
    // opening the editor (a slow frame) showed as a half-second jump. Below
    // the floor the grid scrolls instead of shrinking rows. The ceiling only
    // applies to the fit, not to a pinch.
    BoxWithConstraints(modifier) {
    val density = LocalDensity.current
    val slotPx = if (constraints.hasBoundedHeight) {
        (constraints.maxHeight - (2f * GridPadding.value * density.density).toInt()).coerceAtLeast(0)
    } else 0
    // The cells start after the name column, so a step is this much narrower
    // than the row. That's what a two-finger drag moves by.
    val gutterPx = with(density) { GutterWidth.toPx() }
    val ceiling = if (largeScreen()) MaxRowLarge else MaxRow
    val fitted = if (voices.isEmpty() || slotPx == 0) 24f else {
        val dp = with(density) { slotPx.toDp().value }
        ((dp - RowGap * (voices.size - 1)) / voices.size).coerceIn(MinRow, ceiling)
    }
    val rowHeight = if (pinched > 0f) pinched else fitted
    val resources = AppStrings

    Column(
        // Vertical padding only. Horizontal padding would put the cells on a
        // different tick axis from the lane, automation strip, roll and
        // playhead, which all map ticks across the full width after the gutter.
        Modifier.fillMaxSize().background(Acid.colors.bg).padding(vertical = GridPadding)
            // Mouse wheel on desktop (see onWheel). Up/down is left to the
            // column, which scrolls itself. Sideways moves time a tenth of the
            // window per notch, Ctrl zooms, and Ctrl+Shift changes the row
            // height like a pinch.
            .onWheel { w ->
                when {
                    w.zoom && w.shift -> {
                        pinched = (rowHeight / w.zoomFactor).coerceIn(MinRow, maxOf(MaxRow, fitted))
                        true
                    }
                    w.zoom -> { onZoomTime(w.zoomFactor); true }
                    w.across != 0f -> { onScrollTime(w.across * visibleTicks / 10f); true }
                    else -> false
                }
            }
            // Two fingers move the view, one finger edits. This watches the
            // Initial pass (parent to child) because the clickable cells and
            // the scrolling column would otherwise take the gesture first.
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var second = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val down = event.changes.filter { it.pressed }
                        if (down.isEmpty()) break
                        if (down.size >= 2) { second = true; break }
                    }
                    if (!second) return@awaitEachGesture

                    val start = TwoFingers.of(currentEvent) ?: return@awaitEachGesture
                    var last = start
                    var mode = TwoFingerMode.Undecided
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        // From here everything is consumed, so the pad the
                        // finger landed on isn't toggled on release.
                        event.changes.forEach { it.consume() }
                        val now = TwoFingers.of(event) ?: break
                        if (mode == TwoFingerMode.Undecided) mode = decideTwoFinger(start, now)

                        // One thing at a time, decided once - see TwoFingerMode.
                        when (mode) {
                            TwoFingerMode.Pan -> {
                                onScrollTime(
                                    -(now.centre.x - last.centre.x) /
                                        (((size.width - gutterPx).coerceAtLeast(1f)) / steps) * grid,
                                )
                                scroll.dispatchRawDelta(last.centre.y - now.centre.y)
                            }
                            TwoFingerMode.ZoomTime ->
                                if (last.spreadX > TwoFingers.MinSpread && now.spreadX > TwoFingers.MinSpread) {
                                    onZoomTime(last.spreadX / now.spreadX)
                                }
                            TwoFingerMode.ZoomPitch ->
                                if (last.spreadY > TwoFingers.MinSpread && now.spreadY > TwoFingers.MinSpread) {
                                    pinched = (rowHeight * now.spreadY / last.spreadY)
                                        .coerceIn(MinRow, maxOf(MaxRow, fitted))
                                }
                            TwoFingerMode.Undecided -> {}
                        }
                        last = now
                    }
                    if (mode == TwoFingerMode.ZoomTime) zoomEnd()
                }
            },
    ) {
        // Read here because a draw lambda can't reach the theme.
        val colors = Acid.colors
        // The cells are only for TalkBack and the keyboard, since the rows draw
        // them and take their touches, so a touch-only phone never builds them.
        // Otherwise they come a frame after the grid, so opening the editor
        // doesn't wait for them.
        val beyondTouch = rememberBeyondTouch()
        var later by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { withFrameNanos { }; later = true }
        val cells = beyondTouch && later
        Column(Modifier.verticalScrollWithBar(scroll), verticalArrangement = Arrangement.spacedBy(RowGap.dp)) {
            for ((rowIndex, voice) in voices.withIndex()) key(voice.note) {
                // What each step shows, worked out once for the row's drawing,
                // its touches and its cells.
                val hits = arrayOfNulls<Note>(steps)
                for (n in clip.notes) {
                    if (n.pitch != voice.note || n.tick < firstTick) continue
                    val s = (n.tick - firstTick) / grid
                    if (s < steps && (n.tick - firstTick) % grid == 0 && hits[s] == null) hits[s] = n
                }
                fun tickOf(s: Int) = firstTick + s * grid
                fun accented(s: Int) = NoteDefaults.isAccent(hits[s]?.velocity ?: 0)
                fun press(s: Int) {
                    val tick = tickOf(s)
                    val hit = hits[s]
                    if (lockMode) {
                        if (hit != null) onSelectStep(tick)
                        if (actions?.canPaste == true) spot = Triple(tick, voice.note, s)
                    } else if (selectMode) {
                        val key = tick to voice.note
                        if (hit != null) onPickHits(if (key in pickedHits) pickedHits - key else pickedHits + key)
                        if (actions?.canPaste == true) spot = Triple(tick, voice.note, s)
                    }
                    else onSetHit(tick, voice.note, DrumEdit.tapped(hit, tick, voice.note, accentOn))
                }
                fun hold(s: Int) {
                    val hit = hits[s] ?: return
                    if (!choosing) onSetHit(tickOf(s), voice.note, hit.copy(velocity = if (accented(s)) NoteDefaults.VELOCITY else NoteDefaults.ACCENT_ON))
                }
                // Lambdas, not ::press: a reference to a local function equals
                // the last one, so the state kept the first and every tap after
                // saw the row as it was then (a hit put in couldn't be taken out).
                val latestPress by rememberUpdatedState<(Int) -> Unit>({ s -> press(s) })
                val latestHold by rememberUpdatedState<(Int) -> Unit>({ s -> hold(s) })
                val latestVoice by rememberUpdatedState(onVoice)
                val latestPaintBegin by rememberUpdatedState(onPaintBegin)
                val latestPaint by rememberUpdatedState(onPaint)
                val latestPaintEnd by rememberUpdatedState(onPaintEnd)
                val paintHold = rememberGestureHold()
                val latestRect by rememberUpdatedState<(Int, Int, Int) -> Unit>({ row, a, b ->
                    onPickHits(DrumEdit.inRectangle(clip.notes, voices.map { it.note }, rowIndex, row, firstTick, grid, a, b))
                })
                val latestTick by rememberUpdatedState<(Int) -> Int>({ s -> tickOf(s) })
                val latestHasHit by rememberUpdatedState<(Int) -> Boolean>({ s -> hits[s] != null })
                Row(
                    Modifier.fillMaxWidth().height(rowHeight.dp)
                        // The cells are drawn here in one go, not each by
                        // itself: a couple of hundred boxes with their own
                        // clip, colour and click took longer to build than the
                        // rest of the editor.
                        .drawBehind {
                            val gutter = GutterWidth.toPx()
                            val w = (size.width - gutter) / steps
                            val inset = 1.dp.toPx()
                            val corner = CornerRadius(3.dp.toPx())
                            val head = playheadTick()
                            for (s in 0 until steps) {
                                val tick = tickOf(s)
                                val hit = hits[s]
                                val active = head != null && head >= tick && head < tick + grid
                                val left = gutter + s * w + inset
                                val cell = Size((w - 2 * inset).coerceAtLeast(0f), size.height)
                                drawRoundRect(
                                    when {
                                        accented(s) -> colors.accent
                                        hit != null -> colors.green
                                        active -> colors.cardHi
                                        ((tick / grid) % 4) == 0 -> colors.cardAlt
                                        else -> colors.bar
                                    },
                                    Offset(left, 0f), cell, corner,
                                )
                                if (hit == null) continue
                                translate(left, 0f) { stepMarks(cell, hit.hasTrig, tick in lockedTicks, colors.teal, colors.pink) }
                                if ((lockMode && tick in selectedTicks) || (selectMode && (tick to voice.note) in pickedHits)) {
                                    val b = 2.dp.toPx()
                                    drawRoundRect(
                                        colors.text, Offset(left + b / 2, b / 2), Size(cell.width - b, cell.height - b),
                                        CornerRadius((3.dp.toPx() - b / 2).coerceAtLeast(0f)), style = Stroke(b),
                                    )
                                }
                            }
                        }
                        .onRightClickAt { at -> stepAt(at.x, size.width, steps)?.let { latestHold(it) } }
                        .pointerInput(steps) {
                            detectTapGestures(
                                onTap = { at -> stepAt(at.x, size.width, steps)?.let { latestPress(it) } ?: latestVoice(voice.note) },
                                onLongPress = { at -> stepAt(at.x, size.width, steps)?.let { latestHold(it) } },
                            )
                        }
                        // Drags go to this one, which is later in the chain and
                        // so sees them first. Taking the drag cancels the tap.
                        .pointerInput(steps, lockMode, selectMode, rowIndex, rowHeight) {
                            if (lockMode) return@pointerInput
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val first = stepAt(down.position.x, size.width, steps) ?: return@awaitEachGesture
                                val rowStep = rowHeight.dp.toPx() + RowGap.dp.toPx()
                                if (selectMode) {
                                    val slop = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                                        ?: return@awaitEachGesture
                                    drag(slop.id) { change ->
                                        change.consume()
                                        val row = rowIndex + kotlin.math.floor(change.position.y / rowStep).toInt()
                                        val step = stepClamped(change.position.x, size.width, steps)
                                        latestRect(row, first, step)
                                    }
                                } else {
                                    val slop = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over -> change.consume() }
                                        ?: return@awaitEachGesture
                                    // A drag that starts on a hit clears, on a gap it sets.
                                    val set = !latestHasHit(first)
                                    val painted = linkedSetOf(latestTick(first))
                                    var last = first
                                    latestPaintBegin(paintHold)
                                    try {
                                        latestPaint(paintHold, voice.note, painted.toSet(), set)
                                        horizontalDrag(slop.id) { change ->
                                            change.consume()
                                            val step = stepClamped(change.position.x, size.width, steps)
                                            if (step != last) {
                                                for (s in DrumEdit.stepsBetween(last, step)) painted.add(latestTick(s))
                                                last = step
                                                latestPaint(paintHold, voice.note, painted.toSet(), set)
                                            }
                                        }
                                    } finally {
                                        latestPaintEnd(paintHold)
                                    }
                                }
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Same width and size as the roll's pitch gutter.
                    Text(
                        voice.short, color = if (voice.note == selectedNote) colors.accent else colors.textMid,
                        // One line as tall as the letters, so a short row doesn't cut them off.
                        fontSize = NameTextSize, lineHeight = NameTextSize, fontFamily = FontFamily.Monospace,
                        maxLines = 1, softWrap = false,
                        // Every step says its voice's full name.
                        modifier = Modifier.width(GutterWidth).silent(),
                    )
                    if (cells) for (s in 0 until steps) {
                        val tick = tickOf(s)
                        Box(
                            Modifier.weight(1f).fillMaxHeight().drawnCell(
                                // What TalkBack says: the voice, the step and what's on it.
                                name = { resources.getString(Res.string.a11y_step, resources.panelWord(voice.name), tick / grid + 1) },
                                state = {
                                    val hit = hits[s]
                                    resources.getString(
                                        when {
                                            accented(s) -> Res.string.a11y_hit_accent
                                            hit != null -> Res.string.a11y_step_hit
                                            else -> Res.string.a11y_step_empty
                                        },
                                    ).let { if (hit?.hasTrig == true) resources.getString(Res.string.a11y_step_condition, it) else it }
                                        .let { if (hit != null && tick in lockedTicks) resources.getString(Res.string.a11y_step_locked, it) else it }
                                        .let { if (lockMode && tick in selectedTicks && hit != null) resources.getString(Res.string.a11y_step_chosen, it) else it }
                                },
                                actions = {
                                    if (!lockMode && hits[s] != null) listOf(
                                        action(resources.getString(if (accented(s)) Res.string.a11y_accent_remove else Res.string.a11y_accent_add)) { hold(s) },
                                    ) else emptyList()
                                },
                                ring = colors.accent,
                                onClick = { press(s) },
                            ),
                        )
                    }
                }
            }
        }
    }
    // The bar next to the steps chosen in lock mode, over the span of their
    // hits and following the scroll, or paste alone at the step last tapped.
    if (actions != null && choosing) {
        val rowPx = with(density) { rowHeight.dp.toPx() }
        val gapPx = with(density) { RowGap.dp.toPx() }
        val padPx = with(density) { GridPadding.toPx() }
        val chosen = voices.indices.flatMap { v ->
            val ticks = if (selectMode) pickedHits.filter { it.second == voices[v].note }.map { it.first }.toSet() else selectedTicks
            ticks.filter { t -> t >= firstTick && (t - firstTick) / grid < steps && clip.notes.any { it.pitch == voices[v].note && it.tick == t } }
                .map { t -> v to (t - firstTick) / grid }
        }
        val at = spot
        val paste = SelectionActions(
            actions.onDelete, actions.onCopy, actions.onDuplicate, actions.canPaste,
            onPaste = { t, p -> spot = null; actions.onPaste(t, p) }, count = chosen.size,
        )
        if (chosen.isNotEmpty()) {
            SelectionBar(
                paste, hasNotes = true, pasteTick = at?.first, pastePitch = at?.second,
                modifier = Modifier.anchoredTo { size ->
                    val cell = (size.width - gutterPx) / steps
                    val top = padPx + chosen.minOf { it.first } * (rowPx + gapPx) - scroll.value
                    val bottom = padPx + chosen.maxOf { it.first } * (rowPx + gapPx) + rowPx - scroll.value
                    Rect(gutterPx + chosen.minOf { it.second } * cell, top, gutterPx + (chosen.maxOf { it.second } + 1) * cell, bottom)
                },
            )
        } else if (at != null && actions.canPaste) {
            val row = voices.indexOfFirst { it.note == at.second }
            SelectionBar(
                paste, hasNotes = false, pasteTick = at.first, pastePitch = at.second,
                modifier = Modifier.anchoredTo { size ->
                    val cell = (size.width - gutterPx) / steps
                    val top = padPx + row * (rowPx + gapPx) - scroll.value
                    Rect(gutterPx + at.third * cell, top, gutterPx + (at.third + 1) * cell, top + rowPx)
                },
            )
        }
    }
    }
}
/** Space above and below the rows. */
private val GridPadding = 4.dp

/** Like [stepAt], but over the names it gives the first step. */
private fun androidx.compose.ui.unit.Density.stepClamped(x: Float, width: Int, steps: Int): Int =
    stepAt(x, width, steps) ?: 0

/** The step under [x] in a row [width] wide, or null over the names. */
private fun androidx.compose.ui.unit.Density.stepAt(x: Float, width: Int, steps: Int): Int? {
    val gutter = GutterWidth.toPx()
    if (x < gutter) return null
    return ((x - gutter) / ((width - gutter) / steps)).toInt().coerceIn(0, steps - 1)
}

/**
 * A hit's corner marks: a wedge top right for a trig condition (set in the lane
 * under the grid, this only shows there is one) and a diamond bottom left for a
 * parameter lock.
 */
private fun DrawScope.stepMarks(cell: Size, trig: Boolean, locked: Boolean, mark: Color, lockMark: Color) {
    if (locked) {
        val w = cell.minDimension * 0.22f
        val cx = w * 1.3f
        val cy = cell.height - w * 1.3f
        drawPath(Path().apply { moveTo(cx, cy - w); lineTo(cx + w, cy); lineTo(cx, cy + w); lineTo(cx - w, cy); close() }, lockMark)
    }
    if (trig) {
        val w = cell.minDimension * 0.34f
        // Clipped to the cell's rounded corner, as the cell was when it was a box.
        clipPath(Path().apply { addRoundRect(RoundRect(0f, 0f, cell.width, cell.height, CornerRadius(3.dp.toPx()))) }) {
            drawPath(Path().apply { moveTo(cell.width, 0f); lineTo(cell.width - w, 0f); lineTo(cell.width, w); close() }, mark)
        }
    }
}
