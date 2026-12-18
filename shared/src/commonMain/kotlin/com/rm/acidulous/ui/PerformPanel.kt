package com.rm.acidulous.ui

import com.rm.acidulous.ui.theme.AcidText
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import com.rm.acidulous.model.EngineParams
import com.rm.acidulous.model.PerformSettings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rm.acidulous.engine.NativeEngine
import com.rm.acidulous.model.GATE_LENGTHS
import com.rm.acidulous.model.MUTE_ON
import com.rm.acidulous.model.MUTE_ON_BAR
import com.rm.acidulous.model.MUTE_ON_NOW
import com.rm.acidulous.model.PAD_X_MODES
import com.rm.acidulous.model.PPQN
import com.rm.acidulous.model.PAD_Y_MODES
import com.rm.acidulous.model.REPEAT_LENGTHS
import com.rm.acidulous.model.RISER_LENGTHS
import com.rm.acidulous.model.STOP_LENGTHS
import com.rm.acidulous.model.Song
import com.rm.acidulous.model.SongEditor
import com.rm.acidulous.model.THROW_TIMES
import com.rm.acidulous.ui.theme.Acid
import kotlinx.coroutines.delay
import com.rm.acidulous.res.*

/**
 * What the perform pages are holding. Kept above the pages so a repeat
 * latched on the hold page stays on (and shown as on) after switching to
 * the live page. Each value is what was last sent to the engine.
 */
class PerformState {
    var holdLatch by mutableStateOf(false)
    var padLatch by mutableStateOf(false)
    var repeat by mutableStateOf(0)
    var gate by mutableStateOf(0)
    var reverse by mutableStateOf(false)
    var stop by mutableStateOf(false)
    var riser by mutableStateOf(false)
    /** Low, mid and high. */
    var kills by mutableStateOf(listOf(false, false, false))
    /** Where the pad is, normalised with y up; null at rest. */
    var pad by mutableStateOf<Offset?>(null)

    /**
     * Called when the transport stops and the engine has released everything.
     * Sends nothing, since there's nothing left to turn off.
     */
    fun forgetHeld() {
        repeat = 0
        gate = 0
        reverse = false
        stop = false
        riser = false
        kills = listOf(false, false, false)
        pad = null
    }
}

/** Sends the held controls to app rack [rack], recorded into its clip while recording if [record]. */
private class PerformSender(val rack: Int, private val record: Boolean = true) {
    fun send(name: String, v: Float) = NativeEngine.setParam(rack, "perform", name, v, record = record)
    /** Lets go of everything, not recorded: for a sender that's no longer where the effects are played. */
    fun releaseAll() {
        for (name in listOf("repeat", "gate", "reverse", "stop", "riser") + KILLS) NativeEngine.setParam(rack, "perform", name, 0f, record = false)
        NativeEngine.setParam(rack, "perform", "x", 0.5f, record = false)
        NativeEngine.setParam(rack, "perform", "y", 0f, record = false)
    }
    fun repeat(k: Int) = send("repeat", k / REPEAT_LENGTHS.size.toFloat())
    fun gate(k: Int) = send("gate", k / GATE_LENGTHS.size.toFloat())
    fun reverse(on: Boolean) = send("reverse", if (on) 1f else 0f)
    fun stop(on: Boolean) = send("stop", if (on) 1f else 0f)
    fun riser(on: Boolean) = send("riser", if (on) 1f else 0f)
    fun kill(band: Int, on: Boolean) = send(KILLS[band], if (on) 1f else 0f)
    fun pad(at: Offset?) {
        send("x", at?.x ?: 0.5f)
        send("y", at?.y ?: 0f)
    }
    /** Sends what [state] holds, for effects moved here from another song. */
    fun sendHeld(state: PerformState) {
        if (state.repeat != 0) repeat(state.repeat)
        if (state.gate != 0) gate(state.gate)
        if (state.reverse) reverse(true)
        if (state.stop) stop(true)
        if (state.riser) riser(true)
        state.kills.forEachIndexed { b, on -> if (on) kill(b, true) }
        if (state.pad != null) pad(state.pad)
    }
}

