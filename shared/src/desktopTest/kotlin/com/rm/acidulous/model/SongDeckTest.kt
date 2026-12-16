package com.rm.acidulous.model

import com.rm.acidulous.engine.Position
import com.rm.acidulous.engine.Recorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The song context panels act through: what's opened from the queued song's
 * block reaches its engine racks and its editor, never the open song's, with
 * the open song on either engine deck.
 */
class SongDeckTest {
    private class Decks : DeckHost {
        val last = HashMap<Int, Song>()
        var lead = 0
        var leadGlide = 0L
        override fun sync(song: Song, deck: Int) { last[deck] = song }
        override fun transpose(deck: Int, semitones: Int) {}
        override fun loaded(song: Song, deck: Int) {}
        override fun clear(deck: Int) { last.remove(deck) }
        override fun follow(deck: Int, leader: Int, offsetTicks: Long, glideTicks: Long, jumpScene: Int) {}
        override fun followState(deck: Int): Int = DeckHost.STARTED
        override fun quiet(deck: Int): Boolean = true
        override fun lead(deck: Int, glideTicks: Long) { lead = deck; leadGlide = glideTicks }
        override fun swap(deck: Int) {}
        var open = -1
        override fun open(deck: Int) { open = deck }
        override fun crossfader(x: Float) {}
        override fun songFader(deck: Int, volume: Float, mute: Boolean) {}
        override fun setPerform(deck: Int) {}
        override fun performTarget(deck: Int, target: Int) {}
        override fun stopClips(deck: Int) {}
        override fun stop(deck: Int) {}
        override fun launchClip(deck: Int, track: Int, sceneId: Long) {}
        override fun launchScene(deck: Int, sceneId: Long) {}
        override fun cancelLaunch(deck: Int, track: Int) {}
        override fun start(deck: Int) {}
        override fun drop(deck: Int, at: DropAt) {}
        override fun clipsSounding(deck: Int): Boolean = false
    }

    private class Setup(val queue: SongQueue, val main: SongEditor, val q: QueuedSong, val decks: Decks)

