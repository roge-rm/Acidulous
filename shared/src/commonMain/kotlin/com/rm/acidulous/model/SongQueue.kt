package com.rm.acidulous.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** Where a dropped song's clips stop: on the next line, or each at the end of its loop. */
enum class DropAt { NextLine, LoopEnd }

/** How the queued song starts when the playing one ends. */
@Serializable
enum class Change { Straight, Gap, Overlap }

/**
 * What happens at the change to the queued song: straight after the playing
 * song, after a gap, or over the playing song's last bars, and how the tempo
 * moves to the queued song's.
 */
@Serializable
data class ChangeSettings(
    val change: Change = Change.Straight,
    /** The gap, in beats or in bars by [gapInBars]. */
    val gap: Int = 1,
    val gapInBars: Boolean = true,
    /** Bars of the playing song's end the queued one starts over. */
    val overlapBars: Int = 4,
    /** Bars the tempo glides over, 0 to jump. */
    val glideBars: Int = 0,
    /** A change from a tapped scene ([SongQueue.jumpTo]) glides over [glideBars] too, rather than jumping. */
    val jumpGlides: Boolean = false,
) {
    companion object {
        val GAPS = listOf(1, 2, 4, 8)
        val OVERLAP_BARS = listOf(1, 2, 4, 8, 16)
        val GLIDE_BARS = listOf(0, 1, 2, 4, 8)
    }
}

/** Where the focus goes at a change: to the new song as it starts, once the old one stops sounding, or it stays till the other song is touched. */
enum class FocusAfterChange { Start, OldStops, Stays }

/**
 * The engine's scene loop and queued scene for "loop last scene" at the last
 * song's end. [queue] is the scene this queued, -1 for none. [offIn] is the
 * scene it was turned off in by hand, -1 for none: it stays off there.
 */
data class RunOutLoop(val loop: Boolean, val queue: Int = -1, val offIn: Int = -1)

/** A last scene shorter than this, all its passes, is queued from the scene before it, as the poll could miss it. */
const val RUN_OUT_SHORT_MS = 1000L

/**
 * The run-out loop for [song] playing [scene], polled. On the last scene the
 * scene loops. On the one before, a short last scene is queued with the loop
 * on: the queued scene starts first and the loop then holds it, so it can't
 * end between polls. [engineQueued] is the engine's queued scene, read
 * before [scene], [was] the last step's. A scene queued or cancelled by
 * hand, or a stop at the end, turns it off till the scene changes.
 */
fun runOutLoop(song: Song, scene: Int, engineQueued: Int, stopAtEnd: Boolean, was: RunOutLoop): RunOutLoop {
    val last = song.scenes.lastIndex
    if (last < 0 || scene !in 0..last) return RunOutLoop(false)
    if (scene == last) return RunOutLoop(true)
    if (scene != last - 1 || !lastSceneShort(song)) return RunOutLoop(false)
    if (was.offIn == scene) return was
    val ours = !stopAtEnd && if (was.queue == last) engineQueued == last else engineQueued < 0
    return if (ours) RunOutLoop(true, last) else RunOutLoop(false, offIn = scene)
}

/** The last scene's passes take under [RUN_OUT_SHORT_MS] at its fastest tempo. */
internal fun lastSceneShort(song: Song): Boolean {
    val sc = song.scenes.lastOrNull() ?: return false
    val bpm = maxOf(song.tempo, sc.tempo?.bpm ?: 0f, sc.ramp?.toBpm ?: 0f).coerceAtLeast(1f)
    val ticks = song.barsOf(sc).toLong() * song.signatureOf(sc).ticksPerBar * sc.repeat.coerceAtLeast(1)
    return ticks * 60_000f / (PPQN * bpm) < RUN_OUT_SHORT_MS
}

/**
 * A song loaded on [deck] as a working copy: it has its own editor and undo,
 * and nothing is written to its file unless asked. [name] is the song file it
 * came from.
 */
class QueuedSong internal constructor(
    val deck: Int,
    name: String,
    initial: Song,
    onChange: (song: Song, pushNow: Boolean) -> Unit,
) {
    private var shown by mutableStateOf(initial)
    val editor = SongEditor(initial) { edited, pushNow -> shown = edited; onChange(edited, pushNow) }.also { it.markSaved(initial) }
    val song: Song get() = editor.song
    /** [song] as a state, for a screen that shows it to follow its edits. */
    val observed: Song get() = shown
    var settings by mutableStateOf(ChangeSettings())
    /** The song file's name, which a rename moves. */
    var name by mutableStateOf(name)
        internal set
    /** Tells this load from any other, for a [SongDeck] made for it. */
    val id: Long = ++loads
    /** The set's row this song stands for, or null for one queued outside the set. */
    var setEntry: String? = null
        internal set
    /** Semitones the set plays it moved by. Only in the engine: the song itself isn't changed. */
    var transpose by mutableIntStateOf(0)
        internal set
    /** Song mode: a tap on one of its scenes asked for a change into it from there. See [SongQueue.jumpTo]. */
    internal var jump by mutableStateOf<Jump?>(null)
    /** An old song kept after a change: it doesn't come in at the open song's end, only from a tapped scene or its clips. */
    var parked by mutableStateOf(false)
        internal set

    private companion object {
        var loads = 0L
    }
}

/** The queued song as kept in the session: the file it came from, its change and its working copy. */
@Serializable
data class QueuedSession(
    val name: String, val settings: ChangeSettings, val song: Song, val setEntry: String? = null,
    /** The set's transpose for it, which isn't part of the song. */
    val transpose: Int = 0,
    /** An old song kept after a change, see [QueuedSong.parked]. */
    val parked: Boolean = false,
)

/** The set being played: its list, and the row of the open song (null before the first). */
class RunningSet internal constructor(list: SetList, current: String?) {
    var list by mutableStateOf(list)
        internal set
    var current by mutableStateOf(current)
        internal set
    /** The open song's place in [list], -1 if its row is gone or not yet open. */
    val position: Int get() = list.indexOf(current)
}

/** A change into the queued song at its scene with id [sceneId], when the open song's playing scene ends. */
internal data class Jump(val sceneId: String)

/** A song read while the free deck is busy, loaded once it's free. */
private class Waiting(val name: String, val song: Song, var settings: ChangeSettings, val setEntry: String?, var transpose: Int)

