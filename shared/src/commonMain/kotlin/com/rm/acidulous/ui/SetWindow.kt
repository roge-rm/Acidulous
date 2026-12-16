package com.rm.acidulous.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rm.acidulous.model.SetEntry
import com.rm.acidulous.model.SetList
import com.rm.acidulous.model.SetStore
import com.rm.acidulous.model.SongQueue
import com.rm.acidulous.model.SongStore
import com.rm.acidulous.res.*
import com.rm.acidulous.ui.theme.Acid
import com.rm.acidulous.ui.theme.AcidText

/** What the set window has open over itself. */
private sealed class SetAsk {
    object New : SetAsk()
    object Rename : SetAsk()
    object Add : SetAsk()
    class Delete(val name: String) : SetAsk()
    class Replace(val name: String) : SetAsk()
    class Change(val entryId: String) : SetAsk()
}

/** Starts or stops recording the set, the same as the mixer's rec button. Red while it records. */
@Composable
private fun RecordSetButton() {
    val on = SetRecorder.recording
    TextButton(onClick = { SetRecorder.toggle() }) {
        Text(
            stringResource(if (on) Res.string.set_record_stop else Res.string.set_record),
            color = if (on) Acid.colors.red else Acid.colors.accent, fontSize = AcidText.body,
        )
    }
}

/**
 * The sets: a list of them and new, and inside one its songs in order. Rows
 * after the open song's can be moved, taken out and given their change; a
 * set that's playing has its open song lit and the ones played dimmed. Edits
 * are saved as they're made, and reach a set that's playing.
 */
@Composable
internal fun SetsDialog(
    queue: SongQueue,
    songNames: () -> List<String>,
    /** Opens [from]'s song through the normal open path and starts the set there. */
    onPlay: (SetList, SetEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    var names by remember { mutableStateOf(SetStore.list()) }
    var shown by remember { mutableStateOf(queue.set?.list) }
    var ask by remember { mutableStateOf<SetAsk?>(null) }
    val running = queue.set
    val runsShown = running != null && shown != null && running.list.name == shown?.name

    /** Saves [edited] and passes it to the set if it's the one playing. */
    fun edit(edited: SetList) {
        val wasRunning = runsShown
        shown = edited
        runCatching { SetStore.save(edited) }
        if (wasRunning) queue.setEdited(edited)
    }

    val list = shown
    if (list == null) {
        PlainDialog(
            title = stringResource(Res.string.sets_title), onDismiss = onDismiss,
            dismissLabel = stringResource(Res.string.done),
            confirmLabel = stringResource(Res.string.sets_new), onConfirm = { ask = SetAsk.New },
            spacing = 6.dp,
        ) {
            WindowWidth(600.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { RecordSetButton() }
            if (names.isEmpty()) Text(stringResource(Res.string.sets_none), color = Acid.colors.textDim, fontSize = AcidText.body)
            for (n in names) {
                val playing = running?.list?.name == n
                DialogRow(
                    mark = "≡", name = n,
                    trailing = if (playing) stringResource(Res.string.sets_playing) else "",
                    on = playing,
                    onRemove = { ask = SetAsk.Delete(n) },
                ) {
                    shown = if (playing) running!!.list else runCatching { SetStore.load(n) }.getOrNull()
                }
            }
        }
    } else {
        val position = if (runsShown) running!!.position else -1
        val missing = remember(list) { list.songs.map { !SongStore.exists(it.song) } }
        val first = list.songs.indices.firstOrNull { !missing[it] }
        PlainDialog(
            title = list.name, onDismiss = onDismiss,
            dismissLabel = stringResource(Res.string.done),
            confirmLabel = stringResource(if (runsShown) Res.string.sets_stop else Res.string.sets_play),
            confirmEnabled = runsShown || first != null,
            onConfirm = {
                if (runsShown) queue.leaveSet()
                else first?.let { onPlay(list, list.songs[it]) }
            },
            spacing = 6.dp,
        ) {
            WindowWidth(600.dp)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { shown = null; names = SetStore.list() }) {
                    Text(stringResource(Res.string.sets_back), color = Acid.colors.accent, fontSize = AcidText.body)
                }
                Spacer(Modifier.weight(1f))
                RecordSetButton()
                TextButton(onClick = { ask = SetAsk.Rename }) {
                    Text(stringResource(Res.string.sets_rename), color = Acid.colors.accent, fontSize = AcidText.body)
                }
            }
            if (list.songs.isEmpty()) Text(stringResource(Res.string.sets_empty), color = Acid.colors.textDim, fontSize = AcidText.body)
            list.songs.forEachIndexed { i, e ->
                // While it plays, the open song and those before it stay put.
                val locked = i <= position
                fun move(to: Int) {
                    val songs = list.songs.toMutableList()
                    songs.add(to, songs.removeAt(i))
                    edit(list.copy(songs = songs))
                }
                SetRow(
                    number = i + 1, entry = e, missing = missing[i],
                    current = i == position, played = i < position,
                    summary = if (i > 0) changeSummary(e.change, e.transpose) else null,
                    onChange = if (i > 0 && !locked) ({ ask = SetAsk.Change(e.id) }) else null,
                    onUp = if (!locked && i - 1 > position) ({ move(i - 1) }) else null,
                    onDown = if (!locked && i < list.songs.lastIndex) ({ move(i + 1) }) else null,
                    onRemove = if (!locked) ({ edit(list.copy(songs = list.songs.filterIndexed { j, _ -> j != i })) }) else null,
                )
            }
            TextButton(onClick = { ask = SetAsk.Add }) {
                Text(stringResource(Res.string.sets_add), color = Acid.colors.accent, fontSize = AcidText.body)
            }
        }
    }

    val defaultName = stringResource(Res.string.sets_default_name)
    when (val a = ask) {
        null -> {}
        SetAsk.New -> TextInputDialog(stringResource(Res.string.sets_new_title), remember { SetStore.freeName(defaultName) }, onDismiss = { ask = null }, maxWidth = SHORT_WINDOW_W) { name ->
            ask = null
            val made = SetList(name)
            if (SetStore.exists(name)) {
                shown = runCatching { SetStore.load(name) }.getOrNull()
            } else {
                runCatching { SetStore.save(made) }
                shown = made
            }
        }
        SetAsk.Rename -> list?.let { l ->
            TextInputDialog(stringResource(Res.string.sets_rename_title), l.name, onDismiss = { ask = null }, maxWidth = SHORT_WINDOW_W) { name ->
                ask = null
                if (name == l.name) return@TextInputDialog
                if (SetStore.exists(name) && !name.equals(l.name, ignoreCase = true)) ask = SetAsk.Replace(name)
                else renameShown(l, name, runsShown, queue) { shown = it }
            }
        }
        is SetAsk.Replace -> list?.let { l ->
            PlainDialog(
                title = stringResource(Res.string.main_replace_title, a.name),
                onDismiss = { ask = null },
                confirmLabel = stringResource(Res.string.main_replace),
                onConfirm = { ask = null; renameShown(l, a.name, runsShown, queue) { shown = it } },
            ) {}
        }
        is SetAsk.Delete -> PlainDialog(
            title = stringResource(Res.string.sets_delete_title, a.name),
            onDismiss = { ask = null },
            confirmLabel = stringResource(Res.string.songs_delete),
            onConfirm = { SetStore.delete(a.name); names = SetStore.list(); ask = null },
        ) {}
        SetAsk.Add -> list?.let { l ->
            SongBrowserDialog(
                names = songNames(), current = "",
                onLoad = {}, onDelete = {}, onDismiss = { ask = null },
                onQueue = { name -> ask = null; edit(l.copy(songs = l.songs + SetEntry(name))) },
                queueOnly = true, title = stringResource(Res.string.sets_add_title),
            )
        }
        is SetAsk.Change -> list?.songs?.firstOrNull { it.id == a.entryId }?.let { e ->
            fun put(changed: SetEntry) {
                val l = shown ?: return
                edit(l.copy(songs = l.songs.map { if (it.id == e.id) changed else it }))
            }
            ChangeDialog(
                e.song, e.change, onSettings = { put(e.copy(change = it)) }, onDismiss = { ask = null },
                transpose = e.transpose, onTranspose = { put(e.copy(transpose = it)) },
            )
        }
    }
}

