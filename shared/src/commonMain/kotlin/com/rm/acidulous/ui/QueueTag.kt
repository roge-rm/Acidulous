package com.rm.acidulous.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.rm.acidulous.model.Change
import com.rm.acidulous.model.ChangeSettings
import com.rm.acidulous.model.QueuedSong
import com.rm.acidulous.model.SongQueue
import com.rm.acidulous.res.*
import com.rm.acidulous.ui.theme.Acid
import com.rm.acidulous.ui.theme.AcidText

/** A name cut to fit the header, to [most] letters. */
private fun short(name: String, most: Int = 18) = if (name.length <= most) name else name.take(most - 1) + "…"

/** Whether the queued song's tag shows in the header; see [QueueTag]. */
internal fun showsQueueTag(queue: SongQueue): Boolean =
    queue.queued != null || queue.loading != null || queue.waitingName != null || queue.set != null

/** A window narrower than this, a phone upright, gets the short tag so the header stays beside the camera hole. */
private val NARROW_HEADER_W = 480.dp

/**
 * "next: name" in the song screen's header while a song is queued, with a
 * menu to unload it or change how it comes in. Nothing while none is.
 */
@Composable
internal fun QueueTag(queue: SongQueue, onChange: () -> Unit) {
    val q = queue.queued
    val reading = queue.loading
    val waiting = queue.waitingName
    val set = queue.set
    if (!showsQueueTag(queue)) return
    var menu by remember { mutableStateOf(false) }
    val narrow = with(androidx.compose.ui.platform.LocalDensity.current) {
        androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp()
    } < NARROW_HEADER_W
    val nextRes = if (narrow) Res.string.queue_next_short else Res.string.queue_next
    val most = if (narrow) 12 else 18
    Box {
        // While a set plays: the open song's place in it first, "3/9 next: name".
        val place = set?.takeIf { it.position >= 0 }?.let { stringResource(Res.string.sets_position, it.position + 1, it.list.songs.size) }
        // A queued song already playing by hand isn't next; in a set the row after it is.
        val afterSounding = if (q != null && queue.queuedSounding) {
            set?.list?.let { l -> l.indexOf(q.setEntry).takeIf { it >= 0 }?.let { l.songs.getOrNull(it + 1) } }
        } else {
            null
        }
        val next = when {
            reading != null -> stringResource(Res.string.queue_reading, short(reading, most))
            // Loads once the song playing out has gone.
            waiting != null -> stringResource(nextRes, short(waiting, most)) + " …"
            afterSounding != null -> stringResource(nextRes, short(afterSounding.song, most))
            q != null && queue.queuedSounding -> null
            q != null && q.parked -> stringResource(Res.string.queue_kept, short(q.name, most))
            q != null -> stringResource(nextRes, short(q.name, most))
            else -> null
        }
        if (place == null && next == null) return@Box
        val label = listOfNotNull(place, next).joinToString(" ") + " ▾"
        HeaderTextButton(label, color = Acid.colors.teal) { menu = true }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (q != null) {
                DropdownMenuItem(text = { Text(stringResource(Res.string.queue_change)) }, onClick = { menu = false; onChange() })
            }
            if (q != null || reading != null || waiting != null) {
                DropdownMenuItem(text = { Text(stringResource(Res.string.queue_unload)) }, onClick = { menu = false; queue.unload() })
            }
            if (set != null) {
                DropdownMenuItem(text = { Text(stringResource(Res.string.sets_stop)) }, onClick = { menu = false; queue.leaveSet() })
            }
        }
    }
}

/** How the queued song comes in: straight, after a gap or overlapping, and how the tempo moves to it. */
@Composable
internal fun QueueChangeDialog(q: QueuedSong, onDismiss: () -> Unit) {
    ChangeDialog(q.name, q.settings, onSettings = { q.settings = it }, onDismiss = onDismiss)
}

/**
 * How song [name] comes in, as [QueueChangeDialog]. With [onTranspose] it
 * also has the semitones its tracks move by, as a set's row does.
 */