/** What the queue asks of the engine. [EngineDecks] in the app; a fake in tests. Decks are engine decks. */
interface DeckHost {
    /** Sends [song] to [deck], as after any edit. */
    fun sync(song: Song, deck: Int)
    /**
     * [deck]'s song plays moved by [semitones] on top of each track's own
     * transpose, drums left out: a set's transpose, never part of the song.
     * Reaches the engine with the next [sync].
     */
    fun transpose(deck: Int, semitones: Int)
    /** A song just loaded on [deck]: what it doesn't name goes back to its default. */
    fun loaded(song: Song, deck: Int)
    /** Stops [deck] and takes everything off it. */
    fun clear(deck: Int)
    /**
     * [deck] starts when [leader]'s song ends, [offsetTicks] after its end
     * (negative before it), and the tempo glides over [glideTicks], 0 to
     * jump. [leader] -1 disarms. Arming clears the last change's state.
     * With [jumpScene] 0 or more, [leader]'s song ends at the end of the
     * scene it's playing and [deck] starts at that scene instead of its first.
     */
    fun follow(deck: Int, leader: Int, offsetTicks: Long, glideTicks: Long, jumpScene: Int = -1)
    /** The change into [deck]: [STARTED] and [ENDED] bits. */
    fun followState(deck: Int): Int
    /** [deck] is stopped and its tails are done. */
    fun quiet(deck: Int): Boolean
    /** [deck] sets the tempo while it plays, the tempo gliding to its over [glideTicks], 0 to jump. Only the tempo. */
    fun lead(deck: Int, glideTicks: Long = 0)
    /** The open song is now on [deck]: the engine's side of the swap, before the open song changes. */
    fun swap(deck: Int)
    /** The engine's open deck, which the set's transport, click and recording go with. */
    fun open(deck: Int)
    /** The set's crossfader, 0 all engine deck 0 to 1 all engine deck 1. */
    fun crossfader(x: Float)
    /** [deck]'s song fader on the set mix, before the crossfader. */
    fun songFader(deck: Int, volume: Float, mute: Boolean)
    /** The deck whose perform effects run on the set's output, or -1 for each in its own master. */
    fun setPerform(deck: Int)
    /** Where [deck]'s own perform effects run: 0 its whole mix, 1-4 a group, -1 as its song says. */
    fun performTarget(deck: Int, target: Int)
    /** Clip mode's stop-all on [deck], the open song's: its clips stop on the next line. */
    fun stopClips(deck: Int)
    /** Stops [deck] where it is, its tails ringing on. */
    fun stop(deck: Int)
    /** Clip mode: launches [track]'s clip in scene [sceneId] (the engine's id) on [deck]. */
    fun launchClip(deck: Int, track: Int, sceneId: Long)
    /** Clip mode: launches scene [sceneId] on [deck]; that deck's other tracks stop. */
    fun launchScene(deck: Int, sceneId: Long)
    /** Clip mode: calls off [track]'s waiting launch on [deck]. */
    fun cancelLaunch(deck: Int, track: Int)
    /** Starts [deck] if it's stopped, joining the running clock. Not a change. */
    fun start(deck: Int)
    /** Clip mode: [deck]'s clips stop [at] the next line or the ends of their loops. Its transport runs on. */
    fun drop(deck: Int, at: DropAt)
    /** Clip mode: a clip on [deck] is playing or waiting to launch or stop. */
    fun clipsSounding(deck: Int): Boolean

    companion object {
        const val STARTED = 1
        const val ENDED = 2
    }
}

/**
 * The song queued to play after the open one. One at most: queuing another
 * replaces it. The open song is on [playingDeck] and the queued one goes on
 * the other. Main thread only, apart from the file read in [queue].
 *
 * In song mode the queued song starts by itself when the open one ends, as
 * its [ChangeSettings] say: the engine does it on the audio thread, armed
 * by [poll]. On its first tick the engine makes its deck the open one, and
 * the next [poll] does the same here: the queued song becomes the open one
 * in [main], with its undo. The old song plays out on the other deck and is
 * unloaded once it's quiet, or kept as [keepOldBars] says. A changed song that's unloaded waits in
 * [asking] for the save question; [write] saves it.
 *
 * Which engine deck is open is [playingDeck], which follows the engine's
 * open deck at each change. [DeckHost.swap] passes it on (NativeEngine's
 * copy, for the loader threads).
 *
 * Each song has a fixed place on screen, like a DJ mixer's decks: slot 0
 * on top or on the left, slot 1 below or on the right. A song stays on its
 * engine deck from load to unload and its slot follows the deck, so a change
 * only moves which one is open, and the next song goes on whichever deck is
 * free. [topDeck] is the engine deck in slot 0: once one song is left alone
 * on screen, [settle] makes its deck slot 0, so the next one comes in after it.
 * With [openOnTop] the open song takes slot 0 as soon as the old one is quiet.
 */
