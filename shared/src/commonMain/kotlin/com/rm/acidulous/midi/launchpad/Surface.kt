package com.rm.acidulous.midi.launchpad

import com.rm.acidulous.util.Math

import com.rm.acidulous.midi.launchpad.LaunchpadPro.Button
import com.rm.acidulous.midi.launchpad.LaunchpadPro.Control

/**
 * The Launchpad layout in Acidulous: what each page shows and what each
 * press does.
 *
 * Pure functions: a page maps [LpView] (a snapshot of the app) and [LpState]
 * (the surface's own page, octave, banks and held buttons) to the colour of
 * every LED, and a press maps to the next state plus the [LpAction]s the app
 * should carry out. The controller in the UI layer takes the snapshots and
 * carries out the actions. Every decision is made here, where it can be
 * tested.
 */

/** Colours as the device takes them: 0xRRGGBB, each part 0..127. */
object Rgb {
    const val OFF = 0
    fun of(r: Int, g: Int, b: Int): Int = (r.coerceIn(0, 127) shl 16) or (g.coerceIn(0, 127) shl 8) or b.coerceIn(0, 127)
    /** From an Android colour, 0xAARRGGBB with 0..255 parts. */
    fun fromArgb(argb: Int): Int = of(((argb shr 16) and 0xff) / 2, ((argb shr 8) and 0xff) / 2, (argb and 0xff) / 2)
    fun scale(c: Int, k: Float): Int = of(
        (((c shr 16) and 0x7f) * k).toInt(), (((c shr 8) and 0x7f) * k).toInt(), ((c and 0x7f) * k).toInt(),
    )
    val WHITE = of(127, 127, 127)
    val DIM = of(10, 10, 10)
    val GREEN = of(0, 127, 20)
    val RED = of(127, 0, 0)
}

enum class LpPage { Note, Session, Chord, Mixer, Sequencer, Perform }

/** One track as the surface needs it. */
data class LpTrack(
    /** In [Rgb]. */
    val colour: Int,
    /** A drum machine's voice notes lowest first (the drum grid's order), or null for a melodic one. */
    val drums: List<Int>? = null,
    /** The same voices in the order the app lays out its pads, if that differs. */
    val pads: List<Int>? = null,
    /** The scenes, by index, this track has a clip in. */
    val clips: Set<Int> = emptySet(),
    val mute: Boolean = false,
    val solo: Boolean = false,
    /** In clip mode: the scene it's playing and the one it's queued for, or -1. */
    val playingScene: Int = -1,
    val queuedScene: Int = -1,
    /** Its mixer, each 0..1: level, pan (0.5 is centre), and the two sends. */
    val level: Float = 0f,
    val pan: Float = 0.5f,
    val sendA: Float = 0f,
    val sendB: Float = 0f,
)

/** What the mixer page's faders are. */
enum class LpFader { Level, Pan, SendA, SendB, Device }

    /** The clip the sequencer page edits: the played track's, in its current scene. */
data class LpSeq(
    val scene: Int,
    /** A step, in ticks. */
    val grid: Int,
    /** The clip's length, in ticks. */
    val length: Int,
    /** Its notes as (tick, pitch). */
    val notes: List<Pair<Int, Int>> = emptyList(),
    /** Where the song is in it, or -1 when it isn't playing. */
    val playhead: Int = -1,
)

/** The second song loaded beside the open one: its tracks and how many scenes it has. */
data class LpSong(val tracks: List<LpTrack>, val scenes: Int)

    /** A snapshot of the app. */
data class LpView(
    val tracks: List<LpTrack> = emptyList(),
    /** The track the surface plays. */
    val played: Int = 0,
    /** The played track's scale (its own, or the song's key), or none. */
    val root: Int? = null,
    val intervals: List<Int>? = null,
    /**
     * The scale comes from the track's own Scale modifier, so notes outside
     * it get snapped anyway. The note page leaves them out and fits more
     * octaves instead.
     */
    val scaleLocked: Boolean = false,
    val playing: Boolean = false,
    val armed: Boolean = false,
    /** The scene loops instead of moving on. */
    val loop: Boolean = false,
    /** Where in the beat the song is, 0..1. */
    val beat: Float = 0f,
    val scenes: Int = 0,
    /** The grid is a launcher, not an arrangement. */
    val clipMode: Boolean = false,
    /** The scene the song is in and the one it goes to next (song mode), or -1. */
    val scene: Int = 0,
    val queuedScene: Int = -1,
    /** The clip the sequencer edits, or null when there's no scene to edit in. */
    val seq: LpSeq? = null,
    /** The played machine's first eight continuous knobs, 0..1, for the device faders. */
    val device: List<Float> = emptyList(),
    /** The second song, or null with one song loaded. In clip mode the session pages reach across it. */
    val other: LpSong? = null,
    /** [played] is a track of [other], not of [tracks]. */
    val playedOther: Boolean = false,
    /** The crossfader between the two songs, 0 the open song and 1 the other, or null with one song. */
    val crossfader: Float? = null,
    /** The second song has the focus (its block was touched last). */
    val focusOther: Boolean = false,
)

/**
 * A column of the session page: a scene of the open song, the divider, or a
 * scene of the second song. With one song every column is [Open].
 */
sealed class LpColumn {
    data class Open(val scene: Int) : LpColumn()
    object Divider : LpColumn()
    data class Other(val scene: Int) : LpColumn()
    object None : LpColumn()
}