@Composable
internal fun ChangeDialog(
    name: String, settings: ChangeSettings, onSettings: (ChangeSettings) -> Unit, onDismiss: () -> Unit,
    transpose: Int = 0, onTranspose: ((Int) -> Unit)? = null,
) {
    val s = settings
    fun set(edit: (ChangeSettings) -> ChangeSettings) { onSettings(edit(s)) }
    PlainDialog(
        title = stringResource(Res.string.queue_change_title, name),
        onDismiss = onDismiss, dismissLabel = stringResource(Res.string.done),
        maxWidth = SHORT_WINDOW_W,
    ) {
        Section(stringResource(Res.string.queue_starts)) {
            Choice(stringResource(Res.string.queue_straight), s.change == Change.Straight) { set { it.copy(change = Change.Straight) } }
            Choice(stringResource(Res.string.queue_gap), s.change == Change.Gap) { set { it.copy(change = Change.Gap) } }
            Choice(stringResource(Res.string.queue_overlap), s.change == Change.Overlap) { set { it.copy(change = Change.Overlap) } }
        }
        if (s.change == Change.Gap) {
            Section(stringResource(Res.string.queue_gap_length)) {
                for (n in ChangeSettings.GAPS) Choice("$n", s.gap == n) { set { it.copy(gap = n) } }
                Choice(stringResource(Res.string.queue_beats), !s.gapInBars) { set { it.copy(gapInBars = false) } }
                Choice(stringResource(Res.string.queue_bars), s.gapInBars) { set { it.copy(gapInBars = true) } }
            }
        }
        if (s.change == Change.Overlap) {
            Section(stringResource(Res.string.queue_overlap_length)) {
                for (n in ChangeSettings.OVERLAP_BARS) {
                    Choice(pluralStringResource(Res.plurals.bars, n, n), s.overlapBars == n) { set { it.copy(overlapBars = n) } }
                }
            }
        }
        Section(stringResource(Res.string.queue_tempo)) {
            for (n in ChangeSettings.GLIDE_BARS) {
                val label = if (n == 0) stringResource(Res.string.queue_jump)
                else stringResource(Res.string.queue_glide, pluralStringResource(Res.plurals.bars, n, n))
                Choice(label, s.glideBars == n) { set { it.copy(glideBars = n) } }
            }
        }
        if (s.glideBars > 0) {
            Section(stringResource(Res.string.queue_scene_tempo)) {
                Choice(stringResource(Res.string.queue_jump), !s.jumpGlides) { set { it.copy(jumpGlides = false) } }
                Choice(stringResource(Res.string.queue_glide_plain), s.jumpGlides) { set { it.copy(jumpGlides = true) } }
            }
        }
        if (onTranspose != null) {
            val max = com.rm.acidulous.model.SetEntry.TRANSPOSE_MAX
            Section(stringResource(Res.string.queue_transpose)) {
                Choice("‹", false, enabled = transpose > -max) { onTranspose(transpose - 1) }
                Choice(semitones(transpose), transpose != 0) { onTranspose(0) }
                Choice("›", false, enabled = transpose < max) { onTranspose(transpose + 1) }
            }
        }
    }
}

/** Semitones as "+2", "0" or "-3". */
internal fun semitones(n: Int): String = if (n > 0) "+$n" else "$n"

/** A short line for how a set's row comes in: "gap 2 bars, glide 4 bars, +2". */
@Composable
internal fun changeSummary(s: ChangeSettings, transpose: Int): String {
    val parts = mutableListOf<String>()
    parts += when (s.change) {
        Change.Straight -> stringResource(Res.string.queue_straight)
        Change.Gap -> stringResource(
            Res.string.sets_into_gap,
            if (s.gapInBars) pluralStringResource(Res.plurals.bars, s.gap, s.gap) else "${s.gap} " + stringResource(Res.string.queue_beats),
        )
        Change.Overlap -> stringResource(Res.string.sets_into_overlap, pluralStringResource(Res.plurals.bars, s.overlapBars, s.overlapBars))
    }
    if (s.glideBars > 0) parts += stringResource(Res.string.queue_glide, pluralStringResource(Res.plurals.bars, s.glideBars, s.glideBars))
    if (transpose != 0) parts += semitones(transpose)
    return parts.joinToString(", ")
}

/** The width of a short settings window, like how a song comes in or a set's name. */
internal val SHORT_WINDOW_W = 560.dp

/**
 * True where the song screen shows a crossfader, in its status line or its own row, so the mixer
 * and live page under the grid leave theirs out instead of showing two.
 */
internal val LocalCrossfaderRow = androidx.compose.runtime.compositionLocalOf { false }