private val KILLS = listOf("killlow", "killmid", "killhigh")
private const val DECK_RACKS = com.rm.acidulous.model.SongDeck.DECK_RACKS

/**
 * Where the held controls go. With one song, the played track's rack. With
 * two, on all the played song's effects run on the set's output; on a song
 * or a group they go to that song, recorded only if it's the played song.
 * When that moves to another song, what's held moves with it: let go on the
 * old song and held on the new one. Within a song the engine keeps it held.
 */
@Composable
private fun rememberPerformSender(track: Int, state: PerformState): PerformSender {
    val deck = songDeck()
    val queue = com.rm.acidulous.AppState.queue
    val t = queue.performTarget
    val two = queue.twoSongs
    val to = queue.performDeckFor(deck.deck)
    val rack = if (to == deck.deck) deck.rack(track) else to * com.rm.acidulous.model.SongDeck.DECK_RACKS
    val out = remember(rack, to == deck.deck) { PerformSender(rack, record = to == deck.deck) }
    // Which perform effects the controls reach; a new track of the same song is the same place.
    val route = Triple(to, two, t)
    val last = remember { arrayOfNulls<Triple<Int, Boolean, Any>>(1) }
    val lastOut = remember { arrayOfNulls<PerformSender>(1) }
    androidx.compose.runtime.SideEffect {
        if (two && t.onSet && deck.deck >= 0) queue.performVia(if (deck.deck == 0) queue.playingDeck else queue.freeDeck)
        val was = last[0]
        val old = lastOut[0]
        if (was != null && was != route && old != null && old.rack / DECK_RACKS != out.rack / DECK_RACKS) {
            old.releaseAll()
            out.sendHeld(state)
        }
        last[0] = route
        lastOut[0] = out
    }
    return out
}
private val KILL_H = 52.dp
private val CHIP_H = 28.dp

/** The height of the pages' chips and settings: [CHIP_H], or more when a page fills a screen. */
private val LocalChipH = androidx.compose.runtime.staticCompositionLocalOf { CHIP_H }

/**
 * A page's room. With [fill] it takes all of [modifier] and its chips grow to
 * finger size, as far as the height allows: about a ninth of it, 28 to 44 dp.
 */
@Composable
private fun PageRoom(fill: Boolean, modifier: Modifier, content: @Composable (Modifier) -> Unit) {
    if (!fill) return content(modifier)
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val chip = (maxHeight / 9).coerceIn(CHIP_H, 44.dp)
        androidx.compose.runtime.CompositionLocalProvider(LocalChipH provides chip) { content(Modifier.fillMaxSize()) }
    }
}

/** Text in the chips, a little bigger once they've grown. */
@Composable
private fun chipText() = if (LocalChipH.current > 36.dp) 13.sp else 11.sp

/**
 * Timed effects: repeat, gate, reverse, tape stop and the riser. Held, or
 * with latch on, tapped on and tapped off. Turning latch off releases
 * whatever it was holding.
 */
@Composable
fun HoldPage(song: Song, editor: SongEditor, track: Int, state: PerformState, modifier: Modifier = Modifier, fill: Boolean = false) =
    PageRoom(fill, modifier) { HoldPageIn(song, editor, track, state, it) }

