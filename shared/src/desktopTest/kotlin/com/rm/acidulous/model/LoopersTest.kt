package com.rm.acidulous.model

import com.rm.acidulous.engine.LaunchState
import com.rm.acidulous.ui.LoopArm
import com.rm.acidulous.ui.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two songs' loopers share one record arm, and a change hands the queued song's loops to the open one's. */
class LoopersTest {
    private class Arm {
        var on = false
        var offs = 0
        val arm = LoopArm(arm = { on = it; if (!it) offs++ }, armed = { on })
    }

    private fun emptySong(name: String): Song = Fixtures.song().let { s ->
        s.copy(name = name, tracks = s.tracks.map { it.copy(clips = emptyMap()) })
    }

    private fun looper(editor: SongEditor, arm: Arm) =
        Looper(editor, arm.arm, focus = {}, launch = { _, _ -> }, cancelLaunch = {}, play = {}, stop = {})

    private fun sounding(track: Int) = List(16) { if (it == track) LaunchState(scene = 0, tickInCycle = 10) else LaunchState() }

    /** Taps [track]'s empty first cell and lets its clip start: the loop records its first pass. */
    private fun startLoop(l: Looper, editor: SongEditor, track: Int) {
        val song = editor.song
        l.tap(song, track, song.scenes[0], 0, LaunchState(), playing = true)
        l.poll(editor.song, sounding(track), playing = true)
        assertEquals(Looper.Phase.Open, l.phaseOf(track, song.scenes[0].id))
    }

    /** Two taps: the first pass closes and overdubs, then it just plays. */
    private fun finishLoop(l: Looper, editor: SongEditor, track: Int) {
        val scene = editor.song.scenes[0]
        repeat(2) { l.tap(editor.song, track, scene, 0, sounding(track)[track], playing = true) }
        assertEquals(Looper.Phase.Playing, l.phaseOf(track, scene.id))
    }

    @Test
    fun oneLooperFinishingLeavesTheOthersRecording() {
        val arm = Arm()
        val openEd = SongEditor(emptySong("Open")) { _, _ -> }
        val queuedEd = SongEditor(emptySong("Next")) { _, _ -> }
        val a = looper(openEd, arm)
        val b = looper(queuedEd, arm)
        startLoop(a, openEd, 0)
        assertTrue(arm.on)
        startLoop(b, queuedEd, 1)
        finishLoop(a, openEd, 0)
        assertTrue(arm.on)
        assertEquals(0, arm.offs)
        finishLoop(b, queuedEd, 1)
        assertFalse(arm.on)
    }

    @Test
    fun recordTurnedOffByHandClosesBothLoopers() {
        val arm = Arm()
        val openEd = SongEditor(emptySong("Open")) { _, _ -> }
        val queuedEd = SongEditor(emptySong("Next")) { _, _ -> }
        val a = looper(openEd, arm)
        val b = looper(queuedEd, arm)
        startLoop(a, openEd, 0)
        startLoop(b, queuedEd, 1)
        arm.on = false
        a.poll(openEd.song, sounding(0), playing = true)
        b.poll(queuedEd.song, sounding(1), playing = true)
        assertEquals(Looper.Phase.Playing, a.phaseOf(0, "s-intro"))
        assertEquals(Looper.Phase.Playing, b.phaseOf(1, "s-intro"))
        assertFalse(arm.on)
    }

    @Test
    fun aLoopStartedOnTheQueuedSongCarriesOnAfterAChange() {
        val arm = Arm()
        val openEd = SongEditor(emptySong("Open")) { _, _ -> }
        val queuedEd = SongEditor(emptySong("Next")) { _, _ -> }
        val a = looper(openEd, arm)
        val b = looper(queuedEd, arm)
        startLoop(b, queuedEd, 1)
        // The change: the open song's editor takes the queued one's song, and its looper the loops.
        openEd.adopt(queuedEd)
        a.adopt(b)
        assertEquals(Looper.Phase.Open, a.phaseOf(1, "s-intro"))
        assertNull(b.phaseOf(1, "s-intro"))
        assertTrue(arm.on)
        assertEquals(0, arm.offs)
        a.poll(openEd.song, sounding(1), playing = true)
        assertEquals(Looper.Phase.Open, a.phaseOf(1, "s-intro"))
        finishLoop(a, openEd, 1)
        assertFalse(arm.on)
    }

    @Test
    fun anUnloadedSongsLoopsLetRecordingGo() {
        val arm = Arm()
        val queuedEd = SongEditor(emptySong("Next")) { _, _ -> }
        val b = looper(queuedEd, arm)
        startLoop(b, queuedEd, 1)
        b.release()
        assertFalse(arm.on)
    }
}
