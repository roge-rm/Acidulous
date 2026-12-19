package com.rm.acidulous.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SongQueueTest {
    /** What the queue sent to each deck, in order, and an engine's side of a change. */
    internal class FakeDecks : DeckHost {
        val log = mutableListOf<String>()
        val last = HashMap<Int, Song>()
        val state = IntArray(2)
        val quiet = BooleanArray(2) { true }
        val follows = HashMap<Int, List<Long>>()
        var lead = 0
        var leadGlide = 0L
        var playingDeck = 0
        /** The engine's crossfader, 0 engine deck 0 to 1 engine deck 1. */
        var engineFader = 0.5f
        override fun sync(song: Song, deck: Int) { last[deck] = song; log += "sync $deck ${song.name}" }
        /** The set's transpose per engine deck. */
        val transposes = IntArray(2)
        override fun transpose(deck: Int, semitones: Int) { transposes[deck] = semitones }
        override fun loaded(song: Song, deck: Int) { log += "loaded $deck ${song.name}" }
        override fun clear(deck: Int) { last.remove(deck); log += "clear $deck" }
        /** The scene each deck's change jumps in at, -1 for its first at the song's end. */
        val jumps = HashMap<Int, Int>()
        override fun follow(deck: Int, leader: Int, offsetTicks: Long, glideTicks: Long, jumpScene: Int) {
            // As the engine: a jump waiting out its gap only moves its scene and glide.
            val was = follows[deck]
            if (jumpScene >= 0 && was != null && was[0] == leader.toLong() && (jumps[deck] ?: -1) >= 0 && state[deck] == DeckHost.ENDED) {
                follows[deck] = listOf(was[0], was[1], glideTicks)
                jumps[deck] = jumpScene
                return
            }
            state[deck] = 0
            if (leader < 0) follows.remove(deck) else follows[deck] = listOf(leader.toLong(), offsetTicks, glideTicks)
            jumps[deck] = jumpScene
        }
        override fun followState(deck: Int): Int = state[deck]
        override fun quiet(deck: Int): Boolean = quiet[deck]
        override fun lead(deck: Int, glideTicks: Long) { lead = deck; leadGlide = glideTicks }
        override fun swap(deck: Int) { playingDeck = deck; log += "swap $deck" }
        /** The engine's open deck. */
        var open = 0
        override fun open(deck: Int) { open = deck }
        override fun crossfader(x: Float) { engineFader = x }
        /** Each engine deck's song fader, and where the perform effects run. */
        val songFaders = arrayOf(SongFader(), SongFader())
        var setPerform = -1
        val performTargets = intArrayOf(-1, -1)
        override fun songFader(deck: Int, volume: Float, mute: Boolean) { songFaders[deck] = SongFader(volume, mute) }
        override fun setPerform(deck: Int) { setPerform = deck }
        override fun performTarget(deck: Int, target: Int) { performTargets[deck] = target }
        override fun stopClips(deck: Int) { log += "stop clips $deck" }
        override fun stop(deck: Int) { log += "stop $deck" }
        override fun launchClip(deck: Int, track: Int, sceneId: Long) { log += "launch $deck $track $sceneId" }
        override fun launchScene(deck: Int, sceneId: Long) { log += "launch scene $deck $sceneId" }
        override fun cancelLaunch(deck: Int, track: Int) { log += "cancel $deck $track" }
        override fun start(deck: Int) { log += "start $deck" }
        val sounding = BooleanArray(2)
        override fun drop(deck: Int, at: DropAt) { log += "drop $deck $at" }
        override fun clipsSounding(deck: Int): Boolean = sounding[deck]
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
    fun aJumpArmsTheChangeAtTheTappedSceneWithTheSettingsAndItsTempoChoice() = withSongFile { dir, read ->
        val playing = Fixtures.song().copy(name = "Open")
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val queue = queueWith(dir, read, decks, SongEditor(playing) { _, _ -> })
        val q = runBlocking { queue.queue("Next") }.getOrThrow()!!
        // The open song is in its first scene, whose bars the gap and overlap count.
        val bar = playing.signatureOf(playing.scenes.first()).ticksPerBar.toLong()

        q.settings = ChangeSettings(glideBars = 4)
        queue.jumpTo(1)
        assertEquals(1, queue.jumpScene)
        queue.poll(playing)
        assertEquals(listOf(0L, 0L, 0L), decks.follows[1])
        assertEquals(1, decks.jumps[1])

        q.settings = ChangeSettings(change = Change.Gap, gap = 1, glideBars = 2)
        queue.poll(playing)
        assertEquals(listOf(0L, bar, 0L), decks.follows[1])
        assertEquals(1, decks.jumps[1])

        q.settings = ChangeSettings(change = Change.Overlap, overlapBars = 2, glideBars = 8)
        queue.poll(playing)
        assertEquals(listOf(0L, -2 * bar, 0L), decks.follows[1])

        // Set to glide, a jump glides over the change's glide in the tapped scene's bars; with no glide it still jumps.
        q.settings = ChangeSettings(glideBars = 2, jumpGlides = true)
        queue.poll(playing)
        val sceneBar = q.song.signatureOf(q.song.scenes[1]).ticksPerBar.toLong()
        assertEquals(listOf(0L, 0L, 2 * sceneBar), decks.follows[1])
        assertEquals(1, decks.jumps[1])
        val json = kotlinx.serialization.json.Json
        val saved = ChangeSettings(glideBars = 2, jumpGlides = true)
        assertEquals(saved, json.decodeFromString(ChangeSettings.serializer(), json.encodeToString(ChangeSettings.serializer(), saved)))
        assertFalse(json.decodeFromString(ChangeSettings.serializer(), "{\"glideBars\":2}").jumpGlides)
        q.settings = ChangeSettings(glideBars = 0, jumpGlides = true)
        queue.poll(playing)
        assertEquals(listOf(0L, 0L, 0L), decks.follows[1])
        q.settings = ChangeSettings(change = Change.Overlap, overlapBars = 2, glideBars = 8)

        // The same scene again calls it off: the change is armed for the song's end again, with its glide.
        queue.jumpTo(1)
        assertEquals(-1, queue.jumpScene)
        queue.poll(playing)
        val glide = 8 * q.song.signatureOf(q.song.scenes.first()).ticksPerBar.toLong()
        assertEquals(listOf(0L, -2 * playing.signatureOf(playing.scenes.last()).ticksPerBar.toLong(), glide), decks.follows[1])
        assertEquals(-1, decks.jumps[1])

        // A stop calls a jump off too.
        queue.jumpTo(0)
        queue.poll(playing)
        assertEquals(0, decks.jumps[1])
        queue.stopped()
        assertEquals(-1, queue.jumpScene)
        queue.poll(playing)
        assertEquals(-1, decks.jumps[1])
    }

    @Test
    fun aJumpCountsItsGapInTheBarsOfTheSceneTheOpenSongPlays() = withSongFile { dir, read ->
        val base = Fixtures.song()
        val playing = base.copy(name = "Open", scenes = base.scenes.mapIndexed { i, sc -> if (i == 1) sc.copy(signature = Signature(3, 4)) else sc })
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val queue = queueWith(dir, read, decks, SongEditor(playing) { _, _ -> })
        val q = runBlocking { queue.queue("Next") }.getOrThrow()!!
        q.settings = ChangeSettings(change = Change.Overlap, overlapBars = 1)
        queue.jumpTo(1)
        queue.poll(playing, playingScene = 0)
        assertEquals(listOf(0L, -playing.signatureOf(playing.scenes[0]).ticksPerBar.toLong(), 0L), decks.follows[1])
        // Tapped just before the scene's end: the engine holds the next scene and ends with that, so the bars are its.
        queue.poll(playing, playingScene = 1)
        assertEquals(listOf(0L, -Signature(3, 4).ticksPerBar.toLong(), 0L), decks.follows[1])
        assertEquals(1, decks.jumps[1])
    }

    @Test
    fun aJumpWaitingOutItsGapMovesToAnotherSceneButStays() = withSongFile { dir, read ->
        val playing = Fixtures.song().copy(name = "Open")
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val queue = queueWith(dir, read, decks, SongEditor(playing) { _, _ -> })
        val q = runBlocking { queue.queue("Next") }.getOrThrow()!!
        q.settings = ChangeSettings(change = Change.Gap, gap = 2, glideBars = 2, jumpGlides = true)
        queue.jumpTo(1)
        queue.poll(playing)
        val armed = decks.follows[1]!!
        decks.state[1] = DeckHost.ENDED
        // Another scene: the start stands, the scene and its glide move.
        queue.jumpTo(0)
        assertEquals(0, queue.jumpScene)
        queue.poll(playing)
        assertEquals(DeckHost.ENDED, decks.state[1])
        assertEquals(0, decks.jumps[1])
        assertEquals(listOf(armed[0], armed[1], 2 * q.song.signatureOf(q.song.scenes[0]).ticksPerBar.toLong()), decks.follows[1])
        // The same scene again can't call it off now: the open song has ended.
        queue.jumpTo(0)
        assertEquals(0, queue.jumpScene)
        queue.poll(playing)
        assertEquals(0, decks.jumps[1])

        // A change at the song's end in its gap can't become a jump.
        queue.stopped()
        decks.state[1] = 0
        queue.poll(playing)
        decks.state[1] = DeckHost.ENDED
        queue.jumpTo(1)
        assertEquals(-1, queue.jumpScene)
        queue.poll(playing)
        assertEquals(-1, decks.jumps[1])
    }

    @Test
    fun aJumpFollowsItsSceneThroughEdits() = withSongFile { dir, read ->
        val playing = Fixtures.song().copy(name = "Open")
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val queue = queueWith(dir, read, decks, SongEditor(playing) { _, _ -> })
        val q = runBlocking { queue.queue("Next") }.getOrThrow()!!
        queue.jumpTo(1)
        queue.poll(playing)
        assertEquals(1, decks.jumps[1])
        // A scene put in before it: the jump still starts at the same scene.
        q.editor.editSong { it.copy(scenes = listOf(Scene(id = "s-new", name = "New")) + it.scenes) }
        assertEquals(2, queue.jumpScene)
        queue.poll(playing)
        assertEquals(2, decks.jumps[1])
        // Its scene deleted: the jump is off, back to a change at the song's end.
        q.editor.editSong { it.deleteScene(2) }
        assertEquals(-1, queue.jumpScene)
        queue.poll(playing)
        assertEquals(-1, decks.jumps[1])
    }

    @Test
    fun aJumpThatStartedCompletesTheChange() = withSongFile { dir, read ->
        val open = Fixtures.song().copy(name = "Open")
        songFile(dir, Fixtures.song().copy(name = "Next", tempo = 140f))
        val decks = FakeDecks()
        val main = SongEditor(open) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }.getOrThrow()!!
        queue.jumpTo(1)
        queue.poll(main.song)
        decks.state[1] = DeckHost.STARTED
        queue.poll(main.song)
        assertEquals(1, queue.playingDeck)
        assertEquals(1, decks.lead)
        assertEquals("Next", main.song.name)
        assertNull(queue.queued)
        assertEquals(-1, queue.jumpScene)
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

        // Started, and the open song has ended, but its tails still ring: the decks swap, the old one waits.
        queue.poll(main.song)
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        decks.quiet[0] = false
        queue.poll(main.song)
        assertEquals(1, queue.playingDeck)
        assertEquals(0, queue.freeDeck)
        assertNull(queue.queued)
        assertEquals(1, decks.lead)
        assertEquals(1, decks.open)
        assertEquals("swap 1", decks.log.last())

        decks.quiet[0] = true
        queue.poll(main.song)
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
        queue.poll(main.song)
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
        // An overlap started and was stopped before the queue saw it; the engine calls it off and the queue arms it again.
        decks.state[1] = DeckHost.STARTED
        decks.follows.clear()
        decks.state[1] = 0
        queue.stopped()
        queue.poll(main.song)
        assertEquals(0, queue.playingDeck)
        assertNotNull(queue.queued)
        assertEquals(listOf(0L, 0L, 0L), decks.follows[1])
    }

    @Test
    fun theCrossfaderGoesByDeckAndAChangeDoesntMoveIt() = withSongFile { dir, read ->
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
        assertEquals(1f, queue.crossfaderToOther)
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        queue.poll(main.song)
        assertEquals(1, queue.playingDeck)
        // Neither the handle nor the engine's value moves at the change; the open song is now at that end.
        assertEquals(1f, queue.crossfader)
        assertEquals(1f, decks.engineFader)
        assertEquals(0f, queue.crossfaderToOther)
        // With one song left the handle is back in the centre, where it's as loud as it was.
        queue.poll(main.song)
        assertEquals(0.5f, queue.crossfader)
        assertEquals(1f, gain1(decks.engineFader))

        // Towards the queued song on deck 0: at the change nothing moves, so the sound doesn't either.
        runBlocking { queue.queue("Next") }
        queue.moveCrossfader(0.2f)
        decks.state[0] = DeckHost.STARTED or DeckHost.ENDED
        queue.poll(main.song)
        assertEquals(0, queue.playingDeck)
        assertEquals(0.2f, queue.crossfader, 1e-6f)
        assertEquals(0.2f, decks.engineFader, 1e-6f)

        // Screens laid out open song first move it from their side.
        queue.moveCrossfaderToOther(0.9f)
        assertEquals(0.9f, queue.crossfader, 1e-6f)
    }

    @Test
    fun theCrossfaderStaysWhileItTurnsDownTheSongLeftAlone() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }
        assertTrue(queue.showsCrossfader)
        // All the way to the open song, then a change into the queued one and the old one unloads.
        queue.moveCrossfader(0f)
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        queue.poll(main.song)
        queue.poll(main.song)
        assertFalse(queue.twoSongs)
        // Next is alone and turned down: the crossfader stays where it was, and shows.
        assertEquals(0f, queue.crossfader)
        assertEquals(1f, queue.crossfaderToOther)
        assertTrue(queue.showsCrossfader)
        assertTrue(queue.showsSongStrips)
        assertNull(queue.nameIn(0, main.song.name))
        assertEquals("Next", queue.nameIn(1, main.song.name))
        queue.settle()
        assertTrue(queue.showsCrossfader)
        // Moved to the centre it hides, as with one song.
        queue.moveCrossfaderToOther(0.5f)
        assertFalse(queue.showsCrossfader)
        assertFalse(queue.showsSongStrips)
    }

    @Test
    fun aCrossfaderLeftAHairOffCentreCountsAsCentred() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }
        // Dragged back to the centre by hand, a few pixels towards the old song.
        queue.moveCrossfader(0.49f)
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        queue.poll(main.song)
        queue.poll(main.song)
        assertFalse(queue.twoSongs)
        // Next is alone, a hair down: the crossfader centres and goes.
        assertEquals(0.5f, queue.crossfader)
        assertFalse(queue.showsCrossfader)
        assertEquals(0.5f, decks.engineFader)
        // Moved by hand with one song, it shows once it's past a hair from the centre.
        queue.moveCrossfaderToOther(0.5f + SongQueue.CENTRE_NEAR / 2)
        assertFalse(queue.showsCrossfader)
        queue.moveCrossfaderToOther(0.6f)
        assertTrue(queue.showsCrossfader)
    }

    @Test
    fun theSongLeftAloneBecomesSlotZeroAndTheNextComesInAfterIt() = withSongFile { dir, read ->
        for (n in listOf("B", "C")) songFile(dir, Fixtures.song().copy(name = n))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "A")) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        // B comes in on deck 1, slot 1, and becomes the open song there.
        val b = runBlocking { queue.queue("B") }.getOrThrow()!!
        assertEquals(1, queue.slotOf(b.deck))
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        queue.poll(main.song)
        assertEquals(1, queue.playingDeck)
        assertEquals(1, queue.slotOf(queue.playingDeck))
        // A unloads; while its place is still shown nothing is renumbered.
        queue.poll(main.song)
        assertFalse(queue.active)
        assertEquals(1, queue.slotOf(queue.playingDeck))
        queue.moveCrossfader(0.3f)
        val engineBefore = decks.engineFader
        // Its place closes: B is slot 0 now, on the same engine deck, and the crossfader sounds the same.
        queue.settle()
        assertEquals(1, queue.playingDeck)
        assertEquals(0, queue.slotOf(queue.playingDeck))
        assertEquals(1, queue.deckIn(0))
        assertEquals(0.7f, queue.crossfader, 1e-6f)
        assertEquals(engineBefore, decks.engineFader, 1e-6f)
        queue.moveCrossfader(queue.crossfader)
        assertEquals(engineBefore, decks.engineFader, 1e-6f)
        // The next song goes on the free deck, which is slot 1, after the playing one.
        val c = runBlocking { queue.queue("C") }.getOrThrow()!!
        assertEquals(0, c.deck)
        assertEquals(1, queue.slotOf(c.deck))
        assertEquals("B", queue.nameIn(0, main.song.name))
        assertEquals("C", queue.nameIn(1, main.song.name))
        assertEquals(0, queue.slotOf(queue.playingDeck))
        // Settling does nothing while two songs are loaded.
        queue.settle()
        assertEquals(1, queue.deckIn(0))
    }

    @Test
    fun aMappedCrossfaderPicksUpAfterTheSlotsSettle() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "B"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "A")) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("B") }.getOrThrow()!!
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        queue.poll(main.song)
        queue.poll(main.song)
        // The hardware fader sits at 0.3, B's end is 1 while B is slot 1.
        queue.controlCrossfader(0.3f)
        assertEquals(0.3f, queue.crossfader, 1e-6f)
        queue.settle()
        assertEquals(0.7f, queue.crossfader, 1e-6f)
        val engine = decks.engineFader
        // The fader still says 0.3 and moves a little: ignored, B's level stays.
        queue.controlCrossfader(0.3f)
        queue.controlCrossfader(0.4f)
        assertEquals(0.7f, queue.crossfader, 1e-6f)
        assertEquals(engine, decks.engineFader, 1e-6f)
        // It crosses 0.7 on the way up and takes over from there.
        queue.controlCrossfader(0.75f)
        assertEquals(0.75f, queue.crossfader, 1e-6f)
        queue.controlCrossfader(0.5f)
        assertEquals(0.5f, queue.crossfader, 1e-6f)
    }

    @Test
    fun aMappedCrossfaderPicksUpWhenItComesClose() = withSongFile { dir, read ->
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "A")) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        // Restored from a session, without the controller.
        queue.restoreMix(SetMixSession(crossfader = 0.2f))
        queue.controlCrossfader(0.9f)
        assertEquals(0.2f, queue.crossfader, 1e-6f)
        queue.controlCrossfader(0.21f)
        assertEquals(0.21f, queue.crossfader, 1e-6f)
    }

    @Test
    fun songsStayOnTheirDecksAndTheNextGoesOnTheFreeOne() = withSongFile { dir, read ->
        for (n in listOf("B", "C", "D")) songFile(dir, Fixtures.song().copy(name = n))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "A")) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        val seen = mutableListOf<Pair<String, Int>>()
        for (n in listOf("B", "C", "D")) {
            val q = runBlocking { queue.queue(n) }.getOrThrow()!!
            assertEquals(queue.freeDeck, q.deck)
            // The queued song is named on its own deck, the open one on the other.
            assertEquals(n, queue.nameIn(queue.slotOf(q.deck), main.song.name))
            assertEquals(main.song.name, queue.nameIn(queue.slotOf(1 - q.deck), main.song.name))
            decks.state[q.deck] = DeckHost.STARTED or DeckHost.ENDED
            queue.poll(main.song)
            // Open now, and still on the deck it was queued on.
            assertEquals(q.deck, queue.playingDeck)
            seen += main.song.name to queue.playingDeck
            decks.state[q.deck] = 0
            queue.poll(main.song)
            assertFalse(queue.active)
        }
        assertEquals(listOf("B" to 1, "C" to 0, "D" to 1), seen)
    }

    @Test
    fun theOpenSongMovesAtTheChangeStartAndTheOldOnePlaysOut() = withSongFile { dir, read ->
        val open = Fixtures.song().copy(name = "Open")
        songFile(dir, open)
        songFile(dir, Fixtures.song().copy(name = "Next", tempo = 140f))
        val decks = FakeDecks()
        val main = SongEditor(open) { _, _ -> }
        main.markSaved(open)
        val queue = queueWith(dir, read, decks, main)
        val q = runBlocking { queue.queue("Next") }.getOrThrow()!!
        q.settings = ChangeSettings(change = Change.Overlap, overlapBars = 2)
        main.editSong { it.copy(tempo = 98f) }
        queue.moveCrossfader(0.3f)
        queue.poll(main.song)
        val engineBefore = decks.engineFader

        // The overlap's first tick: the open song is the new one at once, the old one still plays.
        decks.state[1] = DeckHost.STARTED
        decks.quiet[0] = false
        queue.poll(main.song)
        assertEquals(1, queue.playingDeck)
        assertEquals("Next", main.song.name)
        assertNull(queue.queued)
        assertTrue(queue.active)
        assertEquals(engineBefore, decks.engineFader, 1e-6f)
        assertEquals(0.3f, queue.crossfader, 1e-6f)
        // The change stays armed so the old song plays to its end, and it isn't cleared yet.
        assertNotNull(decks.follows[1])
        assertFalse(decks.log.contains("clear 0"))

        // It ends, its tails ring, then it's quiet and unloads, asking about its changes.
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        queue.poll(main.song)
        assertFalse(decks.log.contains("clear 0"))
        assertTrue(queue.asking.isEmpty())
        decks.quiet[0] = true
        queue.poll(main.song)
        assertEquals("clear 0", decks.log.last())
        assertNull(decks.follows[1])
        assertFalse(queue.active)
        assertEquals(listOf("Open"), queue.asking.map { it.name })
        assertEquals(98f, queue.asking.first().tempo)
        // The new open song is quieter than centre, so the handle stays where it put it.
        assertEquals(0.3f, queue.crossfader, 1e-6f)
        assertEquals(engineBefore, decks.engineFader, 1e-6f)
    }

    @Test
    fun aStopDuringThePlayOutUnloadsTheOldSong() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song()) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }
        queue.poll(main.song)
        decks.state[1] = DeckHost.STARTED
        decks.quiet[0] = false
        queue.poll(main.song)
        assertEquals(1, queue.playingDeck)
        queue.stopped()
        assertEquals("clear 0", decks.log.last())
        assertEquals(1, decks.lead)
        assertFalse(queue.active)
    }

    @Test
    fun backInSongModeAQueuedSongPlayingByHandIsArmedAgain() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song()) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }
        queue.poll(main.song)
        assertNotNull(decks.follows[1])
        // Clip mode: a scene launched on the queued song, the change is off.
        queue.launchScene(7L)
        decks.sounding[1] = true
        decks.quiet[1] = false
        queue.poll(main.song, clipMode = true)
        assertNull(decks.follows[1])
        assertTrue(queue.queuedSounding)
        // Song mode again: armed as before, and the engine takes the playing deck over at the open song's end.
        queue.poll(main.song)
        assertEquals(listOf(0L, 0L, 0L), decks.follows[1])
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        queue.poll(main.song)
        assertEquals(1, queue.playingDeck)
        assertEquals("Next", main.song.name)
    }

    @Test
    fun afterAHandLaunchedTakeOverASongQueuedOnTheFreedDeckStartsFromATappedScene() = withSongFile { dir, read ->
        for (n in listOf("Next", "Again")) songFile(dir, Fixtures.song().copy(name = n))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song()) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }
        // Started by hand in clip mode, then taken over in song mode at the open song's end.
        queue.launchScene(7L)
        decks.sounding[1] = true
        decks.quiet[1] = false
        queue.poll(main.song, clipMode = true)
        decks.sounding[1] = false
        queue.poll(main.song)
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        queue.poll(main.song)
        assertEquals(1, queue.playingDeck)
        assertEquals(1, decks.open)
        assertEquals(1, decks.lead)
        // The old song stops and unloads, and its deck is cleared.
        decks.quiet[0] = true
        queue.poll(main.song)
        assertNull(queue.otherSong)
        assertTrue("clear 0" in decks.log)
        assertNull(decks.follows[1])
        // Queued on the freed deck: armed after the open one, not playing by hand.
        runBlocking { queue.queue("Again") }
        assertEquals(0, queue.queued?.deck)
        queue.poll(main.song)
        assertEquals(listOf(1L, 0L, 0L), decks.follows[0])
        assertFalse(queue.queuedSounding)
        assertFalse(queue.focusQueued)
        // A tap on its first scene: it comes in there, at the end of the open song's scene.
        queue.jumpTo(0)
        queue.poll(main.song, playingScene = 0)
        assertEquals(0, decks.jumps[0])
        assertEquals(0, queue.jumpScene)
        decks.state[0] = DeckHost.STARTED or DeckHost.ENDED
        queue.poll(main.song)
        assertEquals(0, queue.playingDeck)
        assertEquals(0, decks.open)
        assertEquals("Again", main.song.name)
        assertEquals(-1, queue.jumpScene)
    }

    @Test
    fun stopAllStopsBothDecks() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song()) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }
        queue.poll(main.song)
        decks.state[1] = DeckHost.STARTED
        decks.quiet[0] = false
        queue.poll(main.song)
        queue.stopAllClips()
        assertEquals(listOf("stop clips 1", "stop 0"), decks.log.takeLast(2))
        // With one song, only its clips.
        decks.quiet[0] = true
        queue.poll(main.song)
        queue.stopAllClips()
        assertEquals("stop clips 1", decks.log.last())
    }

    @Test
    fun aQueuedSongWithEditsSurvivesASessionSaveAndLoad() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val root = Files.createTempDirectory("queued").toFile()
        try {
            com.rm.acidulous.engine.EngineAssets.install(File(root, "files"), File(root, "cache").apply { mkdirs() })
            val queue = queueWith(dir, read, FakeDecks(), SongEditor(Fixtures.song()) { _, _ -> })
            val q = runBlocking { queue.queue("Next") }.getOrThrow()!!
            q.editor.editSong { it.copy(tempo = 133f) }
            val settings = ChangeSettings(change = Change.Gap, gap = 2, gapInBars = false, glideBars = 4)
            q.settings = settings
            SongStore.saveQueued(queue.session(), queue.questions(), SongStore.nextQueuedSave())

            // A new start: nothing queued until the session comes back.
            val decks = FakeDecks()
            val again = queueWith(dir, read, decks, SongEditor(Fixtures.song()) { _, _ -> })
            val s = SongStore.loadQueued()!!
            val back = again.restore(s, read(s.name))!!
            assertEquals(back, again.queued)
            assertEquals("Next", back.name)
            assertEquals(1, back.deck)
            assertEquals(133f, back.song.tempo)
            assertEquals(settings, back.settings)
            assertTrue(back.editor.dirty)
            assertEquals(listOf("sync 1 Next", "loaded 1 Next"), decks.log)

            // Nothing queued: the file goes.
            again.unload()
            SongStore.saveQueued(again.session(), again.questions(), SongStore.nextQueuedSave())
            assertNull(SongStore.loadQueued())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun onAllStepsThroughTheSetEachSongThenTheirGroups() = withSongFile { dir, read ->
        fun grouped(vararg names: String) = Fixtures.song().let { it.copy(master = it.master.copy(groups = names.map { n -> MixGroup(name = n) })) }
        songFile(dir, grouped("pads").copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(grouped("drums", "bass")) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        // One song: the song's own target, as before.
        assertTrue(queue.performTargets().isEmpty())
        queue.nextPerformTarget()
        assertEquals(PerformTarget(), queue.performTarget)

        runBlocking { queue.queue("Next") }
        val steps = listOf(
            PerformTarget(), PerformTarget(0), PerformTarget(1),
            PerformTarget(0, 1), PerformTarget(0, 2), PerformTarget(1, 1),
        )
        assertEquals(steps, queue.performTargets())
        // On the set: the open song's effects run on the set's output, every deck's own on its whole mix.
        assertEquals(0, decks.setPerform)
        assertEquals(listOf(0, 0), decks.performTargets.toList())
        val engine = listOf(
            Triple(-1, 0, 0), Triple(-1, 0, 0), Triple(-1, 1, 0), Triple(-1, 2, 0), Triple(-1, 0, 1),
        )
        for (i in 1 until steps.size) {
            queue.nextPerformTarget()
            assertEquals(steps[i], queue.performTarget)
            assertEquals(engine[i - 1], Triple(decks.setPerform, decks.performTargets[0], decks.performTargets[1]))
        }
        queue.nextPerformTarget()
        assertEquals(PerformTarget(), queue.performTarget)
        assertEquals(0, decks.setPerform)
        // Played from the queued song, its effects stand in for the set's, so they record into its clips.
        queue.performVia(1)
        assertEquals(1, decks.setPerform)

        // On B's group, then B unloads: back to each song's own.
        repeat(5) { queue.nextPerformTarget() }
        assertEquals(PerformTarget(1, 1), queue.performTarget)
        queue.unload()
        assertEquals(PerformTarget(), queue.performTarget)
        assertEquals(-1, decks.setPerform)
        assertEquals(listOf(-1, -1), decks.performTargets.toList())

        // With the open song on engine deck 1, A is deck 1.
        assertEquals(listOf(PerformTarget(), PerformTarget(1), PerformTarget(0), PerformTarget(1, 1)), performTargets(1, 1, 0))
    }

    @Test
    fun holdAndPadShowTheTargetSongsSettings() = withSongFile { dir, read ->
        fun withStop(song: Song, stop: Int) = song.copy(master = song.master.copy(perform = song.master.perform.copy(stopLen = stop)))
        fun grouped(song: Song) = song.copy(master = song.master.copy(groups = listOf(MixGroup(name = "drums"))))
        songFile(dir, withStop(grouped(Fixtures.song()), 2).copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(withStop(Fixtures.song(), 1).copy(name = "Open")) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        val open = main.song
        // One song: its own settings.
        assertEquals(0, queue.performDeckFor(0))
        assertSame(open, queue.performSongFor(0, open))

        runBlocking { queue.queue("Next") }
        val next = queue.queued!!.editor
        // On the set, the played song's own.
        assertEquals(1, queue.performSongFor(0, open).master.perform.stopLen)
        assertSame(main, queue.performEditorFor(0, main))
        // On B, played from A: B's settings and editor.
        queue.nextPerformTarget()
        queue.nextPerformTarget()
        assertEquals(PerformTarget(1), queue.performTarget)
        assertEquals(1, queue.performDeckFor(0))
        assertEquals(2, queue.performSongFor(0, open).master.perform.stopLen)
        assertSame(next, queue.performEditorFor(0, main))
        // On B's group, the same song.
        queue.nextPerformTarget()
        assertEquals(PerformTarget(1, 1), queue.performTarget)
        assertEquals(2, queue.performSongFor(0, open).master.perform.stopLen)
        // On A, played from B: A's.
        queue.nextPerformTarget()
        queue.nextPerformTarget()
        assertEquals(PerformTarget(0), queue.performTarget)
        assertEquals(0, queue.performDeckFor(1))
        assertEquals(1, queue.performSongFor(1, next.song).master.perform.stopLen)
        assertSame(main, queue.performEditorFor(1, next))
    }

    @Test
    fun songFadersStayWithTheirSongsAcrossASwapAndASessionReload() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val root = Files.createTempDirectory("mix").toFile()
        try {
            com.rm.acidulous.engine.EngineAssets.install(File(root, "files"), File(root, "cache").apply { mkdirs() })
            val decks = FakeDecks()
            val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
            val queue = queueWith(dir, read, decks, main)
            assertFalse(queue.showsSongStrips)
            runBlocking { queue.queue("Next") }
            assertTrue(queue.showsSongStrips)
            queue.moveFader(0, SongFader(0.5f))
            queue.moveFader(1, SongFader(mute = true))
            assertEquals(SongFader(0.5f), decks.songFaders[0])
            assertEquals(SongFader(mute = true), decks.songFaders[1])
            assertEquals(SongFader(0.5f), queue.mixSession().faderA)

            // The change: Next is A now and keeps its fader on its deck.
            decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
            decks.quiet[0] = false
            queue.poll(main.song)
            assertEquals(1, queue.playingDeck)
            assertEquals(SongFader(mute = true), queue.mixSession().faderA)
            assertEquals(SongFader(0.5f), queue.mixSession().faderB)
            assertEquals(SongFader(mute = true), decks.songFaders[1])
            // The old song unloads: its deck back to unity. Next's strip stays, since it's muted.
            decks.quiet[0] = true
            queue.poll(main.song)
            assertEquals(SongFader(), decks.songFaders[0])
            assertEquals(SongFader(), queue.mixSession().faderB)
            assertTrue(queue.showsSongStrips)
            queue.moveFader(1, SongFader())
            assertFalse(queue.showsSongStrips)

            // A session: crossfader, both faders and the perform target come back by song.
            songFile(dir, Fixtures.song().copy(name = "Other"))
            runBlocking { queue.queue("Other") }
            queue.moveCrossfader(0.3f)
            queue.moveFader(1, SongFader(0.8f))
            queue.moveFader(0, SongFader(1.2f, mute = true))
            // On B, Other, which is on engine deck 0 while Next is open on deck 1.
            repeat(2) { queue.nextPerformTarget() }
            assertEquals(PerformTarget(0), queue.performTarget)
            SongStore.saveQueued(queue.session(), queue.questions(), SongStore.nextQueuedSave())
            SongStore.saveMix(queue.mixSession())

            val again = FakeDecks()
            val back = queueWith(dir, read, again, SongEditor(Fixtures.song().copy(name = "Next")) { _, _ -> })
            val s = SongStore.loadQueued()!!
            back.restore(s, read(s.name))
            back.restoreMix(SongStore.loadMix()!!)
            // Towards Other, which was on deck 0 and comes back on deck 1, so the same sound from the other end.
            assertEquals(0.7f, back.crossfader, 1e-6f)
            assertEquals(0.7f, again.engineFader, 1e-6f)
            assertEquals(SongFader(0.8f), back.faders[0])
            assertEquals(SongFader(1.2f, mute = true), back.faders[1])
            assertEquals(SongFader(0.8f), again.songFaders[0])
            assertEquals(SongFader(1.2f, mute = true), again.songFaders[1])
            assertEquals(PerformTarget(1), back.performTarget)
            assertEquals(-1, again.setPerform)
            assertEquals(listOf(0, 0), again.performTargets.toList())

            // All at rest: no file.
            SongStore.saveMix(SetMixSession())
            assertNull(SongStore.loadMix())
        } finally {
            root.deleteRecursively()
        }
    }

    /** The open song "Open" changed and playing out on deck 0 after a change into "Next" on deck 1. */
    private fun playingOut(dir: File, read: (String) -> Song, decks: FakeDecks): SongQueue {
        val open = Fixtures.song().copy(name = "Open")
        songFile(dir, open)
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val main = SongEditor(open) { _, _ -> }
        main.markSaved(open)
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }
        main.editSong { it.copy(tempo = 91f) }
        queue.poll(main.song)
        decks.state[1] = DeckHost.STARTED
        decks.quiet[0] = false
        queue.poll(main.song)
        assertEquals(1, queue.playingDeck)
        return queue
    }

    @Test
    fun aSongQueuedWhileTheOldOnePlaysOutWaitsForIt() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Third"))
        val decks = FakeDecks()
        val queue = playingOut(dir, read, decks)
        assertNull(runBlocking { queue.queue("Third") }.getOrThrow())
        // Not loaded, and the old song isn't cut off.
        assertEquals("Third", queue.waitingName)
        assertNull(queue.queued)
        assertFalse(decks.log.contains("clear 0"))
        assertEquals("Third", queue.session()!!.name)
        queue.poll(Fixtures.song())
        assertEquals("Third", queue.waitingName)

        // Once the old song is quiet it unloads, and the waiting song loads on its deck.
        decks.quiet[0] = true
        queue.poll(Fixtures.song())
        assertNull(queue.waitingName)
        assertEquals("Third", queue.queued!!.name)
        assertEquals(0, queue.queued!!.deck)
        assertEquals(listOf("clear 0", "sync 0 Third", "loaded 0 Third"), decks.log.takeLast(3))
    }

    @Test
    fun droppingTheOpenSongSwapsRolesAndKeepsTheEngineCrossfader() = withSongFile { dir, read ->
        val open = Fixtures.song().copy(name = "Open")
        songFile(dir, open)
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(open) { _, _ -> }
        main.markSaved(open)
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }
        main.editSong { it.copy(tempo = 98f) }
        queue.moveCrossfader(0.3f)
        val engineBefore = decks.engineFader
        decks.sounding[0] = true
        decks.quiet[0] = false

        queue.drop(queuedSong = false, at = DropAt.NextLine)
        assertEquals(1, queue.playingDeck)
        assertEquals(1, decks.lead)
        assertEquals("Next", main.song.name)
        assertNull(queue.queued)
        assertTrue(queue.dropping)
        assertEquals("drop 0 NextLine", decks.log.last())
        assertEquals(0.3f, queue.crossfader, 1e-6f)
        assertEquals(engineBefore, decks.engineFader, 1e-6f)

        // Its clips stop first, then its deck stops and the tails ring, then it unloads and asks.
        queue.poll(main.song, clipMode = true)
        assertFalse(decks.log.contains("stop 0"))
        decks.sounding[0] = false
        queue.poll(main.song, clipMode = true)
        assertEquals("stop 0", decks.log.last())
        assertTrue(queue.asking.isEmpty())
        decks.quiet[0] = true
        queue.poll(main.song, clipMode = true)
        assertEquals("clear 0", decks.log.last())
        assertFalse(queue.dropping)
        assertEquals(listOf("Open"), queue.asking.map { it.name })
        assertEquals(0.3f, queue.crossfader, 1e-6f)
        assertEquals(engineBefore, decks.engineFader, 1e-6f)
    }

    @Test
    fun droppingTheQueuedSongAsksToSaveIt() = withSongFile { dir, read ->
        val open = Fixtures.song().copy(name = "Open")
        songFile(dir, open)
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(open) { _, _ -> }
        main.markSaved(open)
        val queue = queueWith(dir, read, decks, main)
        val q = runBlocking { queue.queue("Next") }.getOrThrow()!!
        queue.focus(true)
        q.editor.editSong { it.copy(tempo = 150f) }
        queue.moveCrossfader(0.8f)
        decks.quiet[1] = false

        queue.drop(queuedSong = true, at = DropAt.LoopEnd)
        assertNull(queue.queued)
        assertEquals(0, queue.playingDeck)
        assertEquals("Open", main.song.name)
        assertFalse(queue.focusedDeck.queued)
        assertEquals("drop 1 LoopEnd", decks.log.last())
        queue.poll(main.song, clipMode = true)
        assertEquals("stop 1", decks.log.last())
        decks.quiet[1] = true
        queue.poll(main.song, clipMode = true)
        assertEquals("clear 1", decks.log.last())
        assertEquals(0.8f, queue.crossfader, 1e-6f)

        // The save question writes its changes; the open song is untouched.
        assertEquals(listOf("Next"), queue.asking.map { it.name })
        queue.answer(save = true)
        assertEquals(150f, read("Next").tempo)
        assertFalse(main.dirty)
    }

    @Test
    fun aWaitingSongLoadsAfterADrop() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        songFile(dir, Fixtures.song().copy(name = "Third"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        main.markSaved()
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }
        decks.quiet[0] = false
        queue.drop(queuedSong = false, at = DropAt.NextLine)
        assertNull(runBlocking { queue.queue("Third") }.getOrThrow())
        assertEquals("Third", queue.waitingName)
        queue.poll(main.song, clipMode = true)
        decks.quiet[0] = true
        queue.poll(main.song, clipMode = true)
        assertNull(queue.waitingName)
        assertEquals("Third", queue.queued!!.name)
        assertEquals(0, queue.queued!!.deck)
        assertEquals(listOf("clear 0", "sync 0 Third", "loaded 0 Third"), decks.log.takeLast(3))
    }

    @Test
    fun aWaitingSongUnloadedOrReplacedNeverLoads() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Third"))
        songFile(dir, Fixtures.song().copy(name = "Fourth"))
        val decks = FakeDecks()
        val queue = playingOut(dir, read, decks)
        runBlocking { queue.queue("Third") }
        queue.unload()
        assertNull(queue.waitingName)
        decks.quiet[0] = true
        queue.poll(Fixtures.song())
        assertNull(queue.queued)
        assertEquals("clear 0", decks.log.last())

        // Replaced while waiting: only the second one loads.
        val decks2 = FakeDecks()
        val again = playingOut(dir, read, decks2)
        runBlocking { again.queue("Third") }
        runBlocking { again.queue("Fourth") }
        assertEquals("Fourth", again.waitingName)
        decks2.quiet[0] = true
        again.poll(Fixtures.song())
        assertEquals("Fourth", again.queued!!.name)
        assertFalse(decks2.log.any { it.endsWith("Third") })
    }

    @Test
    fun aPendingSaveQuestionSurvivesAQuit() = withSongFile { dir, read ->
        val root = Files.createTempDirectory("asking").toFile()
        try {
            com.rm.acidulous.engine.EngineAssets.install(File(root, "files"), File(root, "cache").apply { mkdirs() })
            // Quit while the changed old song still plays out: its question is kept.
            val queue = playingOut(dir, read, FakeDecks())
            assertTrue(queue.asking.isEmpty())
            assertEquals(listOf("Open"), queue.questions().map { it.name })
            SongStore.saveQueued(queue.session(), queue.questions(), SongStore.nextQueuedSave())

            // The next start asks it again, and saving writes the edits.
            val decks = FakeDecks()
            val again = queueWith(dir, read, decks, SongEditor(Fixtures.song()) { _, _ -> })
            again.restoreQuestions(SongStore.loadQuestions())
            assertEquals(listOf("Open"), again.asking.map { it.name })
            again.answer(save = true)
            assertEquals(91f, SongStore.decode(File(dir, "Open.json").readText()).tempo)

            // Answered, nothing is kept.
            SongStore.saveQueued(again.session(), again.questions(), SongStore.nextQueuedSave())
            assertTrue(SongStore.loadQuestions().isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun launchingOnTheQueuedSongStartsItsDeckWithoutAChange() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        val q = runBlocking { queue.queue("Next") }.getOrThrow()!!
        // Song mode arms the change; clip mode takes it off and arms nothing.
        queue.poll(main.song)
        assertNotNull(decks.follows[1])
        queue.poll(main.song, clipMode = true)
        assertNull(decks.follows[1])
        decks.log.clear()

        val scene = q.song.scenes.first().engineId
        queue.launchClip(0, scene)
        assertEquals(listOf("launch 1 0 $scene", "start 1"), decks.log)
        queue.poll(main.song, clipMode = true)
        assertTrue(decks.follows.isEmpty())
        assertEquals(q, queue.queued)
        assertEquals(0, queue.playingDeck)
        assertEquals(0, decks.lead)
        assertTrue(queue.focusQueued)
    }

    @Test
    fun aSceneHeaderOnTheQueuedSongOnlyActsOnItsDeck() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        val q = runBlocking { queue.queue("Next") }.getOrThrow()!!
        decks.log.clear()

        val scene = q.song.scenes.last().engineId
        queue.launchScene(scene)
        assertEquals(listOf("launch scene 1 $scene", "start 1"), decks.log)
        // Stop-all stops both songs' clips.
        decks.log.clear()
        queue.stopAllClips()
        assertEquals(listOf("stop clips 0", "stop clips 1"), decks.log)
    }

    @Test
    fun theFocusedDeckRoutesUndo() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        val queue = queueWith(dir, read, decks, main)
        val q = runBlocking { queue.queue("Next") }.getOrThrow()!!
        main.editSong { it.copy(tempo = 101f) }
        q.editor.editSong { it.copy(tempo = 151f) }

        assertEquals(main, queue.focusedEditor)
        queue.focus(true)
        assertEquals(q.editor, queue.focusedEditor)
        queue.focusedEditor!!.undoSong()
        assertEquals(Fixtures.song().tempo, q.song.tempo)
        assertEquals(101f, main.song.tempo)
        assertEquals(Fixtures.song().tempo, decks.last[1]!!.tempo)

        queue.focus(false)
        queue.focusedEditor!!.undoSong()
        assertEquals(Fixtures.song().tempo, main.song.tempo)

        // Focus goes back to the open song when the queued one goes.
        queue.focus(true)
        queue.unload()
        assertFalse(queue.focusQueued)
        assertEquals(main, queue.focusedEditor)
        queue.focus(true)
        assertFalse(queue.focusQueued)
    }

    @Test
    fun aSongPlayingOutTakesTheFocusTillItsGone() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        main.markSaved()
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }.getOrThrow()!!
        queue.poll(main.song)
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        decks.quiet[0] = false
        queue.poll(main.song)
        assertNull(queue.queued)
        assertEquals("Open", queue.otherName)

        // The jump to the song playing out moves the focus there, and back again.
        queue.focus(true)
        assertTrue(queue.focusQueued)
        // Undo, the panels and the keys act on it, as on a queued song.
        val out = queue.focusedEditor!!
        assertEquals("Open", out.song.name)
        assertTrue(out !== main)
        assertTrue(queue.focusedDeck.queued)
        assertEquals(out, queue.focusedDeck.editor)
        queue.focus(false)
        assertFalse(queue.focusQueued)

        queue.focus(true)
        decks.quiet[0] = true
        queue.poll(main.song)
        assertNull(queue.otherName)
        assertFalse(queue.focusQueued)
    }

    @Test
    fun aSongPlayingOutCanBeEditedTillItUnloads() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        main.markSaved()
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }.getOrThrow()!!
        queue.poll(main.song)
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        decks.quiet[0] = false
        queue.poll(main.song)
        queue.focus(true)
        val out = queue.focusedEditor!!
        out.editSong { it.copy(tempo = 97f) }
        // The edit goes to its own deck and shows in its block; the open song is untouched.
        assertEquals(97f, decks.last[0]!!.tempo)
        assertEquals(97f, queue.otherSong!!.tempo)
        assertEquals("Next", main.song.name)
        assertTrue(queue.questions().any { it.name == "Open" && it.tempo == 97f })
        out.undoSong()
        assertEquals(Fixtures.song().tempo, queue.otherSong!!.tempo)
        out.redoSong()

        // Quiet, it unloads and asks about the edit.
        decks.quiet[0] = true
        queue.poll(main.song)
        assertNull(queue.otherCopy)
        assertEquals(listOf(97f), queue.asking.filter { it.name == "Open" }.map { it.tempo })
    }

    @Test
    fun loopLastSceneLoopsFromTheLastScene() {
        val song = Fixtures.song()
        val none = RunOutLoop(false)
        assertEquals(RunOutLoop(true), runOutLoop(song, 1, -1, false, none))
        // A long last scene isn't queued from the one before.
        assertEquals(none, runOutLoop(song, 0, -1, false, none))
        val one = song.copy(scenes = song.scenes.take(1))
        assertEquals(RunOutLoop(true), runOutLoop(one, 0, -1, false, none))
    }

    @Test
    fun aShortLastSceneIsQueuedFromTheSceneBefore() {
        val base = Fixtures.song()
        // Two bars at 600 bpm: 800 ms.
        val song = base.copy(scenes = base.scenes.dropLast(1) + base.scenes.last().copy(tempo = SceneTempo(600f)))
        val none = RunOutLoop(false)
        val armed = runOutLoop(song, 0, -1, false, none)
        assertEquals(RunOutLoop(true, 1), armed)
        // Still queued by it: stays. On the last scene the queue is used up and the loop holds it.
        assertEquals(armed, runOutLoop(song, 0, 1, false, armed))
        assertEquals(RunOutLoop(true), runOutLoop(song, 1, -1, false, armed))
        // Cancelled or queued by hand, or a stop at the end: off, and it stays off in that scene.
        val off = RunOutLoop(false, offIn = 0)
        val cancelled = runOutLoop(song, 0, -1, false, armed)
        assertEquals(off, cancelled)
        assertEquals(off, runOutLoop(song, 0, -1, false, cancelled))
        val other = runOutLoop(song, 0, 0, false, armed)
        assertEquals(off, other)
        assertEquals(off, runOutLoop(song, 0, -1, false, other))
        assertEquals(off, runOutLoop(song, 0, -1, true, none))
        // A scene already queued by hand isn't taken over.
        assertEquals(off, runOutLoop(song, 0, 1, false, none))
        // The next scene clears it: the last one loops, and the scene before arms again next time round.
        assertEquals(RunOutLoop(true), runOutLoop(song, 1, -1, false, cancelled))
        assertEquals(armed, runOutLoop(song, 0, -1, false, runOutLoop(song, 1, -1, false, cancelled)))
    }

    @Test
    fun aSongPlayingOutUnloadsNowByHand() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        main.markSaved()
        val queue = queueWith(dir, read, decks, main)
        runBlocking { queue.queue("Next") }.getOrThrow()!!
        queue.poll(main.song)
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        decks.quiet[0] = false
        queue.poll(main.song)
        queue.focus(true)
        queue.focusedEditor!!.editSong { it.copy(tempo = 97f) }
        queue.unloadPlayingOut()
        assertNull(queue.otherSong)
        assertFalse(queue.focusQueued)
        assertTrue("clear 0" in decks.log)
        assertEquals(listOf(97f), queue.asking.filter { it.name == "Open" }.map { it.tempo })
    }

    @Test
    fun autoHideShowsTheCrossfaderOnlyWhileItIsInUse() {
        val use = SongQueue.Companion::crossfaderInUse
        // Two songs: only while playing.
        assertTrue(use(true, true, false, false, false))
        assertFalse(use(true, false, false, false, false))
        // A change queued or running.
        assertTrue(use(true, false, true, false, false))
        // The only song left, turned down, but not at the end that leaves it full.
        assertTrue(use(false, true, false, true, false))
        assertFalse(use(false, true, false, false, false))
        // A controller moved it a moment ago.
        assertTrue(use(false, false, false, false, true))
    }

    /** A change from "Open" on deck 0 to "Next" on deck 1, run till the old song is quiet. */
    private fun changeOver(queue: SongQueue, decks: FakeDecks, main: SongEditor) {
        runBlocking { queue.queue("Next") }.getOrThrow()!!
        queue.poll(main.song)
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        decks.quiet[0] = false
        queue.poll(main.song)
        decks.quiet[0] = true
        queue.poll(main.song)
    }

    @Test
    fun aKeptOldSongStaysLoadedWithItsUndoAndIsntArmed() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val open = Fixtures.song().copy(name = "Open")
        val main = SongEditor(open) { _, _ -> }
        main.markSaved(open)
        main.editSong { it.copy(tempo = 99f) }
        val queue = queueWith(dir, read, decks, main)
        queue.keepOldBars = -1
        changeOver(queue, decks, main)

        // Not cleared: it's the queued song again, with its edits and undo, parked.
        assertFalse(decks.log.contains("clear 0"))
        val kept = queue.queued!!
        assertEquals(0, kept.deck)
        assertEquals("Open", kept.name)
        assertTrue(kept.parked)
        assertTrue(kept.editor.dirty)
        assertTrue(queue.asking.isEmpty())
        kept.editor.undoSong()
        assertEquals(open.tempo, kept.song.tempo)
        assertEquals("Next", main.song.name)

        // In song mode it doesn't come in at the open song's end.
        decks.follows.clear()
        queue.poll(main.song)
        assertNull(decks.follows[0])
        // A tapped scene still changes back to it.
        queue.jumpTo(0)
        queue.poll(main.song, playingScene = 0)
        assertEquals(1L, decks.follows[0]!![0])

        // Unloaded by hand, it asks about its changes then.
        queue.jumpTo(0)
        kept.editor.editSong { it.copy(tempo = 98f) }
        queue.unload()
        assertEquals(listOf("Open"), queue.asking.map { it.name })
    }

    @Test
    fun aKeptOldSongUnloadsAfterItsBarsWhileTheSetPlays() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        main.markSaved()
        var now = 0L
        val queue = SongQueue(decks, read, Dispatchers.IO, main)
        queue.clockMs = { now }
        queue.keepOldBars = 4
        changeOver(queue, decks, main)
        assertNotNull(queue.queued)

        // At 120 in 4/4 a bar is 2 s. Stopped, nothing counts.
        val sig = main.song.signature
        val barMs = (60_000f / main.song.tempo * sig.ticksPerBar / PPQN).toLong()
        now += barMs * 10
        queue.poll(main.song, running = false)
        assertNotNull(queue.queued)
        now += barMs * 3
        queue.poll(main.song)
        assertNotNull(queue.queued)
        now += barMs + 50
        queue.poll(main.song)
        assertNull(queue.queued)
        assertEquals("clear 0", decks.log.last())
    }

    @Test
    fun changingTheKeepSettingStartsTheCountOnAParkedSong() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        main.markSaved()
        var now = 0L
        val queue = SongQueue(decks, read, Dispatchers.IO, main)
        queue.clockMs = { now }
        queue.keepOldBars = -1
        changeOver(queue, decks, main)
        val barMs = (60_000f / main.song.tempo * main.song.signature.ticksPerBar / PPQN).toLong()
        now += barMs * 10
        queue.poll(main.song)
        assertNotNull(queue.queued)
        queue.keepOldBars = 2
        now += barMs + 50
        queue.poll(main.song)
        assertNotNull(queue.queued)
        now += barMs + 50
        queue.poll(main.song)
        assertNull(queue.queued)
    }

    @Test
    fun aRestoredParkedSongCountsItsBars() = withSongFile { dir, read ->
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        main.markSaved()
        var now = 0L
        val queue = SongQueue(decks, read, Dispatchers.IO, main)
        queue.clockMs = { now }
        queue.keepOldBars = 1
        val s = QueuedSession("Kept", ChangeSettings(), Fixtures.song().copy(name = "Kept"), null, 0, true)
        assertNotNull(queue.restore(s, null))
        val barMs = (60_000f / main.song.tempo * main.song.signature.ticksPerBar / PPQN).toLong()
        now += barMs + 50
        queue.poll(main.song)
        assertNull(queue.queued)
    }

    @Test
    fun aSongWaitingForTheDeckUnloadsTheOldOneEvenWhenKept() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        songFile(dir, Fixtures.song().copy(name = "Third"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        main.markSaved()
        val queue = queueWith(dir, read, decks, main)
        queue.keepOldBars = -1
        runBlocking { queue.queue("Next") }.getOrThrow()!!
        queue.poll(main.song)
        decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
        decks.quiet[0] = false
        queue.poll(main.song)
        runBlocking { queue.queue("Third") }
        decks.quiet[0] = true
        queue.poll(main.song)
        assertEquals("Third", queue.queued!!.name)
        assertFalse(queue.queued!!.parked)
    }

    @Test
    fun withOpenOnTopThePlayingSongTakesSlotZeroOnceTheOldOneIsQuiet() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        val decks = FakeDecks()
        val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        main.markSaved()
        val queue = queueWith(dir, read, decks, main)
        queue.openOnTop = true
        queue.keepOldBars = -1
        queue.moveCrossfader(0.3f)
        val engine = decks.engineFader
        changeOver(queue, decks, main)
        // Next was on deck 1, slot 1: it's slot 0 now and the old song slot 1.
        assertEquals(1, queue.topDeck)
        assertEquals(0, queue.slotOf(1))
        assertEquals(0.7f, queue.crossfader, 1e-6f)
        assertEquals(engine, decks.engineFader, 1e-6f)

        // Off, the slots stay through it.
        val decks2 = FakeDecks()
        val main2 = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
        main2.markSaved()
        val queue2 = queueWith(dir, read, decks2, main2)
        queue2.keepOldBars = -1
        changeOver(queue2, decks2, main2)
        assertEquals(0, queue2.topDeck)
    }

    @Test
    fun theFocusFollowsItsSetting() = withSongFile { dir, read ->
        songFile(dir, Fixtures.song().copy(name = "Next"))
        for (f in FocusAfterChange.entries) {
            val decks = FakeDecks()
            val main = SongEditor(Fixtures.song().copy(name = "Open")) { _, _ -> }
            main.markSaved()
            val queue = queueWith(dir, read, decks, main)
            queue.focusAfterChange = f
            queue.keepOldBars = -1
            runBlocking { queue.queue("Next") }.getOrThrow()!!
            queue.poll(main.song)
            decks.state[1] = DeckHost.STARTED or DeckHost.ENDED
            decks.quiet[0] = false
            queue.poll(main.song)
            assertEquals(f.name, f != FocusAfterChange.Start, queue.focusQueued)
            decks.quiet[0] = true
            queue.poll(main.song)
            assertEquals(f.name, f == FocusAfterChange.Stays, queue.focusQueued)
            if (f == FocusAfterChange.Stays) assertEquals("Open", queue.focusedEditor!!.song.name)
        }
    }
}
