package com.rm.acidulous.ui

import com.rm.acidulous.ui.theme.AcidText
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rm.acidulous.AppState
import com.rm.acidulous.engine.NativeEngine
import com.rm.acidulous.model.MachineKind
import com.rm.acidulous.model.MachineUi
import com.rm.acidulous.model.Scales
import com.rm.acidulous.model.Song
import com.rm.acidulous.model.SongEditor
import com.rm.acidulous.model.Track
import com.rm.acidulous.model.modifierUnit
import com.rm.acidulous.model.withModifier
import com.rm.acidulous.model.withModifierBypass
import com.rm.acidulous.model.withModifierParam
import com.rm.acidulous.res.*
import com.rm.acidulous.ui.theme.Acid
import com.rm.acidulous.util.Math

// Each modifier has a fixed slot, left to right like the chips: chord builds
// the notes, scale corrects them, arp sequences the result.
internal const val EV_CHORD = 0
internal const val EV_SCALE = 1
internal const val EV_ARP = 2

/** The track's Scale modifier as the scale chip and its dialog see it. */
internal fun scaleSettingOf(track: Track): ScaleSetting {
    val ev = track.modifierAt(EV_SCALE)
    return ScaleSetting(
        on = ev.type == "Scale" && !ev.bypass,
        key = Math.round((ev.params["key"] ?: 0f) * 11f),
        scale = Math.round((ev.params["scale"] ?: 0f) * 32f),
        degree = (ev.params["mode"] ?: 0f) >= 0.5f,
        snap = Math.round((ev.params["snap"] ?: 0f) * 2f),
    )
}

/** Writes [s] into the track's Scale slot, filling it if it's empty. One edit. */
internal fun applyScaleTo(editor: SongEditor, trackIndex: Int, s: ScaleSetting) {
    val slot = EV_SCALE
    editor.edit(trackIndex) { t ->
        (if (t.modifierAt(slot).type == "Scale") t else t.withModifier(slot, "Scale"))
            .withModifierParam(slot, "key", s.key / 11f)
            .withModifierParam(slot, "scale", s.scale / 32f)
            .withModifierParam(slot, "mode", if (s.degree) 1f else 0f)
            .withModifierParam(slot, "snap", s.snap / 2f)
            .withModifierBypass(slot, !s.on)
    }
}

/**
 * The playing area: keys with the performance row and wheels, or the drum
 * pads. The editor puts it under the roll, the second screen fills itself
 * with it. Octave and mod wheel are per track in [AppState], so both screens
 * show the same; pressure and bend spring back, so each strip keeps its own.
 *
 * [height] is the whole strip's. [grip] is the drag that moves the divider
 * above it (the blank gaps in the performance row are the handle). [bar] is
 * the patch bar when it rides in the strip on a desktop. Without [foldable]
 * there's no fold mark and the strip never folds. [onOpenModifier] and
 * [onOpenScale] are a held chip, so the caller opens the window on its own
 * screen.
 *
 * With [roomy] (the second screen) keys keep a fixed size: up to four
 * keyboards stacked at their own octaves (see the piano window), or the note
 * grid, chosen per track by a chip in the row.
 */
