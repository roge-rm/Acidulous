package com.rm.acidulous.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SongQueueTest {
    /** What the queue sent to each deck, in order, and an engine's side of a change. */
    private class FakeDecks : DeckHost {
        val log = mutableListOf<String>()
        val last = HashMap<Int, Song>()
        val state = IntArray(2)
        val quiet = BooleanArray(2) { true }
        val follows = HashMap<Int, List<Long>>()
        var lead = 0
        var playingDeck = 0
        /** The engine's crossfader, 0 engine deck 0 to 1 engine deck 1. */
        var engineFader = 0.5f
        override fun sync(song: Song, deck: Int) { last[deck] = song; log += "sync $deck ${song.name}" }
        override fun loaded(song: Song, deck: Int) { log += "loaded $deck ${song.name}" }
        override fun clear(deck: Int) { last.remove(deck); log += "clear $deck" }
        override fun follow(deck: Int, leader: Int, offsetTicks: Long, glideTicks: Long) {
            state[deck] = 0
            if (leader < 0) follows.remove(deck) else follows[deck] = listOf(leader.toLong(), offsetTicks, glideTicks)
        }
        override fun followState(deck: Int): Int = state[deck]
        override fun quiet(deck: Int): Boolean = quiet[deck]
        override fun lead(deck: Int) { lead = deck }
        override fun swap(deck: Int) { playingDeck = deck; log += "swap $deck" }
        override fun crossfader(x: Float) { engineFader = if (playingDeck == 0) x else 1f - x }
    }

    private fun withSongFile(block: (dir: File, read: (String) -> Song) -> Unit) {
        val dir = Files.createTempDirectory("queue").toFile()
        try {
            block(dir) { name -> SongStore.decode(File(dir, "$name.json").readText()) }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aQueuedSongIsAWorkingCopyOnTheFreeDeckWithItsOwnUndo() = withSongFile { dir, read ->
        val next = Fixtures.song().copy(name = "Next")
        val file = File(dir, "Next.json").apply { writeText(SongStore.encode(next)) }
        val before = file.readBytes()
        val stamp = file.lastModified()

        val playing = SongEditor(Fixtures.song()) { _, _ -> }
        val decks = FakeDecks()
        val queue = SongQueue(decks, read, Dispatchers.IO)
        val q = runBlocking { queue.queue("Next") }.getOrThrow()!!

        assertEquals(1, q.deck)
        assertEquals(q, queue.queued)
        assertNull(queue.loading)
        assertEquals(next, q.song)
        assertFalse(q.editor.dirty)
        assertEquals(listOf("sync 1 Next", "loaded 1 Next"), decks.log)

        // An edit to the queued song goes to its deck and its own history.
        playing.editSong { it.copy(tempo = 99f) }
        q.editor.editSong { it.copy(tempo = 150f) }
        assertEquals(150f, decks.last[1]!!.tempo)
        assertTrue(q.editor.dirty)
        q.editor.undoSong()
        assertEquals(next.tempo, q.song.tempo)
        assertEquals(99f, playing.song.tempo)
        assertTrue(playing.canUndoSong())
        assertFalse(q.editor.canUndoSong())

        // Unloading clears the deck and throws the changes away; the file is as it was.
        q.editor.editSong { it.copy(tempo = 160f) }
        queue.unload()
        assertNull(queue.queued)
        assertEquals("clear 1", decks.log.last())
        assertTrue(before.contentEquals(file.readBytes()))
        assertEquals(stamp, file.lastModified())
    }

    @Test
    fun queuingAgainReplacesTheQueuedSong() = withSongFile { dir, read ->
        for (name in listOf("One", "Two")) File(dir, "$name.json").writeText(SongStore.encode(Fixtures.song().copy(name = name)))
        val decks = FakeDecks()
        val queue = SongQueue(decks, read, Dispatchers.IO)
        runBlocking { queue.queue("One") }
        runBlocking { queue.queue("Two") }
        assertEquals("Two", queue.queued!!.name)
        assertEquals(listOf("sync 1 One", "loaded 1 One", "clear 1", "sync 1 Two", "loaded 1 Two"), decks.log)
    }

    @Test
    fun replacingAChangedQueuedSongAsksToSaveIt() = withSongFile { dir, read ->
        for (name in listOf("One", "Two", "Three")) songFile(dir, Fixtures.song().copy(name = name))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        // Unchanged, it's replaced without asking.
        runBlocking { queue.queue("One") }
        runBlocking { queue.queue("Two") }.getOrThrow()!!.editor.editSong { it.copy(tempo = 55f) }
        assertTrue(queue.asking.isEmpty())
        runBlocking { queue.queue("Three") }
        assertEquals("Three", queue.queued!!.name)
        assertEquals(listOf("Two"), queue.asking.map { it.name })
        queue.answer(save = true)
        assertEquals(55f, SongStore.decode(File(dir, "Two.json").readText()).tempo)
        assertEquals(Fixtures.song().tempo, SongStore.decode(File(dir, "One.json").readText()).tempo)
    }

    @Test
    fun aSongThatWontReadQueuesNothing() = withSongFile { _, read ->
        val decks = FakeDecks()
        val queue = SongQueue(decks, read, Dispatchers.IO)
        val result = runBlocking { queue.queue("Missing") }
        assertTrue(result.isFailure)
        assertNull(queue.queued)
        assertNull(queue.loading)
        assertTrue(decks.log.isEmpty())
        assertNotNull(result.exceptionOrNull())
    }

    /** A song file in [dir] and the queue reading from it, with [main] as the open song's editor and saves going to [dir]. */
    private fun queueWith(dir: File, read: (String) -> Song, decks: FakeDecks, main: SongEditor) =
        SongQueue(decks, read, Dispatchers.IO, main) { song -> File(dir, "${song.name}.json").writeText(SongStore.encode(song)) }

    private fun songFile(dir: File, song: Song): File = File(dir, "${song.name}.json").apply { writeText(SongStore.encode(song)) }

    @Test
    fun theChangeIsArmedFromTheSettings() = withSongFile { dir, read ->
        val playing = Fixtures.song().copy(name = "Open")
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val queue = queueWith(dir, read, decks, SongEditor(playing) { _, _ -> })
        val q = runBlocking { queue.queue("Next") }.getOrThrow()!!
        val bar = playing.signatureOf(playing.scenes.last()).ticksPerBar.toLong()
        queue.poll(playing)
        assertEquals(listOf(0L, 0L, 0L), decks.follows[1])
        q.settings = ChangeSettings(change = Change.Overlap, overlapBars = 2, glideBars = 4)
        queue.poll(playing)
        val glide = 4 * q.song.signatureOf(q.song.scenes.first()).ticksPerBar.toLong()
        assertEquals(listOf(0L, -2 * bar, glide), decks.follows[1])
        q.settings = ChangeSettings(change = Change.Gap, gap = 2, gapInBars = false)
        queue.poll(playing)
        assertEquals(listOf(0L, 2 * bar / playing.signatureOf(playing.scenes.last()).beats, 0L), decks.follows[1])
    }

    @Test
    fun aFinishedChangeSwapsTheDecksAndDontSaveLeavesTheFile() = withSongFile { dir, read ->
        val open = Fixtures.song().copy(name = "Open")
        val openFile = songFile(dir, open)
        val before = openFile.readBytes()
        songFile(dir, Fixtures.song().copy(name = "Next", tempo = 140f))
        val decks = FakeDecks()
        val main = SongEditor(open) { _, _ -> }
        main.markSaved(open)
        val queue = queueWith(dir, read, decks, main)
        val q = runBlocking { queue.queue("Next") }.getOrThrow()!!
        main.editSong { it.copy(tempo = 99f) }
        q.editor.editSong { it.copy(tempo = 141f) }

        // Started, and the open song has ended, but its tails still ring.
        queue.poll(main.song)
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        decks.quiet[0] = false
        queue.poll(main.song)
        assertEquals(0, queue.playingDeck)
        assertNotNull(queue.queued)

        decks.quiet[0] = true
        queue.poll(main.song)
        assertEquals(1, queue.playingDeck)
        assertEquals(0, queue.freeDeck)
        assertNull(queue.queued)
        assertEquals(1, decks.lead)
        assertEquals("swap 1", decks.log[decks.log.size - 2])
        assertEquals("clear 0", decks.log.last())
        // The open song is the queued one now, with its own undo.
        assertEquals("Next", main.song.name)
        assertEquals(141f, main.song.tempo)
        assertTrue(main.dirty)
        main.undoSong()
        assertEquals(140f, main.song.tempo)

        // The old song had changes: asked, and don't save leaves its file alone.
        assertEquals(listOf("Open"), queue.asking.map { it.name })
        queue.answer(save = false)
        assertTrue(queue.asking.isEmpty())
        assertTrue(before.contentEquals(openFile.readBytes()))
    }

    @Test
    fun saveWritesTheUnloadedSongAndUnloadAsksToo() = withSongFile { dir, read ->
        val open = Fixtures.song().copy(name = "Open")
        val openFile = songFile(dir, open)
        songFile(dir, Fixtures.song().copy(name = "Next"))
        songFile(dir, Fixtures.song().copy(name = "Third"))
        val decks = FakeDecks()
        val main = SongEditor(open) { _, _ -> }
        main.markSaved(open)
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }
        main.editSong { it.copy(tempo = 77f) }
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        queue.poll(main.song)
        assertEquals(1, queue.playingDeck)
        queue.answer(save = true)
        assertEquals(77f, SongStore.decode(openFile.readText()).tempo)

        // Unloading a changed queued song asks the same, on the free deck now 0.
        val third = runBlocking { queue.queue("Third") }.getOrThrow()!!
        assertEquals(0, third.deck)
        third.editor.editSong { it.copy(tempo = 66f) }
        queue.unload()
        assertEquals("clear 0", decks.log.last())
        assertEquals(listOf("Third"), queue.asking.map { it.name })
        queue.answer(save = true)
        assertEquals(66f, SongStore.decode(File(dir, "Third.json").readText()).tempo)
    }

    @Test
    fun aStopDuringAChangeKeepsTheSongQueued() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song()) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }
        queue.poll(main.song)
        // An overlap started; the engine calls it off on the stop and the queue arms it again.
        decks.state[1] = DeckHost.STARTED
        queue.poll(main.song)
        decks.follows.clear()
        decks.state[1] = 0
        queue.stopped()
        queue.poll(main.song)
        assertEquals(0, queue.playingDeck)
        assertNotNull(queue.queued)
        assertEquals(listOf(0L, 0L, 0L), decks.follows[1])
    }

    @Test
    fun theCrossfaderKeepsTheSoundWhereItIsAcrossASwap() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song()) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }

        // The engine's equal-power gain for engine deck 1, flat at the top.
        fun gain1(x: Float) = if (x >= 0.5f) 1f else 1.41421356f * kotlin.math.sin(x * 1.5707963f)

        // All the way to B: only the queued song (engine deck 1) is heard.
        queue.moveCrossfader(1f)
        assertEquals(1f, decks.engineFader)
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        queue.poll(main.song)
        assertEquals(1, queue.playingDeck)
        // The new open song is A now, and with one song left the handle is
        // back in the centre, where A is as loud as it was.
        assertEquals(0.5f, queue.crossfader)
        assertEquals(1f, gain1(decks.engineFader))

        // Towards the old song: the new one was quiet and stays as quiet.
        runBlocking { queue.queue("Next") }
        queue.moveCrossfader(0.2f)
        val engineBefore = decks.engineFader
        decks.state[0] = DeckHost.STARTED or DeckHost.ENDED
        queue.poll(main.song)
        assertEquals(0, queue.playingDeck)
        assertEquals(0.8f, queue.crossfader, 1e-6f)
        assertEquals(engineBefore, decks.engineFader, 1e-6f)
    }
}