/**
 * Whether the crossfader is wanted now: [SongQueue.showsCrossfader], and with auto-hide on, only
 * while it's in use. Moved by a controller it stays [SongQueue.RECENT_MS] after.
 */
@Composable
internal fun crossfaderWanted(queue: SongQueue): Boolean {
    if (!queue.showsCrossfader) return false
    if (!UiPrefs.crossfaderAutoHide) return true
    val moved = queue.controllerMoved
    var recent by remember(moved) { mutableStateOf(moved != null) }
    LaunchedEffect(moved) {
        if (moved == null) return@LaunchedEffect
        val left = SongQueue.RECENT_MS - moved.elapsedNow().inWholeMilliseconds
        if (left > 0) kotlinx.coroutines.delay(left)
        recent = false
    }
    return queue.autoShows(com.rm.acidulous.AppState.transportPlaying.value, recent)
}

/** The crossfader is kept for the main screen: no second screen is open, or it's set to show here. */
@Composable
internal fun crossfaderOnMain(): Boolean =
    !(com.rm.acidulous.AppState.secondScreenShown.value && UiPrefs.secondScreen) || UiPrefs.crossfaderOn != CrossfaderOn.Second

/** The least width the crossfader gets in the status line, and the window width below which the row is used. */
internal val STATUS_CROSSFADER_W = 160.dp
internal val STATUS_CROSSFADER_WINDOW_W = 450.dp

/**
 * The set's crossfader as its own slim row above the bottom bar, for a window too narrow for
 * [StatusLine]: slot 0's song (A) on the left, slot 1's (B) on the right, as the grid places them.
 * Taller on a tablet, where it's played with a finger.
 */
@Composable
internal fun CrossfaderRow(queue: SongQueue, playingName: String) {
    if (!queue.showsCrossfader) return
    val h = if (largeScreen()) 40.dp else 26.dp
    CrossfaderLine(queue, playingName, Modifier.fillMaxWidth().background(Acid.colors.bar).padding(horizontal = 8.dp).height(h))
}

/**
 * The crossfader between the two songs' names, as the song screen and the
 * live page show it, each end named for the song on that deck. The track
 * takes most of the width and the names share the rest.
 */
@Composable
internal fun CrossfaderLine(queue: SongQueue, playingName: String, modifier: Modifier, compact: Boolean = false) {
    if (!queue.showsCrossfader) return
    val a = queue.nameIn(0, playingName) ?: ""
    val b = queue.nameIn(1, playingName) ?: ""
    if (compact) {
        // In the status line: the names take what they need up to a fifth of the width, the bar the rest.
        BoxWithConstraints(modifier) {
            val nameMax = (maxWidth * 0.2f).coerceIn(28.dp, 120.dp)
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    short(a), color = Acid.colors.textDim, fontSize = AcidText.label, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.widthIn(max = nameMax),
                )
                CrossfaderBar(queue, Modifier.weight(1f).fillMaxHeight())
                Text(
                    short(b), color = Acid.colors.textDim, fontSize = AcidText.label, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = nameMax),
                )
            }
        }
        return
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            short(a), color = Acid.colors.textDim, fontSize = AcidText.label, maxLines = 1,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f),
        )
        CrossfaderBar(queue, Modifier.weight(4f).fillMaxHeight())
        Text(
            short(b), color = Acid.colors.textDim, fontSize = AcidText.label, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
    }
}

/**
 * The status line: [left] at the start, [right] at the end and, if there is one, [middle] between
 * them. The middle gets at least [STATUS_CROSSFADER_W] and grows with the free width, the left
 * gives way first. With [reserve] the line keeps its height without a middle. The line is as tall as its text, except that the middle may add [middleExtra].
 */