@Composable
fun PlayStrip(
    song: Song,
    track: Track,
    trackIndex: Int,
    editor: SongEditor,
    height: Dp,
    selectedPad: Int,
    onSelectPad: (Int) -> Unit,
    onOpenModifier: (Int) -> Unit,
    onOpenScale: () -> Unit,
    grip: Modifier = Modifier,
    foldable: Boolean = true,
    bar: (@Composable () -> Unit)? = null,
    onEmptyPad: (Int) -> Unit = {},
    roomy: Boolean = false,
) {
    val deck = songDeck()
    val kind = MachineUi.kindOf(track.machine)
    val barInStrip = bar != null
    var octave by AppState.octave(track.id)
    var mod by AppState.modWheel(track.id)
    var pressure by remember(trackIndex) { mutableStateOf(0f) }
    var bend by remember(trackIndex) { mutableStateOf(0.5f) }
    val touchable = MachineUi.usesPerformance(track.machine.type)
    val keysFolded = foldable && UiPrefs.keysFolded
    // An octave arrow held down, so a tap on a row moves just that row.
    val hold = remember { ArrowHold() }
    var pianoWindow by remember { mutableStateOf(false) }
    if (pianoWindow) PianoDialog(roomy) { pianoWindow = false }
    val padsGrip = if (barInStrip) KeysStripH else PadsGrip
    // A tape has no instrument and no performance row, so the lanes get the
    // whole screen.
    if (kind == MachineKind.Audio) Unit
    else if (kind == MachineKind.Drums) Column(Modifier.fillMaxWidth().height(height)) {
        // The pads have no performance row, so the gap above them is the
        // handle.
        //
        // It has to be its own box, not padding on the pads. A pointerInput
        // after padding only covers the inside, so the drag would land on
        // the pads, which consume their own touches.
        //
        // It also holds the fold mark at the right-hand end, like the
        // keyboard's row.
        if (foldable || barInStrip) Box(
            Modifier.fillMaxWidth().height(padsGrip).then(grip),
            contentAlignment = Alignment.CenterEnd,
        ) {
            if (bar != null) Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                // The bar gives way to the fold mark, and a bare stretch
                // before the mark is always left to drag by.
                Box(Modifier.weight(1f, fill = false).padding(start = 6.dp)) { bar() }
                Spacer(Modifier.weight(1f).widthIn(min = PadsGrabMin))
                if (foldable) FoldMark(keysFolded, Modifier.fillMaxHeight()) { UiPrefs.foldKeys(!keysFolded) }
            } else FoldMark(keysFolded, Modifier.fillMaxHeight()) { UiPrefs.foldKeys(!keysFolded) }
        }
        if (!keysFolded) DrumPads(
            deck.rack(trackIndex), MachineUi.voicesOf(track.machine), selectedPad, onSelectPad,
            Modifier.fillMaxWidth().weight(1f),
            track.machine.type,
            onEmpty = onEmptyPad,
        )
    }
    else Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        // The whole row is the handle. Upright there's no blank space left
        // in it, so the drag is watched underneath the row and the controls
        // in it win where they are: the wheel and stepper consume at the
        // slop and cancel this, and a chip's tap detector never sees a
        // drag. See keysGrip.
        BoxWithConstraints(Modifier.fillMaxWidth().height(KeysStripH).then(grip)) {
        // The chip labels switch to glyphs when the row gets too narrow
        // (see PerfWideMin). At larger interface scales the chips at their
        // fixed widths squeezed the pressure wheel and octave stepper to
        // nothing. Glyphs give about 120 dp back to them.
        // The patch bar on a desktop takes its share first.
        val keyScale = Scales.activeFor(song, track)
        // The octave readout and the keys follow the scale unless all notes show.
        val followsScale = keyScale != null && !UiPrefs.gridAllNotes && !UiPrefs.usesGrid(track.id)
        val narrowest = PerfWideMin + (if (barInStrip) StripBarW else 0.dp) + (if (roomy) LayoutChipW else 0.dp) +
            (if (roomy && Scales.activeFor(song, track) != null) LayoutChipW else 0.dp)
        val icons = maxWidth < narrowest
        var gridWindow by remember { mutableStateOf(false) }
        Row(
            Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Equal weights either side so the scale chip sits on the row's
            // centre line. The chip is measured first as the one unweighted
            // child, so it only takes what its text needs.
            //
            // The wheel is weighted for position and capped for size
            // (PressureW), so it doesn't grow to fill a landscape row.
            Row(
                Modifier.weight(1f).fillMaxHeight().then(grip),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The machine and patch on a desktop, see barInStrip. It
                // gives way before the wheel does.
                if (bar != null) Box(Modifier.weight(1f, fill = false).padding(start = 6.dp), contentAlignment = Alignment.CenterStart) { bar() }
                if (touchable) TouchWheel(
                    value = pressure, accent = Acid.colors.pink, vertical = false,
                    // No label, the ridges and its place in the row say
                    // what it is.
                    springBackTo = 0f, label = null, said = stringResource(Res.string.a11y_pressure),
                    modifier = Modifier.widthIn(max = PressureW).fillMaxHeight(),
                ) { v -> pressure = v; NativeEngine.channelPressure(deck.rack(trackIndex), (v * 127f).toInt()) }
            }
            // The modifiers sit either side of the scale chip since they
            // all change notes between playing and hearing them. A tap
            // toggles one, holding opens it.
            ModifierChip(
                "Chord", EV_CHORD, track, trackIndex, editor,
                icon = if (icons) "≡" else null,
            ) { onOpenModifier(EV_CHORD) }
            ScaleChip(
                label = Scales.labelFor(track),
                onToggle = { applyScaleTo(editor, trackIndex, scaleSettingOf(track).let { it.copy(on = !it.on) }) },
                onOpen = onOpenScale,
                vertical = false,
                // A fixed width, not a minimum, since the label changes
                // from "scale" to "C Ionian (Major)" and would push the
                // other chips around.
                modifier = Modifier.width(if (icons) PerfIconW else 112.dp).fillMaxHeight(),
                icon = if (icons) "♯" else null,
            )
            ModifierChip(
                "Arp", EV_ARP, track, trackIndex, editor,
                icon = if (icons) "♫" else null,
            ) { onOpenModifier(EV_ARP) }
            // A fixed width (see OctaveW). The wheel at the other end is
            // the one that stretches. This puts the scale chip slightly off
            // centre, which is the lesser problem.
            Row(
                Modifier.width(OctaveW).fillMaxHeight().then(grip),
                horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End),
            ) {
              Box(Modifier.width(OctaveW).fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
                // Holding the octave opens the piano or grid window, which
                // the editor has no chip for.
                OctaveStepper(
                    octave, { octave = it }, Modifier.fillMaxHeight(),
                    hold = if (roomy) hold else null,
                    onOpenPiano = { if (!roomy && UiPrefs.usesGrid(track.id)) gridWindow = true else pianoWindow = true },
                    firstKey = firstKeyShown(octave, keyScale), followsScale = followsScale,
                    spelling = Scales.spellingFor(song, track),
                )
              }
            }
            if (roomy) {
                if (keyScale != null) KeyChip(UiPrefs.gridAllNotes, Modifier.fillMaxHeight()) { UiPrefs.chooseGridAllNotes(it) }
            }
            // One toggle in the editor, lit when every note is shown. Holding
            // it switches between keys and pads, so it shows without a scale
            // too.
            else LayoutHalf(
                stringResource(Res.string.second_all_notes), UiPrefs.gridAllNotes, Modifier.width(PerfIconW).fillMaxHeight(),
                onHold = { UiPrefs.chooseGrid(track.id, !UiPrefs.usesGrid(track.id)) },
                holdLabel = stringResource(if (UiPrefs.usesGrid(track.id)) Res.string.second_piano else Res.string.second_grid),
                // Full row height like the chips beside it.
                inset = 0.dp, textSize = 9.sp,
            ) { UiPrefs.chooseGridAllNotes(!UiPrefs.gridAllNotes) }
            if (roomy) LayoutChip(
                UiPrefs.usesGrid(track.id), Modifier.fillMaxHeight(),
                onOpenGrid = { gridWindow = true }, onOpenPiano = { pianoWindow = true },
            ) { UiPrefs.chooseGrid(track.id, it) }
            // The fold mark, last in the row, in its own slot. Inside a
            // weighted box it had no width and overflowed the screen margin.
            if (foldable) FoldMark(keysFolded, Modifier.fillMaxHeight()) { UiPrefs.foldKeys(!keysFolded) }
            if (gridWindow) {
                val autoSteps = GridNotes(Scales.activeFor(song, track), Scales.rootFor(song, track), octave).rowStep
                GridDialog(autoSteps, editor = !roomy) { gridWindow = false }
            }
        }
        }
        if (keysFolded) return@Column
        Row(
            // 30 dp is the performance row above. Clamp at 0 since a narrow
            // pane (landscape at the largest scale, or split screen) can
            // make this negative.
            Modifier.fillMaxWidth().height((height - 30.dp).coerceAtLeast(0.dp)).padding(top = 4.dp),
            // No spacing. The keyboard draws its own 3 dp either side and
            // takes touches there, so a finger just missing the outermost
            // key still plays it instead of grabbing the wheel. See
            // EdgeGrab in ui/PianoKeys.kt.
            horizontalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            TouchWheel(
                value = mod, accent = Acid.colors.accent, vertical = true, label = null,
                said = stringResource(Res.string.a11y_mod_wheel),
                modifier = Modifier.width(26.dp).fillMaxHeight(),
            ) { v -> mod = v; NativeEngine.controlChange(deck.rack(trackIndex), 1, (v * 127f).toInt()) }
            val scale = Scales.activeFor(song, track)
            val root = Scales.rootFor(song, track)
            val spelling = Scales.spellingFor(song, track)
            val allNotes = UiPrefs.gridAllNotes
            // In the editor the pads fill the strip's width and hold only
            // playable notes, so no blank pads whatever the grid window says.
            if (UiPrefs.usesGrid(track.id)) NoteGrid(
                deck.rack(trackIndex), scale, root, octave,
                Modifier.weight(1f).fillMaxHeight().padding(horizontal = 3.dp),
                noteSpelling = spelling, allNotes = allNotes,
                layout = if (roomy) UiPrefs.gridLayout else GridLayout.Scale, fill = !roomy,
            )
            else if (!roomy) PianoKeys(
                deck.rack(trackIndex), scale, root, octave,
                Modifier.weight(1f).fillMaxHeight(),
                noteSpelling = spelling, allNotes = allNotes,
            )
            else Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Highest row on top. Each sits at its own offset from the
                // stepper's octave.
                for (row in UiPrefs.pianoRows - 1 downTo 0) {
                    PianoKeys(
                        deck.rack(trackIndex), scale, root, pianoRowOctave(octave, UiPrefs.pianoOffsets, row),
                        Modifier.fillMaxWidth().weight(1f), noteSpelling = spelling, keyWidth = RoomyKeyW,
                        allNotes = allNotes, hold = hold, onShift = { UiPrefs.movePianoRow(row, it, octave) },
                    )
                }
            }
            // Bend springs back, so it's the wheel you can let go of
            // quickly.
            TouchWheel(
                value = bend, accent = Acid.colors.teal, vertical = true,
                springBackTo = 0.5f, centreMark = true, label = null,
                said = stringResource(Res.string.a11y_bend_wheel),
                state = kotlin.math.round((bend * 2f - 1f) * 100f).toInt().let { amount ->
                    when {
                        kotlin.math.abs(amount) < 2 -> stringResource(Res.string.a11y_centre)
                        amount > 0 -> stringResource(Res.string.a11y_bend_up, amount)
                        else -> stringResource(Res.string.a11y_bend_down, -amount)
                    }
                },
                modifier = Modifier.width(26.dp).fillMaxHeight(),
            ) { v ->
                bend = v
                val value14 = ((v * 2f - 1f) * 8192f + 8192f).toInt().coerceIn(0, 16383)
                NativeEngine.midiEvent(deck.rack(trackIndex), 0xE0, value14 and 0x7f, (value14 shr 7) and 0x7f)
            }
        }
    }
}