/** Renames set [l] to [name], its file with it, and passes it on to the set if it's playing. */
private fun renameShown(l: SetList, name: String, running: Boolean, queue: SongQueue, then: (SetList) -> Unit) {
    val renamed = runCatching { SetStore.rename(l, name) }.getOrNull() ?: return
    if (running) queue.setEdited(renamed)
    then(renamed)
}

/**
 * One song of a set, 48 dp tall: its number and name, how it comes in under
 * it, and buttons to move it or take it out. A null action leaves its button out.
 */
@Composable
private fun SetRow(
    number: Int, entry: SetEntry, missing: Boolean, current: Boolean, played: Boolean,
    summary: String?, onChange: (() -> Unit)?,
    onUp: (() -> Unit)?, onDown: (() -> Unit)?, onRemove: (() -> Unit)?,
) {
    val c = Acid.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(6.dp))
            .background(if (current) c.accentDim else c.control)
            .padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$number", color = if (played) c.textFaint else c.textDim, fontSize = AcidText.caption, modifier = Modifier.width(24.dp))
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(
                entry.song, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = AcidText.title,
                color = when {
                    current -> c.accent
                    played || missing -> c.textFaint
                    else -> c.text
                },
            )
            val under = if (missing) stringResource(Res.string.sets_missing) else summary
            if (under != null) {
                Text(
                    under, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = AcidText.label,
                    color = if (missing) c.red else if (played) c.textFaint else c.teal,
                    modifier = if (onChange != null && !missing) Modifier.clickable(onClick = onChange) else Modifier,
                )
            }
        }
        RowButton("↑", stringResource(Res.string.a11y_set_up, entry.song), onUp)
        RowButton("↓", stringResource(Res.string.a11y_set_down, entry.song), onDown)
        RowButton("✕", stringResource(Res.string.a11y_set_remove, entry.song), onRemove, colour = c.red)
    }
}

/** A 44 dp square button round a glyph, or the same space empty when [onClick] is null. */
@Composable
private fun RowButton(glyph: String, said: String, onClick: (() -> Unit)?, colour: androidx.compose.ui.graphics.Color = Acid.colors.accent) {
    if (onClick == null) {
        Spacer(Modifier.size(44.dp))
        return
    }
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(4.dp)).clickable(onClick = onClick).button(said, onClick = onClick, keyFocus = false),
        contentAlignment = Alignment.Center,
    ) { Text(glyph, color = colour, fontSize = 16.sp) }
}
