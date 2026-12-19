package com.rm.acidulous.model

/**
 * The song a screen, panel or played note works on, and where its tracks are
 * in the engine. Everything opened from a song's block on the grid acts
 * through one of these, so nothing edits or sounds on the other song.
 *
 * Racks are the app's: the open song's tracks are racks 0-15 and the queued
 * song's 16-31, whichever engine deck each is on ([engineRack] maps them,
 * as NativeEngine does). [song] 0 is the open song; otherwise it's a queued
 * song's [QueuedSong.id]. Each read resolves it again, so after a change
 * that makes the queued song the open one it follows it there, and once
 * its song is unloaded it's [gone]: [editor] is null and [rack] is [NO_RACK].
 * Main thread only.
 */
class SongDeck(private val queue: SongQueue?, private val main: SongEditor?, val song: Long) {
    /** The app's deck: 0 the open song's, 1 the queued one's, -1 [gone]. */
    val deck: Int
        get() = when {
            song == OPEN || queue == null -> 0
            queue.openedId == song -> 0
            queue.otherCopy?.id == song -> 1
            else -> -1
        }

    /** The song this was for is no longer loaded. */
    val gone: Boolean get() = deck < 0

    /** The other song's: what the grid's second block, its panels and its notes use. */
    val queued: Boolean get() = deck == 1

    /** The song's editor, null once it's [gone]. */
    val editor: SongEditor?
        get() = when (deck) {
            0 -> main
            1 -> queue?.otherCopy?.editor
            else -> null
        }

    /** The app rack of the song's first track, [NO_RACK] once it's [gone]. Song-level units (master, sends, groups) go here. */
    val base: Int get() = deck.let { if (it < 0) NO_RACK else it * DECK_RACKS }

    /** The app rack for [track] of this song, [NO_RACK] if it's out of range or the song is [gone]. */
    fun rack(track: Int): Int {
        val b = base
        return if (b == NO_RACK || track !in 0 until DECK_RACKS) NO_RACK else b + track
    }

    /** Which track of this song app rack [rack] is, or -1 if it's another song's. */
    fun trackOf(rack: Int): Int {
        val b = base
        return if (b == NO_RACK || rack !in b until b + DECK_RACKS) -1 else rack - b
    }

    override fun equals(other: Any?): Boolean = other is SongDeck && other.song == song && other.queue === queue
    override fun hashCode(): Int = song.hashCode()

    companion object {
        const val OPEN = 0L
        const val DECK_RACKS = 16
        const val DECKS = 2
        /** No rack: the engine calls drop it, a master unit's included. */
        const val NO_RACK = Int.MIN_VALUE

        /** The engine rack for app rack [rack] while the open song is on engine deck [openDeck]. */
        fun engineRack(rack: Int, openDeck: Int): Int =
            if (openDeck == 0 || rack < 0 || rack >= DECKS * DECK_RACKS) rack
            else (rack + openDeck * DECK_RACKS) % (DECKS * DECK_RACKS)

        /** The app rack for engine rack [rack] while the open song is on engine deck [openDeck]; the inverse of [engineRack]. */
        fun appRack(rack: Int, openDeck: Int): Int = engineRack(rack, openDeck)
    }
}
