package com.rm.acidulous.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** How the queued song starts when the playing one ends. */
enum class Change { Straight, Gap, Overlap }

/**
 * What happens at the change to the queued song: straight after the playing
 * song, after a gap, or over the playing song's last bars, and how the tempo
 * moves to the queued song's.
 */
data class ChangeSettings(
    val change: Change = Change.Straight,
    /** The gap, in beats or in bars by [gapInBars]. */
    val gap: Int = 1,
    val gapInBars: Boolean = true,
    /** Bars of the playing song's end the queued one starts over. */
    val overlapBars: Int = 4,
    /** Bars the tempo glides over, 0 to jump. */
    val glideBars: Int = 0,
) {
    companion object {
        val GAPS = listOf(1, 2, 4, 8)
        val OVERLAP_BARS = listOf(1, 2, 4, 8, 16)
        val GLIDE_BARS = listOf(0, 1, 2, 4, 8)
    }
}

/**
 * A song loaded on [deck] as a working copy: it has its own editor and undo,
 * and nothing is written to its file unless asked. [name] is the song file it
 * came from.
 */
class QueuedSong internal constructor(
    val deck: Int,
    val name: String,
    initial: Song,
    onChange: (song: Song, pushNow: Boolean) -> Unit,
) {
    val editor = SongEditor(initial, onChange).also { it.markSaved(initial) }
    val song: Song get() = editor.song
    var settings by mutableStateOf(ChangeSettings())
}