/** The surface's own state. */
data class LpState(
    val page: LpPage = LpPage.Note,
    /** The octave of the bottom-left pad. C3 is 3, MIDI 48. */
    val octave: Int = 3,
    /** Scale degrees the note grid is shifted by. */
    val degree: Int = 0,
    /** The first track and scene in view. The arrows move them one at a time. */
    val trackOffset: Int = 0,
    val sceneOffset: Int = 0,
    val shift: Boolean = false,
    /** Pads held down, by LED, and the notes each is playing (several for a chord). */
    val sounding: Map<Int, List<Int>> = emptyMap(),
    /** Buttons held down that change what a pad or a track button does. */
    val held: Set<Button> = emptySet(),
    /** The sequencer's view: which eight steps, and which row is at the bottom. */
    val stepOffset: Int = 0,
    val seqRow: Int = 0,
    val fader: LpFader = LpFader.Level,
    /** Perform pads held, by LED, oldest first. The newest in a row is the one that applies. */
    val performing: List<Int> = emptyList(),
    /** The track the held perform pads play, set by the first one pressed, so their releases go there too. */
    val performTrack: Int = 0,
    val performOther: Boolean = false,
)

sealed class LpAction {
    data class NoteOn(val note: Int, val velocity: Int) : LpAction()
    data class NoteOff(val note: Int) : LpAction()
    data class Pressure(val note: Int, val value: Int) : LpAction()
    object Play : LpAction()
    object Record : LpAction()
    object Panic : LpAction()
    object Undo : LpAction()
    object Redo : LpAction()
    /** The scene loops, or stops looping. */
    object LoopScene : LpAction()
    // [other] on these means the second song's track or scene (see LpView.other).
    data class SelectTrack(val index: Int, val other: Boolean = false) : LpAction()
    data class PlayScene(val index: Int, val other: Boolean = false) : LpAction()
    data class LaunchClip(val track: Int, val scene: Int, val other: Boolean = false) : LpAction()
    data class ClearClip(val track: Int, val scene: Int, val other: Boolean = false) : LpAction()
    /** A clip copied into the scene below, if that's empty. */
    data class CopyClipDown(val track: Int, val scene: Int, val other: Boolean = false) : LpAction()
    data class DuplicateScene(val scene: Int, val other: Boolean = false) : LpAction()
    data class ToggleMute(val track: Int, val other: Boolean = false) : LpAction()
    data class ToggleSolo(val track: Int, val other: Boolean = false) : LpAction()
    /** Every launched clip in clip mode, or the song otherwise. */
    object StopClips : LpAction()
    /** Add a one-step note at [tick] and [pitch] in the played track's clip in [scene], or remove it if there is one. */
    data class ToggleStep(val track: Int, val scene: Int, val tick: Int, val pitch: Int, val length: Int) : LpAction()
    data class QuantiseClip(val track: Int, val scene: Int) : LpAction()
    data class SetMix(val track: Int, val fader: LpFader, val value: Float, val other: Boolean = false) : LpAction()
    /** The crossfader between the two songs, 0 the open song and 1 the other. */
    data class Crossfader(val value: Float) : LpAction()
    /** Focus moves to the second song ([other]) or back to the open one. */
    data class FocusSong(val other: Boolean) : LpAction()
    /** One of the played machine's knobs, by its place among the eight. */
    data class SetDevice(val index: Int, val value: Float) : LpAction()
    /** A perform parameter on [track] (of the second song if [other]), as the perform page sends it. */
    data class PerformParam(val name: String, val value: Float, val track: Int = 0, val other: Boolean = false) : LpAction()
}

object Surface {
    /** The pages that exist so far. Their buttons light up and select them. */
    val built = LpPage.entries.toSet()

    /** Buttons that change what the next press means while held. */
    private val modifiers = setOf(Button.Clear, Button.Duplicate, Button.Mute, Button.Solo)

    val MUTE = Rgb.of(127, 30, 0)
    val SOLO = Rgb.of(0, 60, 127)

    /** On the beat: bright on it, fading through it. */
    fun pulse(c: Int, beat: Float): Int = Rgb.scale(c, 0.35f + 0.65f * (1f - beat))
    /** Half a beat on, half off: for something waiting its turn. */
    fun flash(c: Int, beat: Float): Int = if (beat < 0.5f) c else Rgb.scale(c, 0.12f)

    // --- Two songs ----------------------------------------------------------------
    //
    // In clip mode with a second song loaded, the session pages show it the
    // way the grid does: the open song's scenes, a divider column, then the
    // second song's scenes, so scrolling right goes across the divider. A
    // track's row is that track number in both songs. The divider is lit
    // grey and the second song's scene buttons are violet, so you can tell
    // whose a pad is once the divider is out of view.

    /** The divider column's pads. */
    val DIVIDER = Rgb.of(28, 28, 28)
    /** The second song's scene buttons; the open song's are green. */
    val OTHER_SCENE = Rgb.of(60, 0, 127)

    /** The session pages reach across both songs. */
    fun across(view: LpView): Boolean = view.clipMode && view.other != null

    /** Columns on the session pages: the open song's scenes, and with two songs the divider and the other's scenes. */
    fun columns(view: LpView): Int = view.other?.takeIf { across(view) }?.let { view.scenes + 1 + it.scenes } ?: view.scenes

    /** What column [c] of [columns] is. */
    fun column(view: LpView, c: Int): LpColumn {
        val other = view.other
        return when {
            c < 0 -> LpColumn.None
            c < view.scenes -> LpColumn.Open(c)
            other == null || !across(view) -> LpColumn.None
            c == view.scenes -> LpColumn.Divider
            c - view.scenes - 1 < other.scenes -> LpColumn.Other(c - view.scenes - 1)
            else -> LpColumn.None
        }
    }

    /** Track rows on the session pages: the longer song's tracks when it reaches across. */
    fun rows(view: LpView): Int = view.other?.takeIf { across(view) }?.let { maxOf(view.tracks.size, it.tracks.size) } ?: view.tracks.size

    /** The tracks of the song played: the track buttons, the played track's colour and drums. */
    fun playedTracks(view: LpView): List<LpTrack> = view.other?.takeIf { view.playedOther }?.tracks ?: view.tracks

    /** The second song is the played one, so track buttons act on it. */
    fun playsOther(view: LpView): Boolean = view.playedOther && view.other != null

    fun playedTrack(view: LpView): LpTrack? = playedTracks(view).getOrNull(view.played)