class SongQueue(
    private val host: DeckHost,
    private val read: (String) -> Song,
    private val io: CoroutineDispatcher,
    private val main: SongEditor? = null,
    private val write: (Song) -> Unit = {},
) {
    /** Milliseconds, for counting a kept old song's bars. */
    internal var clockMs: () -> Long = { com.rm.acidulous.util.System.nanoTime() / 1_000_000L }

    /** The engine deck the open song plays on. */
    var playingDeck by mutableIntStateOf(0)
        private set
    val freeDeck: Int get() = 1 - playingDeck

    var queued by mutableStateOf<QueuedSong?>(null)
        private set

    /**
     * Clip mode: the queued song has clips playing or waiting on its deck,
     * so it's being mixed in by hand rather than coming next. Kept by [poll].
     */
    var queuedSounding by mutableStateOf(false)
        private set

    /**
     * The song that was open before the last change, or a dropped song,
     * playing out on [freeDeck] until it's quiet. A dropped one's deck is
     * stopped once its clips have, so its tails ring out.
     */
    private class Outgoing(
        val deck: Int, val song: Song, val dirty: Boolean, val follower: Int, val dropped: Boolean = false,
        /** The old song with its editor and undo, for keeping it loaded once it's quiet. Null for a dropped song. */
        val keep: QueuedSong? = null,
    ) {
        var stopped = false
        /** The song as it is now: edits made while it plays out go to [keep]. */
        val latest: Song get() = keep?.song ?: song
        val changed: Boolean get() = keep?.editor?.dirty ?: dirty
    }
    private var outgoing by mutableStateOf<Outgoing?>(null)

    /** A dropped song is playing out: its clips are stopping or its tails ring. */
    val dropping: Boolean get() = outgoing?.dropped == true

    /** The working copy on the free deck: the queued song, or the old one playing out after a change. Null for a dropped song. */
    val otherCopy: QueuedSong? get() = queued ?: outgoing?.keep

    /** The song on the free deck: the queued one, or the one playing out. */
    val otherName: String? get() = otherCopy?.name ?: outgoing?.song?.name

    /** The song on the free deck, as the grid shows it beside the open one. A state. */
    val otherSong: Song? get() = otherCopy?.observed ?: outgoing?.song

    /**
     * The second song's block was touched last: undo, the settings windows,
     * save and rename act on [otherCopy]. A dropped song playing out has
     * nothing to edit, so those stay on the open song. Off whenever it goes.
     */
    var focusQueued by mutableStateOf(false)
        private set

    fun focus(queuedSong: Boolean) {
        focusQueued = queuedSong && (queued != null || outgoing != null)
    }

    /** The editor of the focused song: [otherCopy]'s, or [main]. */
    val focusedEditor: SongEditor? get() = if (focusQueued) otherCopy?.editor ?: main else main

    /** The [QueuedSong.id] of the last queued song that became the open one, till another song is opened. */
    var openedId by mutableLongStateOf(-1L)
        private set

    /** The open song, as screens and played notes see it. */
    val openDeck: SongDeck get() = SongDeck(this, main, SongDeck.OPEN)

    /** The song on the free deck with an editor, [otherCopy], or null with none. */
    val queuedDeck: SongDeck? get() = otherCopy?.let { SongDeck(this, main, it.id) }

    /** The focused song: the queued one's block was touched last, else the open song. */
    val focusedDeck: SongDeck get() = (if (focusQueued) queuedDeck else null) ?: openDeck

    /** The song app rack [rack] is a track of: 0-15 the open song's, 16-31 the queued one's, else null. */
    fun deckOfRack(rack: Int): SongDeck? = when (rack) {
        in 0 until SongDeck.DECK_RACKS -> openDeck
        in SongDeck.DECK_RACKS until SongDeck.DECKS * SongDeck.DECK_RACKS -> queuedDeck
        else -> null
    }

    /** [SongDeck.song] back to its deck, for a screen that kept the number. */
    fun deckOf(song: Long): SongDeck = SongDeck(this, main, song)

    /**
     * Another song was opened in [main]: a screen made for a queued song that
     * became the open one is gone. A song opened by hand leaves the set; the
     * set's own first song starts it.
     */
    fun openReplaced() {
        openedId = -1L
        val opening = setOpening
        val t = if (opening != null) set?.list?.songs?.firstOrNull { it.id == opening }?.transpose ?: 0 else 0
        if (t != openTranspose) {
            openTranspose = t
            host.transpose(playingDeck, t)
        }
        if (opening != null) {
            setOpening = null
            setWantsNext = true
        } else if (set != null) {
            leaveSet()
        }
    }

    /** Semitones the set plays the open song moved by. Only in the engine, as [QueuedSong.transpose]. */
    var openTranspose by mutableIntStateOf(0)
        private set

    /** The queued song is played moved by [semitones] from now on. */
    private fun transposeQueued(q: QueuedSong, semitones: Int) {
        if (q.transpose == semitones) return
        q.transpose = semitones
        host.transpose(q.deck, semitones)
        host.sync(q.song, q.deck)
    }

    /**
     * Plays [list] from [from]: each song in turn is opened with [open]
     * (the normal open path, true if it opened) until one does. Returns the
     * songs that didn't open; if none did, the set isn't left running.
     */
    fun playSet(list: SetList, from: SetEntry, open: (String) -> Boolean): List<String> {
        val failed = mutableListOf<String>()
        for (e in list.songs.drop(list.songs.indexOfFirst { it.id == from.id }.coerceAtLeast(0))) {
            startSet(list, e)
            if (open(e.song)) return failed
            failed += e.song
        }
        leaveSet()
        return failed
    }

    /** Song file [old] is now [new]: the running set's rows follow. */
    fun songRenamed(old: String, new: String) {
        val s = set ?: return
        if (s.list.songs.none { it.song == old }) return
        s.list = s.list.copy(songs = s.list.songs.map { if (it.song == old) it.copy(song = new) else it })
    }

    /** The free deck sets the tempo, from [handOver], until it's unloaded or becomes the open song. */
    var handedOver by mutableStateOf(false)
        private set

    /** A song is queued or one is playing out: [poll] has work to do. */
    val active: Boolean get() = queued != null || outgoing != null

    /** A song read and waiting for the free deck while the old song plays out. */
    private var waiting by mutableStateOf<Waiting?>(null)
    /** The name of the song in [waiting], for the tag. */
    val waitingName: String? get() = waiting?.name

    /** The song being read, while it is. */
    var loading by mutableStateOf<String?>(null)
        private set

    /** Unloaded songs with changes, oldest first, each waiting for "save changes?". */
    val asking = mutableStateListOf<Song>()

    /** The engine deck whose song is in slot 0 (A, top or left); the other deck's is in slot 1. */
    var topDeck by mutableIntStateOf(0)
        private set

    /**
     * What happens to the old song once it has played out after a change:
     * 0 it unloads, -1 it's kept loaded till it's unloaded by hand, more
     * than 0 it's kept for that many bars, then unloads. A dropped song
     * always unloads.
     */
    var keepOldBars = 0
        set(v) {
            if (field == v) return
            field = v
            if (queued?.parked == true) startKeptCount()
        }

    /** Once the old song stops sounding, the open song moves to slot 0, so the playing song is always A. */
    var openOnTop = false

    /** Where the focus goes at a change. */
    var focusAfterChange = FocusAfterChange.Start

    /** Bars a kept old song has been left alone, or -1 when it isn't counting. See [keepOldBars]. */
    private var keptBars = -1f
    private var keptMark = 0L

    /** The screen slot of engine deck [deck]'s song. */
    fun slotOf(deck: Int): Int = if (deck == topDeck) 0 else 1

    /** The engine deck in screen slot [slot]. */
    fun deckIn(slot: Int): Int = if (slot == 0) topDeck else 1 - topDeck

    /**
     * The crossfader, 0 all slot 0's song (A, left) to 1 all slot 1's (B,
     * right). Songs keep their slots through a change, so it doesn't move.
     */
    var crossfader by mutableFloatStateOf(0.5f)
        private set

    /** [crossfader] as the engine has it, 0 all engine deck 0 to 1 all deck 1. */
    private val engineCrossfader: Float get() = if (topDeck == 0) crossfader else 1f - crossfader

    /** [crossfader] as 0 all the open song to 1 all the other, for screens laid out open song first. */
    val crossfaderToOther: Float get() = if (slotOf(playingDeck) == 0) crossfader else 1f - crossfader

    /** Moves the crossfader to [x], 0 the open song to 1 the other. */
    fun moveCrossfaderToOther(x: Float) = moveCrossfader(if (slotOf(playingDeck) == 0) x else 1f - x)

    /** The name of the song in screen slot [slot]: [openName] for the open song's, else the queued or outgoing one, or null. */
    fun nameIn(slot: Int, openName: String): String? = if (deckIn(slot) == playingDeck) openName else otherName

    /**
     * One song is left alone on screen: it becomes slot 0 whichever deck
     * it's on, so the next song queued comes in after it. The crossfader's
     * ends swap with the slots and the engine's value stays, so nothing
     * sounds different. Does nothing while a second song is loaded or on
     * its way.
     */
    fun settle() {
        if (topDeck == playingDeck || otherName != null || loading != null || waiting != null) return
        topDeck = playingDeck
        crossfader = 1f - crossfader
        // A hardware fader stays where it was, now at the other end's meaning.
        pickup = true
    }

    /**
     * With [openOnTop], the open song moves to slot 0 once the old one is
     * quiet. The crossfader's ends swap with the slots and the engine's value
     * stays, as in [settle].
     */
    private fun openToTop() {
        if (!openOnTop || topDeck == playingDeck) return
        topDeck = playingDeck
        crossfader = 1f - crossfader
        pickup = true
    }

    /** Counts queues and unloads, so a read that finishes after a newer one is dropped. */
    private var asked = 0

    /** Two songs are loaded: one queued or playing out beside the open one. */
    val twoSongs: Boolean get() = otherSong != null

    /**
     * Each engine deck's song fader. A song keeps its own through a change,
     * since it stays on its deck; a deck that's emptied goes back to unity.
     */
    val faders = mutableStateListOf(SongFader(), SongFader())

    /**
     * The crossfader shows: two songs are loaded, or one is left and the
     * crossfader turns it down. Moved to the centre or past it, it hides.
     * Within [CENTRE_NEAR] of the centre counts as the centre.
     */
    val showsCrossfader: Boolean get() = twoSongs || crossfaderToOther > 0.5f + CENTRE_NEAR

    /** When a mapped controller last moved the crossfader, for [autoShows]. */
    var controllerMoved by mutableStateOf<kotlin.time.TimeMark?>(null)
        private set

    /**
     * With auto-hide on, whether the crossfader shows (given [showsCrossfader]): two songs
     * are [playing], a change is queued or running, the one song left is turned down, or
     * a controller moved it within [recent].
     */
    fun autoShows(playing: Boolean, recent: Boolean): Boolean =
        crossfaderInUse(twoSongs, playing, queued != null || otherName != null || loading != null || waiting != null, crossfaderToOther > 0.5f + CENTRE_NEAR, recent)

    /** The song strips show: the crossfader does, or the open song's fader was left off unity. */
    val showsSongStrips: Boolean get() = showsCrossfader || faders[playingDeck] != SongFader()

    fun moveFader(deck: Int, fader: SongFader) {
        if (deck !in 0..1) return
        faders[deck] = fader.copy(volume = fader.volume.coerceIn(0f, EngineParams.VOLUME_MAX))
        host.songFader(deck, faders[deck].volume, fader.mute)
    }

    /** Where the perform effects run while two songs are loaded. With one, the song's own target says. */
    var performTarget by mutableStateOf(PerformTarget())
        private set

    /** The deck whose perform effects stand in for the set's: the one they're played from, so they record into its clips. */
    private var performHost = -1

    /** What "on all" steps through now, empty with one song. */
    fun performTargets(): List<PerformTarget> {
        if (!twoSongs) return emptyList()
        return performTargets(playingDeck, main?.song?.master?.groups?.size ?: 0, otherSong?.master?.groups?.size ?: 0)
    }

    /**
     * The song the perform pages reach when played from app deck [played]
     * (0 the open song, 1 the other): its effects get the held controls and
     * its settings (stop length, echo and the rest) are the ones shown. The
     * played song's own, unless two songs are loaded and the target is a song
     * or one of its groups.
     */
    fun performDeckFor(played: Int): Int {
        val t = performTarget
        return if (!twoSongs || t.onSet || played < 0) played else if (t.deck == playingDeck) 0 else 1
    }

    /** The song whose perform settings show when played from [played]: see [performDeckFor]. */
    fun performSongFor(played: Int, playedSong: Song): Song = when (performDeckFor(played)) {
        played -> playedSong
        0 -> main?.song ?: playedSong
        else -> otherSong ?: playedSong
    }

    /** The editor those settings change in, null for a dropped song playing out, which can't be edited. */
    fun performEditorFor(played: Int, playedEditor: SongEditor): SongEditor? = when (performDeckFor(played)) {
        played -> playedEditor
        0 -> main
        else -> otherCopy?.editor
    }

    /** "on all": the next place the perform effects run. */
    fun nextPerformTarget() {
        val all = performTargets()
        if (all.isEmpty()) return
        performTarget = all[(all.indexOf(performTarget) + 1) % all.size]
        applyPerform()
    }

    /** The perform effects are played from the song on [deck]: on the set, it's that deck's that run. */
    fun performVia(deck: Int) {
        if (deck !in 0..1 || deck == performHost) return
        performHost = deck
        if (performTarget.onSet) applyPerform()
    }

    /** Sends where the perform effects run to the engine, falling back to the set if the target is gone. */
    private fun applyPerform() {
        val all = performTargets()
        if (all.isEmpty()) {
            performTarget = PerformTarget()
            performHost = -1
            host.setPerform(-1)
            host.performTarget(0, -1)
            host.performTarget(1, -1)
            return
        }
        if (performTarget !in all) performTarget = PerformTarget()
        val t = performTarget
        host.setPerform(if (t.onSet) performHost.takeIf { it in 0..1 } ?: playingDeck else -1)
        for (d in 0..1) host.performTarget(d, if (d == t.deck) t.group else 0)
    }

    /** [deck] was emptied: its fader goes back to unity and the perform effects leave it. */
    private fun deckEmptied(deck: Int) {
        if (faders[deck] != SongFader()) moveFader(deck, SongFader())
        if (performHost == deck) performHost = -1
    }

    /** The set's mix for the session, by song: the crossfader is kept as 0 the open song to 1 the other. */
    fun mixSession(): SetMixSession = SetMixSession(
        crossfaderToOther, faders[playingDeck], faders[freeDeck],
        when { performTarget.onSet -> -1; performTarget.deck == playingDeck -> 0; else -> 1 }, performTarget.group,
    )

    /** The set's mix from the last session, after the queued song came back with [restore]. */
    fun restoreMix(s: SetMixSession) {
        val x = s.crossfader.coerceIn(0f, 1f)
        moveCrossfaderAlone(if (slotOf(playingDeck) == 0) x else 1f - x)
        moveFader(playingDeck, s.faderA)
        moveFader(freeDeck, if (twoSongs) s.faderB else SongFader())
        performTarget = when (s.performSong) {
            0 -> PerformTarget(playingDeck, s.performGroup)
            1 -> PerformTarget(freeDeck, s.performGroup)
            else -> PerformTarget()
        }
        applyPerform()
    }

    /** What the engine was last armed with, so [poll] sends a change only. */
    private data class Armed(val leader: Int, val offset: Long, val glide: Long, val jump: Int)
    private var armed: Armed? = null

    /** Song mode: the queued song's scene a change is waiting to start at, or -1. See [jumpTo]. */
    val jumpScene: Int get() = queued?.let { jumpIndex(it) } ?: -1

    /** Where [q]'s jump starts now, edits to its song included, or -1. */
    private fun jumpIndex(q: QueuedSong): Int {
        val id = q.jump?.sceneId ?: return -1
        return q.song.scenes.indexOfFirst { it.id == id }
    }

    /**
     * Song mode: a tap on the queued song's scene [scene]. The open song
     * ends with the scene it's playing and the queued one comes in at
     * [scene], straight, after a gap or over its last bars as its change
     * setting says, at its own tempo from its first tick, or gliding to it
     * with [ChangeSettings.jumpGlides]. The same scene again calls it off.
     * Armed by [poll]. Once the open song has ended a jump can only move to
     * another scene, and a change at the song's end can't become one.
     */
    fun jumpTo(scene: Int) {
        val q = queued ?: return
        val id = q.song.scenes.getOrNull(scene)?.id ?: return
        val state = host.followState(q.deck)
        if (state != 0) {
            val a = armed
            if (state != DeckHost.ENDED || a == null || a.jump < 0 || q.jump == null || q.jump?.sceneId == id) return
            q.jump = Jump(id)
            return
        }
        q.jump = if (q.jump?.sceneId == id) null else Jump(id)
    }

    /**
     * Reads song [name] off the main thread and loads it on the free deck,
     * replacing whatever was queued (if that had changes they wait in
     * [asking]). A failure if it couldn't be read, null if a newer queue or
     * an unload came in while it was being read.
     */
    suspend fun queue(name: String): Result<QueuedSong?> = queue(name, ChangeSettings(), null, 0)

    /**
     * [queue] with the change into it, the set's row it stands for and the
     * semitones the set plays it moved by.
     */
    private suspend fun queue(name: String, settings: ChangeSettings, setEntry: String?, transpose: Int): Result<QueuedSong?> {
        val mine = ++asked
        loading = name
        // A song waiting for the free deck is replaced, so it never loads.
        waiting = null
        val song = runCatching { withContext(io) { read(name) } }
        if (mine != asked) return Result.success(null)
        loading = null
        val loaded = song.getOrElse { return Result.failure(it) }
        // The free deck is still playing the old song out: this one loads once it's gone.
        if (outgoing != null) {
            waiting = Waiting(name, loaded, settings, setEntry, transpose)
            return Result.success(null)
        }
        return Result.success(load(name, loaded, settings, setEntry, transpose))
    }

    /** The set being played, or null. */
    var set by mutableStateOf<RunningSet?>(null)
        private set

    /** The set wants its next song queued: [queueSetNext] does it. */
    var setWantsNext by mutableStateOf(false)
        private set

    /** The row whose song the set is opening, till [openReplaced] says it's open. */
    private var setOpening: String? = null

    /**
     * Starts playing [list] from [from]: call just before opening its song
     * through the normal open path. Once it's open the next row queues.
     */
    fun startSet(list: SetList, from: SetEntry) {
        set = RunningSet(list, from.id)
        setOpening = from.id
        setWantsNext = false
        queued?.setEntry = null
    }

    /** Stops following the set. What's queued stays, as if queued by hand. */
    fun leaveSet() {
        set = null
        setOpening = null
        setWantsNext = false
        queued?.setEntry = null
    }

    /** The set's song on its way: the queued one, or one read and waiting. */
    private val setComing: String? get() = queued?.setEntry ?: waiting?.setEntry

    /**
     * The row the set plays next: the one the queued song stands for, else
     * the row after the open song's. Null with no set or at its end.
     */
    val setNext: SetEntry? get() {
        val s = set ?: return null
        setComing?.let { id -> s.list.songs.firstOrNull { it.id == id }?.let { return it } }
        return s.list.songs.getOrNull(s.position + 1)
    }

    /**
     * Queues the row after the open song's. A song that can't be read is
     * skipped for the one after it.
     */
    suspend fun queueSetNext() {
        setWantsNext = false
        val s = set ?: return
        var i = s.position + 1
        while (set === s && i < s.list.songs.size) {
            val e = s.list.songs[i]
            if (queue(e.song, e.change, e.id, e.transpose).isSuccess) return
            i++
        }
    }

    /**
     * Queues [name] by hand while a set runs. With [skip] it takes the place
     * of the set's next song, which is skipped; without, the set comes back
     * to that song after it.
     */
    suspend fun queueByHand(name: String, skip: Boolean): Result<QueuedSong?> {
        val entry = if (skip) setNext?.id else null
        setWantsNext = false
        return queue(name, ChangeSettings(), entry, 0)
    }

    /**
     * The running set's list was edited (only rows after the open song's).
     * If the set's queued song is no longer the next row, the new next row
     * replaces it, unless its deck is sounding: then it stays, and the set
     * comes back to the list after it. A song added after the last one queues.
     */
    fun setEdited(list: SetList) {
        val s = set ?: return
        s.list = list
        val next = list.songs.getOrNull(s.position + 1)
        val q = queued
        val w = waiting
        when {
            q != null && q.setEntry != null -> when {
                next != null && q.setEntry == next.id -> {
                    q.settings = next.change
                    transposeQueued(q, next.transpose)
                }
                !host.quiet(q.deck) || host.followState(q.deck) != 0 -> q.setEntry = null
                next != null -> setWantsNext = true
                else -> unload()
            }
            w != null && w.setEntry != null -> if (next != null && w.setEntry == next.id) {
                w.settings = next.change
                w.transpose = next.transpose
            } else {
                waiting = null
                setWantsNext = next != null
            }
            q?.parked == true && w == null && loading == null && setOpening == null -> if (next != null) {
                unload()
                setWantsNext = true
            }
            q == null && w == null && loading == null && setOpening == null -> setWantsNext = next != null
        }
    }

    /** What [restoreSet] takes back, or null with no set. */
    fun setSession(): SetSession? = set?.let { SetSession(it.list, it.current, openTranspose) }

    /** The set from the last session, if none is running. Its queued song comes back with [restore]. */
    fun restoreSet(s: SetSession) {
        if (set != null) return
        set = RunningSet(s.list, s.current)
        if (s.transpose != openTranspose) {
            openTranspose = s.transpose
            host.transpose(playingDeck, s.transpose)
            main?.let { host.sync(it.song, playingDeck) }
        }
        if (queued == null && waiting == null && loading == null) setWantsNext = true
    }

    /**
     * The queued song from the last session, with its settings and edits,
     * if nothing is queued yet. [baseline] is what's on file under its name,
     * for telling whether it has changes.
     */
    fun restore(s: QueuedSession, baseline: Song?): QueuedSong? {
        if (queued != null || loading != null || outgoing != null) return null
        asked++
        val q = load(s.name, s.song, s.settings, s.setEntry, s.transpose)
        if (baseline != null) q.editor.markSaved(baseline) else q.editor.markUnsaved()
        q.parked = s.parked
        if (q.parked) startKeptCount()
        return q
    }

    /** What [restore] takes back, or null with nothing queued. */
    fun session(): QueuedSession? = queued?.let { QueuedSession(it.name, it.settings, it.song, it.setEntry, it.transpose, it.parked) }
        ?: waiting?.let { QueuedSession(it.name, it.settings, it.song, it.setEntry, it.transpose) }

    /** The songs waiting for "save changes?", the one playing out included if it changed, for keeping across a quit. */
    fun questions(): List<Song> = asking.toList() + listOfNotNull(outgoing?.takeIf { it.changed }?.latest)

    /** Questions left from the last session, asked again. Only into a fresh queue, so a queue that outlived its screen isn't asked twice. */
    fun restoreQuestions(songs: List<Song>) {
        if (asking.isNotEmpty() || outgoing != null) return
        asking += songs
    }

    /** Puts [loaded] on the free deck as the queued song, replacing what was there, played moved by [transpose]. */
    private fun load(
        name: String, loaded: Song, settings: ChangeSettings = ChangeSettings(), setEntry: String? = null, transpose: Int = 0,
    ): QueuedSong {
        val deck = freeDeck
        queued?.let { dropAsking(it) }
        val q = workingCopy(deck, name, loaded)
        q.settings = settings
        q.setEntry = setEntry
        q.transpose = transpose
        host.transpose(deck, transpose)
        host.sync(loaded, deck)
        host.loaded(loaded, deck)
        queued = q
        focusQueued = false
        applyPerform()
        return q
    }

    /**
     * [loaded] as a working copy on [deck], its edits sent there. With
     * [from], it takes over that editor's song, undo and saved state first,
     * without sending them, as they're on the deck already.
     */
    private fun workingCopy(deck: Int, name: String, loaded: Song, from: SongEditor? = null): QueuedSong {
        var lastPushMs = 0L
        var sends = from == null
        val q = QueuedSong(deck, name, loaded) { edited, pushNow ->
            // As the open song: taps push at once, gestures at about 15 Hz.
            val now = com.rm.acidulous.util.System.nanoTime() / 1_000_000L
            if (sends && (pushNow || now - lastPushMs >= 66)) {
                host.sync(edited, deck)
                lastPushMs = now
            }
        }
        if (from != null) q.editor.adopt(from)
        sends = true
        return q
    }

    /**
     * Throws the queued song away, and any being read. Its file is left as
     * it was; if it had changes they wait in [asking].
     */
    fun unload() {
        asked++
        loading = null
        waiting = null
        val q = queued ?: return
        queued = null
        dropAsking(q)
    }

    /** Stops the song playing out and unloads it now, asking about its changes. */
    fun unloadPlayingOut() {
        val o = outgoing ?: return
        host.stop(o.deck)
        finishOutgoing()
    }

    /** [drop], and a changed song waits in [asking]. */
    private fun dropAsking(q: QueuedSong) {
        drop(q)
        if (q.editor.dirty) asking += q.song
    }

    /** Takes [q] off its deck, and gives the tempo back if a change into it had started. */
    private fun drop(q: QueuedSong) {
        val started = host.followState(q.deck) and DeckHost.STARTED != 0
        host.follow(q.deck, -1, 0, 0)
        armed = null
        if (started || handedOver) host.lead(playingDeck)
        // A change that started made it the engine's open deck.
        if (started) host.open(playingDeck)
        handedOver = false
        focusQueued = false
        host.transpose(q.deck, 0)
        host.clear(q.deck)
        deckEmptied(q.deck)
        applyPerform()
    }

    /** Sends the queued song again, for an engine that was restarted. */
    fun resync() {
        outgoingDone()
        host.crossfader(engineCrossfader)
        for (d in 0..1) host.songFader(d, faders[d].volume, faders[d].mute)
        applyPerform()
        host.open(playingDeck)
        val q = queued ?: return
        host.sync(q.song, q.deck)
        host.loaded(q.song, q.deck)
        armed = null
        if (handedOver) host.lead(q.deck)
    }

    fun moveCrossfader(x: Float) {
        crossfader = x.coerceIn(0f, 1f)
        host.crossfader(engineCrossfader)
    }

    /**
     * Set when the crossfader moved without the controller (a [settle], the
     * centring after a change, a restored session), so a mapped hardware
     * fader no longer matches it. Its CCs are then ignored until it reaches or
     * crosses the crossfader, and it takes over from there.
     */
    private var pickup = false
    /** The last value a mapped controller sent while [pickup] was waiting. */
    private var pickupLast: Float? = null

    /** The crossfader from a mapped MIDI controller, [x] 0 slot 0's song to 1 slot 1's, with [pickup]. */
    fun controlCrossfader(x: Float) {
        val to = x.coerceIn(0f, 1f)
        if (pickup) {
            val prev = pickupLast
            pickupLast = to
            val near = kotlin.math.abs(to - crossfader) <= PICKUP_NEAR
            val crossed = prev != null && (prev - crossfader) * (to - crossfader) <= 0f
            if (!near && !crossed) return
            pickup = false
            pickupLast = null
        }
        moveCrossfader(to)
        controllerMoved = kotlin.time.TimeSource.Monotonic.markNow()
    }

    /** The crossfader from a controller that sends the open song first (Launchpad, Exquis). */
    fun controlCrossfaderToOther(x: Float) {
        moveCrossfaderToOther(x)
        controllerMoved = kotlin.time.TimeSource.Monotonic.markNow()
    }

    /** Engages [pickup] for a move the controller didn't make. */
    private fun moveCrossfaderAlone(x: Float) {
        moveCrossfader(x)
        pickup = true
        pickupLast = null
    }

    /**
     * The set was stopped: a change not yet done is off, and is armed again
     * on the next [poll], and a [jumpTo] is called off. A song playing out
     * stops and unloads.
     */
    fun stopped() {
        armed = null
        queued?.jump = null
        if (outgoing == null) return
        outgoingDone()
        host.lead(playingDeck)
    }

    /** Clip mode's stop-all: both songs' clips stop on the next line, and a song playing out stops too. */
    fun stopAllClips() {
        host.stopClips(playingDeck)
        queued?.let { host.stopClips(it.deck) }
        outgoing?.let { host.stop(it.deck) }
    }

    /**
     * Clip mode: launches a clip of the song on the free deck, starting that
     * deck on the running clock if it's stopped. No change is armed, and the
     * queued song gets the focus.
     */
    fun launchClip(track: Int, sceneId: Long) {
        if (otherSong == null) return
        focus(true)
        host.launchClip(freeDeck, track, sceneId)
        host.start(freeDeck)
    }

    /** Clip mode: [launchClip] for a whole scene. Only the free deck's other tracks stop. */
    fun launchScene(sceneId: Long) {
        if (otherSong == null) return
        focus(true)
        host.launchScene(freeDeck, sceneId)
        host.start(freeDeck)
    }

    fun cancelLaunch(track: Int) {
        if (otherSong != null) host.cancelLaunch(freeDeck, track)
    }

    /**
     * Clip mode: drops the queued song ([queuedSong]) or the open one. Its
     * clips stop [at] the next line or the ends of their loops, its deck
     * stops once they have and its tails ring out, then it unloads (a
     * changed song waits in [asking]) and a [waiting] song loads in its
     * place. Dropping the open song makes the queued one the open song
     * first, as a change does: the tempo lead moves with it. Needs a queued song.
     */
    fun drop(queuedSong: Boolean, at: DropAt) {
        val q = queued ?: return
        val deck: Int
        if (queuedSong) {
            host.follow(q.deck, -1, 0, 0)
            armed = null
            if (handedOver) host.lead(playingDeck)
            handedOver = false
            focusQueued = false
            queued = null
            deck = q.deck
            outgoing = Outgoing(q.deck, q.song, q.editor.dirty, follower = q.deck, dropped = true)
        } else {
            deck = playingDeck
            complete()
            focusQueued = false
            val o = outgoing ?: return
            outgoing = Outgoing(o.deck, o.latest, o.changed, o.follower, dropped = true)
        }
        host.drop(deck, at)
    }

    /** The queued song's deck sets the tempo from now on: a jump to its own, or a glide over [glideBars] of its bars. */
    fun handOver(glideBars: Int = 0) {
        val q = queued ?: return
        handedOver = true
        host.lead(freeDeck, glideTicks(q.song, ChangeSettings(glideBars = glideBars)))
    }

    /** Writes the queued song, or the one playing out, to its file. */
    fun saveQueued() {
        val q = otherCopy ?: return
        write(q.song)
        q.editor.markSaved(q.song)
    }

    /** [otherCopy]'s file was renamed to [name], with [renamed] the song as written. */
    fun renamedQueued(renamed: Song) {
        val q = otherCopy ?: return
        q.editor.rename(renamed.name)
        q.editor.markSaved(renamed)
        q.name = renamed.name
    }

    /**
     * Arms the change for [playing], the open song, and finishes one that's
     * done. Call often, about ten times a second. In [clipMode] no change is
     * armed: the songs are mixed by hand. [playingScene] is the open song's
     * scene the engine plays now, which a jump ends with and counts its gap
     * or overlap in, -1 if not known. [running] is whether the set plays,
     * for a kept old song's bars.
     */
    fun poll(playing: Song, clipMode: Boolean = false, playingScene: Int = -1, running: Boolean = true) {
        outgoing?.let {
            if (it.dropped && !it.stopped && !host.clipsSounding(it.deck)) {
                host.stop(it.deck)
                it.stopped = true
            } else if (host.quiet(it.deck)) {
                outgoingDone()
            }
        }
        val q = queued
        val sounding = q != null && clipMode && host.clipsSounding(q.deck)
        if (queuedSounding != sounding) queuedSounding = sounding
        if (q == null) return
        val state = host.followState(q.deck)
        if (state and DeckHost.STARTED != 0) {
            complete()
            return
        }
        // In a gap the change runs on what it was armed with, but a jump can move to another scene.
        if (state != 0) {
            val a = armed ?: return
            val to = jumpIndex(q)
            if (state == DeckHost.ENDED && a.jump >= 0 && to >= 0 && to != a.jump) {
                val want = a.copy(glide = jumpGlide(q, to), jump = to)
                host.follow(q.deck, want.leader, want.offset, want.glide, want.jump)
                armed = want
            }
            return
        }
        if (q.parked) countKept(q, playing, running && !sounding)
        if (queued !== q) return
        if (clipMode || (q.parked && q.jump == null)) {
            if (armed != null) {
                host.follow(q.deck, -1, 0, 0)
                armed = null
            }
            return
        }
        val to = jumpIndex(q)
        // A jump to a scene since deleted is off.
        if (to < 0 && q.jump != null) q.jump = null
        val want = if (to >= 0) {
            // Armed, the engine holds the open song in its playing scene, so
            // that's the scene it ends with. A tap just before a scene's end
            // can land in the next one: counted again in its bars on the next poll.
            val sig = playing.scenes.getOrNull(playingScene)?.let { playing.signatureOf(it) } ?: playing.signature
            Armed(playingDeck, offsetTicks(sig, q.settings), jumpGlide(q, to), to)
        } else {
            Armed(playingDeck, offsetTicks(playing, q.settings), glideTicks(q.song, q.settings), -1)
        }
        if (want != armed) {
            host.follow(q.deck, want.leader, want.offset, want.glide, want.jump)
            armed = want
        }
    }

    private fun jumpGlide(q: QueuedSong, scene: Int): Long = if (q.settings.jumpGlides) glideTicks(q.song, q.settings, scene) else 0L

    /**
     * The queued song becomes the open one, as the engine's open deck did
     * on its first tick: the decks swap roles and [main] takes over its
     * song and undo. The old song plays out until [finishOutgoing]. Both
     * songs stay on their decks, so the crossfader doesn't move.
     */
    fun complete() {
        val q = queued ?: return
        val old = main?.song ?: q.song
        val oldDirty = main?.dirty == true
        val oldDeck = playingDeck
        val oldFocused = !focusQueued
        // The old song's editor, kept with its undo in case the old song stays loaded.
        val keep = main?.let { workingCopy(oldDeck, old.name, old, it) }
        keep?.transpose = openTranspose
        queued = null
        armed = null
        q.jump = null
        focusQueued = false
        handedOver = false
        // The change stays armed until the old song is unloaded: the engine plays it to its end rather than looping.
        host.swap(q.deck)
        playingDeck = q.deck
        host.open(q.deck)
        host.lead(q.deck)
        main?.adopt(q.editor)
        openedId = q.id
        openTranspose = q.transpose
        set?.let { s ->
            q.setEntry?.takeIf { s.list.indexOf(it) >= 0 }?.let { s.current = it }
            setWantsNext = true
        }
        outgoing = Outgoing(oldDeck, old, oldDirty, q.deck, keep = keep)
        // Focus on the old song stays while it plays out, as a touch on its block would leave it.
        if (focusAfterChange != FocusAfterChange.Start && oldFocused) focusQueued = true
        applyPerform()
    }

    /**
     * The song that played out is quiet: kept loaded as [keepOldBars] says,
     * else unloaded. A song waiting for its deck, or a dropped one, unloads it.
     */
    private fun outgoingDone() {
        val o = outgoing ?: return
        val k = o.keep
        if (keepOldBars == 0 || o.dropped || k == null || queued != null || waiting != null) {
            finishOutgoing()
            return
        }
        outgoing = null
        host.follow(o.follower, -1, 0, 0)
        host.follow(o.deck, -1, 0, 0)
        armed = null
        k.parked = true
        queued = k
        if (focusAfterChange == FocusAfterChange.OldStops) focusQueued = false
        startKeptCount()
        openToTop()
        applyPerform()
    }

    /** Starts counting bars for the parked song, if [keepOldBars] is more than 0. */
    private fun startKeptCount() {
        keptBars = if (keepOldBars > 0) 0f else -1f
        keptMark = clockMs()
    }

    /**
     * A kept old song's bars go by at [playing]'s tempo while the set
     * runs ([counting]); after [keepOldBars] it unloads. Launching its
     * clips or tapping one of its scenes stops the count for good.
     */
    private fun countKept(q: QueuedSong, playing: Song, counting: Boolean) {
        val now = clockMs()
        val ms = now - keptMark
        keptMark = now
        if (keptBars < 0f) return
        if (q.jump != null || queuedSounding) {
            keptBars = -1f
            return
        }
        if (!counting) return
        keptBars += ms * playing.tempo.coerceAtLeast(1f) / 60_000f * PPQN / playing.signature.ticksPerBar
        if (keptBars >= keepOldBars) {
            keptBars = -1f
            queued = null
            dropAsking(q)
        }
    }

    /**
     * The song that played out is unloaded, and asked about if it changed.
     * With only one song left the crossfader goes back to the centre if
     * that doesn't change the open song's level (it's at unity from the
     * centre to its own deck's end), or changes it by a hair, within
     * [CENTRE_NEAR] of the centre.
     */
    private fun finishOutgoing() {
        val o = outgoing ?: return
        outgoing = null
        if (queued == null) focusQueued = false
        host.follow(o.follower, -1, 0, 0)
        host.transpose(o.deck, 0)
        host.clear(o.deck)
        deckEmptied(o.deck)
        applyPerform()
        openToTop()
        val toOther = crossfaderToOther
        if (toOther != 0.5f && toOther <= 0.5f + CENTRE_NEAR) moveCrossfaderAlone(0.5f)
        if (o.changed) asking += o.latest
        waiting?.let { w ->
            waiting = null
            load(w.name, w.song, w.settings, w.setEntry, w.transpose)
        }
    }

    /** The answer to the first question in [asking]: save writes the song to its file, don't save leaves it. */
    fun answer(save: Boolean) {
        val song = asking.removeFirstOrNull() ?: return
        if (save) write(song)
    }

    companion object {
        /** Where the queued song starts against the open one's end, in ticks: after it for a gap, before for an overlap. */
        fun offsetTicks(playing: Song, s: ChangeSettings): Long {
            val last = playing.scenes.lastOrNull()
            return offsetTicks(if (last != null) playing.signatureOf(last) else playing.signature, s)
        }

        /** [offsetTicks] against an end in bars of [sig]. */
        fun offsetTicks(sig: Signature, s: ChangeSettings): Long {
            val bar = sig.ticksPerBar.toLong()
            return when (s.change) {
                Change.Straight -> 0L
                Change.Gap -> s.gap * (if (s.gapInBars) bar else (bar / sig.beats.coerceAtLeast(1)).coerceAtLeast(1))
                Change.Overlap -> -s.overlapBars * bar
            }
        }

        /** The tempo glide in ticks, in the bars of the incoming song's scene [from], its first by default. */
        fun glideTicks(incoming: Song, s: ChangeSettings, from: Int = 0): Long {
            val first = incoming.scenes.getOrNull(from) ?: incoming.scenes.firstOrNull()
            val sig = if (first != null) incoming.signatureOf(first) else incoming.signature
            return s.glideBars * sig.ticksPerBar.toLong()
        }

        /**
         * How far from the centre a crossfader left by hand still counts as
         * centred: a few pixels' drag, under 0.3 dB on the song turned down.
         */
        const val CENTRE_NEAR = 0.02f

        /** How long the crossfader stays after a controller moves it, with auto-hide on. */
        const val RECENT_MS = 3000L

        /**
         * The auto-hide rule: two songs [playing], a change [pending], the only song left
         * turned down ([soleDown]), or a controller move [recent].
         */
        fun crossfaderInUse(twoSongs: Boolean, playing: Boolean, pending: Boolean, soleDown: Boolean, recent: Boolean): Boolean =
            (twoSongs && playing) || pending || (!twoSongs && soleDown) || recent

        /** How close a controller's value has to come to the crossfader to pick it up: two CC steps. */
        const val PICKUP_NEAR = 2f / 127f
    }
}
