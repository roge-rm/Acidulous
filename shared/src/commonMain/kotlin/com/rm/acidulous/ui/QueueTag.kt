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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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

/** A name cut to fit the header. */
private fun short(name: String) = if (name.length <= 18) name else name.take(17) + "…"

/**
 * "next: name" in the song screen's header while a song is queued, with a
 * menu to unload it or change how it comes in. Nothing while none is.
 */
@Composable
internal fun QueueTag(queue: SongQueue, onChange: () -> Unit) {
    val q = queue.queued
    val reading = queue.loading
    val waiting = queue.waitingName
    if (q == null && reading == null && waiting == null) return
    var menu by remember { mutableStateOf(false) }
    Box {
        val label = when {
            reading != null -> stringResource(Res.string.queue_reading, short(reading))
            // Loads once the song playing out has gone.
            waiting != null -> stringResource(Res.string.queue_next, short(waiting)) + " … ▾"
            else -> stringResource(Res.string.queue_next, short(q!!.name)) + " ▾"
        }
        HeaderTextButton(label, color = Acid.colors.teal) { menu = true }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (q != null) {
                DropdownMenuItem(text = { Text(stringResource(Res.string.queue_change)) }, onClick = { menu = false; onChange() })
            }
            DropdownMenuItem(text = { Text(stringResource(Res.string.queue_unload)) }, onClick = { menu = false; queue.unload() })
        }
    }
}

/** How the queued song comes in: straight, after a gap or overlapping, and how the tempo moves to it. */
@Composable
internal fun QueueChangeDialog(q: QueuedSong, onDismiss: () -> Unit) {
    val s = q.settings
    fun set(edit: (ChangeSettings) -> ChangeSettings) { q.settings = edit(q.settings) }
    PlainDialog(
        title = stringResource(Res.string.queue_change_title, q.name),
        onDismiss = onDismiss, dismissLabel = stringResource(Res.string.done),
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
    }
}

/**
 * The set's crossfader, a slim row above the bottom bar while two songs are
 * loaded: the open song (A) on the left, the queued one or the one playing
 * out (B) on the right.
 * Only the handle drags; a double tap on it centres it. The fill runs from
 * the centre to the handle, towards the louder side.
 */
@Composable
internal fun CrossfaderRow(queue: SongQueue, playingName: String) {
    val other = queue.otherName ?: return
    val x = queue.crossfader
    val said = stringResource(Res.string.a11y_crossfader)
    Row(
        Modifier.fillMaxWidth().background(Acid.colors.bar).padding(horizontal = 8.dp).height(26.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            short(playingName), color = Acid.colors.textDim, fontSize = AcidText.label, maxLines = 1,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f),
        )
        Text("A", color = Acid.colors.textMid, fontSize = AcidText.label)
        BoxWithConstraints(Modifier.width(180.dp).fillMaxHeight()) {
            val handle = 14.dp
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
                    .size(handle, 18.dp)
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
        Text(
            short(other), color = Acid.colors.textDim, fontSize = AcidText.label, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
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