    /** A session pad's colour: track [t] in column [col], as the grid shows it. */
    fun cellColour(view: LpView, t: Int, col: LpColumn): Int = when (col) {
        LpColumn.None -> Rgb.OFF
        LpColumn.Divider -> if (t < rows(view)) DIVIDER else Rgb.OFF
        is LpColumn.Open -> {
            val track = view.tracks.getOrNull(t)
            val s = col.scene
            when {
                track == null || s !in track.clips -> Rgb.OFF
                view.clipMode && track.playingScene == s -> pulse(track.colour, view.beat)
                view.clipMode && track.queuedScene == s -> flash(track.colour, view.beat)
                !view.clipMode && view.playing && view.scene == s -> pulse(track.colour, view.beat)
                !view.clipMode && view.queuedScene == s -> flash(track.colour, view.beat)
                else -> Rgb.scale(track.colour, 0.3f)
            }
        }
        is LpColumn.Other -> {
            val track = view.other?.tracks?.getOrNull(t)
            val s = col.scene
            when {
                track == null || s !in track.clips -> Rgb.OFF
                track.playingScene == s -> pulse(track.colour, view.beat)
                track.queuedScene == s -> flash(track.colour, view.beat)
                else -> Rgb.scale(track.colour, 0.3f)
            }
        }
    }

    /** A scene button's colour for column [col]: green for the open song, violet for the other, grey on the divider. */
    fun sceneColour(view: LpView, col: LpColumn): Int = when (col) {
        LpColumn.None -> Rgb.OFF
        LpColumn.Divider -> DIVIDER
        is LpColumn.Open -> {
            val s = col.scene
            val playingHere = if (view.clipMode) view.tracks.any { it.playingScene == s } else view.playing && view.scene == s
            val queuedHere = if (view.clipMode) view.tracks.any { it.queuedScene == s } else view.queuedScene == s
            when {
                playingHere -> pulse(Rgb.GREEN, view.beat)
                queuedHere -> flash(Rgb.GREEN, view.beat)
                else -> Rgb.scale(Rgb.GREEN, 0.25f)
            }
        }
        is LpColumn.Other -> {
            val tracks = view.other?.tracks.orEmpty()
            when {
                tracks.any { it.playingScene == col.scene } -> pulse(OTHER_SCENE, view.beat)
                tracks.any { it.queuedScene == col.scene } -> flash(OTHER_SCENE, view.beat)
                else -> Rgb.scale(OTHER_SCENE, 0.3f)
            }
        }
    }

    /**
     * Pressing track [t]'s pad in column [col]: selects the track in its own
     * song and launches the clip there (clip mode), or plays from the scene
     * (song mode). Clear and Duplicate held clear or copy the clip instead.
     */
    fun cellPress(view: LpView, t: Int, col: LpColumn, clear: Boolean, duplicate: Boolean): List<LpAction> {
        val (other, s, track, scenes) = when (col) {
            is LpColumn.Open -> Quad(false, col.scene, view.tracks.getOrNull(t), view.scenes)
            is LpColumn.Other -> Quad(true, col.scene, view.other?.tracks?.getOrNull(t), view.other?.scenes ?: 0)
            else -> return emptyList()
        }
        if (track == null || s >= scenes) return emptyList()
        val has = s in track.clips
        return when {
            clear -> if (has) listOf(LpAction.ClearClip(t, s, other)) else emptyList()
            duplicate -> if (has && s + 1 < scenes && (s + 1) !in track.clips) listOf(LpAction.CopyClipDown(t, s, other)) else emptyList()
            view.clipMode -> listOf(LpAction.SelectTrack(t, other)) + (if (has) listOf(LpAction.LaunchClip(t, s, other)) else emptyList())
            else -> listOf(LpAction.SelectTrack(t), LpAction.PlayScene(s))
        }
    }

    /** A scene button: plays the scene on its own song, or duplicates it with [duplicate]. */
    fun scenePress(view: LpView, col: LpColumn, duplicate: Boolean): List<LpAction> = when (col) {
        is LpColumn.Open -> listOf(if (duplicate) LpAction.DuplicateScene(col.scene) else LpAction.PlayScene(col.scene))
        is LpColumn.Other -> listOf(if (duplicate) LpAction.DuplicateScene(col.scene, true) else LpAction.PlayScene(col.scene, true))
        else -> emptyList()
    }

    /**
     * The jump to the other song's block: the column offset that shows it,
     * at the same scene as now if it has one, for [shown] columns in view.
     * Away from the focused song, so pressing again comes back. Null when
     * the pages don't reach across.
     */
    fun jump(view: LpView, offset: Int, shown: Int): Pair<Int, Boolean>? {
        if (!across(view)) return null
        val toOther = !view.focusOther
        return blockOffset(view, offset, shown, toOther) to toOther
    }

    /**
     * The column offset that brings the focused song's block into view, at
     * the same scene, when none of its columns are among the [shown] ones
     * from [offset]. Null when one is, or the pages don't reach across.
     * The controllers call it when the focus changes or two songs come up,
     * so a page opens on the song you're working on.
     */
    fun follow(view: LpView, offset: Int, shown: Int): Int? {
        if (!across(view)) return null
        val inView = (offset until offset + shown).any {
            val col = column(view, it)
            if (view.focusOther) col is LpColumn.Other else col is LpColumn.Open
        }
        return if (inView) null else blockOffset(view, offset, shown, view.focusOther)
    }

    /** The offset of the other song's block ([toOther]) or the open song's, keeping the scene of [offset]. */
    private fun blockOffset(view: LpView, offset: Int, shown: Int, toOther: Boolean): Int {
        val otherScenes = view.other?.scenes ?: 0
        val last = maxOf(0, columns(view) - shown)
        val target = if (toOther) {
            view.scenes + 1 + offset.coerceIn(0, maxOf(0, otherScenes - 1))
        } else {
            (offset - view.scenes - 1).coerceIn(0, maxOf(0, view.scenes - 1))
        }
        return target.coerceIn(0, last)
    }