/** What the queue asks of the engine. [EngineDecks] in the app; a fake in tests. Decks are engine decks. */
interface DeckHost {
    /** Sends [song] to [deck], as after any edit. */
    fun sync(song: Song, deck: Int)
    /** A song just loaded on [deck]: what it doesn't name goes back to its default. */
    fun loaded(song: Song, deck: Int)
    /** Stops [deck] and takes everything off it. */
    fun clear(deck: Int)
    /**
     * [deck] starts when [leader]'s song ends, [offsetTicks] after its end
     * (negative before it), and the tempo glides over [glideTicks], 0 to
     * jump. [leader] -1 disarms. Arming clears the last change's state.
     */
    fun follow(deck: Int, leader: Int, offsetTicks: Long, glideTicks: Long)
    /** The change into [deck]: [STARTED] and [ENDED] bits. */
    fun followState(deck: Int): Int
    /** [deck] is stopped and its tails are done. */
    fun quiet(deck: Int): Boolean
    /** [deck] sets the tempo while it plays. */
    fun lead(deck: Int)
    /** The open song is now on [deck]: the engine's side of the swap, before the open song changes. */
    fun swap(deck: Int)
    /** The set's crossfader, 0 the open song to 1 the queued one. */
    fun crossfader(x: Float)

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
 * by [poll]. Once the open song has ended and its tails are done, the
 * queued song becomes the open one in [main], with its undo, and the old
 * one is unloaded. A changed song that's unloaded waits in [asking] for
 * the save question; [write] saves it.
 */
class SongQueue(
    private val host: DeckHost,
    private val read: (String) -> Song,
    private val io: CoroutineDispatcher,
    private val main: SongEditor? = null,
    private val write: (Song) -> Unit = {},
) {
    /** The engine deck the open song plays on. */
    var playingDeck by mutableIntStateOf(0)
        private set
    val freeDeck: Int get() = 1 - playingDeck

    var queued by mutableStateOf<QueuedSong?>(null)
        private set

    /** The song being read, while it is. */
    var loading by mutableStateOf<String?>(null)
        private set

    /** Unloaded songs with changes, oldest first, each waiting for "save changes?". */
    val asking = mutableStateListOf<Song>()

    /**
     * The crossfader, 0 the open song (A, left) to 1 the queued one (B,
     * right). Kept across a swap so the sound doesn't move: see [complete].
     */
    var crossfader by mutableFloatStateOf(0.5f)
        private set

    /** Counts queues and unloads, so a read that finishes after a newer one is dropped. */
    private var asked = 0

    /** What the engine was last armed with, so [poll] sends a change only. */
    private var armed: Triple<Int, Long, Long>? = null

    /**
     * Reads song [name] off the main thread and loads it on the free deck,
     * replacing whatever was queued (if that had changes they wait in
     * [asking]). A failure if it couldn't be read, null if a newer queue or
     * an unload came in while it was being read.
     */
    suspend fun queue(name: String): Result<QueuedSong?> {
        val mine = ++asked
        loading = name
        val song = runCatching { withContext(io) { read(name) } }
        if (mine != asked) return Result.success(null)
        loading = null
        val loaded = song.getOrElse { return Result.failure(it) }
        val deck = freeDeck
        queued?.let { dropAsking(it) }
        var lastPushMs = 0L
        val q = QueuedSong(deck, name, loaded) { edited, pushNow ->
            // As the open song: taps push at once, gestures at about 15 Hz.
            val now = com.rm.acidulous.util.System.nanoTime() / 1_000_000L
            if (pushNow || now - lastPushMs >= 66) {
                host.sync(edited, deck)
                lastPushMs = now
            }
        }
        host.sync(loaded, deck)
        host.loaded(loaded, deck)
        queued = q
        return Result.success(q)
    }

    /**
     * Throws the queued song away, and any being read. Its file is left as
     * it was; if it had changes they wait in [asking].
     */
    fun unload() {
        asked++
        loading = null
        val q = queued ?: return
        queued = null
        dropAsking(q)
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
        if (started) host.lead(playingDeck)
        host.clear(q.deck)
    }

    /** Sends the queued song again, for an engine that was restarted. */
    fun resync() {
        host.crossfader(crossfader)
        val q = queued ?: return
        host.sync(q.song, q.deck)
        host.loaded(q.song, q.deck)
        armed = null
    }

    fun moveCrossfader(x: Float) {
        crossfader = x.coerceIn(0f, 1f)
        host.crossfader(crossfader)
    }

    /** The set was stopped: a change not yet done is off, and is armed again on the next [poll]. */
    fun stopped() {
        armed = null
    }

    /**
     * Arms the change for [playing], the open song, and finishes one that's
     * done. Call often, about ten times a second.
     */
    fun poll(playing: Song) {
        val q = queued ?: return
        val state = host.followState(q.deck)
        if (state == DeckHost.STARTED or DeckHost.ENDED) {
            if (host.quiet(playingDeck)) complete()
            return
        }
        // Once the change has started it runs on what it was armed with.
        if (state != 0) return
        val want = Triple(playingDeck, offsetTicks(playing, q.settings), glideTicks(q.song, q.settings))
        if (want != armed) {
            host.follow(q.deck, want.first, want.second, want.third)
            armed = want
        }
    }

    /**
     * The queued song becomes the open one: the decks swap roles, [main]
     * takes over its song and undo, and the old deck is cleared. The
     * crossfader keeps the sound where it was: its ends swap with the decks,
     * then with only one song left it goes back to the centre if that
     * doesn't change the open song's level (it's at unity from the centre
     * to its own end).
     */
    fun complete() {
        val q = queued ?: return
        val old = main?.song
        val oldDirty = main?.dirty == true
        val oldDeck = playingDeck
        queued = null
        armed = null
        host.follow(q.deck, -1, 0, 0)
        host.swap(q.deck)
        playingDeck = q.deck
        host.lead(q.deck)
        main?.adopt(q.editor)
        host.clear(oldDeck)
        crossfader = 1f - crossfader
        if (crossfader <= 0.5f) crossfader = 0.5f
        host.crossfader(crossfader)
        if (oldDirty && old != null) asking += old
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
            val sig = if (last != null) playing.signatureOf(last) else playing.signature
            val bar = sig.ticksPerBar.toLong()
            return when (s.change) {
                Change.Straight -> 0L
                Change.Gap -> s.gap * (if (s.gapInBars) bar else (bar / sig.beats.coerceAtLeast(1)).coerceAtLeast(1))
                Change.Overlap -> -s.overlapBars * bar
            }
        }

        /** The tempo glide in ticks, in the incoming song's first bars. */
        fun glideTicks(incoming: Song, s: ChangeSettings): Long {
            val first = incoming.scenes.firstOrNull()
            val sig = if (first != null) incoming.signatureOf(first) else incoming.signature
            return s.glideBars * sig.ticksPerBar.toLong()
        }
    }
}
