package com.rm.acidulous.model

import androidx.compose.runtime.getValue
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

/** What the queue asks of the engine. [EngineDecks] in the app; a fake in tests. */
interface DeckHost {
    /** Sends [song] to [deck], as after any edit. */
    fun sync(song: Song, deck: Int)
    /** A song just loaded on [deck]: what it doesn't name goes back to its default. */
    fun loaded(song: Song, deck: Int)
    /** Stops [deck] and takes everything off it. */
    fun clear(deck: Int)
}

/**
 * The song queued to play after the open one. One at most: queuing another
 * replaces it. The open song is on [playingDeck] and the queued one goes on
 * the other. Main thread only, apart from the file read in [queue].
 */
class SongQueue(
    private val host: DeckHost,
    private val read: (String) -> Song,
    private val io: CoroutineDispatcher,
) {
    /** The deck the open song plays on. */
    var playingDeck = 0
    val freeDeck: Int get() = 1 - playingDeck

    var queued by mutableStateOf<QueuedSong?>(null)
        private set

    /** The song being read, while it is. */
    var loading by mutableStateOf<String?>(null)
        private set

    /** Counts queues and unloads, so a read that finishes after a newer one is dropped. */
    private var asked = 0

    /**
     * Reads song [name] off the main thread and loads it on the free deck,
     * replacing whatever was queued. A failure if it couldn't be read, null
     * if a newer queue or an unload came in while it was being read.
     */
    suspend fun queue(name: String): Result<QueuedSong?> {
        val mine = ++asked
        loading = name
        val song = runCatching { withContext(io) { read(name) } }
        if (mine != asked) return Result.success(null)
        loading = null
        val loaded = song.getOrElse { return Result.failure(it) }
        val deck = freeDeck
        if (queued != null) host.clear(deck)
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

    /** Throws the queued song away, and any being read. Its file is left as it was. */
    fun unload() {
        asked++
        loading = null
        val q = queued ?: return
        queued = null
        host.clear(q.deck)
    }

    /** Sends the queued song again, for an engine that was restarted. */
    fun resync() {
        val q = queued ?: return
        host.sync(q.song, q.deck)
        host.loaded(q.song, q.deck)
    }
}
