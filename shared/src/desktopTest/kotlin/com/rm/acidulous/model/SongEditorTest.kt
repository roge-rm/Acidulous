package com.rm.acidulous.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SongEditorTest {

    private class Spy {
        val pushes = ArrayList<Boolean>()
        val editor = SongEditor(Fixtures.song()) { _, pushNow -> pushes += pushNow }
    }

    private val verse get() = "s-verse"

    @Test
    fun editIsUndoableAndRedoablePerTrack() {
        val s = Spy()
        val before = s.editor.song.tracks[0]
        s.editor.editClip(0, verse) { it.copy(notes = it.notes + Note(0, 10, 60, 100)) }
        assertEquals(17, s.editor.song.tracks[0].clips[verse]!!.notes.size)
        assertTrue(s.editor.canUndo(0))
        assertFalse(s.editor.canRedo(0))

        s.editor.undo(0)
        assertSame(before, s.editor.song.tracks[0])
        assertTrue(s.editor.canRedo(0))

        s.editor.redo(0)
        assertEquals(17, s.editor.song.tracks[0].clips[verse]!!.notes.size)
    }

    @Test
    fun gestureCoalescesIntoOneUndoStepAndPushesOnlyAtTheEnd() {
        val s = Spy()
        val before = s.editor.song.tracks[0]
        val g = s.editor.beginGesture(0)
        s.editor.updateGestureClip(g, verse) { c -> c.copy(notes = c.notes.map { it.copy(tick = it.tick + 60) }) }
        s.editor.updateGestureClip(g, verse) { c -> c.copy(notes = c.notes.map { it.copy(tick = it.tick + 120) }) }
        s.editor.endGesture(g)

        // the second update replaced the first rather than adding to it
        assertEquals(120, s.editor.song.tracks[0].clips[verse]!!.notes[0].tick)
        assertEquals(listOf(false, false, true), s.pushes)

        s.editor.undo(0)
        assertSame(before, s.editor.song.tracks[0])
        assertFalse(s.editor.canUndo(0))
    }

    @Test
    fun cancelledGestureRestoresTheBaseWithoutAnUndoStep() {
        val s = Spy()
        val before = s.editor.song.tracks[0]
        val g = s.editor.beginGesture(0)
        s.editor.updateGestureClip(g, verse) { it.copy(bars = 4) }
        s.editor.cancelGesture(g)
        assertSame(before, s.editor.song.tracks[0])
        assertFalse(s.editor.canUndo(0))
    }

    @Test
    fun noOpEditWritesNoHistory() {
        val s = Spy()
        s.editor.edit(0) { it }
        assertFalse(s.editor.canUndo(0))
        assertTrue(s.pushes.isEmpty())
    }

    @Test
    fun undoStacksAreIndependentPerTrack() {
        val two = Fixtures.song().let { d -> d.copy(tracks = d.tracks + d.tracks[0].copy(id = "t-two", name = "Two")) }
        val pushes = ArrayList<Boolean>()
        val editor = SongEditor(two) { _, p -> pushes += p }
        editor.editClip(0, verse) { it.copy(mute = true) }
        editor.editClip(1, verse) { it.copy(mute = true) }
        editor.undo(0)
        assertFalse(editor.song.tracks[0].clips[verse]!!.mute)
        assertTrue(editor.song.tracks[1].clips[verse]!!.mute)
    }

    @Test
    fun aWholeTakeIsOneUndoStep() {
        val s = Spy()
        val e = s.editor
        val before = e.song.tracks[0]
        fun play(tick: Int) = e.recorded(0, e.song.tracks[0].let { t ->
            val c = t.clips[verse]!!
            t.copy(clips = t.clips + (verse to c.copy(notes = c.notes + Note(tick, 10, 60, 100))))
        })
        repeat(4) { play(it * 60) }
        assertEquals(20, e.song.tracks[0].clips[verse]!!.notes.size)
        e.undo(0)
        assertSame(before, e.song.tracks[0])
        assertFalse(e.canUndo(0))

        // A second take is a second step.
        e.redo(0)
        val firstTake = e.song.tracks[0]
        e.endTake()
        play(900); play(960)
        e.undo(0)
        assertSame(firstTake, e.song.tracks[0])
    }

    @Test
    fun anEditDuringATakeIsNotFoldedIntoIt() {
        val s = Spy()
        val e = s.editor
        fun play(tick: Int) = e.recorded(0, e.song.tracks[0].let { t ->
            val c = t.clips[verse]!!
            t.copy(clips = t.clips + (verse to c.copy(notes = c.notes + Note(tick, 10, 60, 100))))
        })
        play(0)
        e.editClip(0, verse) { it.copy(mute = true) }
        val muted = e.song.tracks[0]
        play(60)
        e.undo(0)
        assertSame(muted, e.song.tracks[0])
        e.undo(0)
        assertFalse(e.song.tracks[0].clips[verse]!!.mute)
    }

    private val render = Frozen(file = "r.wav", bpm = 120f, ticks = 96, frames = 48000)
    private fun frozenNow(s: Spy) = s.editor.song.tracks[0].clips[verse]!!.frozen

    @Test
    fun freezingAndThawingAreNotUndoSteps() {
        val s = Spy()
        s.editor.editClipQuietly(0, verse) { it.copy(frozen = render) }
        assertFalse(s.editor.canUndo(0))
        s.editor.editClipQuietly(0, verse) { it.copy(frozen = null) }
        assertFalse(s.editor.canUndo(0))
    }

    @Test
    fun undoingAnEarlierEditKeepsTheFreezeAsItIsNow() {
        val s = Spy()
        val notes = s.editor.song.tracks[0].clips[verse]!!.notes
        s.editor.editClip(0, verse) { it.copy(notes = it.notes + Note(0, 10, 60, 100)) }
        s.editor.editClipQuietly(0, verse) { it.copy(frozen = render) }
        s.editor.undo(0)
        assertEquals(notes, s.editor.song.tracks[0].clips[verse]!!.notes)
        assertEquals(render, frozenNow(s))
        s.editor.redo(0)
        assertEquals(notes.size + 1, s.editor.song.tracks[0].clips[verse]!!.notes.size)
        assertEquals(render, frozenNow(s))
    }

    @Test
    fun undoNeverBringsBackAThawedFreeze() {
        val s = Spy()
        s.editor.editClipQuietly(0, verse) { it.copy(frozen = render) }
        s.editor.editClip(0, verse) { it.copy(notes = it.notes + Note(0, 10, 60, 100)) }
        s.editor.editClipQuietly(0, verse) { it.copy(frozen = null) }
        s.editor.undo(0)
        assertEquals(null, frozenNow(s))
        s.editor.redo(0)
        assertEquals(null, frozenNow(s))
    }

    @Test
    fun songUndoKeepsTheFreezeAsItIsNow() {
        val s = Spy()
        s.editor.editSong { it.copy(tempo = it.tempo + 1f) }
        s.editor.editClipQuietly(0, verse) { it.copy(frozen = render) }
        s.editor.undoSong()
        assertEquals(render, frozenNow(s))
        s.editor.editClipQuietly(0, verse) { it.copy(frozen = null) }
        s.editor.redoSong()
        assertEquals(null, frozenNow(s))
    }

    // --- Several gestures at once (one per finger) ----------------------------------

    private fun volume(e: SongEditor, i: Int) = e.song.tracks[i].mixer.volume
    private fun pan(e: SongEditor, i: Int) = e.song.tracks[i].mixer.pan
    private fun setVolume(v: Float): (Track) -> Track = { t -> t.copy(mixer = t.mixer.copy(volume = v)) }
    private fun setPan(v: Float): (Track) -> Track = { t -> t.copy(mixer = t.mixer.copy(pan = v)) }

    @Test
    fun twoTracksAtOnce() {
        val e = Spy().editor
        val a = e.beginGesture(0)
        val b = e.beginGesture(1)
        e.updateGesture(a, f = setVolume(0.3f))
        e.updateGesture(b, f = setVolume(0.9f))
        e.updateGesture(a, f = setVolume(0.4f))
        assertEquals(0.4f, volume(e, 0))
        assertEquals(0.9f, volume(e, 1))
        e.endGesture(a)
        assertTrue(e.canUndo(0))
        e.updateGesture(b, f = setVolume(0.8f))
        assertEquals(0.4f, volume(e, 0))
        e.endGesture(b)
        assertEquals(0.8f, volume(e, 1))
        assertTrue(e.canUndo(1))
    }

    @Test
    fun twoControlsOnOneTrackKeepBothChanges() {
        for (aEndsFirst in listOf(true, false)) {
            val e = Spy().editor
            val before = e.song.tracks[0]
            val a = e.beginGesture(0)
            val b = e.beginGesture(0)
            e.updateGesture(a, f = setVolume(0.3f))
            e.updateGesture(b, f = setPan(-0.5f))
            e.updateGesture(a, f = setVolume(0.2f))
            assertEquals(0.2f, volume(e, 0))
            assertEquals(-0.5f, pan(e, 0))
            e.endGesture(if (aEndsFirst) a else b)
            assertFalse(e.canUndo(0))
            e.updateGesture(if (aEndsFirst) b else a, f = if (aEndsFirst) setPan(-0.6f) else setVolume(0.1f))
            e.endGesture(if (aEndsFirst) b else a)
            assertEquals(if (aEndsFirst) 0.2f else 0.1f, volume(e, 0))
            assertEquals(if (aEndsFirst) -0.6f else -0.5f, pan(e, 0))
            // One undo step for the whole overlap.
            e.undo(0)
            assertSame(before, e.song.tracks[0])
            assertFalse(e.canUndo(0))
        }
    }

    @Test
    fun aRelativeClipEditAlongsideAFader() {
        val e = Spy().editor
        val ticks = e.song.tracks[0].clips[verse]!!.notes.map { it.tick }
        val fader = e.beginGesture(0)
        val move = e.beginGesture(0)
        e.updateGesture(fader, f = setVolume(0.3f))
        e.updateGestureClip(move, verse) { c -> c.copy(notes = c.notes.map { it.copy(tick = it.tick + 60) }) }
        e.updateGesture(fader, f = setVolume(0.4f))
        e.updateGestureClip(move, verse) { c -> c.copy(notes = c.notes.map { it.copy(tick = it.tick + 120) }) }
        e.updateGesture(fader, f = setVolume(0.5f))
        e.endGesture(move)
        e.endGesture(fader)
        assertEquals(ticks.map { it + 120 }, e.song.tracks[0].clips[verse]!!.notes.map { it.tick })
        assertEquals(0.5f, volume(e, 0))
    }

    @Test
    fun cancellingOneKeepsTheOther() {
        val e = Spy().editor
        val before = e.song.tracks[0]
        val a = e.beginGesture(0)
        val b = e.beginGesture(0)
        e.updateGesture(a, f = setVolume(0.3f))
        e.updateGesture(b, f = setPan(-0.5f))
        e.cancelGesture(b)
        assertEquals(0.3f, volume(e, 0))
        assertEquals(before.mixer.pan, pan(e, 0))
        e.endGesture(a)
        e.undo(0)
        assertSame(before, e.song.tracks[0])

        // Cancelling the last one open, after the other ended, keeps the ended one's change.
        val c = e.beginGesture(0)
        val d = e.beginGesture(0)
        e.updateGesture(c, f = setVolume(0.7f))
        e.updateGesture(d, f = setPan(0.5f))
        e.endGesture(c)
        e.cancelGesture(d)
        assertEquals(0.7f, volume(e, 0))
        assertEquals(before.mixer.pan, pan(e, 0))
        assertTrue(e.canUndo(0))
    }

    @Test
    fun aTapDuringADragIsKept() {
        val e = Spy().editor
        val before = e.song.tracks[0]
        val g = e.beginGesture(0)
        e.updateGesture(g, f = setVolume(0.3f))
        e.edit(0) { t -> t.copy(mixer = t.mixer.copy(mute = !t.mixer.mute)) }
        e.updateGesture(g, f = setVolume(0.4f))
        assertTrue(e.song.tracks[0].mixer.mute)
        e.endGesture(g)
        assertEquals(0.4f, volume(e, 0))
        e.undo(0)
        assertTrue(e.song.tracks[0].mixer.mute)
        assertEquals(before.mixer.volume, volume(e, 0))
        e.undo(0)
        assertSame(before, e.song.tracks[0])
    }

    @Test
    fun songGesturesCompose() {
        val e = Spy().editor
        val before = e.song
        val a = e.beginSongGesture()
        val b = e.beginSongGesture()
        e.updateSongGesture(a) { s -> s.copy(master = s.master.copy(volume = 0.3f)) }
        e.updateSongGesture(b) { s -> s.copy(tempo = 140f) }
        e.updateSongGesture(a) { s -> s.copy(master = s.master.copy(volume = 0.2f)) }
        e.endSongGesture(b)
        assertFalse(e.canUndoSong())
        e.endSongGesture(a)
        assertEquals(0.2f, e.song.master.volume)
        assertEquals(140f, e.song.tempo)
        e.undoSong()
        assertSame(before, e.song)
        assertFalse(e.canUndoSong())
    }

    @Test
    fun aSongGestureKeepsTrackDragsMadeAlongsideIt() {
        val e = Spy().editor
        val master = e.beginSongGesture()
        val fader = e.beginGesture(1)
        e.updateGesture(fader, f = setVolume(0.9f))
        e.updateSongGesture(master) { s -> s.copy(master = s.master.copy(volume = 0.3f)) }
        assertEquals(0.9f, volume(e, 1))
        e.endGesture(fader)
        e.updateSongGesture(master) { s -> s.copy(master = s.master.copy(volume = 0.2f)) }
        e.endSongGesture(master)
        assertEquals(0.9f, volume(e, 1))
        assertEquals(0.2f, e.song.master.volume)
        // The song's undo takes back the master only; the fader has its own.
        e.undoSong()
        assertEquals(0.9f, volume(e, 1))
        e.undo(1)
        assertEquals(0.6f, volume(e, 1))
    }

    @Test
    fun holdsEndWhatTheyStillHeld() {
        val e = Spy().editor
        val h = GestureHold()
        h.begin(e, 0)
        h.update(f = setVolume(0.3f))
        // Begun again without an end, as if the drag had been cut off.
        h.begin(e, 0)
        h.update(f = setPan(0.5f))
        h.end()
        assertEquals(0.3f, volume(e, 0))
        assertEquals(0.5f, pan(e, 0))
        // Nothing is left open, so undo isn't held back.
        e.undo(0)
        assertEquals(0f, pan(e, 0))
    }

    @Test
    fun aSongEditOnADraggedTrackIsKept() {
        val e = Spy().editor
        val before = e.song.tracks[1]
        val g = e.beginGesture(1)
        e.updateGesture(g, f = setVolume(0.9f))
        e.editSongClip(1, verse) { it.copy(mute = true) }
        assertTrue(e.song.tracks[1].clips[verse]!!.mute)
        assertEquals(0.9f, volume(e, 1))
        e.updateGesture(g, f = setVolume(0.8f))
        assertTrue(e.song.tracks[1].clips[verse]!!.mute)
        // Song undo waits for the drag.
        e.undoSong()
        assertTrue(e.song.tracks[1].clips[verse]!!.mute)
        e.endGesture(g)
        // The drag's undo step has the song edit under it.
        e.undo(1)
        assertTrue(e.song.tracks[1].clips[verse]!!.mute)
        assertEquals(before.mixer.volume, volume(e, 1))
        e.undoSong()
        assertFalse(e.song.tracks[1].clips[verse]!!.mute)
    }

    @Test
    fun aSongEditUnderASongGestureWithNoUpdateAfter() {
        val e = Spy().editor
        val before = e.song
        val g = e.beginSongGesture()
        e.updateSongGesture(g) { s -> s.copy(master = s.master.copy(volume = 0.3f)) }
        e.editSongClip(0, verse) { it.copy(mute = true) }
        e.endSongGesture(g)
        assertEquals(0.3f, e.song.master.volume)
        assertTrue(e.song.tracks[0].clips[verse]!!.mute)
        e.undoSong()
        assertEquals(before.master.volume, e.song.master.volume)
        assertTrue(e.song.tracks[0].clips[verse]!!.mute)
        e.undoSong()
        assertFalse(e.song.tracks[0].clips[verse]!!.mute)
    }

    @Test
    fun aDragAcrossSeveralValuesKeepsEveryOneAsOneUndoStep() {
        val e = Spy().editor
        val before = e.song.tracks[0]
        val h = GestureHold()
        // As the mod step bars: one gesture, each step its own part, the first moved twice.
        h.begin(e, 0)
        h.updatePart("step1") { t -> t.withParam("step1", 0.2f) }
        h.updatePart("step2") { t -> t.withParam("step2", 0.4f) }
        h.updatePart("step1") { t -> t.withParam("step1", 0.3f) }
        h.updatePart("step3") { t -> t.withParam("step3", 0.6f) }
        h.end()
        val p = e.song.tracks[0].machine.params
        assertEquals(0.3f, p["step1"])
        assertEquals(0.4f, p["step2"])
        assertEquals(0.6f, p["step3"])
        e.undo(0)
        assertSame(before, e.song.tracks[0])
        // A gesture begun after keeps none of the last one's parts.
        h.begin(e, 0)
        h.updatePart("step2") { t -> t.withParam("step2", 0.9f) }
        h.end()
        assertEquals(null, e.song.tracks[0].machine.params["step1"])
        assertEquals(0.9f, e.song.tracks[0].machine.params["step2"])
    }

    @Test
    fun aSongDragAcrossSeveralValuesKeepsEveryOne() {
        val e = Spy().editor
        val before = e.song
        val h = GestureHold()
        h.beginSong(e)
        h.updateSongPart("tempo") { s -> s.copy(tempo = 140f) }
        h.updateSongPart("volume") { s -> s.copy(master = s.master.copy(volume = 0.2f)) }
        h.updateSongPart("tempo") { s -> s.copy(tempo = 141f) }
        h.end()
        assertEquals(141f, e.song.tempo)
        assertEquals(0.2f, e.song.master.volume)
        e.undoSong()
        assertSame(before, e.song)
    }

    @Test
    fun aRecordingUnderANoteDragMovesTheNotesOnce() {
        val e = Spy().editor
        val was = e.song.tracks[0].clips[verse]!!.notes
        val moved = was.indices.toSet()
        // As the roll: the dragged notes by index, moved from the drag's base.
        val g = e.beginGesture(0)
        e.updateGestureClip(g, verse) { c -> c.copy(notes = c.notes.mapIndexed { i, n -> if (i in moved) n.copy(tick = n.tick + 60) else n }) }
        // The recorder adds a note to the track as shown.
        e.recorded(0, e.song.tracks[0].let { t ->
            val c = t.clips[verse]!!
            t.copy(clips = t.clips + (verse to c.copy(notes = c.notes + Note(900, 10, 60, 100))))
        })
        e.updateGestureClip(g, verse) { c -> c.copy(notes = c.notes.mapIndexed { i, n -> if (i in moved) n.copy(tick = n.tick + 120) else n }) }
        e.endGesture(g)
        val notes = e.song.tracks[0].clips[verse]!!.notes
        assertEquals(was.size + 1, notes.size)
        for (i in was.indices) assertEquals(was[i].tick + 120, notes[i].tick)
        assertEquals(900, notes.last().tick)
    }

    @Test
    fun aRecordingThatTakesNotesOutUnderANoteDragLeavesTheDragOnItsNotes() {
        val e = Spy().editor
        val was = e.song.tracks[0].clips[verse]!!.notes
        val before = e.song.tracks[0]
        val dragged = was.size - 1
        // As the roll: the last note by index, moved from the drag's base.
        val g = e.beginGesture(0)
        fun drag(by: Int) = e.updateGestureClip(g, verse) { c -> c.copy(notes = c.notes.mapIndexed { i, n -> if (i == dragged) n.copy(tick = n.tick + by) else n }) }
        drag(60)
        // The recorder takes the first note out of the track as shown.
        e.recorded(0, e.song.tracks[0].let { t ->
            val c = t.clips[verse]!!
            t.copy(clips = t.clips + (verse to c.copy(notes = c.notes.drop(1))))
        })
        assertEquals(was.size - 1, e.song.tracks[0].clips[verse]!!.notes.size)
        drag(120)
        e.endGesture(g)
        val notes = e.song.tracks[0].clips[verse]!!.notes
        assertEquals(was.size - 1, notes.size)
        assertTrue(notes.none { it === was[0] })
        assertEquals(was[dragged].tick + 120, notes.last().tick)
        for (i in 1 until dragged) assertSame(was[i], notes[i - 1])
        // Undo takes back the drag, then the take.
        e.undo(0)
        assertEquals(was.size - 1, e.song.tracks[0].clips[verse]!!.notes.size)
        assertEquals(was[dragged].tick, e.song.tracks[0].clips[verse]!!.notes.last().tick)
        e.undo(0)
        assertSame(before, e.song.tracks[0])
    }

    @Test
    fun aSongEditUnderASongGestureRunsOnce() {
        val e = Spy().editor
        var runs = 0
        val g = e.beginSongGesture()
        e.updateSongGesture(g) { s -> s.copy(master = s.master.copy(volume = 0.3f)) }
        e.editSong { runs++; it.addScene() }
        assertEquals(1, runs)
        val ids = e.song.scenes.map { it.id }
        assertEquals(0.3f, e.song.master.volume)
        e.updateSongGesture(g) { s -> s.copy(master = s.master.copy(volume = 0.2f)) }
        assertEquals(ids, e.song.scenes.map { it.id })
        e.endSongGesture(g)
        assertEquals(ids, e.song.scenes.map { it.id })
        assertEquals(0.2f, e.song.master.volume)
        // The gesture's undo keeps the new scene, the scene's takes it out.
        e.undoSong()
        assertEquals(ids, e.song.scenes.map { it.id })
        e.undoSong()
        assertEquals(ids.size - 1, e.song.scenes.size)
    }
}
