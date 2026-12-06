package com.rm.acidulous.ui

import com.rm.acidulous.ui.theme.AcidText
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rm.acidulous.model.MachineUi
import com.rm.acidulous.model.MidiFile
import com.rm.acidulous.model.MidiImport
import com.rm.acidulous.model.Song
import com.rm.acidulous.ui.theme.Acid
import com.rm.acidulous.res.*

/**
 * Importing a MIDI file: which machine each part goes to, and how long a scene
 * is.
 *
 * It always becomes a new song, never merged into the open one, since the
 * file's tempo, time signature and length are its own.
 */
@Composable
fun MidiImportDialog(
    fileName: String,
    parsed: MidiFile.Parsed,
    onDismiss: () -> Unit,
    onImport: (Song) -> Unit,
) {
    // A machine per part, or null to leave it out. Past 16 there are no tracks
    // left, so those start out left out and say so.
    val machines = remember {
        mutableStateListOf<String?>().apply {
            parsed.parts.forEachIndexed { i, p -> add(if (i < 16) MidiImport.defaultMachine(p) else null) }
        }
    }
    var sceneBars by remember { mutableStateOf(8) }
    val song = remember(machines.toList(), sceneBars) {
        MidiImport.build(fileName, parsed, machines.toList(), sceneBars)
    }
    val totalBars = song.scenes.sumOf { song.barsOf(it) * it.repeat }

    PlainDialog(
        title = stringResource(Res.string.import_title),
        onDismiss = onDismiss,
        confirmLabel = stringResource(Res.string.import_confirm),
        confirmEnabled = song.tracks.isNotEmpty(),
        onConfirm = { onImport(song) },
        spacing = 6.dp,
    ) {
        WindowCards {
            WindowCard(stringResource(Res.string.import_arrangement, fileName)) {
                SwitchGrid(stringResource(Res.string.import_scenes_of), listOf(4, 8, 16).map { pluralStringResource(Res.plurals.bars, it, it) }, listOf(4, 8, 16).indexOf(sceneBars), columns = 3) {
                    sceneBars = listOf(4, 8, 16)[it]
                }
                val sig = song.signature
                Box(Modifier.cardLine()) {
                    Readout(
                        stringResource(
                            Res.string.import_summary,
                            pluralStringResource(Res.plurals.import_scenes, song.scenes.size, song.scenes.size),
                            pluralStringResource(Res.plurals.bars, totalBars, totalBars),
                            song.tempo, sig.beats, sig.unit,
                        ),
                    )
                }
            }
            WindowCard(stringResource(Res.string.import_tracks)) {
                // One part per line, however the cards are laid out.
                Column(Modifier.cardLine(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    parsed.parts.forEachIndexed { i, part ->
                        PartRow(part, machines[i]) { machines[i] = it }
                    }
                }
            }
        }
    }
}

/** Machines a MIDI part can go to: the ones that play notes without needing a file. */
private val PLAYABLE = MachineUi.machineGroups.flatMap { it.machines }
    .filter { it !in setOf("Forage", "Mosaic", "Pollen", "Dice", "Molt", "Bias", "Cipher") }

@Composable
private fun PartRow(part: MidiFile.Part, machine: String?, pick: (String?) -> Unit) {
    val c = Acid.colors
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(part.name, color = if (machine == null) c.textDim else c.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val lost = machine?.let { MidiImport.unmatched(part, it) } ?: 0
            Text(
                pluralStringResource(Res.plurals.import_notes, part.notes.size, part.notes.size).let { notes ->
                    if (lost > 0) stringResource(Res.string.import_part_lost, part.channel + 1, notes, lost)
                    else stringResource(Res.string.import_part, part.channel + 1, notes)
                },
                color = c.textDim, fontSize = AcidText.caption, fontFamily = FontFamily.Monospace,
            )
        }
        Box {
            Box(
                Modifier.width(104.dp).clip(RoundedCornerShape(4.dp))
                    .background(if (machine == null) c.control else c.green)
                    .clickable { open = true }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(machine ?: stringResource(Res.string.import_skip), color = if (machine == null) c.textMid else c.onAccent, fontSize = AcidText.body)
            }
            val scroll = rememberScrollState()
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                ScaledMenu(scroll) {
                    DropdownMenuItem(text = { Text(stringResource(Res.string.import_skip), fontSize = AcidText.body) }, onClick = { open = false; pick(null) })
                    for (m in PLAYABLE) {
                        DropdownMenuItem(
                            text = { Text(m, fontSize = AcidText.body, color = if (m == machine) c.accent else c.text) },
                            onClick = { open = false; pick(m) },
                        )
                    }
                }
            }
        }
    }
}