    /** The jump button's light: the colour of the song it goes to, dark when there's nowhere to go. */
    fun jumpColour(view: LpView): Int = when {
        !across(view) -> Rgb.OFF
        view.focusOther -> Rgb.GREEN
        else -> OTHER_SCENE
    }

    private data class Quad(val other: Boolean, val scene: Int, val track: LpTrack?, val scenes: Int)

    private val pageButtons = mapOf(
        Button.Note to LpPage.Note, Button.Session to LpPage.Session, Button.Chord to LpPage.Chord,
        Button.Custom to LpPage.Mixer, Button.Sequencer to LpPage.Sequencer, Button.Projects to LpPage.Perform,
    )

    // --- The note page --------------------------------------------------------

    /**
     * The scale the grid uses: the song's key, or every note from C if the
     * song has no key.
     */
    private fun steps(view: LpView): List<Int> =
        view.intervals?.map { Math.floorMod(it, 12) }?.distinct()?.sorted()?.takeIf { it.isNotEmpty() && view.root != null }
            ?: (0..11).toList()

    private fun root(view: LpView): Int = if (view.intervals.isNullOrEmpty()) 0 else view.root ?: 0

    // The note page is the app's keyboard: a piano with two rows per octave
    // (the white keys, and the black keys above them, each over the white key
    // to its right), four octaves up the grid from C at the bottom left.
    // Every note is there and the scale is lit, like the on-screen keys. A
    // layout with only the scale's notes wouldn't show the scale at all.
    private val WHITE_KEYS = listOf(0, 2, 4, 5, 7, 9, 11, 12)
    private val BLACK_KEYS = listOf(null, 1, 3, null, 6, 8, 10, null)

    /**
     * With the track's own scale on, only its notes: one octave per row,
     * from the root on the left to the root above it, eight octaves up the
     * grid (the piano fits four).
     */
    private fun compact(view: LpView): Boolean = view.scaleLocked && !view.intervals.isNullOrEmpty() && view.root != null

    /** The note a pad plays on the note page, or null for a gap or outside MIDI's range. */
    fun noteAt(view: LpView, state: LpState, row: Int, col: Int): Int? {
        padsOf(view)?.let { voices -> return drumVoice(row, col, voices.size)?.let { voices.getOrNull(it) } }
        if (compact(view)) {
            val s = steps(view)
            // Up to the root above, which fills the row for a seven-note scale.
            if (col > s.size) return null
            val semis = if (col == s.size) 12 else s[col]
            val note = 12 * state.octave + 12 * row + root(view) + semis
            return note.takeIf { it in 0..127 }
        }
        val semis = (if (row % 2 == 0) WHITE_KEYS[col] else BLACK_KEYS[col]) ?: return null
        val note = 12 * (state.octave + 1) + 12 * (row / 2) + semis
        return note.takeIf { it in 0..127 }
    }

    private fun drumsOf(view: LpView): List<Int>? = playedTrack(view)?.drums
    private fun padsOf(view: LpView): List<Int>? = playedTrack(view)?.let { it.pads ?: it.drums }

    /**
     * A drum machine's pads, laid out like the app does on screen: pad one at
     * the bottom left, the smaller half along the bottom row and the rest in
     * the row above (thirteen split six and seven). Machines with more than
     * sixteen carry on up in rows of eight. Returns the pad index, or null.
     */
    fun drumVoice(row: Int, col: Int, count: Int): Int? {
        val rows: List<IntRange> = if (count <= 16) {
            val bottom = count / 2
            if (bottom == 0) listOf(0 until count) else listOf(0 until bottom, bottom until count)
        } else {
            (0 until count step 8).map { it until minOf(it + 8, count) }
        }
        val r = rows.getOrNull(row) ?: return null
        return if (col < r.count()) r.first + col else null
    }

    // --- Drawing ----------------------------------------------------------------