@Composable
private fun HoldPageIn(song: Song, editor: SongEditor, track: Int, state: PerformState, modifier: Modifier) {
    val c = Acid.colors
    val out = rememberPerformSender(track, state)
    val played = songDeck().deck
    val queue = com.rm.acidulous.AppState.queue
    val settings = queue.performSongFor(played, song).master.perform
    val target = queue.performEditorFor(played, editor)
    Column(modifier.background(c.panelAlt).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Caption(stringResource(Res.string.perform_repeat))
            Spacer(Modifier.weight(1f))
            TargetChip(song, editor, Modifier)
        }
        LengthStrip(REPEAT_LENGTHS, state.repeat, state.holdLatch, Modifier.fillMaxWidth().weight(1f), name = stringResource(Res.string.perform_repeat)) { k ->
            state.repeat = k
            out.repeat(k)
        }
        Caption(stringResource(Res.string.perform_gate))
        LengthStrip(GATE_LENGTHS, state.gate, state.holdLatch, Modifier.fillMaxWidth().weight(1f), name = stringResource(Res.string.perform_gate)) { k ->
            state.gate = k
            out.gate(k)
        }
        Row(Modifier.fillMaxWidth().weight(1.2f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HoldPad(stringResource(Res.string.perform_reverse), state.reverse, state.holdLatch, c.accent, Modifier.weight(1f).fillMaxHeight()) { on ->
                state.reverse = on
                out.reverse(on)
            }
            HoldPad(stringResource(Res.string.perform_stop), state.stop, state.holdLatch, c.red, Modifier.weight(1f).fillMaxHeight()) { on ->
                state.stop = on
                out.stop(on)
            }
            HoldPad(stringResource(Res.string.perform_riser), state.riser, state.holdLatch, c.accent, Modifier.weight(1f).fillMaxHeight()) { on ->
                state.riser = on
                out.riser(on)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LatchChip(state.holdLatch, Modifier.weight(1f)) {
                if (state.holdLatch) {
                    if (state.repeat != 0) { state.repeat = 0; out.repeat(0) }
                    if (state.gate != 0) { state.gate = 0; out.gate(0) }
                    if (state.reverse) { state.reverse = false; out.reverse(false) }
                    if (state.stop) { state.stop = false; out.stop(false) }
                    if (state.riser) { state.riser = false; out.riser(false) }
                }
                state.holdLatch = !state.holdLatch
            }
            Setting(stringResource(Res.string.perform_stop), stringArrayResource(Res.array.perform_stop_lengths)[settings.stopLen], Modifier.weight(1f)) {
                target?.editSong { s ->
                    s.copy(master = s.master.copy(perform = s.master.perform.copy(stopLen = (s.master.perform.stopLen + 1) % STOP_LENGTHS)))
                }
            }
            Setting(stringResource(Res.string.perform_riser), stringArrayResource(Res.array.perform_riser_lengths)[settings.riserLen], Modifier.weight(1f)) {
                target?.editSong { s ->
                    s.copy(master = s.master.copy(perform = s.master.perform.copy(riserLen = (s.master.perform.riserLen + 1) % RISER_LENGTHS)))
                }
            }
        }
    }
}

/**
 * The pad and the kills under it. Across the pad is a filter or crush, up
 * is how much of the mix goes into an echo or a wash.
 */
@Composable
fun PadPage(song: Song, editor: SongEditor, track: Int, state: PerformState, modifier: Modifier = Modifier, fill: Boolean = false) =
    PageRoom(fill, modifier) { PadPageIn(song, editor, track, state, it, fill) }

@Composable
private fun PadPageIn(song: Song, editor: SongEditor, track: Int, state: PerformState, modifier: Modifier, fill: Boolean) {
    val c = Acid.colors
    val out = rememberPerformSender(track, state)
    val played = songDeck().deck
    val queue = com.rm.acidulous.AppState.queue
    // The target song's settings, and its editor to change them in.
    val settings = queue.performSongFor(played, song).master.perform
    val target = queue.performEditorFor(played, editor)
    Column(modifier.background(c.panelAlt).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Setting(stringResource(Res.string.perform_x), stringArrayResource(Res.array.perform_pad_x_modes)[settings.xMode], Modifier.weight(1f), axis = true) {
                        target?.editSong { s ->
                            s.copy(master = s.master.copy(perform = s.master.perform.copy(xMode = (s.master.perform.xMode + 1) % PAD_X_MODES)))
                        }
                    }
                    Setting(stringResource(Res.string.perform_y), stringArrayResource(Res.array.perform_pad_y_modes)[settings.yMode], Modifier.weight(1f), axis = true) {
                        target?.editSong { s ->
                            s.copy(master = s.master.copy(perform = s.master.perform.copy(yMode = (s.master.perform.yMode + 1) % PAD_Y_MODES)))
                        }
                    }
                }
                // A wash has its own time; only the echo's is a setting.
                if (settings.yMode == 0) {
                    Setting(stringResource(Res.string.perform_echo), THROW_TIMES[settings.throwTime], Modifier.fillMaxWidth()) {
                        target?.editSong { s ->
                            s.copy(master = s.master.copy(perform = s.master.perform.copy(throwTime = (s.master.perform.throwTime + 1) % THROW_TIMES.size)))
                        }
                    }
                }
                Caption(stringResource(Res.string.perform_feedback), Modifier.silent())
                val feedbackHold = rememberGestureHold()
                MiniSlider(
                    settings.feedback / 0.9f, Modifier.fillMaxWidth().height(if (fill) LocalChipH.current else 20.dp),
                    name = stringResource(Res.string.perform_feedback),
                    onStart = { target?.let { feedbackHold.beginSong(it) } },
                    onChange = { v ->
                        NativeEngine.setParam(out.rack, "perform", "feedback", v, record = false)
                        feedbackHold.updateSong { s ->
                            s.copy(master = s.master.copy(perform = s.master.perform.copy(feedback = v * 0.9f)))
                        }
                    },
                    onEnd = { feedbackHold.end() },
                    onReset = {
                        val was = PerformSettings().feedback
                        NativeEngine.setParam(out.rack, "perform", "feedback", was / 0.9f, record = false)
                        target?.editSong { s -> s.copy(master = s.master.copy(perform = s.master.perform.copy(feedback = was))) }
                    },
                    // The echo's feedback itself, 0..90%, not the slider's 0..1.
                    readout = { EngineParams.percentText(it * 0.9f) },
                )
                Spacer(Modifier.weight(1f))
                TargetChip(song, editor, Modifier.fillMaxWidth())
                LatchChip(state.padLatch, Modifier.fillMaxWidth()) {
                    if (state.padLatch) {
                        if (state.pad != null) { state.pad = null; out.pad(null) }
                        state.kills.forEachIndexed { b, on -> if (on) out.kill(b, false) }
                        state.kills = listOf(false, false, false)
                    }
                    state.padLatch = !state.padLatch
                }
            }
            XyPad(
                state.pad, state.padLatch, Modifier.weight(1.4f).fillMaxHeight(),
                left = stringResource(if (settings.xMode == 0) Res.string.perform_pad_low else Res.string.perform_pad_rate),
                right = stringResource(if (settings.xMode == 0) Res.string.perform_pad_high else Res.string.perform_pad_bits),
                up = stringResource(if (settings.yMode == 0) Res.string.perform_pad_throw else Res.string.perform_pad_wash),
            ) { at ->
                state.pad = at
                out.pad(at)
            }
        }
        // The kills sit under the pad so they're in reach.
        Row(Modifier.fillMaxWidth().height(if (fill) LocalChipH.current * 1.5f else KILL_H), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val kills = stringArrayResource(Res.array.perform_kills)
            val bands = stringArrayResource(Res.array.perform_kill_bands)
            for (b in 0 until 3) {
                HoldPad(kills[b], state.kills[b], state.padLatch, c.red, Modifier.weight(1f).fillMaxHeight(), band = bands[b]) { on ->
                    state.kills = state.kills.toMutableList().also { it[b] = on }
                    out.kill(b, on)
                }
            }
        }
    }
}

