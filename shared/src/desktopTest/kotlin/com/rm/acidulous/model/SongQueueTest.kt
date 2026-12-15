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
    /** What the queue sent to each deck, in order. */
    private class FakeDecks : DeckHost {
        val log = mutableListOf<String>()
        val last = HashMap<Int, Song>()
        override fun sync(song: Song, deck: Int) { last[deck] = song; log += "sync $deck ${song.name}" }
        override fun loaded(song: Song, deck: Int) { log += "loaded $deck ${song.name}" }
        override fun clear(deck: Int) { last.remove(deck); log += "clear $deck" }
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
}
