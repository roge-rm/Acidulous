package com.rm.acidulous.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DroppedParamsTest {

    private fun withDistortion(): Song {
        val s = Fixtures.song()
        val t = s.tracks[0].withEffect(0, "Distortion").withEffectParam(0, "drive", 0.3f)
        return s.copy(tracks = s.tracks.toMutableList().also { it[0] = t })
    }

    @Test
    fun undoingAModStepDragDropsTheStepsAndTheSource() {
        val e = SongEditor(withDistortion()) { _, _ -> }
        val before = e.song
        e.edit(0) { t -> t.withEffectParam(0, InsertMod.SOURCE, 0.5f) }
        val h = GestureHold()
        h.begin(e, 0)
        for (i in 0 until 4) h.updatePart(InsertMod.step(i)) { t -> t.withEffectParam(0, InsertMod.step(i), 0.1f * i) }
        h.end()
        val edited = e.song
        e.undo(0)
        e.undo(0)
        assertEquals(before.tracks[0], e.song.tracks[0])
        val dropped = droppedParams(edited, e.song)
        assertEquals(
            (listOf(InsertMod.SOURCE) + (0 until 4).map { InsertMod.step(it) }).toSet(),
            dropped.map { it.name }.toSet(),
        )
        assertTrue(dropped.all { it.track == 0 && it.unit == "effect1" && it.kind == UnitKind.Effect && it.type == "Distortion" })
        // The knob the song names keeps going out with the push, so it isn't here.
        assertTrue(dropped.none { it.name == "drive" })
    }

    @Test
    fun aMachineKnobsFirstTurnUndoneIsDropped() {
        val e = SongEditor(Fixtures.song()) { _, _ -> }
        e.edit(0) { t -> t.withParam("cutoff", 0.9f) }
        val edited = e.song
        e.undo(0)
        assertEquals(listOf(DroppedParam(0, "machine", UnitKind.Machine, "Reflux", "cutoff")), droppedParams(edited, e.song))
    }

    @Test
    fun aUnitThatChangedTypeIsLeftToItsRemount() {
        val was = withDistortion()
        val now = was.copy(tracks = was.tracks.toMutableList().also { it[0] = it[0].withEffect(0, "Delay") })
        assertEquals(emptyList<DroppedParam>(), droppedParams(was, now))
    }

    @Test
    fun aSendsParameterUndoneIsDropped() {
        val e = SongEditor(Fixtures.song()) { _, _ -> }
        e.editSong { s -> s.copy(master = s.master.copy(sends = s.master.sends.mapIndexed { i, u -> if (i == 0) u.copy(params = u.params + ("size" to 0.8f)) else u })) }
        val edited = e.song
        e.undoSong()
        assertEquals(listOf(DroppedParam(-1, "send1", UnitKind.Effect, "Reverb", "size")), droppedParams(edited, e.song))
    }
}