private val FoldMarkW = 22.dp

/** A key's width on the second screen's keyboards. */
private val RoomyKeyW = 52.dp
/** The piano/grid chip, two words side by side. */
private val LayoutChipW = 112.dp

/** Piano or the note grid, for the second screen. */
@Composable
private fun LayoutChip(
    grid: Boolean, modifier: Modifier = Modifier, onOpenGrid: () -> Unit, onOpenPiano: () -> Unit, onGrid: (Boolean) -> Unit,
) {
    Row(modifier.width(LayoutChipW), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        // Holding either opens its settings.
        LayoutHalf(stringResource(Res.string.second_piano), !grid, Modifier.weight(1f), onHold = onOpenPiano, holdLabel = stringResource(Res.string.a11y_edit)) { onGrid(false) }
        LayoutHalf(stringResource(Res.string.second_grid), grid, Modifier.weight(1f), onHold = onOpenGrid, holdLabel = stringResource(Res.string.a11y_edit)) { onGrid(true) }
    }
}

/** The grid's scale notes only, or every note. */
@Composable
private fun KeyChip(all: Boolean, modifier: Modifier = Modifier, onAll: (Boolean) -> Unit) {
    Row(modifier.width(LayoutChipW), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        LayoutHalf(stringResource(Res.string.second_in_key), !all, Modifier.weight(1f)) { onAll(false) }
        LayoutHalf(stringResource(Res.string.second_all_notes), all, Modifier.weight(1f)) { onAll(true) }
    }
}