    /** A queued song focused, with the open song on engine deck [openDeck]. */
    private fun withQueued(openDeck: Int, block: (Setup) -> Unit) {
        val dir = Files.createTempDirectory("songdeck").toFile()
        try {
            for (name in listOf("Next", "Third")) {
                File(dir, "$name.json").writeText(SongStore.encode(Fixtures.song().copy(name = name)))
            }
            val decks = Decks()
            val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
            main.markSaved()
            val queue = SongQueue(decks, { SongStore.decode(File(dir, "$it.json").readText()) }, Dispatchers.IO, main) { }
            if (openDeck == 1) {
                // A change: the queued song opens on deck 1 and the old one is unloaded.
                runBlocking { queue.queue("Next") }
                queue.complete()
                queue.poll(main.song)
            }
            val q = runBlocking { queue.queue(if (openDeck == 1) "Third" else "Next") }.getOrThrow()!!
            queue.focus(true)
            assertEquals(openDeck, queue.playingDeck)
            assertEquals(1 - openDeck, q.deck)
            block(Setup(queue, main, q, decks))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun bothWays(block: (Setup) -> Unit) {
        withQueued(0, block)
        withQueued(1, block)
    }

    @Test
    fun theFocusedQueuedSongsRacksAreItsOwnDeck() = bothWays { s ->
        val open = s.queue.playingDeck
        val f = s.queue.focusedDeck
        assertTrue(f.queued)
        assertSame(s.q.editor, f.editor)
        for (t in 0 until SongDeck.DECK_RACKS) {
            val engine = SongDeck.engineRack(f.rack(t), open)
            assertEquals(s.q.deck * SongDeck.DECK_RACKS + t, engine)
            assertNotEquals(open * SongDeck.DECK_RACKS + t, engine)
            assertEquals(open * SongDeck.DECK_RACKS + t, SongDeck.engineRack(s.queue.openDeck.rack(t), open))
            // And back, for what the engine reports.
            assertEquals(f.rack(t), SongDeck.appRack(engine, open))
            assertEquals(f, s.queue.deckOfRack(f.rack(t)))
            assertEquals(t, f.trackOf(f.rack(t)))
            assertEquals(-1, s.queue.openDeck.trackOf(f.rack(t)))
        }
        // Master, sends and groups go to the base rack, so the queued deck's master.
        assertEquals(s.q.deck * SongDeck.DECK_RACKS, SongDeck.engineRack(f.base, open))
        assertEquals(SongDeck.NO_RACK, f.rack(SongDeck.DECK_RACKS))
    }

    @Test
    fun aFreezeAfterAChangeRendersEachSongOnItsOwnDeck() = bothWays { s ->
        val open = s.queue.playingDeck
        // Freeze renders base + track of the song's deck, which the engine maps to that song's racks.
        for (deck in listOf(s.queue.openDeck, s.queue.focusedDeck)) {
            val song = deck.editor!!.song
            val t = Freeze.Target(2, song.scenes.first().id)
            val engineDeck = if (deck.queued) s.q.deck else open
            assertEquals(engineDeck * SongDeck.DECK_RACKS + 2, SongDeck.engineRack(deck.base + t.track, open))
        }
    }

    @Test
    fun aParamChangeLandsInTheQueuedSongAndItsDeck() = bothWays { s ->
        val f = s.queue.focusedDeck
        val before = s.main.song
        f.editor!!.edit(1) { it.withParam("cutoff", 0.25f) }
        assertEquals(0.25f, s.q.song.tracks[1].machine.params["cutoff"])
        assertEquals(0.25f, s.decks.last[s.q.deck]!!.tracks[1].machine.params["cutoff"])
        assertSame(before, s.main.song)
    }

    @Test
    fun aPlayedNoteGoesToTheQueuedSongsRack() = bothWays { s ->
        // A clip opened from the queued block sets the played song to it.
        val played = s.queue.deckOf(s.q.id)
        assertEquals(s.q.deck * SongDeck.DECK_RACKS + 2, SongDeck.engineRack(played.rack(2), s.queue.playingDeck))
        assertEquals(s.queue.playingDeck * SongDeck.DECK_RACKS + 2, SongDeck.engineRack(s.queue.deckOf(SongDeck.OPEN).rack(2), s.queue.playingDeck))
    }

    @Test
    fun aRecordingOnTheQueuedDeckGoesIntoItsSong() = bothWays { s ->
        val open = s.queue.playingDeck
        val scene = s.q.song.scenes.first()
        val track = 1
        val engineRack = s.q.deck * SongDeck.DECK_RACKS + track
        fun ev(abs: Long, cmd: Int, pitch: Int, vel: Int) =
            longArrayOf(abs, scene.engineId, abs, (engineRack.toLong() shl 24) or (cmd.toLong() shl 16) or (pitch.toLong() shl 8) or vel.toLong(), 0L)
        val events = ev(0, 0x90, 77, 100) + ev(120, 0x80, 77, 0)
        val r = Recorder().apply { quantise = false }
        val sceneIds: (Long) -> String? = { id -> s.q.song.scenes.firstOrNull { it.engineId == id }?.id }
        val result = r.take(
            events, 2, open, s.main.song, Position(0, 0, 0), true, { null },
            other = s.q.song, otherSceneIdOf = sceneIds,
        )
        assertSame(s.main.song, result.song)
        val other = result.other!!
        assertTrue(other.tracks[track].clips[scene.id]!!.notes.any { it.pitch == 77 })
        // As App applies it: into the queued editor, which pushes its own deck.
        other.tracks.forEachIndexed { i, t -> if (t !== s.q.song.tracks[i]) s.q.editor.recorded(i, t, push = true) }
        assertTrue(s.decks.last[s.q.deck]!!.tracks[track].clips[scene.id]!!.notes.any { it.pitch == 77 })
        assertFalse(s.main.song.tracks[track].clips[scene.id]?.notes.orEmpty().any { it.pitch == 77 })
    }

    @Test
    fun aNoteHeldOnAQueuedSongThatsReplacedLandsNowhere() = bothWays { s ->
        val open = s.queue.playingDeck
        val scene = s.q.song.scenes.first()
        val engineRack = s.q.deck * SongDeck.DECK_RACKS + 1
        fun ev(abs: Long, cmd: Int, vel: Int) =
            longArrayOf(abs, scene.engineId, abs, (engineRack.toLong() shl 24) or (cmd.toLong() shl 16) or (79L shl 8) or vel.toLong(), 0L)
        val sceneIds: (Long) -> String? = { id -> s.q.song.scenes.firstOrNull { it.engineId == id }?.id }
        val r = Recorder().apply { quantise = false }
        r.take(ev(0, 0x90, 100), 1, open, s.main.song, Position(0, 0, 0), true, { null }, other = s.q.song, otherSceneIdOf = sceneIds, otherId = s.q.id)
        // Another song queued in its place, on the same deck, and the note let go there.
        val replacing = Fixtures.song().copy(name = "Replacing")
        val after = r.take(
            ev(120, 0x80, 0), 1, open, s.main.song, Position(0, 0, 0), true, { null },
            other = replacing, otherSceneIdOf = sceneIds, otherId = s.q.id + 1,
        )
        assertSame(replacing, after.other)
        assertSame(s.main.song, after.song)
        // Held at a flush too.
        r.take(ev(200, 0x90, 100), 1, open, s.main.song, Position(0, 0, 0), true, { null }, other = s.q.song, otherSceneIdOf = sceneIds, otherId = s.q.id)
        assertSame(replacing, r.flush(s.main.song, { null }, replacing, sceneIds, open, otherId = s.q.id + 1).other)
        // The same song still there takes it.
        r.take(ev(300, 0x90, 100), 1, open, s.main.song, Position(0, 0, 0), true, { null }, other = s.q.song, otherSceneIdOf = sceneIds, otherId = s.q.id)
        val kept = r.take(ev(420, 0x80, 0), 1, open, s.main.song, Position(0, 0, 0), true, { null }, other = s.q.song, otherSceneIdOf = sceneIds, otherId = s.q.id)
        assertTrue(kept.other!!.tracks[1].clips[scene.id]!!.notes.any { it.pitch == 79 })
    }

    @Test
    fun aRecordingOnTheOpenDeckStaysInTheOpenSong() = bothWays { s ->
        val open = s.queue.playingDeck
        val scene = s.main.song.scenes.first()
        val rack = open * SongDeck.DECK_RACKS + 1
        fun ev(abs: Long, cmd: Int, vel: Int) =
            longArrayOf(abs, scene.engineId, abs, (rack.toLong() shl 24) or (cmd.toLong() shl 16) or (78L shl 8) or vel.toLong(), 0L)
        val r = Recorder().apply { quantise = false }
        val result = r.take(
            ev(0, 0x90, 100) + ev(120, 0x80, 0), 2, open, s.main.song, Position(0, 0, 0), true,
            { id -> s.main.song.scenes.firstOrNull { it.engineId == id }?.id },
            other = s.q.song, otherSceneIdOf = { null },
        )
        assertSame(s.q.song, result.other)
        assertTrue(result.song.tracks[1].clips[scene.id]!!.notes.any { it.pitch == 78 })
    }

    @Test
    fun aContextForASongThatsGoneReachesNothing() = withQueued(0) { s ->
        val ctx = s.queue.deckOf(s.q.id)
        // At the change it becomes the open song, at its new deck.
        s.queue.complete()
        assertEquals(0, ctx.deck)
        assertSame(s.main, ctx.editor)
        assertEquals(1, s.queue.playingDeck)
        assertEquals(SongDeck.DECK_RACKS + 3, SongDeck.engineRack(ctx.rack(3), s.queue.playingDeck))
        // Another song opened in its place: the context is gone.
        s.queue.openReplaced()
        assertTrue(ctx.gone)
        assertNull(ctx.editor)
        assertEquals(SongDeck.NO_RACK, ctx.rack(3))
        assertEquals(SongDeck.NO_RACK, ctx.base)
    }

    @Test
    fun aHandOverGlidesOverTheChosenBars() = withQueued(0) { s ->
        val open = s.decks.open
        s.queue.handOver(2)
        assertEquals(s.q.deck, s.decks.lead)
        // Only the tempo: the open deck stays with the open song.
        assertEquals(open, s.decks.open)
        val bar = s.q.song.signatureOf(s.q.song.scenes.first()).ticksPerBar.toLong()
        assertEquals(2 * bar, s.decks.leadGlide)
        s.queue.handOver()
        assertEquals(0L, s.decks.leadGlide)
    }

    @Test
    fun aNoteHeldAcrossAChangeStaysWithItsSong() = withQueued(0) { s ->
        val scene = s.q.song.scenes.first()
        fun ev(engineRack: Int, cmd: Int, pitch: Int, vel: Int) =
            longArrayOf(0L, scene.engineId, 0L, (engineRack.toLong() shl 24) or (cmd.toLong() shl 16) or (pitch.toLong() shl 8) or vel.toLong(), 0L)
        val openIds: (Long) -> String? = { id -> s.main.song.scenes.firstOrNull { it.engineId == id }?.id }
        val queuedIds: (Long) -> String? = { id -> s.q.song.scenes.firstOrNull { it.engineId == id }?.id }
        val r = Recorder().apply { quantise = false }
        // Before the change: one note held on the queued song's track 1, one on the open song's track 2 and one on its track 0.
        val before = ev(SongDeck.DECK_RACKS + 1, 0x90, 77, 100) + ev(2, 0x90, 79, 100) + ev(0, 0x90, 81, 100)
        r.take(before, 3, 0, s.main.song, Position(0, 0, 0), true, openIds, other = s.q.song, otherSceneIdOf = queuedIds)
        // After it the queued song is open on engine deck 1 and the old one plays out, out of reach.
        val after = ev(SongDeck.DECK_RACKS + 1, 0x80, 77, 0) + ev(2, 0x80, 79, 0)
        val result = r.take(after, 2, 1, s.q.song, Position(0, 0, 0), true, queuedIds)
        val track1 = result.song.tracks[1].clips[scene.id]?.notes.orEmpty()
        assertTrue(track1.any { it.pitch == 77 })
        assertFalse(result.song.tracks[2].clips[scene.id]?.notes.orEmpty().any { it.pitch == 79 })
        assertNull(result.other)
        // The one still held when recording stops doesn't land in the new open song.
        val flushed = r.flush(result.song, queuedIds, openDeck = 1)
        assertFalse(flushed.song.tracks[0].clips[scene.id]?.notes.orEmpty().any { it.pitch == 81 })
    }
}