    fun render(view: LpView, state: LpState): IntArray {
        val leds = IntArray(128)
        val colour = playedTrack(view)?.colour ?: Rgb.WHITE
        when (state.page) {
            LpPage.Note -> notePage(view, state, colour, leds)
            LpPage.Session -> sessionPage(view, state, leds)
            LpPage.Sequencer -> sequencerPage(view, state, colour, leds)
            LpPage.Mixer -> mixerPage(view, state, leds)
            LpPage.Perform -> performPage(state, leds)
            LpPage.Chord -> chordPage(view, state, colour, leds)
            else -> {}
        }
        // The page buttons, by their printed names.
        for ((b, page) in pageButtons) {
            leds[b.cc] = when {
                page == state.page -> Rgb.WHITE
                page in built -> Rgb.DIM
                else -> Rgb.OFF
            }
        }
        leds[Button.Shift.cc] = if (state.shift) Rgb.WHITE else Rgb.DIM
        leds[Button.Play.cc] = if (view.playing) Rgb.GREEN else Rgb.scale(Rgb.GREEN, 0.15f)
        leds[Button.Record.cc] = if (view.armed) Rgb.RED else Rgb.scale(Rgb.RED, 0.15f)
        for (b in listOf(Button.Up, Button.Down, Button.Left, Button.Right)) leds[b.cc] = Rgb.DIM
        val muting = Button.Mute in state.held
        val soloing = Button.Solo in state.held
        val trackList = playedTracks(view)
        fun trackLed(t: Int): Int {
            val track = trackList.getOrNull(t) ?: return Rgb.OFF
            return when {
                // While Mute or Solo is held, the buttons show what they'd change.
                muting -> if (track.mute) MUTE else Rgb.scale(track.colour, 0.2f)
                soloing -> if (track.solo) SOLO else Rgb.scale(track.colour, 0.2f)
                t == view.played -> track.colour
                else -> Rgb.scale(track.colour, 0.2f)
            }
        }
        fun sceneLed(c: Int): Int = sceneColour(view, column(view, c))
        // Laid out like the app on every page: tracks are rows, so the column
        // beside the grid is the tracks, top to bottom, and the row under it
        // is the scenes, left to right, like the song grid on screen.
        for (i in 0..7) {
            leds[LaunchpadPro.ledOf(Control.Scene(i))] = trackLed(state.trackOffset + i)
            leds[LaunchpadPro.ledOf(Control.Track(i))] = sceneLed(state.sceneOffset + i)
        }
        // Light an arrow when there's more to scroll that way.
        if (navigates(state)) {
            val lit = { can: Boolean -> if (can) Rgb.WHITE else Rgb.OFF }
            leds[Button.Up.cc] = lit(state.trackOffset > 0)
            leds[Button.Down.cc] = lit(state.trackOffset < maxOffset(navRows(view, state)))
            leds[Button.Left.cc] = lit(state.sceneOffset > 0)
            leds[Button.Right.cc] = lit(state.sceneOffset < maxOffset(columns(view)))
        }
        // The track controls so far: record, mute and solo, and stop.
        leds[Button.RecordArm.cc] = leds[Button.Record.cc]
        leds[Button.Mute.cc] = if (muting || trackList.any { it.mute }) MUTE else Rgb.scale(MUTE, 0.15f)
        leds[Button.Solo.cc] = if (soloing || trackList.any { it.solo }) SOLO else Rgb.scale(SOLO, 0.15f)
        leds[Button.StopClip.cc] = if (view.playing) Rgb.scale(Rgb.RED, 0.6f) else Rgb.scale(Rgb.RED, 0.15f)
        leds[Button.Quantise.cc] = if (view.seq != null) Rgb.DIM else Rgb.OFF
        val mixing = state.page == LpPage.Mixer
        for ((b, f) in listOf(Button.Volume to LpFader.Level, Button.Pan to LpFader.Pan, Button.Device to LpFader.Device)) {
            leds[b.cc] = if (mixing && state.fader == f) Rgb.WHITE else Rgb.DIM
        }
        leds[Button.Sends.cc] = if (mixing && (state.fader == LpFader.SendA || state.fader == LpFader.SendB)) Rgb.WHITE else Rgb.DIM
        // Clear and Duplicate work on the session page, and undo and redo under Shift.
        if (state.page == LpPage.Session || state.shift) {
            leds[Button.Clear.cc] = if (Button.Clear in state.held) Rgb.WHITE else Rgb.DIM
            leds[Button.Duplicate.cc] = if (Button.Duplicate in state.held) Rgb.WHITE else Rgb.DIM
        }
        // Fixed Length is the jump between the two songs' blocks.
        leds[Button.FixedLength.cc] = jumpColour(view)
        // The logo keeps the beat while the song plays.
        leds[Button.Logo.cc] = if (view.playing) Rgb.scale(colour, 1f - 0.85f * view.beat) else Rgb.scale(colour, 0.3f)
        return leds
    }

    private fun notePage(view: LpView, state: LpState, colour: Int, leds: IntArray) {
        val held = state.sounding.values.flatten().toSet()
        val drums = drumsOf(view)
        val inKey = steps(view).map { (it + root(view)) % 12 }.toSet()
        val keyed = !view.intervals.isNullOrEmpty() && view.root != null
        val r = root(view)
        for (row in 0..7) for (col in 0..7) {
            val led = LaunchpadPro.ledOf(Control.Pad(row, col))
            val note = noteAt(view, state, row, col)
            leds[led] = when {
                note == null -> Rgb.OFF
                led in state.sounding || note in held -> Rgb.WHITE
                drums != null -> Rgb.scale(colour, 0.35f)
                // The root in the track's colour, the rest of the scale a
                // shade of it, and notes outside the scale barely lit so
                // they're playable but clearly out of key. With no key, the
                // Cs are the landmarks, like on a piano.
                Math.floorMod(note - r, 12) == 0 -> colour
                compact(view) -> Rgb.scale(colour, 0.3f)
                Math.floorMod(note, 12) in inKey && keyed -> Rgb.scale(colour, 0.3f)
                !keyed -> Rgb.scale(Rgb.WHITE, if (row % 2 == 0) 0.1f else 0.04f)
                else -> Rgb.scale(Rgb.WHITE, 0.03f)
            }
        }
    }

    /** The pages where the arrows move the tracks and scenes in view, or any page with Shift. */
    private fun navigates(state: LpState): Boolean =
        state.page == LpPage.Session || state.page == LpPage.Mixer || state.shift

    /**
     * Where a session pad points: its track and scene. Laid out like the
     * app's grid, with tracks down from the top row and scenes across from
     * the left.
     */
    fun sessionCell(state: LpState, row: Int, col: Int): Pair<Int, Int> =
        (state.trackOffset + (7 - row)) to (state.sceneOffset + col)

    private fun sessionPage(view: LpView, state: LpState, leds: IntArray) {
        for (row in 0..7) for (col in 0..7) {
            val (t, c) = sessionCell(state, row, col)
            leds[LaunchpadPro.ledOf(Control.Pad(row, col))] = cellColour(view, t, column(view, c))
        }
    }

    private fun sessionPress(view: LpView, state: LpState, pad: Control.Pad): List<LpAction> {
        val (t, c) = sessionCell(state, pad.row, pad.col)
        return cellPress(view, t, column(view, c), Button.Clear in state.held, Button.Duplicate in state.held)
    }

    /** Rows the arrows move through: both songs' tracks on the session page, the open song's elsewhere. */
    private fun navRows(view: LpView, state: LpState): Int = if (state.page == LpPage.Session) rows(view) else view.tracks.size