@Composable
internal fun StatusLine(
    modifier: Modifier = Modifier,
    middle: (@Composable () -> Unit)? = null,
    middleExtra: androidx.compose.ui.unit.Dp = 4.dp,
    reserve: Boolean = false,
    left: @Composable () -> Unit,
    right: @Composable () -> Unit,
) {
    androidx.compose.ui.layout.Layout(
        content = {
            Box { left() }
            if (middle != null) Box { middle() }
            Box { right() }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val w = constraints.maxWidth
        val gap = 12.dp.roundToPx()
        val minMid = STATUS_CROSSFADER_W.roundToPx()
        val extra = middleExtra.roundToPx()
        val right = measurables.last().measure(androidx.compose.ui.unit.Constraints(maxWidth = w))
        val avail = (w - right.width).coerceAtLeast(0)
        val hasMid = middle != null
        val leftNat = measurables[0].maxIntrinsicWidth(Int.MAX_VALUE)
        val leftW = if (hasMid) minOf(leftNat, (avail - gap - minMid).coerceAtLeast(0)) else minOf(leftNat, avail)
        val left = measurables[0].measure(androidx.compose.ui.unit.Constraints(maxWidth = leftW))
        val textH = maxOf(left.height, right.height)
        val midW = if (hasMid) (avail - leftW - gap).coerceAtLeast(0) else 0
        val mid = if (hasMid) measurables[1].measure(
            androidx.compose.ui.unit.Constraints(minWidth = midW, maxWidth = midW, minHeight = textH + extra, maxHeight = textH + extra),
        ) else null
        val h = maxOf(textH, mid?.height ?: 0, if (reserve) textH + extra else 0)
        layout(w, h) {
            left.place(0, (h - left.height) / 2)
            mid?.place(leftW + gap, (h - mid.height) / 2)
            right.place(w - right.width, (h - right.height) / 2)
        }
    }
}

/**
 * The crossfader itself, slot 0 (A) to slot 1 (B), everywhere it's shown: one value, the
 * queue's. Only the handle drags; a double tap on it centres it. The fill
 * runs from the centre to the handle, towards the louder side. MIDI mappable.
 */
@Composable
internal fun CrossfaderBar(queue: SongQueue, modifier: Modifier) {
    val x = queue.crossfader
    val said = stringResource(Res.string.a11y_crossfader)
    Row(modifier.mappable(MapTargets.crossfader), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("A", color = Acid.colors.textMid, fontSize = AcidText.label)
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            // The handle grows with the row, from 14 by 18 dp in a slim row.
            val handleH = (maxHeight - 4.dp).coerceIn(18.dp, 32.dp)
            val handle = if (handleH > 24.dp) 20.dp else 14.dp
            val travel = maxWidth - handle
            val travelPx = with(LocalDensity.current) { travel.toPx() }.coerceAtLeast(1f)
            val line = Acid.colors.line
            val fill = Acid.colors.teal
            Canvas(Modifier.matchParentSize()) {
                val y = size.height / 2
                val left = handle.toPx() / 2
                val right = size.width - left
                drawLine(line, Offset(left, y), Offset(right, y), strokeWidth = 2.dp.toPx())
                val centre = (left + right) / 2
                val at = left + (right - left) * x
                drawLine(fill, Offset(centre, y), Offset(at, y), strokeWidth = 3.dp.toPx())
                drawLine(line, Offset(centre, y - 4.dp.toPx()), Offset(centre, y + 4.dp.toPx()), strokeWidth = 1.dp.toPx())
            }
            Box(
                Modifier
                    .offset(x = travel * x)
                    .align(Alignment.CenterStart)
                    .size(handle, handleH)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Acid.colors.textHi)
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { change, dx ->
                            change.consume()
                            queue.moveCrossfader(queue.crossfader + dx / travelPx)
                        }
                    }
                    .pointerInput(Unit) { detectTapGestures(onDoubleTap = { queue.moveCrossfader(0.5f) }) }
                    .semantics {
                        contentDescription = said
                        progressBarRangeInfo = ProgressBarRangeInfo(queue.crossfader, 0f..1f)
                        setProgress { v -> queue.moveCrossfader(v); true }
                    },
            )
        }
        Text("B", color = Acid.colors.textMid, fontSize = AcidText.label)
    }
}

/** "Save changes to <name>?" for a song that was unloaded with changes. Don't save is the default. */
@Composable
internal fun UnloadSaveDialog(queue: SongQueue) {
    val song = queue.asking.firstOrNull() ?: return
    PlainDialog(
        title = stringResource(Res.string.queue_save_title, song.name),
        onDismiss = { queue.answer(save = false) },
        dismissLabel = "",
        confirmLabel = stringResource(Res.string.main_dont_save),
        onConfirm = { queue.answer(save = false) },
    ) {
        TextButton(onClick = { queue.answer(save = true) }) {
            Text(stringResource(Res.string.main_save_first), color = Acid.colors.teal, fontSize = 13.sp)
        }
    }
}
