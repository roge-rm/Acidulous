package com.rm.acidulous.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rm.acidulous.model.Clip
import com.rm.acidulous.model.Note
import kotlin.math.roundToInt
import com.rm.acidulous.ui.theme.Acid
import com.rm.acidulous.res.*

/**
 * Reflux's step sequencer, a second editor over the normal clip. A step is
 * the note starting on that grid tick. Accent is [NoteDefaults.ACCENT_VELOCITY] or more; slide
 * is a note long enough to overlap the next step, which the voice plays as a
 * legato glide. So the piano roll shows the same thing, and any machine can
 * play the result.
 */
@Composable
fun StepEditor(
    clip: Clip,
    ticksPerBar: Int,
    playheadTick: () -> Long?,
    /** Which bar to show; the Edit screen's header does the paging. */
    barIndex: Int,
    onSetStep: (tick: Int, note: Note?) -> Unit,          // null clears the step (one undo step)
    // Each step has its own hold, so two steps can be dragged at once.
    onPitchGestureBegin: (com.rm.acidulous.model.GestureHold) -> Unit,
    onPitchGesture: (com.rm.acidulous.model.GestureHold, tick: Int, note: Note) -> Unit,        // absolute from the gesture base
    onPitchGestureEnd: (com.rm.acidulous.model.GestureHold) -> Unit,
    /** Lock mode: a tap on a step's pitch selects the step for the knobs to lock. */
    lockMode: Boolean = false,
    /** How the running scale spells its notes; empty is chromatic. */
    spelling: Map<Int, String> = emptyMap(),
    selectedTicks: Set<Int> = emptySet(),
    lockedTicks: Set<Int> = emptySet(),
    onSelectStep: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val grid = clip.grid.coerceAtLeast(1)
    val stepsPerBar = (ticksPerBar / grid).coerceAtLeast(1)
    val bar = barIndex.coerceIn(0, (clip.bars - 1).coerceAtLeast(0))
    val lastPitch = clip.notes.lastOrNull()?.pitch ?: 36
    // The step under the playhead, so the columns rebuild once a step and not
    // on every position reading.
    val head by rememberUpdatedState(playheadTick)
    val activeStep by remember(bar, grid, ticksPerBar, stepsPerBar) {
        derivedStateOf {
            val t = head() ?: return@derivedStateOf -1
            val s = ((t - bar * ticksPerBar) / grid).toInt()
            if (t >= bar * ticksPerBar && s < stepsPerBar) s else -1
        }
    }

    Column(modifier.background(Acid.colors.bg).padding(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (s in 0 until stepsPerBar) {
                val tick = bar * ticksPerBar + s * grid
                val note = clip.notes.firstOrNull { it.tick == tick }
                val active = s == activeStep
                val hold = rememberGestureHold()
                StepColumn(
                    index = s, note = note, defaultPitch = lastPitch, grid = grid, active = active, spelling = spelling,
                    onGate = { onSetStep(tick, if (note == null) Note(tick, (grid * 0.8f).toInt(), lastPitch, NoteDefaults.VELOCITY) else null) },
                    onAccent = { note?.let { n -> onSetStep(tick, n.copy(velocity = if (NoteDefaults.isAccent(n.velocity)) NoteDefaults.VELOCITY else NoteDefaults.ACCENT_ON)) } },
                    onSlide = { note?.let { n -> onSetStep(tick, n.copy(length = if (n.length > grid) (grid * 0.8f).toInt() else grid + grid / 2)) } },
                    onPitchBegin = { onPitchGestureBegin(hold) },
                    onPitch = { pitch -> note?.let { n -> onPitchGesture(hold, tick, n.copy(pitch = pitch.coerceIn(0, 127))) } },
                    onPitchEnd = { onPitchGestureEnd(hold) },
                    lockMode = lockMode, selected = tick in selectedTicks, locked = tick in lockedTicks,
                    onSelect = { onSelectStep(tick) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun StepColumn(
    index: Int, note: Note?, defaultPitch: Int, grid: Int, active: Boolean, spelling: Map<Int, String>,
    onGate: () -> Unit, onAccent: () -> Unit, onSlide: () -> Unit,
    onPitchBegin: () -> Unit, onPitch: (Int) -> Unit, onPitchEnd: () -> Unit,
    lockMode: Boolean = false, selected: Boolean = false, locked: Boolean = false, onSelect: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val gate = note != null
    val accent = note != null && NoteDefaults.isAccent(note.velocity)
    val slide = note != null && note.length > grid
    val pitch = note?.pitch ?: defaultPitch
    val cb by rememberUpdatedState(Triple(onPitchBegin, onPitch, onPitchEnd))
    val pitchState by rememberUpdatedState(pitch)
    val onSelectState by rememberUpdatedState(onSelect)
    val onGateState by rememberUpdatedState(onGate)
    val resources = AppStrings
    val stepSaid = stringResource(Res.string.a11y_step_n, index + 1)
    val stepState = listOfNotNull(
        if (gate) spokenNote(pitch, spelling, resources) else stringResource(Res.string.a11y_step_empty),
        if (locked && gate) stringResource(Res.string.a11y_word_locked) else null,
        if (lockMode && selected && gate) stringResource(Res.string.a11y_word_chosen) else null,
    ).joinToString(stringResource(Res.string.list_separator))

    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // A locked step carries the knob's ◆ beside its number.
        Text(
            "${index + 1}" + if (locked && gate) "◆" else "",
            color = if (active) Acid.colors.accent else if (locked && gate) Acid.colors.pink else Acid.colors.textFaint,
            fontSize = 8.sp, fontFamily = FontFamily.Monospace,
        )
        // Pitch: drag up/down a semitone per 6 dp, a quarter as fast with Shift or a second finger.
        Box(
            Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(3.dp))
                .background(if (gate) Acid.colors.green else Acid.colors.card)
                .then(if (lockMode && selected && gate) Modifier.border(2.dp, Acid.colors.text, RoundedCornerShape(3.dp)) else Modifier)
                // Swipe for pitch, a semitone at a time; in lock mode, a double tap selects it.
                .then(
                    when {
                        !gate -> Modifier.button(stepSaid, stepState, onClick = if (lockMode) null else onGate)
                        lockMode -> Modifier.button(stepSaid, stepState, onClick = { onSelectState() })
                        else -> Modifier.adjustable(stepSaid, stepState, pitch / 127f, steps = 126) { v ->
                            cb.first(); cb.second((v * 127f).roundToInt()); cb.third()
                        }
                    },
                )
                .pointerInput(gate, lockMode) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        // An empty step has no pitch to drag; a tap on it gates it.
                        if (!gate) {
                            if (!lockMode && waitForUpOrCancellation() != null) onGateState()
                            return@awaitEachGesture
                        }
                        // In lock mode a tap selects the step instead of changing it.
                        if (lockMode) { onSelectState(); return@awaitEachGesture }
                        val start = pitchState
                        cb.first()
                        val drag = RelativeDrag(start.toFloat(), DragMath.STEP_DP * density)
                        try {
                            dragAlong(down, { -it.y }) { delta, fine -> cb.second(drag.by(delta, fine).roundToInt()) }
                        } finally {
                            cb.third()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(if (gate) noteName(pitch, spelling) else "·", color = if (gate) Color.White else Acid.colors.textFaint, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
        }
        Toggle(stringResource(Res.string.step_on), gate, Acid.colors.teal, onGate, said = stringResource(Res.string.a11y_step_gate))
        Toggle(stringResource(Res.string.step_accent), accent, Acid.colors.accent, onAccent, enabled = gate, said = stringResource(Res.string.a11y_step_accent))
        Toggle(stringResource(Res.string.step_slide), slide, Acid.colors.pink, onSlide, enabled = gate, said = stringResource(Res.string.a11y_step_slide))
    }
}

@Composable
private fun Toggle(label: String, on: Boolean, colour: Color, onClick: () -> Unit, enabled: Boolean = true, said: String = label) {
    Box(
        Modifier.fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .button(said, stringResource(if (on) Res.string.a11y_on else Res.string.a11y_off))
            .reach(),
        propagateMinConstraints = true,
    ) {
        Box(Modifier.height(22.dp).clip(RoundedCornerShape(3.dp)).background(toggleFill(on, colour)), contentAlignment = Alignment.Center) {
            Text(label, color = toggleInk(on, colour), fontSize = 8.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

private val NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
/**
 * A note's name, spelled by the running scale if there is one.
 *
 * [spelling] comes from `Scales.spellingFor(track)`. Empty means chromatic,
 * and then everything is written as a sharp.
 */
fun noteName(pitch: Int, spelling: Map<Int, String> = emptyMap()): String {
    val pc = ((pitch % 12) + 12) % 12
    return (spelling[pc] ?: NAMES[pc]) + (pitch / 12 - 1)
}