    /** The pitch a sequencer row edits: a scale note up from the note page's octave, or a drum voice. */
    fun seqPitch(view: LpView, state: LpState, row: Int): Int? {
        // A drum machine reads down from the kick, like its grid on screen.
        drumsOf(view)?.let { return it.getOrNull(state.seqRow + (7 - row)) }
        val idx = state.seqRow + row
        val s = steps(view)
        val note = 12 * (state.octave + 1) + root(view) + 12 * Math.floorDiv(idx, s.size) + s[Math.floorMod(idx, s.size)]
        return note.takeIf { it in 0..127 }
    }

    /** The first tick of a sequencer column, or null past the clip's end. */
    fun seqTick(view: LpView, state: LpState, col: Int): Int? {
        val seq = view.seq ?: return null
        val tick = (state.stepOffset + col) * seq.grid
        return tick.takeIf { it < seq.length }
    }

    private fun sequencerPage(view: LpView, state: LpState, colour: Int, leds: IntArray) {
        val seq = view.seq ?: return
        val r = root(view)
        val drums = drumsOf(view) != null
        for (col in 0..7) {
            val tick = seqTick(view, state, col)
            val here = tick != null && seq.playhead >= tick && seq.playhead < tick + seq.grid
            for (row in 0..7) {
                val led = LaunchpadPro.ledOf(Control.Pad(row, col))
                val pitch = seqPitch(view, state, row)
                val on = tick != null && pitch != null && seq.notes.any { (t, p) -> p == pitch && t >= tick && t < tick + seq.grid }
                leds[led] = when {
                    tick == null || pitch == null -> Rgb.OFF
                    on && here -> Rgb.WHITE
                    on -> colour
                    here -> Rgb.scale(Rgb.WHITE, 0.15f)
                    // The root's rows, faintly lit, so the scale can be read.
                    !drums && Math.floorMod(pitch - r, 12) == 0 -> Rgb.scale(colour, 0.12f)
                    else -> Rgb.scale(Rgb.WHITE, 0.03f)
                }
            }
        }
    }

    /** A fader's value on a track, 0..1. */
    private fun mixValue(track: LpTrack, f: LpFader): Float = when (f) {
        LpFader.Level -> track.level
        LpFader.Pan -> track.pan
        LpFader.SendA -> track.sendA
        LpFader.SendB -> track.sendB
        LpFader.Device -> 0f
    }

    /** The value a fader pad sets: 0 on the left column, full on the right. */
    fun faderValue(col: Int): Float = col / 7f

    /**
     * The mixer, laid out like the app's grid: a row per track, top track at
     * the top, with its fader running left to right. With Device the rows
     * are the played machine's eight knobs, first at the top.
     */
    private fun mixerPage(view: LpView, state: LpState, leds: IntArray) {
        val colour = playedTrack(view)?.colour ?: Rgb.WHITE
        for (row in 0..7) {
            val line = 7 - row
            val (c, v) = if (state.fader == LpFader.Device) {
                colour to (view.device.getOrNull(line) ?: continue)
            } else {
                val track = view.tracks.getOrNull(state.trackOffset + line) ?: continue
                track.colour to mixValue(track, state.fader)
            }
            val level = Math.round(v * 7f)
            for (col in 0..7) {
                val lit = if (state.fader == LpFader.Pan) {
                    // Pan fills from the middle towards its side.
                    (col in minOf(level, 4)..maxOf(level, 3))
                } else col <= level && v > 0f
                leds[LaunchpadPro.ledOf(Control.Pad(row, col))] = when {
                    col == level -> c
                    lit -> Rgb.scale(c, 0.3f)
                    else -> Rgb.scale(Rgb.WHITE, 0.03f)
                }
            }
        }
    }

    // The perform page: repeat and gate lengths along the top two rows, then
    // reverse, tape stop and the riser, the three kills, and an XY pad four
    // rows high below them. Everything is held: let go and it stops.
    private val REPEAT_ROW = 7
    private val GATE_ROW = 6
    private val MOMENT_ROW = 5
    private val KILL_ROW = 4
    private val MOMENTS = listOf("reverse", "stop", "riser")
    private val KILL_NAMES = listOf("killlow", "killmid", "killhigh")
    private const val LENGTHS = 5

    private fun performPage(state: LpState, leds: IntArray) {
        val held = state.performing.toSet()
        fun lit(row: Int, col: Int, c: Int) {
            val led = LaunchpadPro.ledOf(Control.Pad(row, col))
            leds[led] = if (led in held) Rgb.WHITE else Rgb.scale(c, 0.35f)
        }
        for (col in 0 until LENGTHS) {
            lit(REPEAT_ROW, col, Rgb.of(127, 60, 0))
            lit(GATE_ROW, col, Rgb.of(110, 110, 0))
        }
        for (i in 0..2) for (half in 0..1) {
            lit(MOMENT_ROW, i * 2 + half, Rgb.of(90, 0, 127))
            lit(KILL_ROW, i * 2 + half, Rgb.RED)
        }
        for (row in 0..3) for (col in 0..7) lit(row, col, Rgb.of(0, 40, 127))
    }

    private fun aimed(a: LpAction, state: LpState): LpAction =
        if (a is LpAction.PerformParam) a.copy(track = state.performTrack, other = state.performOther) else a

    /** What pressing a perform pad sends. */
    private fun performOn(row: Int, col: Int): List<LpAction> = when (row) {
        REPEAT_ROW -> if (col < LENGTHS) listOf(LpAction.PerformParam("repeat", (col + 1) / LENGTHS.toFloat())) else emptyList()
        GATE_ROW -> if (col < LENGTHS) listOf(LpAction.PerformParam("gate", (col + 1) / LENGTHS.toFloat())) else emptyList()
        MOMENT_ROW -> MOMENTS.getOrNull(col / 2)?.let { listOf(LpAction.PerformParam(it, 1f)) } ?: emptyList()
        KILL_ROW -> KILL_NAMES.getOrNull(col / 2)?.let { listOf(LpAction.PerformParam(it, 1f)) } ?: emptyList()
        else -> listOf(LpAction.PerformParam("x", col / 7f), LpAction.PerformParam("y", row / 3f))
    }