@Composable
private fun LayoutHalf(
    label: String, on: Boolean, modifier: Modifier, onHold: (() -> Unit)? = null, holdLabel: String = "", inset: Dp = 4.dp, textSize: TextUnit = AcidText.label, onClick: () -> Unit,
) {
    val c = Acid.colors
    Box(
        modifier.fillMaxHeight()
            .then(
                if (onHold == null) Modifier.clickable(onClick = onClick)
                else Modifier.combinedClickable(onClick = onClick, onLongClick = onHold),
            )
            .choice(label, on, onClick = onClick, actions = if (onHold == null) emptyList() else listOf(action(holdLabel) { onHold() })),
        contentAlignment = Alignment.Center,
    ) {
        // Drawn 28 dp tall inside the 36 dp touch area, unless inset is 0.
        Box(
            Modifier.fillMaxSize().padding(vertical = inset).clip(RoundedCornerShape(4.dp))
                .background(if (on) c.accentDim else c.card)
                .then(if (onHold == null) Modifier else Modifier.holdMark()),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label, color = if (on) c.accent else c.textDim, fontSize = textSize,
                fontFamily = FontFamily.Monospace, maxLines = 1, softWrap = false,
            )
        }
    }
}

/**
 * Width of a performance row chip when it shows a glyph. An anchor's width,
 * same as the footer, sized for a finger.
 */