/**
 * Every track's mute, and fill.
 *
 * A mute here is the mixer's mute. While the song plays it waits for the
 * next bar (or beat, with mute on) and is drawn outlined until it lands. The
 * song's mute only changes after the engine's has, so nothing in between
 * can land it early. Fill is the editor's held fill and is never recorded.
 */
@Composable
fun LivePage(song: Song, editor: SongEditor, playing: Boolean, scene: Int, modifier: Modifier = Modifier, fill: Boolean = false) =
    PageRoom(fill, modifier) { LivePageIn(song, editor, playing, scene, it) }

@Composable
private fun LivePageIn(song: Song, editor: SongEditor, playing: Boolean, scene: Int, modifier: Modifier) {
    val deck = songDeck()
    val c = Acid.colors
    val settings = song.master.perform
    // The state each waiting mute is heading to.
    val waiting = remember { mutableStateMapOf<Int, Boolean>() }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30)
            for ((i, want) in waiting.toMap()) {
                if ((NativeEngine.paramNormalized(deck.rack(i), "channel", "mute") >= 0.5f) == want) {
                    waiting.remove(i)
                    editor.edit(i, push = false) { t -> t.copy(mixer = t.mixer.copy(mute = want)) }
                }
            }
        }
    }
    // A stop drops anything waiting, in the engine and here.
    LaunchedEffect(playing) { if (!playing) waiting.clear() }
    fun toggle(i: Int) {
        val track = song.tracks.getOrNull(i) ?: return
        val want = !(waiting[i] ?: track.mixer.mute)
        val on = settings.muteOn
        if (!playing || on == MUTE_ON_NOW) {
            waiting.remove(i)
            editor.edit(i) { t -> t.copy(mixer = t.mixer.copy(mute = want)) }
            return
        }
        val bar = song.scenes.getOrNull(scene)?.let { song.signatureOf(it) } ?: song.signature
        val quantise = if (on == MUTE_ON_BAR) bar.ticksPerBar else PPQN
        waiting[i] = want
        NativeEngine.setParam(deck.rack(i), "channel", "mute", if (want) 1f else 0f, record = true, quantise = quantise)
    }
    val queue = com.rm.acidulous.AppState.queue
    Column(modifier.background(c.panelAlt).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.weight(3f).fillMaxHeight().together(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Caption(stringResource(Res.string.perform_mute))
            // Four across like the track picker, and always four rows tall so a
            // short song's buttons aren't huge.
            val rows = song.tracks.indices.chunked(4)
            for (row in rows) {
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (i in row) {
                        val track = song.tracks[i]
                        TrackMute(
                            track.name, trackColour(i, track.colour), track.mixer.mute, waiting[i],
                            Modifier.weight(1f).fillMaxHeight(),
                        ) { toggle(i) }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            repeat((4 - rows.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
        }
        Column(Modifier.weight(1f).fillMaxHeight().together(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Caption(stringResource(Res.string.perform_fill))
            HoldPad(stringResource(Res.string.perform_fill), UiPrefs.fillHeld, latch = false, colour = c.accent, modifier = Modifier.fillMaxWidth().weight(1f)) { on ->
                UiPrefs.holdFill(on)
            }
            Setting(stringResource(Res.string.perform_mute_on), stringArrayResource(Res.array.perform_mute_on_choices)[settings.muteOn], Modifier.fillMaxWidth()) {
                editor.editSong { s ->
                    s.copy(master = s.master.copy(perform = s.master.perform.copy(muteOn = (s.master.perform.muteOn + 1) % MUTE_ON)))
                }
            }
        }
    }
    // The set's crossfader, the same one as the song screen's, unless that row is showing.
    if (queue.showsCrossfader && !LocalCrossfaderRow.current) {
        CrossfaderLine(
            queue, com.rm.acidulous.AppState.song.value.name,
            Modifier.fillMaxWidth().height(LocalChipH.current).clip(RoundedCornerShape(4.dp)).background(c.raised).padding(horizontal = 6.dp),
        )
    }
    }
}

@Composable
private fun Caption(text: String, modifier: Modifier = Modifier) {
    Text(text, color = Acid.colors.textDim, fontSize = if (LocalChipH.current > 36.dp) 11.sp else 9.sp, fontFamily = FontFamily.Monospace, modifier = modifier)
}

/** A setting you tap through, showing its name and value. */
@Composable
private fun Setting(label: String, value: String, modifier: Modifier, axis: Boolean = false, onClick: () -> Unit) {
    val c = Acid.colors
    Box(
        modifier.height(LocalChipH.current).clip(RoundedCornerShape(4.dp)).background(c.raised)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(stringResource(if (axis) Res.string.perform_axis else Res.string.perform_setting, label, value), color = c.textMid, fontSize = chipText(), maxLines = 1, softWrap = false) }
}

/**
 * Where the held effects run: on all, or on one group. Only shown when the
 * song has a group. A tap moves to the next.
 */
@Composable
private fun TargetChip(song: Song, editor: SongEditor, modifier: Modifier) {
    val queue = com.rm.acidulous.AppState.queue
    if (queue.twoSongs) return SetTargetChip(queue, modifier)
    val groups = song.master.groups
    if (groups.isEmpty()) return
    val c = Acid.colors
    val target = song.master.perform.target.takeIf { it in 1..groups.size } ?: 0
    Box(
        modifier.height(LocalChipH.current).clip(RoundedCornerShape(4.dp))
            .background(if (target > 0) c.accent.copy(alpha = 0.25f) else c.raised)
            .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                editor.editSong { s ->
                    s.copy(master = s.master.copy(perform = s.master.perform.copy(target = (target + 1) % (groups.size + 1))))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(Res.string.perform_on, if (target == 0) stringResource(Res.string.perform_on_all) else groups[target - 1].name), color = if (target > 0) c.accent else c.textMid,
            fontSize = chipText(), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
    }
}

/**
 * With two songs, on all steps through the set, each song, then each song's
 * groups ("A: drums"). A tap moves to the next.
 */
@Composable
private fun SetTargetChip(queue: com.rm.acidulous.model.SongQueue, modifier: Modifier) {
    val c = Acid.colors
    val t = queue.performTarget
    val open = t.deck == queue.playingDeck
    val song = if (open) com.rm.acidulous.AppState.song.value else queue.otherSong
    val label = when {
        t.onSet -> stringResource(Res.string.perform_on_all)
        t.group == 0 -> song?.name.orEmpty()
        else -> (if (open) "A: " else "B: ") + song?.master?.groups?.getOrNull(t.group - 1)?.name.orEmpty()
    }
    Box(
        modifier.height(LocalChipH.current).clip(RoundedCornerShape(4.dp))
            .background(if (!t.onSet) c.accent.copy(alpha = 0.25f) else c.raised)
            .clickable(role = androidx.compose.ui.semantics.Role.Button) { queue.nextPerformTarget() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(Res.string.perform_on, label), color = if (!t.onSet) c.accent else c.textMid,
            fontSize = chipText(), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
    }
}

@Composable
private fun LatchChip(on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Acid.colors
    Box(
        modifier.height(LocalChipH.current).clip(RoundedCornerShape(4.dp))
            .background(toggleFill(on, c.accent)).clickable(onClick = onClick)
            .button(stringResource(Res.string.perform_latch), stringResource(if (on) Res.string.a11y_on else Res.string.a11y_off)),
        contentAlignment = Alignment.Center,
    ) { Text(stringResource(Res.string.perform_latch), color = toggleInk(on, c.accent), fontSize = chipText()) }
}

/**
 * One track's mute: its colour down the side, its name, red while muted.
 * [waiting] is the state it's heading to, drawn as an outline in that
 * state's colour until it lands.
 */
@Composable
private fun TrackMute(name: String, colour: Color, muted: Boolean, waiting: Boolean?, modifier: Modifier, onClick: () -> Unit) {
    val c = Acid.colors
    val shape = RoundedCornerShape(4.dp)
    Row(
        modifier.clip(shape)
            .background(toggleFill(muted, c.red))
            .then(if (waiting != null) Modifier.border(2.dp, if (waiting) c.red else c.textMid, shape) else Modifier)
            .clickable(onClick = onClick)
            .button(
                stringResource(Res.string.a11y_mute, name),
                listOfNotNull(
                    stringResource(if (muted) Res.string.a11y_muted else Res.string.a11y_off),
                    if (waiting != null) stringResource(Res.string.a11y_mute_pending) else null,
                ).joinToString(stringResource(Res.string.list_separator)),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(colour))
        Text(
            name, color = if (muted) c.red else c.textMid, fontSize = chipText(), maxLines = 1, softWrap = false,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/**
 * Lengths side by side, played as one strip. Held: press one, slide to
 * change it, lift to stop. Latched: tap one on, tap again for off, tap
 * another to change.
 */
@Composable
private fun LengthStrip(labels: List<String>, held: Int, latch: Boolean, modifier: Modifier, name: String = "", onChange: (Int) -> Unit) {
    val c = Acid.colors
    val cb by rememberUpdatedState(onChange)
    val current by rememberUpdatedState(held)
    val latched by rememberUpdatedState(latch)
    Row(
        modifier.clip(RoundedCornerShape(6.dp)).pointerInput(labels.size) {
            awaitEachGesture {
                fun at(x: Float) = ((x / size.width) * labels.size).toInt().coerceIn(0, labels.size - 1) + 1
                val down = awaitFirstDown()
                down.consume()
                val first = at(down.position.x)
                // Latched, a tap on the lit one turns it off.
                val wasOn = latched && current == first
                if (!wasOn) cb(first)
                var now = first
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    change.consume()
                    if (!change.pressed) break
                    val k = at(change.position.x)
                    if (k != now) { now = k; cb(k) }
                }
                if (!latched || (wasOn && now == first)) cb(0)
            }
        },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        labels.forEachIndexed { i, label ->
            val on = held == i + 1
            Box(
                Modifier.weight(1f).fillMaxHeight().background(toggleFill(on, c.accent))
                    // A double tap holds it, another releases it.
                    .choice(stringResource(Res.string.a11y_named, name, label), on) { cb(if (on) 0 else i + 1) },
                contentAlignment = Alignment.Center,
            ) { Text(label, color = toggleInk(on, c.accent), fontSize = AcidText.body, maxLines = 1, softWrap = false) }
        }
    }
}

/** On while held, or with [latch], tapped on and off. */
@Composable
private fun HoldPad(label: String, on: Boolean, latch: Boolean, colour: Color, modifier: Modifier, band: String = "", onHold: (Boolean) -> Unit) {
    val c = Acid.colors
    val cb by rememberUpdatedState(onHold)
    val current by rememberUpdatedState(on)
    val latched by rememberUpdatedState(latch)
    Box(
        modifier.clip(RoundedCornerShape(6.dp)).background(toggleFill(on, colour))
            .button(if (band.isEmpty()) label else "$label, $band", stringResource(if (on) Res.string.a11y_on else Res.string.a11y_off), onClick = { cb(!current) })
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val latchedNow = latched
                    cb(if (latchedNow) !current else true)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                    }
                    if (!latchedNow) cb(false)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = toggleInk(on, colour), fontSize = 13.sp)
            if (band.isNotEmpty()) Text(band, color = c.textDim, fontSize = 9.sp, maxLines = 1, softWrap = false)
        }
    }
}

/**
 * The pad. Held, it returns to rest when the finger lifts. Latched, it stays
 * where it was left.
 */
@Composable
private fun XyPad(
    at: Offset?,
    latch: Boolean,
    modifier: Modifier,
    left: String,
    right: String,
    up: String,
    onMove: (Offset?) -> Unit,
) {
    val c = Acid.colors
    val cb by rememberUpdatedState(onMove)
    val latched by rememberUpdatedState(latch)
    Box(
        modifier.clip(RoundedCornerShape(6.dp)).background(c.raised)
            .button(
                stringResource(Res.string.a11y_xy, left, right, up),
                actions = listOf(
                    action(stringResource(Res.string.a11y_xy_press)) { cb(Offset(0.5f, 0.6f)) },
                    action(stringResource(Res.string.a11y_xy_release)) { cb(null) },
                ),
            ),
    ) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    fun send(p: Offset) = cb(
                        Offset((p.x / size.width).coerceIn(0f, 1f), (1f - p.y / size.height).coerceIn(0f, 1f)),
                    )
                    val down = awaitFirstDown()
                    down.consume()
                    send(down.position)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                        send(change.position)
                    }
                    if (!latched) cb(null)
                }
            },
        ) {
            val mid = size.width / 2f
            drawLine(c.line, Offset(mid, 0f), Offset(mid, size.height), strokeWidth = 1.dp.toPx())
            at?.let { f ->
                drawCircle(c.accent, radius = 14.dp.toPx(), center = Offset(f.x * size.width, (1f - f.y) * size.height))
            }
        }
        Text(left, color = c.textDim, fontSize = AcidText.caption, modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
        Text(right, color = c.textDim, fontSize = AcidText.caption, modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp))
        Text(up, color = c.textDim, fontSize = AcidText.caption, modifier = Modifier.align(Alignment.TopCenter).padding(6.dp))
    }
}