    /** Releasing one: whatever else is held in its row takes over, or it turns off. */
    private fun performOff(state: LpState, row: Int, col: Int): List<LpAction> {
        val still = state.performing.map { LaunchpadPro.padOf(it)!! }
        fun lastIn(rows: IntRange) = still.lastOrNull { it.row in rows }
        return when (row) {
            REPEAT_ROW, GATE_ROW -> lastIn(row..row)?.let { performOn(it.row, it.col) }
                ?: listOf(LpAction.PerformParam(if (row == REPEAT_ROW) "repeat" else "gate", 0f))
            MOMENT_ROW, KILL_ROW -> {
                val names = if (row == MOMENT_ROW) MOMENTS else KILL_NAMES
                val name = names.getOrNull(col / 2) ?: return emptyList()
                if (still.any { it.row == row && it.col / 2 == col / 2 }) emptyList() else listOf(LpAction.PerformParam(name, 0f))
            }
            else -> lastIn(0..3)?.let { performOn(it.row, it.col) }
                ?: listOf(LpAction.PerformParam("x", 0.5f), LpAction.PerformParam("y", 0f))
        }
    }

    // The chord page: a column for each scale degree plus the octave, and a
    // row for each chord type, bottom to top.
    private val CHORD_DEGREES: List<List<Int>> = listOf(
        listOf(0, 2, 4),        // triad
        listOf(0, 2, 4, 6),     // seventh
        listOf(0, 1, 4),        // sus2
        listOf(0, 3, 4),        // sus4
        listOf(0, 2, 4, 6, 8),  // ninth
        listOf(0, 2, 4, 5),     // sixth
        listOf(0, 4, 7),        // power: root, fifth, octave
        listOf(2, 4, 7),        // first inversion: the root on top
    )

    /** The notes a chord pad plays: scale degrees stacked from the column's. */
    fun chordAt(view: LpView, state: LpState, row: Int, col: Int): List<Int> {
        val s = if (view.intervals.isNullOrEmpty() || view.root == null) listOf(0, 2, 4, 5, 7, 9, 11) else steps(view)
        val base = 12 * (state.octave + 1) + (view.root ?: 0)
        return CHORD_DEGREES[row].map { d ->
            val idx = col + d + state.degree
            base + 12 * Math.floorDiv(idx, s.size) + s[Math.floorMod(idx, s.size)]
        }.filter { it in 0..127 }
    }

    private fun chordPage(view: LpView, state: LpState, colour: Int, leds: IntArray) {
        val held = state.sounding.keys
        for (row in 0..7) for (col in 0..7) {
            val led = LaunchpadPro.ledOf(Control.Pad(row, col))
            leds[led] = when {
                led in held -> Rgb.WHITE
                // The tonic's column, and its octave, in the track's colour.
                (col + state.degree) % 7 == 0 -> Rgb.scale(colour, 0.6f)
                else -> Rgb.scale(colour, 0.15f + 0.04f * row)
            }
        }
    }

    // --- Pressing ----------------------------------------------------------------

    fun press(view: LpView, state: LpState, control: Control, velocity: Int): Pair<LpState, List<LpAction>> {
        when (control) {
            is Control.Pad -> {
                if (state.page == LpPage.Session) return state to sessionPress(view, state, control)
                val led = LaunchpadPro.ledOf(control)
                when (state.page) {
                    LpPage.Mixer -> {
                        val v = faderValue(control.col)
                        val line = 7 - control.row
                        return state to if (state.fader == LpFader.Device) {
                            if (line < view.device.size) listOf(LpAction.SetDevice(line, v)) else emptyList()
                        } else {
                            val t = state.trackOffset + line
                            if (t < view.tracks.size) listOf(LpAction.SetMix(t, state.fader, v)) else emptyList()
                        }
                    }
                    LpPage.Perform -> {
                        // On the played track of the song it's in, the one the first held pad went to.
                        val first = state.performing.isEmpty()
                        val at = if (first) state.copy(performTrack = view.played, performOther = playsOther(view)) else state
                        val on = performOn(control.row, control.col).map { aimed(it, at) }
                        return (if (on.isEmpty()) state else at.copy(performing = state.performing - led + led)) to on
                    }
                    LpPage.Chord -> {
                        val notes = chordAt(view, state, control.row, control.col)
                        return state.copy(sounding = state.sounding + (led to notes)) to
                            notes.map { LpAction.NoteOn(it, velocity.coerceIn(1, 127)) }
                    }
                    else -> {}
                }
                if (state.page == LpPage.Sequencer) {
                    val seq = view.seq ?: return state to emptyList()
                    val tick = seqTick(view, state, control.col) ?: return state to emptyList()
                    val pitch = seqPitch(view, state, control.row) ?: return state to emptyList()
                    return state to listOf(LpAction.ToggleStep(view.played, seq.scene, tick, pitch, seq.grid))
                }
                if (state.page != LpPage.Note) return state to emptyList()
                val note = noteAt(view, state, control.row, control.col) ?: return state to emptyList()
                return state.copy(sounding = state.sounding + (led to listOf(note))) to
                    listOf(LpAction.NoteOn(note, velocity.coerceIn(1, 127)))
            }
            // The column beside the grid is the tracks and the row under it
            // the scenes, on every page, like the app's grid.
            is Control.Track -> return state to scenePress(view, state, state.sceneOffset + control.index)
            is Control.Scene -> return state to trackPress(view, state, state.trackOffset + control.index)
            is Control.Key -> return key(view, state, control.button)
        }
    }

    /** A track button: the played song's track, so with two songs it acts on the song last pressed. */
    private fun trackPress(view: LpView, state: LpState, t: Int): List<LpAction> {
        if (t >= playedTracks(view).size) return emptyList()
        val other = playsOther(view)
        return listOf(
            when {
                Button.Mute in state.held -> LpAction.ToggleMute(t, other)
                Button.Solo in state.held -> LpAction.ToggleSolo(t, other)
                else -> LpAction.SelectTrack(t, other)
            },
        )
    }