private val PerfIconW = 44.dp

/**
 * The narrowest row that can still show the words "chord", "scale" and "arp".
 *
 * The three chips at 52, 112 and 52, the fold mark, the five gaps, the octave
 * stepper's width, and enough for the pressure wheel. A 393 dp phone just fits
 * at 1.0 and doesn't at any larger scale. Below this the chips show glyphs.
 */
private val PerfWideMin = 52.dp + 112.dp + 52.dp + FoldMarkW + 20.dp + OctaveW + 32.dp

/**
 * The blank above the drum pads, which is their drag handle. 18 dp is enough to
 * catch without looking like a band. The keyboard uses the gaps in its
 * performance row instead.
 */
internal val PadsGrip = 18.dp
/**
 * The least [PlayStrip] height for two rows of note pads in the editor: the
 * performance row and its gap (34 dp, see the keys row's height) and two pads
 * a little over [PadMin].
 */
internal val GridStripMin = 34.dp + (PadMin + 8.dp) * 2
/** The least it's ever dragged to with pads showing: two rows at [PadMin]. */
internal val GridStripLeast = 34.dp + PadMin * 2 + 2.dp
/** The keyboard's strip of chips, and the pads' grip when it holds the patch. */
internal val KeysStripH = 36.dp
/** About what the patch bar takes in the strip with a typical name, see [PerfWideMin]. */
private val StripBarW = 300.dp
/** The bare part of the pads' grip left to drag by when it holds the patch bar. */
private val PadsGrabMin = 48.dp

/**
 * The widest the pressure wheel gets, in either orientation. It's rolled with
 * one thumb, and past this the extra width isn't reachable anyway.
 */
private val PressureW = 88.dp

/**
 * The mark that folds the instrument away and brings it back. The same as the
 * note lane's and automation strip's: an 11 sp chevron, ▾ to put it away and
 * ▴ to bring it back. It points down because the keyboard is on the bottom
 * edge.
 */
@Composable
private fun FoldMark(folded: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.width(FoldMarkW).clickable(onClick = onClick)
            .button(stringResource(if (folded) Res.string.a11y_unfold_keys else Res.string.a11y_fold_keys)),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (folded) "▴" else "▾", color = Acid.colors.textMid, fontSize = AcidText.label)
    }
}

/**
 * One modifier, as a chip.
 *
 * There are three modifiers and three chips, so nothing is chosen from a list:
 * chord on the left, scale in the middle, arp on the right, each on its own
 * slot. A tap toggles it, a long press opens it.
 *
 * Toggling is a parameter: bypass is a pseudo-parameter on the modifier unit,
 * so a tap saves, undoes and automates like anything else, and goes straight to
 * the running modifier as well as the document. Note the field is bypass, so
 * lit means bypass == false. An empty slot is filled on the first tap.
 */
@Composable
private fun ModifierChip(
    type: String,
    slot: Int,
    track: Track,
    trackIndex: Int,
    editor: SongEditor,
    /** A glyph instead of the word, when the row is too narrow. */
    icon: String? = null,
    onOpen: () -> Unit,
) {
    val deck = songDeck()
    val ev = track.modifierAt(slot)
    val loaded = ev.type == type
    SlotChip(
        text = icon ?: type.lowercase(),
        said = panelWord(type.lowercase()),
        on = loaded && !ev.bypass,
        onToggle = {
            if (!loaded) {
                // Nothing there yet, so the first tap adds it, switched on.
                editor.edit(trackIndex) { t -> t.withModifier(slot, type).withModifierBypass(slot, false) }
                NativeEngine.setParam(deck.rack(trackIndex), modifierUnit(slot), "bypass", 0f, record = true)
            } else {
                val bypass = !ev.bypass
                editor.edit(trackIndex) { t -> t.withModifierBypass(slot, bypass) }
                NativeEngine.setParam(deck.rack(trackIndex), modifierUnit(slot), "bypass", if (bypass) 1f else 0f, record = true)
            }
        },
        onOpen = {
            // Hold also fills an empty slot so there's something to open, but
            // bypassed, since holding means "let me look", not "turn it on".
            if (!loaded) {
                editor.edit(trackIndex) { t -> t.withModifier(slot, type).withModifierBypass(slot, true) }
            }
            onOpen()
        },
        vertical = false,
        icon = icon != null,
        modifier = (if (icon != null) Modifier.width(PerfIconW) else Modifier.widthIn(min = 52.dp))
            .fillMaxHeight(),
    )
}
