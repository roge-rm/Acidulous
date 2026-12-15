package com.rm.acidulous.ui

import androidx.compose.foundation.layout.Box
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
    if (q == null && reading == null) return
    var menu by remember { mutableStateOf(false) }
    Box {
        val label = if (reading != null) stringResource(Res.string.queue_reading, short(reading))
        else stringResource(Res.string.queue_next, short(q!!.name)) + " ▾"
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