    private fun scenePress(view: LpView, state: LpState, c: Int): List<LpAction> =
        scenePress(view, column(view, c), Button.Duplicate in state.held)

    private fun key(view: LpView, state: LpState, b: Button): Pair<LpState, List<LpAction>> {
        pageButtons[b]?.let { page ->
            return (if (page in built) state.copy(page = page) else state) to emptyList()
        }
        // Clear, Duplicate, Mute and Solo only apply to the next press. Undo
        // and redo are Clear and Duplicate under Shift.
        if (b in modifiers && !(state.shift && (b == Button.Clear || b == Button.Duplicate))) {
            return state.copy(held = state.held + b) to emptyList()
        }
        val nav = navigates(state)
        if (state.page == LpPage.Sequencer && !state.shift) seqKey(view, state, b)?.let { return it to emptyList() }
        return when (b) {
            Button.Shift -> state.copy(shift = true) to emptyList()
            Button.RecordArm -> state to listOf(LpAction.Record)
        // Choose what the faders control and show the mixer page. Sends goes
        // to the first send, then the second.
            Button.Volume -> state.copy(page = LpPage.Mixer, fader = LpFader.Level) to emptyList()
            Button.Pan -> state.copy(page = LpPage.Mixer, fader = LpFader.Pan) to emptyList()
            Button.Device -> state.copy(page = LpPage.Mixer, fader = LpFader.Device) to emptyList()
            Button.Sends -> state.copy(
                page = LpPage.Mixer,
                fader = if (state.page == LpPage.Mixer && state.fader == LpFader.SendA) LpFader.SendB else LpFader.SendA,
            ) to emptyList()
            Button.StopClip -> state to listOf(LpAction.StopClips)
            // To the other song's block on the session page, and focus with it.
            Button.FixedLength -> jump(view, state.sceneOffset, 8)?.let { (offset, other) ->
                state.copy(page = LpPage.Session, sceneOffset = offset) to listOf(LpAction.FocusSong(other))
            } ?: (state to emptyList())
            Button.Quantise -> state to (view.seq?.let { listOf(LpAction.QuantiseClip(view.played, it.scene)) } ?: emptyList())
            // On the session and mixer pages (and any page with Shift) the
            // arrows move the view one row or column at a time, like the app's
            // grid: tracks up and down, scenes left and right.
            Button.Up -> (if (nav) state.copy(trackOffset = (state.trackOffset - 1).coerceAtLeast(0))
            else state.copy(octave = (state.octave + 1).coerceAtMost(8))) to emptyList()
            Button.Down -> (if (nav) state.copy(trackOffset = (state.trackOffset + 1).coerceAtMost(maxOffset(navRows(view, state))))
            else state.copy(octave = (state.octave - 1).coerceAtLeast(-1))) to emptyList()
            Button.Left -> (if (nav) state.copy(sceneOffset = (state.sceneOffset - 1).coerceAtLeast(0))
            else state.copy(degree = state.degree - 1)) to emptyList()
            Button.Right -> (if (nav) state.copy(sceneOffset = (state.sceneOffset + 1).coerceAtMost(maxOffset(columns(view))))
            else state.copy(degree = state.degree + 1)) to emptyList()
            Button.Play -> state to listOf(if (state.shift) LpAction.Panic else LpAction.Play)
            Button.Record -> state to listOf(LpAction.Record)
            Button.Clear -> state to if (state.shift) listOf(LpAction.Undo) else emptyList()
            Button.Duplicate -> state to if (state.shift) listOf(LpAction.Redo) else emptyList()
            else -> state to emptyList()
        }
    }

    fun release(state: LpState, control: Control): Pair<LpState, List<LpAction>> = when (control) {
        is Control.Pad -> {
            val led = LaunchpadPro.ledOf(control)
            if (led in state.performing) {
                val next = state.copy(performing = state.performing - led)
                next to performOff(next, control.row, control.col).map { aimed(it, next) }
            } else {
                val notes = state.sounding[led].orEmpty()
                // The notes the pad started, whatever the grid says now, so
                // moving the octave while it's held can't leave them playing.
                state.copy(sounding = state.sounding - led) to notes.map { LpAction.NoteOff(it) }
            }
        }
        is Control.Key -> state.copy(
            shift = if (control.button == Button.Shift) false else state.shift,
            held = state.held - control.button,
        ) to emptyList()
        else -> state to emptyList()
    }

    /** A held pad pressed harder: that note's pressure. */
    fun pressure(state: LpState, pad: Control.Pad, value: Int): List<LpAction> =
        state.sounding[LaunchpadPro.ledOf(pad)].orEmpty().map { LpAction.Pressure(it, value) }

    /** How far the view can move: until the last of [count] is on the last row or column. */
    private fun maxOffset(count: Int): Int = maxOf(0, count - 8)

    /**
     * The arrows on the sequencer page: one step at a time across, one row at
     * a time up and down. A drum machine reads down from the kick, so up
     * moves back towards it. Null for any other button.
     */
    private fun seqKey(view: LpView, state: LpState, b: Button): LpState? {
        val seq = view.seq
        val steps = if (seq == null) 0 else (seq.length + seq.grid - 1) / maxOf(1, seq.grid)
        val lastRow = drumsOf(view)?.let { maxOf(0, it.size - 8) }
        return when (b) {
            Button.Left -> state.copy(stepOffset = (state.stepOffset - 1).coerceAtLeast(0))
            Button.Right -> state.copy(stepOffset = (state.stepOffset + 1).coerceAtMost(maxOffset(steps)))
            Button.Up -> state.copy(seqRow = if (lastRow != null) (state.seqRow - 1).coerceAtLeast(0) else state.seqRow + 1)
            Button.Down -> state.copy(seqRow = if (lastRow != null) (state.seqRow + 1).coerceAtMost(lastRow) else state.seqRow - 1)
            else -> null
        }
    }
}
