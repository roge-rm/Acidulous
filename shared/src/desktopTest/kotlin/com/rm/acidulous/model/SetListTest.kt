package com.rm.acidulous.model

import com.rm.acidulous.engine.EngineAssets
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

class SetListTest {
    private fun inTempRoot(block: (dir: File) -> Unit) {
        val dir = Files.createTempDirectory("sets").toFile()
        try {
            EngineAssets.install(File(dir, "files"), File(dir, "cache").apply { mkdirs() })
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Songs [names] on file in [dir], a queue over them with "A" open, and a set of [names] in order. */
    private class Rig(dir: File, names: List<String>, onFile: List<String> = names) {
        val decks = SongQueueTest.FakeDecks()
        val read: (String) -> Song = { name -> SongStore.decode(File(dir, "$name.json").readText()) }
        val main = SongEditor(Fixtures.song().copy(name = names.first())) { _, _ -> }
        val queue = SongQueue(decks, read, Dispatchers.IO, main) { song -> File(dir, "${song.name}.json").writeText(SongStore.encode(song)) }
        val list = SetList("Friday", names.mapIndexed { i, n -> SetEntry(n, ChangeSettings(glideBars = i), id = "e$i") })

        init {
            for (n in onFile) File(dir, "$n.json").writeText(SongStore.encode(Fixtures.song().copy(name = n)))
            main.markSaved()
        }

        /** Plays the set from its first row, as the set window does. */
        fun play() {
            queue.startSet(list, list.songs.first())
            queue.openReplaced()
            next()
        }

        fun next() {
            assertTrue(queue.setWantsNext)
            runBlocking { queue.queueSetNext() }
            assertFalse(queue.setWantsNext)
        }

        /** The queued song's change starts and the old song plays out until quiet. */
        fun change() {
            val q = queue.queued!!
            val old = queue.playingDeck
            queue.poll(main.song)
            decks.state[q.deck] = DeckHost.STARTED or DeckHost.ENDED
            decks.quiet[old] = false
            queue.poll(main.song)
            assertEquals(q.deck, queue.playingDeck)
        }

        fun quiet() {
            decks.quiet[0] = true
            decks.quiet[1] = true
            queue.poll(main.song)
        }
    }

    @Test
    fun anAcsetRoundTripsWithItsVersion() = inTempRoot {
        val set = SetList("Friday", listOf(
            SetEntry("One"),
            SetEntry("Two", ChangeSettings(change = Change.Overlap, overlapBars = 8, glideBars = 2), transpose = -3),
        ))
        val text = SetStore.encode(set)
        assertTrue(text.contains("\"version\": ${SetList.VERSION}"))
        assertEquals(set, SetStore.decode(text))

        // A file from a newer build: what this one doesn't know is left out.
        val newer = text.replace("\"version\": ${SetList.VERSION}", "\"version\": 9, \"lights\": \"red\"")
        assertEquals(9, SetStore.decode(newer).version)
        assertEquals(set.songs, SetStore.decode(newer).songs)

        SetStore.save(set)
        assertEquals(listOf("Friday"), SetStore.list())
        assertTrue(SetStore.fileFor("Friday").name.endsWith(".acset"))
        assertEquals(set, SetStore.load("Friday"))

        // A rename that only changes case moves the file.
        val renamed = SetStore.rename(set, "FRIDAY")
        assertEquals(listOf("FRIDAY"), SetStore.list())
        assertEquals(renamed, SetStore.load("FRIDAY"))
        SetStore.rename(renamed, "Saturday")
        assertEquals(listOf("Saturday"), SetStore.list())
        SetStore.save(set)
        assertEquals("Friday (2)", SetStore.freeName("Friday"))
        assertTrue(SetStore.delete("Saturday"))
        assertEquals(listOf("Friday"), SetStore.list())
    }

    @Test
    fun transposeMovesTracksThatTakeItOnly() {
        val song = Fixtures.song()
        val moved = transposed(song, 2) { it != "Hexbeat" }
        for ((a, b) in song.tracks.zip(moved.tracks)) {
            assertEquals(if (a.machine.type == "Hexbeat") a.transpose else a.transpose + 2, b.transpose)
        }
        assertEquals(song, transposed(song, 0))
    }

    @Test
    fun playingASetQueuesTheNextSongEachTimeOneOpens() = inTempRoot { dir ->
        val r = Rig(dir, listOf("A", "B", "C"))
        r.play()
        val b = r.queue.queued!!
        assertEquals("B", b.name)
        assertEquals("e1", b.setEntry)
        assertEquals(r.list.songs[1].change, b.settings)
        assertEquals(0, r.queue.set!!.position)

        // B opens: C is read while A plays out, and loads once it's gone.
        r.change()
        assertEquals(1, r.queue.set!!.position)
        r.next()
        assertNull(r.queue.queued)
        assertEquals("C", r.queue.waitingName)
        r.quiet()
        val c = r.queue.queued!!
        assertEquals("C", c.name)
        assertEquals(r.list.songs[2].change, c.settings)

        // The last song opens and nothing is left to queue.
        r.change()
        assertEquals(2, r.queue.set!!.position)
        r.next()
        assertNull(r.queue.waitingName)
        r.quiet()
        assertNull(r.queue.queued)
        assertNull(r.queue.setNext)
    }

    @Test
    fun aTransposedRowCountsAsAChange() = inTempRoot { dir ->
        val r = Rig(dir, listOf("A", "B"))
        val list = r.list.copy(songs = r.list.songs.mapIndexed { i, e -> if (i == 1) e.copy(transpose = 3) else e })
        r.queue.startSet(list, list.songs.first())
        r.queue.openReplaced()
        r.next()
        val q = r.queue.queued!!
        val file = Fixtures.song()
        for ((a, b) in file.tracks.zip(q.song.tracks)) {
            assertEquals(if (MachineUi.takesTranspose(a.machine.type)) a.transpose + 3 else a.transpose, b.transpose)
        }
        assertTrue(q.editor.dirty)
    }

    @Test
    fun aMissingSongIsSkippedWhenItsTurnComes() = inTempRoot { dir ->
        val r = Rig(dir, listOf("A", "Gone", "C"), onFile = listOf("A", "C"))
        r.play()
        assertEquals("C", r.queue.queued!!.name)
        r.change()
        assertEquals(2, r.queue.set!!.position)
    }

    @Test
    fun queuingByHandSkipsTheSetsNextSong() = inTempRoot { dir ->
        val r = Rig(dir, listOf("A", "B", "C", "X"))
        r.play()
        assertEquals("B", r.queue.setNext!!.song)
        runBlocking { r.queue.queueByHand("X", skip = true) }
        assertEquals("X", r.queue.queued!!.name)
        r.change()
        // X stood for B, so C is next.
        assertEquals(1, r.queue.set!!.position)
        r.next()
        r.quiet()
        assertEquals("C", r.queue.queued!!.name)
    }

    @Test
    fun queuingByHandCanComeBackToTheList() = inTempRoot { dir ->
        val r = Rig(dir, listOf("A", "B", "C", "X"))
        r.play()
        runBlocking { r.queue.queueByHand("X", skip = false) }
        assertEquals("X", r.queue.queued!!.name)
        assertNull(r.queue.queued!!.setEntry)
        // The set still plays B after it.
        assertEquals("B", r.queue.setNext!!.song)
        r.change()
        assertEquals(0, r.queue.set!!.position)
        r.next()
        r.quiet()
        assertEquals("B", r.queue.queued!!.name)
    }

    @Test
    fun editingTheListWhilePlayingRequeuesTheNextRow() = inTempRoot { dir ->
        val r = Rig(dir, listOf("A", "B", "C", "D"))
        r.play()
        assertEquals("B", r.queue.queued!!.name)

        // C moved up above B: C replaces B.
        val s = r.list.songs
        val moved = r.list.copy(songs = listOf(s[0], s[2], s[1], s[3]))
        r.queue.setEdited(moved)
        r.next()
        val c = r.queue.queued!!
        assertEquals("C", c.name)
        assertEquals(0, r.queue.set!!.position)

        // A new change into C reaches the queued song.
        val gap = ChangeSettings(change = Change.Gap, gap = 2)
        r.queue.setEdited(moved.copy(songs = moved.songs.map { if (it.id == c.setEntry) it.copy(change = gap) else it }))
        assertEquals(gap, c.settings)
        assertFalse(r.queue.setWantsNext)

        // C removed while its deck plays: it stays, and the set comes back to B after it.
        r.decks.quiet[c.deck] = false
        r.queue.setEdited(moved.copy(songs = listOf(s[0], s[1], s[3])))
        assertEquals(c, r.queue.queued)
        assertNull(c.setEntry)
        assertEquals("B", r.queue.setNext!!.song)
        r.change()
        assertEquals(0, r.queue.set!!.position)

        // A song added after the last when nothing is queued: it queues.
        val r2 = Rig(dir, listOf("A"), onFile = emptyList())
        r2.queue.startSet(r2.list, r2.list.songs.first())
        r2.queue.openReplaced()
        runBlocking { r2.queue.queueSetNext() }
        assertNull(r2.queue.queued)
        r2.queue.setEdited(r2.list.copy(songs = r2.list.songs + SetEntry("B")))
        r2.next()
        assertEquals("B", r2.queue.queued!!.name)
    }

    @Test
    fun openingAnotherSongLeavesTheSet() = inTempRoot { dir ->
        val r = Rig(dir, listOf("A", "B"))
        r.play()
        val q = r.queue.queued!!
        r.queue.openReplaced()
        assertNull(r.queue.set)
        // The queued song stays, as if queued by hand.
        assertEquals(q, r.queue.queued)
        assertNull(q.setEntry)
    }

    @Test
    fun theSetPositionSurvivesASessionReload() = inTempRoot { dir ->
        val r = Rig(dir, listOf("A", "B", "C"))
        r.play()
        r.change()
        r.next()
        r.quiet()
        assertEquals("C", r.queue.queued!!.name)
        SetStore.saveSession(r.queue.setSession())
        SongStore.saveQueued(r.queue.session(), r.queue.questions(), SongStore.nextQueuedSave())

        // A new start: the queued song and the set come back where they were.
        val again = Rig(dir, listOf("A", "B", "C"))
        again.main.replace(r.main.song)
        val s = SongStore.loadQueued()!!
        again.queue.restore(s, again.read(s.name))
        again.queue.restoreSet(SetStore.loadSession()!!)
        val set = again.queue.set
        assertNotNull(set)
        assertEquals(r.list, set!!.list)
        assertEquals(1, set.position)
        assertEquals("e2", again.queue.queued!!.setEntry)
        assertFalse(again.queue.setWantsNext)
        again.change()
        assertEquals(2, again.queue.set!!.position)

        // No set: the file goes.
        again.queue.leaveSet()
        SetStore.saveSession(again.queue.setSession())
        assertNull(SetStore.loadSession())
    }
}
